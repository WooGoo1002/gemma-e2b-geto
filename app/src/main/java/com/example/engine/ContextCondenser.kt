package com.example.engine

import com.example.data.local.CharacterCardEntity
import com.example.model.AlternativeSwipeCodec
import com.example.model.WebSourceRef
import java.util.Locale
import java.util.UUID

enum class CondenseLevel(
    val label: String,
    val shortLabel: String,
    val retainRatio: Float,
    val description: String
) {
    BALANCED(
        label = "Balanced (~35% shorter)",
        shortLabel = "Balanced",
        retainRatio = 0.65f,
        description = "Keeps nuances, voice & relationships while cutting fluff"
    ),
    TIGHT(
        label = "Tight (~55% shorter)",
        shortLabel = "Tight",
        retainRatio = 0.45f,
        description = "Dense factual phrasing & key traits for smaller context windows"
    ),
    ULTRA(
        label = "Ultra (~70% shorter)",
        shortLabel = "Ultra",
        retainRatio = 0.30f,
        description = "Telegraphic core facts, rules & hooks for maximum headroom"
    )
}

enum class CardCondenseField(val label: String, val shortLabel: String) {
    DESCRIPTION("Description", "Desc"),
    PERSONALITY("Personality", "Pers"),
    SCENARIO("Scenario", "Scen"),
    SYSTEM_PROMPT("System Prompt", "Sys"),
    POST_HISTORY("Post-History", "Post"),
    FIRST_MES("Greeting", "Greet"),
    MES_EXAMPLE("Example Dialogue", "Ex")
}

data class CardFieldWorkItem(
    val field: CardCondenseField,
    val originalText: String,
    val originalTokens: Int
)

data class CardFieldDelta(
    val field: CardCondenseField,
    val originalTokens: Int,
    val newTokens: Int,
    val replaced: Boolean
) {
    val savedTokens: Int get() = (originalTokens - newTokens).coerceAtLeast(0)
}

data class ShortenedCardPreview(
    val originalCard: CharacterCardEntity,
    val shortenedCard: CharacterCardEntity,
    val level: CondenseLevel,
    val beforeTokens: Int,
    val afterTokens: Int,
    val fieldDeltas: List<CardFieldDelta>
) {
    val savedTokens: Int get() = (beforeTokens - afterTokens).coerceAtLeast(0)
    val savedPercent: Int
        get() = if (beforeTokens <= 0) 0 else ((savedTokens.toFloat() / beforeTokens.toFloat()) * 100f).toInt().coerceIn(0, 99)
}

/**
 * Pure, JVM-testable prompt crafting, chunking, sanitization, and safety guards shared by both
 * **Shorten Card** (copying a character card at lower token cost) and **Smart Search Condensing**
 * (compressing a larger raw web evidence pool into dense, citation-grounded facts).
 */
object ContextCondenser {

    const val SHORTENED_TAG = "shorten"
    const val MIN_CARD_FIELD_TOKENS = 35
    private const val MAX_CHUNK_CHARS_FLOOR = 1400
    private const val MAX_CHUNK_CHARS_CAP = 5200
    private val LEGACY_SHORT_SUFFIX_REGEX = Regex("""\s*\(short(?:ened)?\)\s*$""", RegexOption.IGNORE_CASE)

    fun makeShortenedCardName(originalName: String): String {
        val clean = originalName.trim().replace(LEGACY_SHORT_SUFFIX_REGEX, "").trim()
        return clean.ifEmpty { "Character" }
    }

    fun addShortenedTag(tagsCsv: String): String {
        val existing = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return if (existing.any { it.equals(SHORTENED_TAG, ignoreCase = true) || it.equals("shortened", ignoreCase = true) }) {
            existing.joinToString(", ")
        } else {
            (existing + SHORTENED_TAG).joinToString(", ")
        }
    }

    fun getFieldText(card: CharacterCardEntity, field: CardCondenseField): String = when (field) {
        CardCondenseField.DESCRIPTION -> card.description
        CardCondenseField.PERSONALITY -> card.personality
        CardCondenseField.SCENARIO -> card.scenario
        CardCondenseField.SYSTEM_PROMPT -> card.systemPrompt
        CardCondenseField.POST_HISTORY -> card.postHistoryInstructions
        CardCondenseField.FIRST_MES -> card.firstMes
        CardCondenseField.MES_EXAMPLE -> card.mesExample
    }

