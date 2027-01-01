package com.example.engine

import com.example.model.AlternativeSwipeCodec
import com.example.model.BackendMode
import com.example.model.BandwidthMetrics
import com.example.model.EngineActivationType
import com.example.model.RoleplayBoostStyle
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import kotlin.math.max

/**
 * Pure, JVM-testable optimizer for combining the winning GPU prefill path and CPU decode path
 * on Poco X6 Pro 5G (Dimensity 8300-Ultra / Mali-G615 MC6) and managing long-context KV budgets.
 *
 * Verified device sweep winners:
 * - GPU prefill: IR • FP16 (`gpuUseIrModel = true`, `FLOAT16`, `filterKvChannels = true`)
 * - CPU decode:  YNN • 3T • Headroom (`enableYnnpack = true`, `3T`, `AUTO`, `filterKvChannels = true`, `0xf0`)
 */
object HybridOptimizer {

    const val HYSTERESIS_TARGET_RATIO = 0.80
    const val DEFAULT_SHIFT_DISCARD_PCT = 25
    const val MIN_SHIFT_DISCARD_PCT = 15
    const val MAX_SHIFT_DISCARD_PCT = 50
    const val MIN_RESERVE_OUTPUT_TOKENS = 192
    const val MAX_RESERVE_OUTPUT_TOKENS = 512

    data class TrimmedContext(
        val history: List<Pair<String, String>>,
        val trimmedTurnCount: Int,
        val estimatedPromptTokens: Int,
        val didReuseAnchor: Boolean,
        val keptPrefixTokens: Int = 0,
        val keptGreeting: Boolean = false,
        val didShiftNow: Boolean = false
    )

    /**
     * Resolves the dedicated GPU prefill configuration so GPU always uses Mali-tuned IR + FP16
     * (without being overridden by CPU's YNNPACK AUTO activation).
     */
    fun resolveGpuPrefillConfig(config: TuningConfig): TuningConfig = config.copy(
        preferredBackend = BackendMode.GPU,
        activationType = config.gpuActivationType,
        gpuUseIrModel = config.gpuUseIrModel,
        filterKvChannels = config.filterKvChannels,
        enableYnnpack = false,
        enableDiskCache = true,
        boostWorkerPriority = true,
        pinBigCoresOnly = false
    )

    /**
     * Resolves the dedicated CPU decode configuration so CPU always uses Armv9 YNNPACK + AUTO
     * with big-core pinning (without being forced into Mali FP16 activations).
     */
    fun resolveCpuDecodeConfig(config: TuningConfig): TuningConfig = config.copy(
        preferredBackend = BackendMode.CPU,
        activationType = config.cpuActivationType,
        enableYnnpack = config.enableYnnpack,
        cpuThreads = config.cpuThreads.coerceIn(1, 8),
        filterKvChannels = config.filterKvChannels,
        enableDiskCache = true,
        boostWorkerPriority = true
    )

    /**
     * Resolves the MediaTek NPU 780 configuration.
     * Note: LiteRT-LM's NPU executor rejects ADAPTIVE speculative mode ("speculative decoding is always on"),
     * so ADAPTIVE is safely downgraded to OFF while exact ON remains untouched if explicitly requested.
     */
    fun resolveNpuConfig(config: TuningConfig): TuningConfig = config.copy(
        preferredBackend = BackendMode.NPU,
        enableYnnpack = false,
        gpuUseIrModel = false,
        pinBigCoresOnly = false,
        enableDiskCache = true,
        filterKvChannels = true,
        boostWorkerPriority = true,
        speculativeMode = if (config.speculativeMode == SpeculativeMode.ADAPTIVE) {
            SpeculativeMode.OFF
        } else {
            config.speculativeMode
        },
        speculativeLenience = 0.0f
    )

