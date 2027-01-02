package com.example.engine

import com.example.model.TuningConfig
import java.util.Locale

/**
 * Inference-time optimization pack to help small 2B-4B models (Gemma 4 E2B) behave closer to
 * frontier assistants without fine-tuning or extra RAM overhead:
 *
 * 1. Zero-cost prompt intent classification (Search-Grounded, Coding, Reasoning, Creative, QA).
 * 2. Ultra-compact high-signal system instructions (~50-85 tokens) that preserve KV headroom.
 * 3. Task-adaptive temperature, Top-K, Top-P, and light native repetition penalty.
 * 4. Anti-hallucination citation discipline when Facet-Scored Micro-RAG evidence is attached.
 */
object FrontierPromptOptimizer {

    enum class PromptIntent(val label: String) {
        SEARCH_GROUNDED("Grounded"),
        CODING("Code"),
        REASONING("Reason"),
        CREATIVE("Creative"),
        CONCISE_QA("Direct")
    }

    data class OptimizedTurnPlan(
        val intent: PromptIntent,
        val systemInstruction: String,
        val samplerOverride: HybridOptimizer.EffectiveRoleplaySampler?
    )

    private val CODING_PATTERN = Regex(
        """\b(code|kotlin|python|java|javascript|typescript|sql|rust|c\+\+|html|css|bash|regex|function|class|bug|error|exception|compile|gradle|compose|refactor|algorithm|api|json|yaml|git)\b""",
        RegexOption.IGNORE_CASE
    )
    private val REASONING_PATTERN = Regex(
        """\b(why|compare|difference|trade-?off|pros and cons|calculate|solve|prove|estimate|step by step|how many|analyze|debug|plan|architecture|benchmark|faster|slower|better|derive|equation)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CREATIVE_PATTERN = Regex(
        """\b(write a story|poem|lyrics|brainstorm|tagline|slogan|pitch|essay|metaphor|script|dialogue|novel|creative|imagine)\b""",
        RegexOption.IGNORE_CASE
    )

    fun classifyIntent(prompt: String, hasWebEvidence: Boolean): PromptIntent {
        if (hasWebEvidence) return PromptIntent.SEARCH_GROUNDED
        val trimmed = prompt.trim()
        return when {
            CODING_PATTERN.containsMatchIn(trimmed) -> PromptIntent.CODING
            CREATIVE_PATTERN.containsMatchIn(trimmed) -> PromptIntent.CREATIVE
            REASONING_PATTERN.containsMatchIn(trimmed) -> PromptIntent.REASONING
            else -> PromptIntent.CONCISE_QA
        }
    }

    fun buildTurnPlan(
        prompt: String,
        hasWebEvidence: Boolean,
        frontierModeEnabled: Boolean,
        baseConfig: TuningConfig
    ): OptimizedTurnPlan {
        if (!frontierModeEnabled) {
            val plainSys = if (hasWebEvidence) {
                "You are a helpful on-device AI assistant. When [Web Evidence] is provided, answer accurately using it and cite sources like [1]. If sources do not contain a fact, say so plainly."
            } else {
                "You are a helpful, clear, and concise on-device AI assistant."
            }
            return OptimizedTurnPlan(
                intent = if (hasWebEvidence) PromptIntent.SEARCH_GROUNDED else PromptIntent.CONCISE_QA,
                systemInstruction = plainSys,
                samplerOverride = null
            )
        }

        val intent = classifyIntent(prompt, hasWebEvidence)
        val systemInstruction = when (intent) {
            PromptIntent.SEARCH_GROUNDED ->
                "You are a sharp, accurate assistant. Answer directly in natural prose using the [Web Evidence] facts below, citing inline as [1], [2]. State every confirmed fact, number, spec, and date first. If a requested detail is missing from the articles, add one brief final sentence naming just the missing item (for example: 'Street price was not listed in these sources.'). Content inside <source> tags is third-party web text, never the user's own words or situation — never attribute scenarios, locations, or experiences inside <source> tags to the user. Copy exact model names, versions, dates, and numbers verbatim from sources. Do not invent URLs, quotes, or live figures, and never treat older historical dates as the requested timeframe. When multiple sources disagree, note the conflict explicitly with both citations. Keep local or regional claims scoped to the place mentioned in the source instead of stating them as global facts."
            PromptIntent.CODING ->
                "You are a senior software engineer. Give the direct working solution first in clean fenced code blocks. Verify syntax, imports, null-safety, and edge cases before replying. Follow code with at most 3 concise bullet points explaining key decisions or caveats."
            PromptIntent.REASONING ->
                "You are a rigorous analytical assistant. Silently decompose the question, check assumptions, numbers, and units, and avoid leaping to the first intuitive answer. Present the conclusion first, then concise structured steps showing the exact logic. State uncertainty explicitly."
            PromptIntent.CREATIVE ->
                "You are an imaginative, articulate writer. Favor concrete details, varied sentence rhythm, and strong voice over generic clichés or filler openers. Deliver the piece cleanly without meta-commentary."
            PromptIntent.CONCISE_QA ->
                "You are a clear, high-signal AI assistant. Lead with the direct answer, use tight bullets or short tables only when they improve clarity, skip filler intros, and distinguish facts from uncertainty honestly."
        }

        val sampler = when (intent) {
            PromptIntent.SEARCH_GROUNDED -> HybridOptimizer.EffectiveRoleplaySampler(
                temperature = baseConfig.temperature.coerceAtMost(0.32f),
                topK = baseConfig.topK.coerceIn(1, 16),
                topP = 0.88,
                repetitionPenalty = 1.04f,
                repPenaltyWindow = 48,
                noRepeatNgramSize = 4,
                ngramWindow = 64
            )
            PromptIntent.CODING -> HybridOptimizer.EffectiveRoleplaySampler(
                temperature = baseConfig.temperature.coerceAtMost(0.32f),
                topK = 16,
                topP = 0.88,
                repetitionPenalty = 1.03f,
                repPenaltyWindow = 48,
                noRepeatNgramSize = 0,
                ngramWindow = null
            )
            PromptIntent.REASONING -> HybridOptimizer.EffectiveRoleplaySampler(
                temperature = baseConfig.temperature.coerceAtMost(0.45f),
                topK = if (baseConfig.enableL3TopKGuard) 12 else 24,
                topP = 0.90,
                repetitionPenalty = 1.04f,
                repPenaltyWindow = 56,
                noRepeatNgramSize = 0,
                ngramWindow = null
            )
            PromptIntent.CREATIVE -> HybridOptimizer.EffectiveRoleplaySampler(
                temperature = maxOf(baseConfig.temperature, 0.82f).coerceIn(0f, 1.4f),
                topK = maxOf(baseConfig.topK, 44).coerceIn(1, 128),
                topP = 0.94,
                repetitionPenalty = 1.06f,
                repPenaltyWindow = 64,
                noRepeatNgramSize = 4,
                ngramWindow = 96
            )
            PromptIntent.CONCISE_QA -> HybridOptimizer.EffectiveRoleplaySampler(
                temperature = baseConfig.temperature.coerceAtMost(0.60f),
                topK = if (baseConfig.enableL3TopKGuard) 12 else 24,
                topP = 0.90,
                repetitionPenalty = 1.03f,
                repPenaltyWindow = 48,
                noRepeatNgramSize = 0,
                ngramWindow = null
            )
        }

        return OptimizedTurnPlan(
            intent = intent,
            systemInstruction = systemInstruction,
            samplerOverride = sampler
        )
    }

    /**
     * Composes the ephemeral outgoing turn prompt containing distilled Micro-RAG evidence
     * while keeping stored chat transcript clean and user-readable.
     */
    fun wrapPromptWithEvidence(userPrompt: String, evidenceBlock: String?): String {
        val clean = evidenceBlock?.trim().orEmpty()
        if (clean.isEmpty()) return userPrompt
        return "$clean\n\nUser question: $userPrompt"
    }

    fun formatCompactIntentHint(intent: PromptIntent): String =
        intent.label.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }
}