    fun buildCardShortenPlan(
        card: CharacterCardEntity,
        includeGreetingAndExamples: Boolean,
        minFieldTokens: Int = MIN_CARD_FIELD_TOKENS
    ): List<CardFieldWorkItem> {
        val fields = buildList {
            add(CardCondenseField.DESCRIPTION)
            add(CardCondenseField.PERSONALITY)
            add(CardCondenseField.SCENARIO)
            add(CardCondenseField.SYSTEM_PROMPT)
            add(CardCondenseField.POST_HISTORY)
            if (includeGreetingAndExamples) {
                add(CardCondenseField.FIRST_MES)
                add(CardCondenseField.MES_EXAMPLE)
            }
        }
        return fields.mapNotNull { field ->
            val raw = getFieldText(card, field).trim()
            if (raw.isEmpty()) return@mapNotNull null
            val toks = AlternativeSwipeCodec.estimateTokens(raw)
            if (toks < minFieldTokens) return@mapNotNull null
            CardFieldWorkItem(field = field, originalText = raw, originalTokens = toks)
        }
    }

    fun computeTargetTokens(originalTokens: Int, level: CondenseLevel): Int {
        val raw = (originalTokens * level.retainRatio).toInt()
        return raw.coerceIn(24, (originalTokens - 6).coerceAtLeast(24))
    }

    /**
     * Picks a safe input chunk size that leaves ample KV headroom for the condensing system
     * instructions and generated output inside [maxContextTokens].
     */
    fun computeSafeChunkChars(maxContextTokens: Int): Int {
        val approxInputTokens = (maxContextTokens * 0.42).toInt().coerceAtLeast(450)
        return (approxInputTokens * 3.4).toInt().coerceIn(MAX_CHUNK_CHARS_FLOOR, MAX_CHUNK_CHARS_CAP)
    }

    fun buildCardCondenseSystemPrompt(
        field: CardCondenseField,
        level: CondenseLevel,
        keepMacros: List<String>
    ): String {
        val styleRule = when (field) {
            CardCondenseField.MES_EXAMPLE ->
                "Tighten stage directions and verbose lines into compact, punchy example turns using the exact same voice and formatting markers (<START>, {{user}}:, {{char}}:)."
            CardCondenseField.FIRST_MES ->
                "Tighten the opening greeting while keeping the exact hook, mood, setting, and speaking voice intact."
            CardCondenseField.SYSTEM_PROMPT, CardCondenseField.POST_HISTORY ->
                "Keep every behavioral rule, constraint, and style directive while merging duplicates and removing redundant wording."
            else ->
                "Convert wordy prose into ultra-dense factual phrasing or tight semicolon-separated clauses. Remove filler adjectives, repetition, and meta-fluff."
        }
        val densityRule = when (level) {
            CondenseLevel.BALANCED -> "Aim for ~65% of the original length while retaining rich specifics, personality quirks, and nuance."
            CondenseLevel.TIGHT -> "Aim for ~45% of the original length: keep all core facts, traits, appearance, relationships, speech habits, and rules."
            CondenseLevel.ULTRA -> "Aim for ~30% of the original length: telegraphic key-value phrases, zero fluff, keeping only essential identity, traits, rules, and hooks."
        }
        val macroRule = if (keepMacros.isNotEmpty()) {
            " Preserve these exact macros verbatim where relevant: ${keepMacros.joinToString(", ")}."
        } else {
            ""
        }
        return "You are a character-card token compressor for local roleplay models. " +
            "Shorten the given ${field.label} section while preserving as many concrete details as possible " +
            "(proper nouns, appearance, traits, relationships, backstory anchors, speech style, likes/dislikes, rules, boundaries). " +
            "$densityRule $styleRule$macroRule " +
            "Do NOT invent new facts, do NOT summarize in third-person commentary like 'The character is...', and do NOT add preamble or closing notes. Output ONLY the shortened ${field.label} text."
    }

    fun buildCardFieldUserPrompt(
        field: CardCondenseField,
        text: String,
        targetTokens: Int
    ): String {
        return "Target length: under ~$targetTokens tokens.\n\nOriginal ${field.label}:\n$text"
    }

    fun detectMacros(text: String): List<String> {
        val found = mutableListOf<String>()
        if (text.contains("{{char}}", ignoreCase = true)) found.add("{{char}}")
        if (text.contains("{{user}}", ignoreCase = true)) found.add("{{user}}")
        if (text.contains("<START>", ignoreCase = true)) found.add("<START>")
        return found
    }