    /**
     * Resolves the runtime config for a single active chat/server engine backend.
     */
    fun resolveConfigForBackend(effectiveBackend: BackendMode, config: TuningConfig): TuningConfig =
        when (effectiveBackend) {
            BackendMode.GPU -> resolveGpuPrefillConfig(config)
            BackendMode.NPU -> resolveNpuConfig(config)
            BackendMode.CPU, BackendMode.HYBRID -> resolveCpuDecodeConfig(config)
        }

    /**
     * Applies the combined Poco X6 Pro 5G winning Hybrid profile:
     * GPU prefill = IR • FP16 • KV-trim, CPU decode = YNN • 3T • AUTO • KV-trim • 0xf0.
     */
    fun applyHybridWinnerPreset(current: TuningConfig): TuningConfig = current.copy(
        presetName = "Hybrid • IR FP16 + YNN 3T",
        preferredBackend = BackendMode.HYBRID,
        gpuUseIrModel = true,
        gpuActivationType = EngineActivationType.FLOAT16,
        enableYnnpack = true,
        cpuThreads = 3,
        cpuActivationType = EngineActivationType.AUTO,
        activationType = EngineActivationType.AUTO,
        filterKvChannels = true,
        pinBigCoresOnly = true,
        cpuAffinityMask = CpuAffinityHelper.MASK_BIG_4_CORES,
        boostWorkerPriority = true,
        enableDiskCache = true,
        smartContextTrim = true,
        contextShiftKeepGreeting = true,
        contextShiftDiscardPct = DEFAULT_SHIFT_DISCARD_PCT,
        enableKvCloneCheckpoint = true,
        enableL3TopKGuard = true
    )

    /**
     * Maximum real LPDDR5X bandwidth efficiency profile inside LiteRT-LM 0.21.0:
     * combines the IR FP16 + YNN 3T winner with KV clone checkpointing, L3-safe Top-K,
     * Context Shift, and enables native MTP Adaptive speculative decoding ONLY when the
     * loaded .litertlm advertises real speculative head support.
     */
    fun applyBandwidthMaxPreset(
        current: TuningConfig,
        hasSpeculativeSupport: Boolean
    ): TuningConfig = applyHybridWinnerPreset(current).copy(
        presetName = if (hasSpeculativeSupport) "BW Max • MTP + YNN 3T" else "BW Max • IR FP16 + YNN 3T",
        speculativeMode = if (hasSpeculativeSupport) SpeculativeMode.ADAPTIVE else SpeculativeMode.OFF,
        speculativeLenience = 0.0f,
        topK = current.topK.coerceAtMost(BandwidthMetrics.L3_CACHE_SAFE_TOP_K),
        enableKvCloneCheckpoint = true,
        enableL3TopKGuard = true,
        enableSlidingWindowOpt = true,
        filterKvChannels = true,
        enableThinking = false
    )

    data class EffectiveRoleplaySampler(
        val temperature: Float,
        val topK: Int,
        val topP: Double,
        val repetitionPenalty: Float?,
        val repPenaltyWindow: Int?,
        val noRepeatNgramSize: Int?,
        val ngramWindow: Int?
    )

    fun isBandwidthOptimizationActive(config: TuningConfig): Boolean =
        config.enableKvCloneCheckpoint ||
            config.enableL3TopKGuard ||
            config.speculativeMode != SpeculativeMode.OFF ||
            config.presetName.startsWith("BW Max")

    fun revertBandwidthOptimization(current: TuningConfig, backup: TuningConfig?): TuningConfig {
        if (backup != null) {
            return backup.copy(
                rpBoostEnabled = current.rpBoostEnabled,
                rpBoostStyle = current.rpBoostStyle,
                rpAntiSlopEnabled = current.rpAntiSlopEnabled,
                rpCreativeSamplerEnabled = current.rpCreativeSamplerEnabled,
                rpSceneGroundingEnabled = current.rpSceneGroundingEnabled,
                rpInitiativeEnabled = current.rpInitiativeEnabled,
                rpNsfwEnabled = current.rpNsfwEnabled,
                rpDynamicEnabled = current.rpDynamicEnabled
            )
        }
        return current.copy(
            presetName = "Hybrid • IR FP16 + YNN 3T",
            speculativeMode = SpeculativeMode.OFF,
            speculativeLenience = 0.0f,
            topK = if (current.topK <= BandwidthMetrics.L3_CACHE_SAFE_TOP_K) 16 else current.topK,
            enableKvCloneCheckpoint = false,
            enableL3TopKGuard = false
        )
    }