    /**
     * Strips conversational preambles ("Sure! Here is...") and accidental outer code fences/quotes
     * that small 2B-4B models sometimes wrap around rewritten text.
     */
    fun sanitizeCondensedOutput(raw: String): String {
        var cleaned = raw.trim()
        // Strip outer markdown fence if the whole response is wrapped
        val fenceMatch = Regex("""^```[a-zA-Z0-9_-]*\s*\n(.*)\n```\s*$""", RegexOption.DOT_MATCHES_ALL)
            .find(cleaned)
        if (fenceMatch != null) {
            cleaned = fenceMatch.groupValues[1].trim()
        }
        // Strip common leading preamble line
        val lines = cleaned.lines().toMutableList()
        if (lines.size >= 2) {
            val firstLower = lines.first().trim().lowercase(Locale.ROOT)
            val isPreamble = firstLower.endsWith(":") && (
                firstLower.startsWith("here is") ||
                    firstLower.startsWith("here's") ||
                    firstLower.startsWith("shortened") ||
                    firstLower.startsWith("condensed") ||
                    firstLower.startsWith("revised") ||
                    firstLower.startsWith("updated") ||
                    firstLower.startsWith("output") ||
                    firstLower.startsWith("summary")
                )
            if (isPreamble) {
                lines.removeAt(0)
                cleaned = lines.joinToString("\n").trim()
            }
        }
        // Strip matching wrapping quotes only if they enclose the whole text
        if (cleaned.length >= 2 &&
            ((cleaned.startsWith("\"") && cleaned.endsWith("\"")) ||
                (cleaned.startsWith("'") && cleaned.endsWith("'"))) &&
            !cleaned.substring(1, cleaned.length - 1).contains(cleaned.first())
        ) {
            cleaned = cleaned.substring(1, cleaned.length - 1).trim()
        }
        return cleaned.trim()
    }

    /**
     * Safety guard ensuring shortening never leaves a field empty, mangled, or larger than the original.
     */
    fun shouldAcceptCondensedField(original: String, candidate: String): Boolean {
        val cleanOrig = original.trim()
        val cleanCand = candidate.trim()
        if (cleanCand.isEmpty() || cleanOrig.isEmpty()) return false
        val origTok = AlternativeSwipeCodec.estimateTokens(cleanOrig)
        val candTok = AlternativeSwipeCodec.estimateTokens(cleanCand)
        if (candTok >= origTok) return false
        // Reject catastrophic truncation (e.g., model outputting a 2-word refusal/fragment for a long field)
        if (origTok >= 80 && candTok < 8) return false
        return true
    }

    fun chunkLongText(text: String, maxChunkChars: Int): List<String> {
        val clean = text.trim()
        if (clean.length <= maxChunkChars) return if (clean.isEmpty()) emptyList() else listOf(clean)
        val chunks = mutableListOf<String>()
        val paragraphs = clean.split(Regex("""\n{2,}"""))
        val current = StringBuilder()

        fun flush() {
            val s = current.toString().trim()
            if (s.isNotEmpty()) chunks.add(s)
            current.clear()
        }

        for (para in paragraphs) {
            val p = para.trim()
            if (p.isEmpty()) continue
            if (p.length <= maxChunkChars) {
                if (current.isNotEmpty() && current.length + p.length + 2 > maxChunkChars) {
                    flush()
                }
                if (current.isNotEmpty()) current.append("\n\n")
                current.append(p)
            } else {
                flush()
                // Split oversized paragraph by sentence boundary
                val sentences = p.split(Regex("""(?<=[.!?])\s+"""))
                for (sent in sentences) {
                    val s = sent.trim()
                    if (s.isEmpty()) continue
                    if (s.length > maxChunkChars) {
                        var start = 0
                        while (start < s.length) {
                            val end = (start + maxChunkChars).coerceAtMost(s.length)
                            val cut = if (end < s.length) s.lastIndexOf(' ', end).takeIf { it > start + maxChunkChars / 2 } ?: end else end
                            chunks.add(s.substring(start, cut).trim())
                            start = cut
                        }
                    } else {
                        if (current.isNotEmpty() && current.length + s.length + 1 > maxChunkChars) {
                            flush()
                        }
                        if (current.isNotEmpty()) current.append(' ')
                        current.append(s)
                    }
                }
                flush()
            }
        }
        flush()
        return chunks
    }

    fun buildShortenedCardCopy(
        original: CharacterCardEntity,
        updatedFields: Map<CardCondenseField, String>,
        newId: String = UUID.randomUUID().toString(),
        newAvatarPath: String? = null,
        beforeTokens: Int,
        afterTokens: Int,
        nowMs: Long = System.currentTimeMillis()
    ): CharacterCardEntity {
        val noteLine = "Shortened copy of ${original.name} (~$beforeTokens → ~$afterTokens tok)"
        val mergedNotes = if (original.creatorNotes.isBlank()) {
            noteLine
        } else {
            "$noteLine\n${original.creatorNotes.trim()}"
        }
        return original.copy(
            id = newId,
            name = makeShortenedCardName(original.name),
            tagsCsv = addShortenedTag(original.tagsCsv),
            avatarPath = newAvatarPath,
            description = updatedFields[CardCondenseField.DESCRIPTION] ?: original.description,
            personality = updatedFields[CardCondenseField.PERSONALITY] ?: original.personality,
            scenario = updatedFields[CardCondenseField.SCENARIO] ?: original.scenario,
            systemPrompt = updatedFields[CardCondenseField.SYSTEM_PROMPT] ?: original.systemPrompt,
            postHistoryInstructions = updatedFields[CardCondenseField.POST_HISTORY] ?: original.postHistoryInstructions,
            firstMes = updatedFields[CardCondenseField.FIRST_MES] ?: original.firstMes,
            mesExample = updatedFields[CardCondenseField.MES_EXAMPLE] ?: original.mesExample,
            creatorNotes = mergedNotes,
            activeSessionId = null,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
            lastChattedAtMs = 0L
        )
    }

    // ---- Shared Smart Web Search Evidence Condenser ----

    fun buildWebCondenseSystemPrompt(targetTokens: Int): String {
        return "You are a high-precision web-evidence distiller for a local AI assistant. " +
            "Condense the provided [Web Evidence] bullets to fit under ~$targetTokens tokens while preserving EVERY relevant fact, " +
            "date, number, price, exact model/version name, comparison, and disagreement between sources. " +
            "Drop off-topic or redundant sources completely. Copy names, numbers, and years verbatim. " +
            "Keep inline source citations like [1], [2] exactly matching the source numbers provided — NEVER invent new source numbers, URLs, or facts. " +
            "Merge duplicates, strip redundant filler words, and output compact single-line bullets starting with [n] only. No intro or closing commentary."
    }

    fun buildWebCondenseUserPrompt(
        userQuestion: String,
        todayLabel: String,
        rawEvidenceBlock: String,
        targetTokens: Int
    ): String {
        return "Today: $todayLabel\nQuestion: $userQuestion\nTarget length: under ~$targetTokens tokens.\n\n$rawEvidenceBlock"
    }

    /**
     * Validates and re-headers condensed web evidence produced by the local model, keeping only
     * lines referencing valid `[n]` indices from [sources]. Wraps each bullet in `<source>` XML
     * boundaries so downstream chat turns never attribute web text to the user. Returns `null`
     * if the model output is unusable or didn't actually save tokens.
     */
    fun finalizeCondensedWebEvidence(
        rawModelOutput: String,
        query: String,
        todayLabel: String,
        sources: List<WebSourceRef>,
        rawTokens: Int
    ): String? {
        if (sources.isEmpty()) return null
        val validIndices = sources.map { it.index }.toSet()
        val cleaned = sanitizeCondensedOutput(rawModelOutput)
        if (cleaned.isBlank()) return null

        val header = "[Web Evidence • Today: $todayLabel • Query: $query]"
        val citeRegex = Regex("""\[(\d+)]""")
        val keptLines = cleaned.lines()
            .map { line ->
                line.trim()
                    .replace(Regex("""^</?source[^>]*>"""), "")
                    .replace(Regex("""</source>$"""), "")
                    .removePrefix("- ")
                    .removePrefix("* ")
                    .trim()
            }
            .filter { line ->
                if (line.isEmpty() || line.startsWith("[Web Evidence", ignoreCase = true)) return@filter false
                val cites = citeRegex.findAll(line).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                // Require at least one valid source citation to guarantee grounding
                cites.isNotEmpty() && cites.all { it in validIndices }
            }
            .map { line ->
                val primaryId = citeRegex.find(line)?.groupValues?.get(1) ?: "1"
                "<source id=\"$primaryId\" type=\"web_excerpt\">$line</source>"
            }
        if (keptLines.isEmpty()) return null
        val composed = "$header\n${keptLines.joinToString("\n")}"
        val condensedToks = AlternativeSwipeCodec.estimateTokens(composed)
        if (condensedToks >= rawTokens || condensedToks < 12) return null
        return composed
    }
}