    fun resolveChatSampler(
        config: TuningConfig,
        isRoleplayMode: Boolean,
        temperatureOverride: Float? = null,
        topPOverride: Float? = null,
        topKOverride: Int? = null,
        latestUserMessage: String = ""
    ): EffectiveRoleplaySampler {
        val baseTemp = (temperatureOverride ?: config.temperature).coerceIn(0f, 2f)
        val baseTopP = (topPOverride ?: config.topP).coerceIn(0.1f, 1f)
        val rawTopK = (topKOverride ?: config.topK).coerceIn(1, 128)

        if (!isRoleplayMode || !config.rpBoostEnabled) {
            return EffectiveRoleplaySampler(
                temperature = baseTemp,
                topK = resolveEffectiveTopK(rawTopK, config),
                topP = baseTopP.toDouble(),
                repetitionPenalty = null,
                repPenaltyWindow = null,
                noRepeatNgramSize = null,
                ngramWindow = null
            )
        }

        val style = config.rpBoostStyle
        val isDynamic = config.rpDynamicEnabled || style == RoleplayBoostStyle.DYNAMIC
        val dynamicShift = if (isDynamic) computeDynamicSamplerShift(latestUserMessage) else DynamicShift.NEUTRAL

        // High Initiative and Mature/NSFW modes nudge sampling gently without pushing 2B models
        // into POV drift or probability-tail word salad
        val initTemp = if (config.rpInitiativeEnabled) 0.03f else 0f
        val initTopP = if (config.rpInitiativeEnabled) 0.008f else 0f
        val initTopK = if (config.rpInitiativeEnabled) 6 else 0
        val initRep = if (config.rpInitiativeEnabled) 0.008f else 0f

        val nsfwTemp = if (config.rpNsfwEnabled) 0.04f else 0f
        val nsfwTopP = if (config.rpNsfwEnabled) 0.012f else 0f
        val nsfwTopK = if (config.rpNsfwEnabled) 6 else 0
        val nsfwRep = if (config.rpNsfwEnabled) 0.01f else 0f

        val effTemp = if (config.rpCreativeSamplerEnabled && temperatureOverride == null) {
            (maxOf(baseTemp, style.targetTempFloor) + dynamicShift.tempDelta + initTemp + nsfwTemp).coerceIn(0.2f, 1.03f)
        } else {
            baseTemp
        }
        val effTopP = if (config.rpCreativeSamplerEnabled && topPOverride == null) {
            (maxOf(baseTopP, style.targetTopP) + dynamicShift.topPDelta + initTopP + nsfwTopP).coerceIn(0.5f, 0.96f)
        } else {
            baseTopP
        }
        val effTopK = if (config.rpCreativeSamplerEnabled && topKOverride == null) {
            // Creative Roleplay unlocks wider candidate vocabulary than L3 <= 12 while capping noisy tails
            (maxOf(rawTopK, style.targetTopK) + dynamicShift.topKDelta + initTopK + nsfwTopK).coerceIn(16, 72)
        } else {
            resolveEffectiveTopK(rawTopK, config)
        }

        val useAntiSlop = config.rpAntiSlopEnabled
        val effectiveNgram = if (useAntiSlop && style.ngramSize > 0) style.ngramSize else null
        return EffectiveRoleplaySampler(
            temperature = effTemp,
            topK = effTopK,
            topP = effTopP.toDouble(),
            repetitionPenalty = if (useAntiSlop) {
                (style.repPenalty + dynamicShift.repPenaltyDelta + initRep + nsfwRep).coerceIn(1.0f, 1.08f)
            } else null,
            repPenaltyWindow = if (useAntiSlop) 96 else null,
            noRepeatNgramSize = effectiveNgram,
            ngramWindow = if (effectiveNgram != null) 128 else null
        )
    }

    private val HIGH_INTENSITY_BEAT_REGEX = Regex(
        """\b(kiss|touch|hold|whisper|shove|grab|run|fight|cry|scream|laugh|dark|blood|desire|breath|""" +
            """moan|gasp|pant|arch|bite|grip|pin|press|slide|strip|pull|push|slam|threat|blade|gun|""" +
            """heat|skin|neck|waist|hips|thigh|lips|bed|sheets|want|need|closer|harder|deeper|stop|now)\b""",
        RegexOption.IGNORE_CASE
    )

    private val WARM_GENTLE_BEAT_REGEX = Regex(
        """\b(cuddle|hug|snuggle|cozy|gentle|gently|soft|softly|calm|warm|sweet|tea|coffee|curry|cook|eat|dinner|""" +
            """sleep|rest|nap|smile|headpat|pat|comfort|quiet|quietly|peaceful|relax|unwind|home|safe|thank|love|cute)\b""",
        RegexOption.IGNORE_CASE
    )

    fun classifyRoleplayBeat(latestUserMessage: String): String {
        val clean = latestUserMessage.trim()
        if (clean.isEmpty()) return "steady"
        val words = clean.split(Regex("\\s+")).count { it.isNotEmpty() }
        val hasActionBlock = clean.contains('*')
        val hasQuestion = clean.contains('?')
        val hasWarmGentle = WARM_GENTLE_BEAT_REGEX.containsMatchIn(clean)
        val hasHighIntensity = clean.contains('!') || clean.contains("...") || HIGH_INTENSITY_BEAT_REGEX.containsMatchIn(clean)
        return when {
            hasWarmGentle && !clean.contains('!') && !Regex("""\b(shove|fight|scream|blood|threat|blade|gun|slam|stop|harder)\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean) -> "warm"
            words >= 24 || (hasActionBlock && hasHighIntensity) || (hasHighIntensity && words >= 8) -> "intense"
            words <= 6 && !hasActionBlock && !hasHighIntensity -> "casual"
            hasQuestion && !hasActionBlock -> "question"
            else -> "steady"
        }
    }

    private data class DynamicShift(
        val tempDelta: Float,
        val topPDelta: Float,
        val topKDelta: Int,
        val repPenaltyDelta: Float
    ) {
        companion object {
            val NEUTRAL = DynamicShift(0f, 0f, 0, 0f)
        }
    }

    private fun computeDynamicSamplerShift(latestUserMessage: String): DynamicShift =
        when (classifyRoleplayBeat(latestUserMessage)) {
            "intense" -> DynamicShift(
                tempDelta = 0.06f,
                topPDelta = 0.015f,
                topKDelta = 8,
                repPenaltyDelta = 0.01f
            )
            "warm" -> DynamicShift(
                tempDelta = -0.02f,
                topPDelta = -0.01f,
                topKDelta = -4,
                repPenaltyDelta = 0f
            )
            "casual" -> DynamicShift(
                tempDelta = -0.05f,
                topPDelta = -0.015f,
                topKDelta = -6,
                repPenaltyDelta = -0.005f
            )
            "question" -> DynamicShift(
                tempDelta = -0.03f,
                topPDelta = -0.01f,
                topKDelta = -4,
                repPenaltyDelta = 0f
            )
            else -> DynamicShift.NEUTRAL
        }

    fun resolveEffectiveTopK(requestedTopK: Int, config: TuningConfig): Int =
        BandwidthMetrics.effectiveTopK(requestedTopK, config.enableL3TopKGuard)

    fun reserveOutputTokensFor(maxContextTokens: Int): Int =
        (maxContextTokens / 5).coerceIn(MIN_RESERVE_OUTPUT_TOKENS, MAX_RESERVE_OUTPUT_TOKENS)

    /**
     * KoboldCpp-style Context Shift adapted cleanly for LiteRT-LM 0.21.0:
     *
     * 1. **Protected `n_keep` prefix**: System prompt (Character Card, Persona, Chat Memory,
     *    Pinned Messages) is never dropped. When [keepFirstGreeting] is enabled and the chat opens
     *    with an assistant greeting (`fullHistory[0].first == "assistant"`), that opening scene is
     *    also locked into `n_keep` (if it fits comfortably inside the budget).
     * 2. **Warm-KV anchor reuse**: Between shifts, if the currently live LiteRT-LM conversation
     *    matches the kept prefix + tail suffix and still fits inside [maxContextTokens], keeps it
     *    verbatim so consecutive turns stay 100% cache hits with zero re-prefill.
     * 3. **Chunked `n_discard` shift**: When the context hits `maxContextTokens - reserveOut`,
     *    shifts out a chunk of old turns right after `n_keep` sized by [discardPct] (default 25%,
     *    range 15..50%), aligning cleanly to a user turn so dialogue alternation stays valid.
     *
     * Note: LiteRT-LM 0.21.0 does not expose raw llama.cpp `llama_kv_cache_seq_add` RoPE shift
     * kernels, so each chunk-shift event performs a single clean conversation re-prefill while
     * every turn between shifts runs hot from the warm KV cache.
     */
    fun trimHistoryForContextBudget(
        systemPrompt: String,
        fullHistory: List<Pair<String, String>>,
        newPrompt: String,
        maxContextTokens: Int,
        smartTrimEnabled: Boolean = true,
        warmAnchorHistory: List<Pair<String, String>>? = null,
        keepFirstGreeting: Boolean = true,
        discardPct: Int = DEFAULT_SHIFT_DISCARD_PCT
    ): TrimmedContext {
        val sysToks = AlternativeSwipeCodec.estimateTokens(systemPrompt)
        val newToks = AlternativeSwipeCodec.estimateTokens(newPrompt)
        val reserveOut = reserveOutputTokensFor(maxContextTokens)
        val inputBudget = max(256, maxContextTokens - reserveOut)

        val safeDiscardPct = discardPct.coerceIn(MIN_SHIFT_DISCARD_PCT, MAX_SHIFT_DISCARD_PCT)
        val fullHistToks = fullHistory.sumOf { turnTokens(it) }
        val fullTotal = sysToks + fullHistToks + newToks

        val firstGreetingCandidate = fullHistory.firstOrNull()?.takeIf { keepFirstGreeting && it.first == "assistant" }
        val greetingToks = firstGreetingCandidate?.let { turnTokens(it) } ?: 0
        val canLockGreeting = firstGreetingCandidate != null &&
            fullHistory.size > 1 &&
            (sysToks + greetingToks + newToks) <= (inputBudget * 0.72).toInt()
        val nKeepTurns = if (canLockGreeting) 1 else 0
        val keptPrefixToks = sysToks + if (canLockGreeting) greetingToks else 0

        if (!smartTrimEnabled || fullTotal <= inputBudget || fullHistory.isEmpty()) {
            return TrimmedContext(
                history = fullHistory,
                trimmedTurnCount = 0,
                estimatedPromptTokens = fullTotal,
                didReuseAnchor = false,
                keptPrefixTokens = keptPrefixToks,
                keptGreeting = canLockGreeting,
                didShiftNow = false
            )
        }

        // Fast-path: if the currently warm KV conversation already matches the locked n_keep prefix
        // (optional greeting) + a suffix of the remaining history and fits inside inputBudget, reuse
        // it verbatim so LiteRT-LM skips re-prefilling until the next chunk boundary.
        if (!warmAnchorHistory.isNullOrEmpty() &&
            warmAnchorHistory.size < fullHistory.size &&
            matchesPrefixAndSuffix(fullHistory, warmAnchorHistory, nKeepTurns)
        ) {
            val anchorToks = warmAnchorHistory.sumOf { turnTokens(it) }
            val anchorTotal = sysToks + anchorToks + newToks
            if (anchorTotal <= inputBudget) {
                return TrimmedContext(
                    history = warmAnchorHistory,
                    trimmedTurnCount = fullHistory.size - warmAnchorHistory.size,
                    estimatedPromptTokens = anchorTotal,
                    didReuseAnchor = true,
                    keptPrefixTokens = keptPrefixToks,
                    keptGreeting = canLockGreeting,
                    didShiftNow = false
                )
            }
        }

        // KoboldCpp chunked shift: drop oldest turns past n_keep down to (1 - discardPct/100) of
        // the input budget so several upcoming replies hit the warm KV cache without shifting again.
        val targetRatio = (1.0 - (safeDiscardPct / 100.0)).coerceIn(0.45, 0.85)
        val targetBudget = max(keptPrefixToks + newToks, (inputBudget * targetRatio).toInt())
        val availableForTail = (targetBudget - keptPrefixToks - newToks).coerceAtLeast(0)
        val hardTailLimit = (inputBudget - keptPrefixToks - newToks).coerceAtLeast(0)
        val minRecentTurnsToKeep = 6 // Preserve active sub-scenes (last ~3 exchanges) across shifts

        var accumulated = 0
        var keepFromIndex = fullHistory.size
        for (i in fullHistory.size - 1 downTo nKeepTurns) {
            val t = turnTokens(fullHistory[i])
            val keptCount = fullHistory.size - keepFromIndex
            val overTarget = accumulated + t > availableForTail && keepFromIndex < fullHistory.size
            val needsMoreRecentTurns = keptCount < minRecentTurnsToKeep && (accumulated + t <= hardTailLimit)
            if (overTarget && !needsMoreRecentTurns) {
                break
            }
            accumulated += t
            keepFromIndex = i
        }

        // Align the shifted tail boundary onto a user turn so [greeting?] + [user, assistant, ...]
        // preserves clean role alternation without cutting below the recent-turn window if possible.
        if (keepFromIndex in (nKeepTurns + 1) until fullHistory.size &&
            fullHistory[keepFromIndex].first == "assistant"
        ) {
            val prevIdx = keepFromIndex - 1
            val prevTokens = turnTokens(fullHistory[prevIdx])
            if (prevIdx >= nKeepTurns && (accumulated + prevTokens <= hardTailLimit)) {
                keepFromIndex = prevIdx
            } else {
                keepFromIndex += 1
            }
        }

        val prefix = if (canLockGreeting) listOf(fullHistory.first()) else emptyList()
        val tail = if (keepFromIndex < fullHistory.size) {
            fullHistory.subList(keepFromIndex, fullHistory.size)
        } else {
            emptyList()
        }
        val kept = prefix + tail
        val keptToks = kept.sumOf { turnTokens(it) }
        val shiftedCount = (fullHistory.size - kept.size).coerceAtLeast(0)
        return TrimmedContext(
            history = kept,
            trimmedTurnCount = shiftedCount,
            estimatedPromptTokens = sysToks + keptToks + newToks,
            didReuseAnchor = false,
            keptPrefixTokens = keptPrefixToks,
            keptGreeting = canLockGreeting,
            didShiftNow = shiftedCount > 0
        )
    }

    private fun turnTokens(turn: Pair<String, String>): Int =
        AlternativeSwipeCodec.estimateTokens(turn.second) + 6

    private fun matchesPrefixAndSuffix(
        full: List<Pair<String, String>>,
        candidate: List<Pair<String, String>>,
        nKeepPrefix: Int
    ): Boolean {
        if (candidate.size > full.size) return false
        if (nKeepPrefix > 0) {
            if (candidate.size < nKeepPrefix) return false
            for (i in 0 until nKeepPrefix) {
                if (full[i] != candidate[i]) return false
            }
        }
        val tailSize = candidate.size - nKeepPrefix
        if (tailSize < 0) return false
        val fullOffset = full.size - tailSize
        if (fullOffset < nKeepPrefix) return false
        for (i in 0 until tailSize) {
            if (full[fullOffset + i] != candidate[nKeepPrefix + i]) return false
        }
        return true
    }
}
