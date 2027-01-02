package com.example.engine

import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.model.AttachmentCodec
import com.example.model.AttachmentKind
import com.example.model.BackendMode
import com.example.model.BandwidthMetrics
import com.example.model.ChatAttachment
import com.example.model.CpuTuneCandidate
import com.example.model.EngineActivationType
import com.example.model.GpuTuneCandidate
import com.example.model.ModelDiagnostics
import com.example.model.NpuDispatchSource
import com.example.model.SlotRunPhase
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import com.example.util.StorageCleanupManager
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.NoRepeatNgramConfig
import com.google.ai.edge.litertlm.RepetitionPenaltyConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SessionConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

data class ImportedModelInfo(
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long
)

data class InferenceProgress(
    val phase: SlotRunPhase,
    val textSoFar: String = "",
    val generatedTokens: Int = 0,
    val loadTimeMs: Long? = null,
    val ttftMs: Long? = null,
    val handoffMs: Long? = null,
    val liveDecodeTps: Double? = null
)

data class InferenceResult(
    val backendMode: BackendMode,
    val outputText: String,
    val promptTokensEst: Int,
    val prefillTokensActual: Int?,
    val generatedTokens: Int,
    val prefillTps: Double,
    val decodeTps: Double,
    val ttftMs: Long,
    val loadTimeMs: Long,
    val handoffMs: Long?,
    val ramDeltaMb: Long,
    val tempStartC: Float,
    val tempEndC: Float,
    val thermalStatusLabel: String,
    val isNativeBenchmark: Boolean,
    val nativeMarksSummary: String?
)

/**
 * LiteRT-LM 0.21.0 Engine instances hold one text backend and cannot transfer a live KV cache
 * across GPU and CPU engines. Live chat and API host therefore keep the tuned CPU decode engine
 * warm for HYBRID instead of tearing down and double-loading 2.58 GB weights on every reply.
 */
fun resolveChatEngineBackend(requestedMode: BackendMode): BackendMode =
    if (requestedMode == BackendMode.HYBRID) BackendMode.CPU else requestedMode

fun canShareWarmEngine(from: BackendMode, to: BackendMode): Boolean =
    resolveChatEngineBackend(from) == resolveChatEngineBackend(to)

/**
 * LiteRT-LM 0.21.0 runner applying real native engine-level flags discovered inside the AAR:
 * - ExperimentalFlags.enableBenchmark = true (native C++ timing & mark durations)
 * - ExperimentalFlags.enableYnnpack (Armv9 YNNPACK microkernels for Cortex-A715)
 * - ExperimentalFlags.gpuUseIrModel (GPU IR graph execution path on Mali-G615 MC6)
 * - ExperimentalFlags.filterChannelContentFromKvCache (smaller KV reads during decode)
 * - ActivationDataType (FP16 / INT8 / INT16 / FP32 activation memory bandwidth control)
 * - SpeculativeDecodingConfig (OFF / ADAPTIVE / ON + lenience for MTP-capable models)
 * - NPU HW acceleration flags (when MediaTek NeuroPilot libs are present)
 */
class LiteRtLmRunner(private val context: Context) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val cacheRootDir: File
        get() = File(context.noBackupFilesDir, "litertlm_cache").apply { mkdirs() }

    private fun cacheDirFor(
        mode: BackendMode,
        config: TuningConfig,
        enabled: Boolean = config.enableDiskCache
    ): String {
        if (!enabled) return ":nocache"
        val flavor = when (mode) {
            BackendMode.GPU -> {
                val graph = if (config.gpuUseIrModel) "ir" else "std"
                "gpu_${graph}_${config.activationType.name.lowercase()}"
            }
            BackendMode.CPU -> {
                val kernel = if (config.enableYnnpack) "ynn" else "xnn"
                "cpu_${kernel}_${config.activationType.name.lowercase()}"
            }
            BackendMode.HYBRID -> {
                val graph = if (config.gpuUseIrModel) "ir" else "std"
                "gpu_${graph}_${config.activationType.name.lowercase()}"
            }
            BackendMode.NPU -> {
                "npu_${config.activationType.name.lowercase()}"
            }
        }
        return File(cacheRootDir, flavor).apply { mkdirs() }.absolutePath
    }

    private fun folderSizeMb(dir: File): Double {
        if (!dir.exists()) return 0.0
        var total = 0L
        dir.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
        return total / (1024.0 * 1024.0)
    }

    fun getCacheSizeMb(): Double = folderSizeMb(cacheRootDir)

    fun getCpuCacheSizeMb(): Double {
        if (!cacheRootDir.exists()) return 0.0
        var total = 0L
        cacheRootDir.listFiles()?.forEach { child ->
            if (child.name.startsWith("cpu_")) {
                child.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
            }
        }
        return total / (1024.0 * 1024.0)
    }

    fun getNpuCacheSizeMb(): Double {
        if (!cacheRootDir.exists()) return 0.0
        var total = 0L
        cacheRootDir.listFiles()?.forEach { child ->
            if (child.name.startsWith("npu_")) {
                child.walkTopDown().forEach { f -> if (f.isFile) total += f.length() }
            }
        }
        return total / (1024.0 * 1024.0)
    }

    suspend fun clearGpuCaches() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeChatSessionUnsafe()
            cacheRootDir.listFiles()?.forEach { child ->
                if (child.name.startsWith("gpu_")) {
                    child.deleteRecursively()
                }
            }
            // Also clear legacy cacheDir location if present
            File(context.cacheDir, "litertlm_cache").deleteRecursively()
        }
    }

    suspend fun clearCpuCaches() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeChatSessionUnsafe()
            cacheRootDir.listFiles()?.forEach { child ->
                if (child.name.startsWith("cpu_")) {
                    child.deleteRecursively()
                }
            }
        }
    }

    suspend fun clearNpuCaches() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeChatSessionUnsafe()
            cacheRootDir.listFiles()?.forEach { child ->
                if (child.name.startsWith("npu_")) {
                    child.deleteRecursively()
                }
            }
        }
    }

    private suspend inline fun <T> withWorkerPriority(boost: Boolean, crossinline block: suspend () -> T): T {
        if (!boost) return block()
        val prevPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        return try {
            block()
        } finally {
            if (prevPriority != null) {
                runCatching { Process.setThreadPriority(prevPriority) }
            }
        }
    }

    @OptIn(ExperimentalApi::class)
    suspend fun inspectModel(modelPath: String): ModelDiagnostics = withContext(Dispatchers.IO) {
        val cacheMb = folderSizeMb(cacheRootDir)
        runCatching {
            ModelInfo.from(modelPath).use { info ->
                val llm = info as? ModelInfo.Llm
                val textBackends = runCatching {
                    info.supportedBackends(Modality.TEXT).map { it.name }
                }.getOrDefault(emptyList())
                val npuBrand = runCatching {
                    info.npuBrand(Modality.TEXT).name
                }.getOrDefault("UNKNOWN")
                val socName = runCatching {
                    info.socName(Modality.TEXT)
                }.getOrNull().orEmpty()
                ModelDiagnostics(
                    modelType = info.modelType.name,
                    maxContextTokens = runCatching { info.maxContextTokens() }.getOrDefault(0),
                    isDynamicContext = runCatching { info.isDynamicContext() }.getOrDefault(false),
                    hasSpeculativeSupport = llm?.let {
                        runCatching { it.hasSpeculativeDecodingSupport() }.getOrDefault(false)
                    } ?: false,
                    supportsThinking = llm?.let {
                        runCatching { it.supportsThinking() }.getOrDefault(false)
                    } ?: false,
                    supportsFunctionCalling = llm?.let {
                        runCatching { it.supportsFunctionCalling() }.getOrDefault(false)
                    } ?: false,
                    minRuntimeVersion = runCatching { info.minRuntimeVersion() }.getOrNull().orEmpty(),
                    supportedTextBackends = textBackends,
                    npuBrand = npuBrand,
                    socName = socName,
                    gpuCacheSizeMb = cacheMb
                )
            }
        }.getOrElse {
            ModelDiagnostics(gpuCacheSizeMb = cacheMb)
        }
    }

    private data class ChatSessionKey(
        val modelPath: String,
        val backendMode: BackendMode,
        val cpuThreads: Int,
        val maxContextTokens: Int,
        val enableDiskCache: Boolean,
        val enableYnnpack: Boolean,
        val gpuUseIrModel: Boolean,
        val filterKvChannels: Boolean,
        val activationType: EngineActivationType,
        val speculativeMode: SpeculativeMode,
        val speculativeLenience: Float,
        val pinBigCoresOnly: Boolean,
        val cpuAffinityMask: String,
        val hasVision: Boolean = false,
        val hasAudio: Boolean = false,
        val offloadVisionAudioToNpu: Boolean = false,
        val npuDispatchSource: NpuDispatchSource = NpuDispatchSource.BUNDLED_APK
    )

    private val engineMutex = Mutex()

    private var chatSessionKey: ChatSessionKey? = null
    private var chatEngine: Engine? = null
    private var chatConversation: Conversation? = null
    private var chatOwnerKey: String? = null
    private var chatSystemPrompt: String? = null
    private var chatSamplerSignature: String? = null
    private var chatMaxOutSignature: Int? = null
    private val chatTranscript = mutableListOf<Pair<String, String>>()

    // Single bounded Conversation.clone() snapshot taken right before the latest user prompt
    // so Swipe / Regenerate skips full history re-prefill across LPDDR5X.
    private var chatPreTurnCheckpoint: Conversation? = null
    private var chatCheckpointOwnerKey: String? = null
    private var chatCheckpointSystemPrompt: String? = null
    private var chatCheckpointSamplerSignature: String? = null
    private var chatCheckpointTranscript: List<Pair<String, String>> = emptyList()

    @Volatile
    private var cachedHasNeuroPilotNpu: Boolean? = null

    fun isEngineWarm(): Boolean = chatEngine != null
    fun hasKvCloneCheckpoint(): Boolean = chatPreTurnCheckpoint != null

    private fun hasNeuroPilotNpuCached(): Boolean {
        return cachedHasNeuroPilotNpu ?: HardwareTelemetryProbe.capture(context).hasNeuroPilotNpu.also {
            cachedHasNeuroPilotNpu = it
        }
    }

    data class ApiMessageInput(
        val role: String,
        val content: String
    )

    data class ApiSamplingOverride(
        val temperature: Double? = null,
        val topP: Double? = null,
        val topK: Int? = null,
        val maxOutputTokens: Int? = null,
        val stopSequences: List<String> = emptyList()
    )

    data class ApiCompletionStats(
        val fullText: String,
        val promptTokens: Int,
        val generatedTokens: Int,
        val prefillTps: Double,
        val decodeTps: Double,
        val prefillMs: Long,
        val decodeMs: Long,
        val ttftMs: Long,
        val finishReason: String
    )

    data class ChatTurnUpdate(
        val textSoFar: String,
        val isLoadingEngine: Boolean = false,
        val done: Boolean = false,
        val decodeTps: Double? = null,
        val prefillTps: Double? = null,
        val ttftMs: Long? = null,
        val loadTimeMs: Long? = null,
        val generatedTokens: Int = 0,
        val promptTokens: Int = 0,
        val shiftedTurnCount: Int = 0,
        val keptPrefixTokens: Int = 0,
        val didShiftNow: Boolean = false,
        val didReuseShiftAnchor: Boolean = false,
        val didCloneCheckpoint: Boolean = false,
        val nativeContextTokens: Int? = null,
        val majorFaultDelta: Long = 0L,
        val swapMb: Long = 0L,
        val thinkingSoFar: String = "",
        val isThinking: Boolean = false
    )

    data class ThoughtSplit(
        val thinking: String,
        val answer: String,
        val isInsideThinkBlock: Boolean
    )

    companion object {
        private const val TAG = "LiteRtLmRunner"
        private const val MAX_OUTPUT_BENCH = 128

        fun extractChannelThought(channels: Map<String, String>): String {
            if (channels.isEmpty()) return ""
            val preferred = channels.entries.firstOrNull { (k, v) ->
                v.isNotEmpty() && (
                    k.contains("thought", ignoreCase = true) ||
                        k.contains("think", ignoreCase = true) ||
                        k.contains("reason", ignoreCase = true)
                    )
            }?.value
            if (!preferred.isNullOrEmpty()) return preferred
            return channels.values.firstOrNull { it.isNotEmpty() }.orEmpty()
        }

        fun splitThoughtAndAnswer(rawText: String, channelThought: String): ThoughtSplit {
            var thought = channelThought
            var answer = rawText
            var insideBlock = false

            // Handle inline <think>...</think>
            val thinkStart = answer.indexOf("<think>")
            if (thinkStart >= 0) {
                val thinkEnd = answer.indexOf("</think>", startIndex = thinkStart + 7)
                if (thinkEnd >= 0) {
                    val inner = answer.substring(thinkStart + 7, thinkEnd).trim()
                    if (inner.isNotEmpty()) {
                        thought = if (thought.isBlank()) inner else "$thought\n$inner"
                    }
                    answer = (answer.substring(0, thinkStart) + answer.substring(thinkEnd + 8)).trimStart()
                } else {
                    val inner = answer.substring(thinkStart + 7)
                    thought = if (thought.isBlank()) inner else "$thought$inner"
                    answer = answer.substring(0, thinkStart)
                    insideBlock = true
                }
            }

            // Handle Gemma channel delimiter <|channel>thought...<channel|>
            val chStart = answer.indexOf("<|channel>thought")
            if (chStart >= 0) {
                val contentStart = chStart + "<|channel>thought".length
                val chEnd = answer.indexOf("<channel|>", startIndex = contentStart)
                if (chEnd >= 0) {
                    val inner = answer.substring(contentStart, chEnd).trim()
                    if (inner.isNotEmpty()) {
                        thought = if (thought.isBlank()) inner else "$thought\n$inner"
                    }
                    answer = (answer.substring(0, chStart) + answer.substring(chEnd + 10)).trimStart()
                } else {
                    val inner = answer.substring(contentStart).trimStart('\n', ' ')
                    thought = if (thought.isBlank()) inner else "$thought$inner"
                    answer = answer.substring(0, chStart)
                    insideBlock = true
                }
            }

            val isThinking = insideBlock || (thought.isNotBlank() && answer.isBlank())
            return ThoughtSplit(thinking = thought, answer = answer, isInsideThinkBlock = isThinking)
        }
    }

    suspend fun closeChatSession() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeChatSessionUnsafe()
        }
    }

    /**
     * Clears only the active KV conversation while keeping the multi-GB Engine weights warm in RAM,
     * so starting a new chat or resetting a character chat skips model reload completely.
     */
    suspend fun resetConversationOnly() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeConversationOnlyUnsafe()
        }
    }

    /**
     * Lazily initializes the active chat Engine in the background so the first reply avoids cold load.
     * No-op when a compatible engine (e.g. CPU shared by CPU and HYBRID) is already warm in RAM.
     */
    @OptIn(ExperimentalApi::class)
    suspend fun preloadChatEngine(
        modelPath: String,
        backendMode: BackendMode,
        config: TuningConfig
    ): Long = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, config)
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())
            val key = buildSessionKey(modelPath, effectiveBackend, resolvedConfig)
            if (chatSessionKey == key && chatEngine != null) {
                return@withLock 0L
            }
            closeChatSessionUnsafe()
            val startNs = System.nanoTime()
            val shouldPinCpu = effectiveBackend == BackendMode.CPU && resolvedConfig.pinBigCoresOnly
            val specCfg = mapSpeculativeConfig(resolvedConfig)
            val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
            val engine = Engine(
                EngineConfig(
                    modelPath = modelPath,
                    backend = backend,
                    cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                    maxNumTokens = resolvedConfig.maxContextTokens,
                    activationDataType = mapActivationType(resolvedConfig.activationType),
                    speculativeDecodingConfig = specCfg
                )
            )
            withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                if (shouldPinCpu) {
                    CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                } else {
                    CpuAffinityHelper.restoreAllCores()
                }
                    initializeEngineWithNpuGuard(engine, effectiveBackend, resolvedConfig, "preloadChatEngine")
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    }
                }
                chatEngine = engine
                chatSessionKey = key
                ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            }
        }

    /**
     * Pre-warms both the LLM Engine and the active call Conversation (system prompt + history)
     * during Call Mode's Preparing screen so the user's first spoken turn hits a warm KV cache.
     */
    @OptIn(ExperimentalApi::class)
    suspend fun preloadCallSession(
        modelPath: String,
        backendMode: BackendMode,
        config: TuningConfig,
        ownerKey: String,
        systemInstruction: String,
        initialHistory: List<Pair<String, String>>,
        isRoleplayMode: Boolean,
        samplerOverride: HybridOptimizer.EffectiveRoleplaySampler? = null,
        onStatus: (String) -> Unit = {}
    ): Long = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val startNs = System.nanoTime()
            val samplerProfile = samplerOverride ?: HybridOptimizer.resolveChatSampler(
                config = config,
                isRoleplayMode = isRoleplayMode,
                latestUserMessage = ""
            )
            val effTemp = samplerProfile.temperature
            val effTopP = samplerProfile.topP.toFloat()
            val effTopK = samplerProfile.topK
            val effectiveConfig = config.copy(
                enableThinking = false,
                temperature = effTemp,
                topP = effTopP,
                topK = effTopK
            )
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, effectiveConfig)
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

            val key = buildSessionKey(modelPath, effectiveBackend, resolvedConfig)
            val shouldPinCpu = effectiveBackend == BackendMode.CPU && resolvedConfig.pinBigCoresOnly
            val specCfg = mapSpeculativeConfig(resolvedConfig)
            val thinkingCfg = ThinkingConfig(enableThinking = false)
            val samplerSig = "${effTopK}_${effTopP}_${effTemp}_${resolvedConfig.enableThinking}_" +
                "${samplerProfile.repetitionPenalty}_${samplerProfile.noRepeatNgramSize}"

            if (chatSessionKey != key || chatEngine == null) {
                onStatus("Loading model engine into memory…")
                closeChatSessionUnsafe()
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val engine = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                        maxNumTokens = resolvedConfig.maxContextTokens,
                        activationDataType = mapActivationType(resolvedConfig.activationType),
                        speculativeDecodingConfig = specCfg
                    )
                )
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    } else {
                        CpuAffinityHelper.restoreAllCores()
                    }
                    initializeEngineWithNpuGuard(engine, effectiveBackend, resolvedConfig, "preloadCallSession")
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    }
                }
                chatEngine = engine
                chatSessionKey = key
            }

            val trimmedCtx = HybridOptimizer.trimHistoryForContextBudget(
                systemPrompt = systemInstruction,
                fullHistory = initialHistory,
                newPrompt = "",
                maxContextTokens = resolvedConfig.maxContextTokens,
                smartTrimEnabled = resolvedConfig.smartContextTrim,
                warmAnchorHistory = null,
                keepFirstGreeting = resolvedConfig.contextShiftKeepGreeting,
                discardPct = resolvedConfig.contextShiftDiscardPct
            )
            val effectiveHistory = trimmedCtx.history

            val alreadyWarm = chatConversation != null &&
                chatOwnerKey == ownerKey &&
                chatSystemPrompt == systemInstruction &&
                chatSamplerSignature == samplerSig &&
                chatMaxOutSignature == null &&
                chatTranscript == effectiveHistory

            if (!alreadyWarm) {
                onStatus("Warming character memory & context…")
                closeConversationOnlyUnsafe()
                val engine = chatEngine ?: return@withLock 0L
                val initialMsgs = effectiveHistory.map { (role, text) ->
                    if (role == "assistant") Message.model(text) else Message.user(text)
                }
                val conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemInstruction),
                        initialMessages = initialMsgs,
                        samplerConfig = SamplerConfig(
                            topK = effTopK,
                            topP = effTopP.toDouble(),
                            temperature = effTemp.toDouble()
                        ),
                        speculativeDecodingConfig = specCfg,
                        thinkingConfig = thinkingCfg
                    )
                )
                chatConversation = conversation
                chatOwnerKey = ownerKey
                chatSystemPrompt = systemInstruction
                chatSamplerSignature = samplerSig
                chatMaxOutSignature = null
                chatTranscript.addAll(effectiveHistory)
                savePreTurnCheckpointUnsafe(
                    source = conversation,
                    ownerKey = ownerKey,
                    systemInstruction = systemInstruction,
                    samplerSig = samplerSig,
                    transcript = effectiveHistory,
                    enabled = resolvedConfig.enableKvCloneCheckpoint
                )
            }
            ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        }
    }

    private fun buildSessionKey(
        modelPath: String,
        effectiveBackend: BackendMode,
        config: TuningConfig,
        hasVision: Boolean = false,
        hasAudio: Boolean = false
    ): ChatSessionKey = ChatSessionKey(
        modelPath = modelPath,
        backendMode = effectiveBackend,
        cpuThreads = config.cpuThreads,
        maxContextTokens = config.maxContextTokens,
        enableDiskCache = config.enableDiskCache,
        enableYnnpack = config.enableYnnpack,
        gpuUseIrModel = config.gpuUseIrModel,
        filterKvChannels = config.filterKvChannels,
        activationType = config.activationType,
        speculativeMode = config.speculativeMode,
        speculativeLenience = if (config.speculativeMode == SpeculativeMode.OFF) 0f else config.speculativeLenience,
        pinBigCoresOnly = config.pinBigCoresOnly,
        cpuAffinityMask = config.cpuAffinityMask,
        hasVision = hasVision,
        hasAudio = hasAudio,
        offloadVisionAudioToNpu = config.offloadVisionAudioToNpu,
        npuDispatchSource = config.npuDispatchSource
    )

    /**
     * Imports a user-selected listening / speech `.litertlm` model into app storage without replacing
     * the main chat model file.
     */
    suspend fun importListeningModel(uri: Uri): ImportedModelInfo = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val rawName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "listening_model.litertlm"
        val safeName = "asr_" + rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val target = File(modelsDir, safeName)
        val tempFile = File(modelsDir, "$safeName.part")
        modelsDir.listFiles()?.forEach { existing ->
            if (existing.absolutePath != tempFile.absolutePath &&
                existing.name.startsWith("asr_") &&
                existing.name.endsWith(".part")
            ) {
                existing.delete()
            }
        }
        try {
            resolver.openInputStream(uri)?.use { ins ->
                FileOutputStream(tempFile).use { out -> ins.copyTo(out, 256 * 1024) }
            } ?: throw IllegalStateException("Could not open selected listening model file.")
            if (tempFile.length() < 1024L) {
                throw IllegalStateException("Selected listening model appears empty or unreadable.")
            }
            // Remove older listening models so repeated imports cannot silently pile up multi-GB copies
            modelsDir.listFiles()?.forEach { existing ->
                if (existing.name.startsWith("asr_") &&
                    existing.absolutePath != tempFile.absolutePath &&
                    existing.absolutePath != target.absolutePath
                ) {
                    existing.delete()
                }
            }
            if (target.exists()) target.delete()
            if (!tempFile.renameTo(target)) {
                tempFile.copyTo(target, overwrite = true)
                tempFile.delete()
            }
            ImportedModelInfo(
                fileName = rawName,
                localPath = target.absolutePath,
                sizeBytes = target.length()
            )
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
    }

    /**
     * Transcribes a single 16 kHz mono WAV chunk verbatim using Gemma 4's native audio encoder
     * via LiteRT-LM Content.AudioBytes. Temperature is locked to 0.0 and thinking is off so output
     * stays strictly faithful to spoken words without paraphrasing.
     */
    @OptIn(ExperimentalApi::class)
    suspend fun transcribeAudioChunk(
        modelPath: String,
        wavBytes: ByteArray,
        backendMode: BackendMode,
        config: TuningConfig,
        onPartial: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, config.copy(enableThinking = false))
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

            val existing = chatSessionKey
            val keepVision = existing != null && existing.modelPath == modelPath && existing.hasVision
            val key = buildSessionKey(
                modelPath = modelPath,
                effectiveBackend = effectiveBackend,
                config = resolvedConfig,
                hasVision = keepVision,
                hasAudio = true
            )

            if (chatSessionKey != key || chatEngine == null) {
                closeChatSessionUnsafe()
                val shouldPinCpu = effectiveBackend == BackendMode.CPU && resolvedConfig.pinBigCoresOnly
                val specCfg = mapSpeculativeConfig(resolvedConfig)
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val visionBackend = resolveVisionBackend(effectiveBackend, resolvedConfig, keepVision)
                val audioBackend = resolveAudioBackend(effectiveBackend, resolvedConfig, true)

                val engine = try {
                    Engine(
                        EngineConfig(
                            modelPath = modelPath,
                            backend = backend,
                            visionBackend = visionBackend,
                            audioBackend = audioBackend,
                            cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                            maxNumTokens = resolvedConfig.maxContextTokens,
                            activationDataType = mapActivationType(resolvedConfig.activationType),
                            speculativeDecodingConfig = specCfg
                        )
                    )
                } catch (e: Throwable) {
                    throw IllegalStateException(
                        "Loaded model does not support on-device audio input (${e.localizedMessage ?: "missing audio encoder"})."
                    )
                }
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    if (shouldPinCpu) CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    else CpuAffinityHelper.restoreAllCores()
                    try {
                        initializeEngineWithNpuGuard(
                            engine = engine,
                            effectiveBackend = effectiveBackend,
                            config = resolvedConfig,
                            contextTag = "transcribeAudioChunk",
                            usesMultimodalNpu = resolvedConfig.offloadVisionAudioToNpu
                        )
                    } catch (e: Throwable) {
                        runCatching { engine.close() }
                        val usesNpuInit = effectiveBackend == BackendMode.NPU || resolvedConfig.offloadVisionAudioToNpu
                        if (usesNpuInit) {
                            throw e
                        }
                        throw IllegalStateException(
                            "Could not start audio encoder on this model file (${e.localizedMessage ?: "unsupported audio tower"})."
                        )
                    }
                    if (shouldPinCpu) CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                }
                chatEngine = engine
                chatSessionKey = key
            }

            val engine = chatEngine ?: throw IllegalStateException("Audio engine not initialized.")
            val conv = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are a strict verbatim speech-to-text transcriber. " +
                            "Output ONLY the exact words spoken in the audio. " +
                            "Do NOT summarize, paraphrase, rewrite, answer questions in the audio, add commentary, or use your own words. " +
                            "If there is only silence or noise, output nothing."
                    ),
                    samplerConfig = SamplerConfig(topK = 8, topP = 0.9, temperature = 0.0),
                    thinkingConfig = ThinkingConfig(enableThinking = false)
                )
            )
            val sb = StringBuilder()
            try {
                val contents = Contents.of(
                    listOf(
                        Content.AudioBytes(wavBytes),
                        Content.Text("Transcribe verbatim word-for-word:")
                    )
                )
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    conv.sendMessageStream(
                        contents,
                        maxOutputToken = 320,
                        thinkingConfig = ThinkingConfig(enableThinking = false)
                    ).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        val piece = chunk.toString()
                        if (piece.isNotEmpty()) {
                            sb.append(piece)
                            val clean = splitThoughtAndAnswer(sb.toString(), "").answer.trim()
                            onPartial(clean)
                        }
                    }
                }
            } finally {
                runCatching { conv.close() }
            }
            splitThoughtAndAnswer(sb.toString(), "").answer
                .replace(Regex("""^["']|["']$"""), "")
                .trim()
        }
    }

    /**
     * Conservative punctuation-only cleanup using the warm engine at temperature = 0.0.
     * Strictly forbids paraphrasing, summarizing, or changing vocabulary.
     */
    @OptIn(ExperimentalApi::class)
    suspend fun polishTranscriptConservative(
        modelPath: String,
        rawText: String,
        backendMode: BackendMode,
        config: TuningConfig
    ): String = withContext(Dispatchers.IO) {
        val cleanInput = rawText.trim()
        if (cleanInput.isEmpty()) return@withContext ""
        engineMutex.withLock {
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, config.copy(enableThinking = false))
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

            val prev = chatSessionKey
            val keepVision = prev != null && prev.modelPath == modelPath && prev.hasVision
            val keepAudio = prev != null && prev.modelPath == modelPath && prev.hasAudio
            val key = buildSessionKey(modelPath, effectiveBackend, resolvedConfig, keepVision, keepAudio)
            if (chatSessionKey != key || chatEngine == null) {
                closeChatSessionUnsafe()
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val engine = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        visionBackend = resolveVisionBackend(effectiveBackend, resolvedConfig, keepVision),
                        audioBackend = resolveAudioBackend(effectiveBackend, resolvedConfig, keepAudio),
                        cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                        maxNumTokens = resolvedConfig.maxContextTokens,
                        activationDataType = mapActivationType(resolvedConfig.activationType),
                        speculativeDecodingConfig = mapSpeculativeConfig(resolvedConfig)
                    )
                )
                initializeEngineWithNpuGuard(
                    engine = engine,
                    effectiveBackend = effectiveBackend,
                    config = resolvedConfig,
                    contextTag = "polishTranscript",
                    usesMultimodalNpu = (keepVision || keepAudio) && resolvedConfig.offloadVisionAudioToNpu
                )
                chatEngine = engine
                chatSessionKey = key
            }

            val engine = chatEngine ?: return@withContext cleanInput
            val cap = (cleanInput.length / 2 + 48).coerceIn(64, 512)
            val conv = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are a minimal copy-editor. Add only punctuation, capitalization, and remove filler sounds like 'um'/'uh' or accidental doubled words. " +
                            "Keep every other word and phrasing IDENTICAL. Do NOT rephrase, rewrite, summarize, answer, or add commentary. Output ONLY the cleaned text."
                    ),
                    samplerConfig = SamplerConfig(topK = 4, topP = 0.9, temperature = 0.0),
                    thinkingConfig = ThinkingConfig(enableThinking = false)
                )
            )
            val sb = StringBuilder()
            try {
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    conv.sendMessageStream(
                        cleanInput,
                        maxOutputToken = cap,
                        thinkingConfig = ThinkingConfig(enableThinking = false)
                    ).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        sb.append(chunk.toString())
                    }
                }
            } finally {
                runCatching { conv.close() }
            }
            val result = splitThoughtAndAnswer(sb.toString(), "").answer
                .replace(Regex("""^["']|["']$"""), "")
                .trim()
            result.ifEmpty { cleanInput }
        }
    }

    /**
     * Reusable one-shot local condensing pass sharing the warm LiteRT-LM engine (no chat history pollution).
     * Used by both **Shorten Card** and **Smart Web Evidence Condensing**.
     */
    @OptIn(ExperimentalApi::class)
    suspend fun condenseTextWithModel(
        modelPath: String,
        backendMode: BackendMode,
        config: TuningConfig,
        systemInstruction: String,
        userContent: String,
        maxOutputTokens: Int,
        temperature: Float = 0.1f
    ): String = withContext(Dispatchers.IO) {
        val cleanInput = userContent.trim()
        if (cleanInput.isEmpty()) return@withContext ""
        engineMutex.withLock {
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, config.copy(enableThinking = false))
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

            val prev = chatSessionKey
            val keepVision = prev != null && prev.modelPath == modelPath && prev.hasVision
            val keepAudio = prev != null && prev.modelPath == modelPath && prev.hasAudio
            val key = buildSessionKey(modelPath, effectiveBackend, resolvedConfig, keepVision, keepAudio)
            if (chatSessionKey != key || chatEngine == null) {
                closeChatSessionUnsafe()
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val engine = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        visionBackend = resolveVisionBackend(effectiveBackend, resolvedConfig, keepVision),
                        audioBackend = resolveAudioBackend(effectiveBackend, resolvedConfig, keepAudio),
                        cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                        maxNumTokens = resolvedConfig.maxContextTokens,
                        activationDataType = mapActivationType(resolvedConfig.activationType),
                        speculativeDecodingConfig = mapSpeculativeConfig(resolvedConfig)
                    )
                )
                initializeEngineWithNpuGuard(
                    engine = engine,
                    effectiveBackend = effectiveBackend,
                    config = resolvedConfig,
                    contextTag = "condenseText",
                    usesMultimodalNpu = (keepVision || keepAudio) && resolvedConfig.offloadVisionAudioToNpu
                )
                chatEngine = engine
                chatSessionKey = key
            }

            val engine = chatEngine ?: return@withContext ""
            val safeCap = maxOutputTokens.coerceIn(64, (resolvedConfig.maxContextTokens / 2).coerceIn(128, 2048))
            val conv = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemInstruction),
                    samplerConfig = SamplerConfig(
                        topK = 12,
                        topP = 0.88,
                        temperature = temperature.coerceIn(0f, 0.7f).toDouble()
                    ),
                    thinkingConfig = ThinkingConfig(enableThinking = false)
                )
            )
            val sb = StringBuilder()
            try {
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    conv.sendMessageStream(
                        cleanInput,
                        maxOutputToken = safeCap,
                        thinkingConfig = ThinkingConfig(enableThinking = false)
                    ).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        sb.append(chunk.toString())
                    }
                }
            } finally {
                runCatching { conv.close() }
            }
            splitThoughtAndAnswer(sb.toString(), "").answer.trim()
        }
    }

    private fun closeChatSessionUnsafe() {
        clearCheckpointUnsafe()
        runCatching { chatConversation?.close() }
        runCatching { chatEngine?.close() }
        chatConversation = null
        chatEngine = null
        chatSessionKey = null
        chatOwnerKey = null
        chatSystemPrompt = null
        chatSamplerSignature = null
        chatMaxOutSignature = null
        chatTranscript.clear()
        CpuAffinityHelper.restoreAllCores()
    }

    private fun closeConversationOnlyUnsafe(keepCheckpoint: Boolean = false) {
        if (!keepCheckpoint) {
            clearCheckpointUnsafe()
        }
        runCatching { chatConversation?.close() }
        chatConversation = null
        chatOwnerKey = null
        chatSystemPrompt = null
        chatSamplerSignature = null
        chatMaxOutSignature = null
        chatTranscript.clear()
    }

    private fun clearCheckpointUnsafe() {
        runCatching { chatPreTurnCheckpoint?.close() }
        chatPreTurnCheckpoint = null
        chatCheckpointOwnerKey = null
        chatCheckpointSystemPrompt = null
        chatCheckpointSamplerSignature = null
        chatCheckpointTranscript = emptyList()
    }

    @OptIn(ExperimentalApi::class)
    private fun savePreTurnCheckpointUnsafe(
        source: Conversation,
        ownerKey: String,
        systemInstruction: String,
        samplerSig: String,
        transcript: List<Pair<String, String>>,
        enabled: Boolean
    ) {
        if (!enabled) {
            clearCheckpointUnsafe()
            return
        }
        val snap = HardwareTelemetryProbe.capture(context)
        if (!BandwidthMetrics.canKeepKvCloneCheckpoint(snap.availableRamMb, snap.isLowMemory) ||
            snap.processMemory.swapMb >= 64L
        ) {
            clearCheckpointUnsafe()
            return
        }
        clearCheckpointUnsafe()
        val cloned = runCatching { source.clone() }.getOrNull() ?: return
        chatPreTurnCheckpoint = cloned
        chatCheckpointOwnerKey = ownerKey
        chatCheckpointSystemPrompt = systemInstruction
        chatCheckpointSamplerSignature = samplerSig
        chatCheckpointTranscript = transcript.toList()
    }

    @OptIn(ExperimentalApi::class)
    suspend fun sendChatMessage(
        modelPath: String,
        backendMode: BackendMode,
        prompt: String,
        config: TuningConfig,
        ownerKey: String = "temp_assistant",
        systemInstruction: String = "You are a helpful, clear, and concise on-device AI assistant.",
        initialHistory: List<Pair<String, String>> = emptyList(),
        temperatureOverride: Float? = null,
        topPOverride: Float? = null,
        topKOverride: Int? = null,
        isRoleplayMode: Boolean = false,
        samplerOverride: HybridOptimizer.EffectiveRoleplaySampler? = null,
        ephemeralPrefix: String? = null,
        ephemeralSuffix: String? = null,
        attachments: List<ChatAttachment> = emptyList(),
        maxOutputTokens: Int? = null,
        onUpdate: (ChatTurnUpdate) -> Unit
    ) = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val samplerProfile = samplerOverride ?: HybridOptimizer.resolveChatSampler(
                config = config,
                isRoleplayMode = isRoleplayMode,
                temperatureOverride = temperatureOverride,
                topPOverride = topPOverride,
                topKOverride = topKOverride,
                latestUserMessage = prompt
            )
            val effTemp = samplerProfile.temperature
            val effTopP = samplerProfile.topP.toFloat()
            val effTopK = samplerProfile.topK
            val effectiveConfig = config.copy(
                temperature = effTemp,
                topP = effTopP,
                topK = effTopK
            )

            // LiteRT-LM 0.21.0 cannot transfer a live KV cache from a GPU Engine to a CPU Engine.
            // Reusing the warm CPU decode engine for HYBRID eliminates the double 2.58 GB cold reload
            // and discarded GPU prefill on every back-to-back reply (Arena still benchmarks split mode).
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, effectiveConfig)
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

            val imageFiles = attachments.filter { it.kind == AttachmentKind.IMAGE }.map { File(it.localPath) }.filter { it.exists() }
            val audioFiles = attachments.filter { it.kind == AttachmentKind.AUDIO }.map { File(it.localPath) }.filter { it.exists() }
            val hasMediaNow = imageFiles.isNotEmpty() || audioFiles.isNotEmpty()
            val prevKey = chatSessionKey
            val sameBaseModel = prevKey != null && prevKey.modelPath == modelPath && prevKey.backendMode == effectiveBackend
            val needVision = imageFiles.isNotEmpty() || (sameBaseModel && prevKey.hasVision)
            val needAudio = audioFiles.isNotEmpty() || (sameBaseModel && prevKey.hasAudio)

            val key = buildSessionKey(
                modelPath = modelPath,
                effectiveBackend = effectiveBackend,
                config = resolvedConfig,
                hasVision = needVision,
                hasAudio = needAudio
            )
            val shouldPinCpu = effectiveBackend == BackendMode.CPU && resolvedConfig.pinBigCoresOnly
            val thinkingCfg = ThinkingConfig(enableThinking = resolvedConfig.enableThinking)
            val repPenaltyCfg = samplerProfile.repetitionPenalty?.let { penalty ->
                RepetitionPenaltyConfig(
                    repetitionPenalty = penalty,
                    windowSize = samplerProfile.repPenaltyWindow
                )
            }
            val noRepeatNgramCfg = samplerProfile.noRepeatNgramSize?.takeIf { it > 0 }?.let { ngram ->
                NoRepeatNgramConfig(
                    noRepeatNgramSize = ngram,
                    windowSize = samplerProfile.ngramWindow
                )
            }
            val samplerSig = "${effTopK}_${effTopP}_${effTemp}_${resolvedConfig.enableThinking}_" +
                "${samplerProfile.repetitionPenalty}_${samplerProfile.noRepeatNgramSize}"
            var loadTimeMs = 0L

            if (chatSessionKey != key || chatEngine == null) {
                closeChatSessionUnsafe()
                onUpdate(ChatTurnUpdate(textSoFar = "", isLoadingEngine = true))
                val loadStartNs = System.nanoTime()
                val specCfg = mapSpeculativeConfig(resolvedConfig)
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val visionBackend = resolveVisionBackend(effectiveBackend, resolvedConfig, needVision)
                val audioBackend = resolveAudioBackend(effectiveBackend, resolvedConfig, needAudio)
                val engine = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        visionBackend = visionBackend,
                        audioBackend = audioBackend,
                        cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                        maxNumTokens = resolvedConfig.maxContextTokens,
                        activationDataType = mapActivationType(resolvedConfig.activationType),
                        speculativeDecodingConfig = specCfg
                    )
                )
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    } else {
                        CpuAffinityHelper.restoreAllCores()
                    }
                    try {
                        initializeEngineWithNpuGuard(
                            engine = engine,
                            effectiveBackend = effectiveBackend,
                            config = resolvedConfig,
                            contextTag = "sendChatMessage",
                            usesMultimodalNpu = (needVision || needAudio) && resolvedConfig.offloadVisionAudioToNpu
                        )
                    } catch (e: Throwable) {
                        runCatching { engine.close() }
                        val usesNpuInit = effectiveBackend == BackendMode.NPU ||
                            ((needVision || needAudio) && resolvedConfig.offloadVisionAudioToNpu)
                        if (usesNpuInit) {
                            throw e
                        }
                        if (hasMediaNow) {
                            throw IllegalStateException(
                                "This model file does not support the attached media (${e.localizedMessage ?: "missing multimodal encoder"})."
                            )
                        }
                        throw e
                    }
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    }
                }
                chatEngine = engine
                chatSessionKey = key
                loadTimeMs = ((System.nanoTime() - loadStartNs) / 1_000_000L).coerceAtLeast(1L)
            }

            // Rolling context window with 80% hysteresis + warm-KV anchor reuse so long chats
            // stay fast without overflowing KV cache or rebuilding every single turn.
            val anchorCandidate = if (
                chatConversation != null &&
                chatOwnerKey == ownerKey &&
                chatSystemPrompt == systemInstruction &&
                chatSamplerSignature == samplerSig &&
                chatMaxOutSignature == null
            ) {
                chatTranscript.toList()
            } else {
                null
            }
            val docBlock = AttachmentCodec.buildDocumentContextBlock(attachments)
            val outgoingPrompt = buildString {
                if (!ephemeralPrefix.isNullOrBlank()) {
                    append(ephemeralPrefix.trim())
                    append("\n\n")
                }
                if (docBlock.isNotBlank()) {
                    append(docBlock)
                    append("\n\n")
                }
                if (!ephemeralPrefix.isNullOrBlank() || docBlock.isNotBlank()) {
                    append("User question: ")
                }
                append(prompt.ifBlank {
                    when {
                        imageFiles.isNotEmpty() && audioFiles.isNotEmpty() -> "Describe these images and audio."
                        imageFiles.isNotEmpty() -> "Describe what you see in this image."
                        audioFiles.isNotEmpty() -> "Listen to this audio and respond to it."
                        else -> "Summarize the attached document."
                    }
                })
                if (!ephemeralSuffix.isNullOrBlank()) {
                    append("\n\n")
                    append(ephemeralSuffix.trim())
                }
            }
            val trimmedCtx = HybridOptimizer.trimHistoryForContextBudget(
                systemPrompt = systemInstruction,
                fullHistory = initialHistory,
                newPrompt = outgoingPrompt,
                maxContextTokens = resolvedConfig.maxContextTokens,
                smartTrimEnabled = resolvedConfig.smartContextTrim,
                warmAnchorHistory = anchorCandidate,
                keepFirstGreeting = resolvedConfig.contextShiftKeepGreeting,
                discardPct = resolvedConfig.contextShiftDiscardPct
            )
            val effectiveHistory = trimmedCtx.history

            val canReuseWarmKv = chatConversation != null &&
                chatOwnerKey == ownerKey &&
                chatSystemPrompt == systemInstruction &&
                chatSamplerSignature == samplerSig &&
                chatMaxOutSignature == null &&
                chatTranscript == effectiveHistory

            val canCloneFromCheckpoint = !canReuseWarmKv &&
                resolvedConfig.enableKvCloneCheckpoint &&
                chatPreTurnCheckpoint != null &&
                chatCheckpointOwnerKey == ownerKey &&
                chatCheckpointSystemPrompt == systemInstruction &&
                chatCheckpointSamplerSignature == samplerSig &&
                chatCheckpointTranscript == effectiveHistory

            var didCloneCheckpoint = false
            if (canCloneFromCheckpoint) {
                val cp = chatPreTurnCheckpoint
                val restored = cp?.let { runCatching { it.clone() }.getOrNull() }
                if (restored != null) {
                    closeConversationOnlyUnsafe(keepCheckpoint = true)
                    chatConversation = restored
                    chatOwnerKey = ownerKey
                    chatSystemPrompt = systemInstruction
                    chatSamplerSignature = samplerSig
                    chatMaxOutSignature = null
                    chatTranscript.addAll(effectiveHistory)
                    didCloneCheckpoint = true
                }
            }

            if (!canReuseWarmKv && !didCloneCheckpoint) {
                closeConversationOnlyUnsafe()
                val engine = chatEngine ?: throw IllegalStateException("Chat engine missing.")
                val specCfg = mapSpeculativeConfig(resolvedConfig)
                val initialMsgs = effectiveHistory.map { (role, text) ->
                    if (role == "assistant") Message.model(text) else Message.user(text)
                }
                val conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemInstruction),
                        initialMessages = initialMsgs,
                        samplerConfig = SamplerConfig(
                            topK = effTopK,
                            topP = effTopP.toDouble(),
                            temperature = effTemp.toDouble()
                        ),
                        speculativeDecodingConfig = specCfg,
                        thinkingConfig = thinkingCfg
                    )
                )
                chatConversation = conversation
                chatOwnerKey = ownerKey
                chatSystemPrompt = systemInstruction
                chatSamplerSignature = samplerSig
                chatMaxOutSignature = null
                chatTranscript.addAll(effectiveHistory)
            }

            val conv = chatConversation ?: throw IllegalStateException("Chat conversation failed to initialize.")
            // Save/refresh a single pre-turn KV clone right before sending the user prompt
            // (skip re-cloning if we just cloned straight from the matching checkpoint).
            if (!didCloneCheckpoint) {
                savePreTurnCheckpointUnsafe(
                    source = conv,
                    ownerKey = ownerKey,
                    systemInstruction = systemInstruction,
                    samplerSig = samplerSig,
                    transcript = effectiveHistory,
                    enabled = resolvedConfig.enableKvCloneCheckpoint
                )
            }

            val memBefore = HardwareTelemetryProbe.captureProcessMemory()
            val builder = StringBuilder()
            val thoughtBuilder = StringBuilder()
            val sendStartNs = System.nanoTime()
            val totalPromptToks = trimmedCtx.estimatedPromptTokens
            var firstTokenNs: Long? = null
            var lastTokenNs = 0L
            var chunkCount = 0

            try {
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    val messageFlow = if (hasMediaNow) {
                        val contentItems = buildList<Content> {
                            imageFiles.forEach { add(Content.ImageBytes(it.readBytes())) }
                            audioFiles.forEach { add(Content.AudioBytes(it.readBytes())) }
                            add(Content.Text(outgoingPrompt))
                        }
                        conv.sendMessageStream(
                            Contents.of(contentItems),
                            repetitionPenaltyConfig = repPenaltyCfg,
                            noRepeatNgramConfig = noRepeatNgramCfg,
                            maxOutputToken = maxOutputTokens,
                            thinkingConfig = thinkingCfg
                        )
                    } else {
                        conv.sendMessageStream(
                            outgoingPrompt,
                            repetitionPenaltyConfig = repPenaltyCfg,
                            noRepeatNgramConfig = noRepeatNgramCfg,
                            maxOutputToken = maxOutputTokens,
                            thinkingConfig = thinkingCfg
                        )
                    }
                    var hasThoughtDelimiter = resolvedConfig.enableThinking
                    var totalGenChars = 0
                    var lastEmitNs = 0L
                    var lastWasThinking = false
                    messageFlow.collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        val textChunk = chunk.toString()
                        val channelChunk = extractChannelThought(chunk.channels)
                        if (textChunk.isNotEmpty() || channelChunk.isNotEmpty()) {
                            val nowNs = System.nanoTime()
                            val isFirstToken = firstTokenNs == null
                            val recordedFirst = firstTokenNs ?: nowNs.also { firstTokenNs = it }
                            lastTokenNs = nowNs
                            if (channelChunk.isNotEmpty()) {
                                thoughtBuilder.append(channelChunk)
                                totalGenChars += channelChunk.length
                                hasThoughtDelimiter = true
                            }
                            if (textChunk.isNotEmpty()) {
                                builder.append(textChunk)
                                totalGenChars += textChunk.length
                                if (!hasThoughtDelimiter && textChunk.indexOf('<') >= 0) {
                                    hasThoughtDelimiter = true
                                }
                            }
                            chunkCount++
                            // Throttle intermediate Compose/stat updates to ~20 Hz (50ms) so UI churn never
                            // steals CPU/memory bandwidth from native token decode, while always emitting first token.
                            if (!isFirstToken && (nowNs - lastEmitNs) < 50_000_000L) {
                                return@collect
                            }
                            lastEmitNs = nowNs
                            val split = if (hasThoughtDelimiter) {
                                splitThoughtAndAnswer(builder.toString(), thoughtBuilder.toString())
                            } else {
                                ThoughtSplit(thinking = "", answer = builder.toString(), isInsideThinkBlock = false)
                            }
                            lastWasThinking = split.isInsideThinkBlock
                            val ttftMs = (recordedFirst - sendStartNs) / 1_000_000L
                            val estGenNow = max(chunkCount, max(1, (totalGenChars / 3.7).toInt()))
                            val decodeSecNow = ((nowNs - recordedFirst) / 1_000_000_000.0)
                            val liveTps = if (decodeSecNow >= 0.08 && estGenNow > 1) {
                                ((estGenNow - 1) / decodeSecNow).coerceAtLeast(0.1)
                            } else null
                            onUpdate(
                                ChatTurnUpdate(
                                    textSoFar = split.answer,
                                    ttftMs = ttftMs,
                                    loadTimeMs = loadTimeMs,
                                    decodeTps = liveTps,
                                    generatedTokens = estGenNow,
                                    promptTokens = totalPromptToks,
                                    shiftedTurnCount = trimmedCtx.trimmedTurnCount,
                                    keptPrefixTokens = trimmedCtx.keptPrefixTokens,
                                    didShiftNow = trimmedCtx.didShiftNow,
                                    didReuseShiftAnchor = trimmedCtx.didReuseAnchor,
                                    didCloneCheckpoint = didCloneCheckpoint,
                                    thinkingSoFar = split.thinking,
                                    isThinking = lastWasThinking
                                )
                            )
                        }
                    }
                }
            } catch (e: Throwable) {
                // Reset active KV conversation so a cancelled/failed turn never corrupts future messages.
                // Keep the pre-turn checkpoint intact so the user can retry instantly without re-prefill.
                closeConversationOnlyUnsafe(keepCheckpoint = true)
                throw e
            }

            val endNs = if (lastTokenNs > 0L) lastTokenNs else System.nanoTime()
            val ttftNs = ((firstTokenNs ?: endNs) - sendStartNs).coerceAtLeast(1_000_000L)
            val decodeNs = (endNs - (firstTokenNs ?: endNs)).coerceAtLeast(1_000_000L)
            val finalSplit = splitThoughtAndAnswer(builder.toString(), thoughtBuilder.toString())
            val outputText = finalSplit.answer
            val finalThinking = finalSplit.thinking.trim()
            if (prompt.isNotBlank()) {
                chatTranscript.add("user" to prompt)
                chatTranscript.add("assistant" to outputText)
            } else {
                // Media-only turn cannot match text-only history filtering on the next turn; refresh cleanly.
                closeConversationOnlyUnsafe(keepCheckpoint = false)
            }
            val promptToks = estimateTokens(outgoingPrompt) + AttachmentCodec.estimateTokenCost(attachments)
            val estGenToks = estimateTokens(finalThinking + outputText).coerceAtLeast(chunkCount).coerceAtLeast(1)

            var nativePrefill: Double? = null
            var nativeDecode: Double? = null
            var nativeTtftMs: Long? = null
            var nativeDecodeCount: Int? = null
            var nativePrefillCount: Int? = null
            val nativeCtxCount: Int? = runCatching { conv.getTokenCount().takeIf { it > 0 } }.getOrNull()
            runCatching {
                val info = conv.getBenchmarkInfo()
                if (info.lastPrefillTokensPerSecond > 0.0) nativePrefill = info.lastPrefillTokensPerSecond
                if (info.lastDecodeTokensPerSecond > 0.0) nativeDecode = info.lastDecodeTokensPerSecond
                if (info.timeToFirstTokenInSecond > 0.0) nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
                if (info.lastDecodeTokenCount > 0) nativeDecodeCount = info.lastDecodeTokenCount
                if (info.lastPrefillTokenCount > 0) nativePrefillCount = info.lastPrefillTokenCount
            }

            val memAfter = HardwareTelemetryProbe.captureProcessMemory()
            val majfltDelta = (memAfter.majorFaults - memBefore.majorFaults).coerceAtLeast(0L)
            if (majfltDelta > 0L || memAfter.swapMb >= 64L) {
                // Immediately drop the extra KV snapshot if the OS began paging/swapping weights.
                clearCheckpointUnsafe()
            }
            val finalGenToks = nativeDecodeCount ?: estGenToks
            val finalPromptToks = nativeCtxCount ?: (nativePrefillCount ?: totalPromptToks)

            onUpdate(
                ChatTurnUpdate(
                    textSoFar = outputText,
                    done = true,
                    decodeTps = nativeDecode ?: (max(1, finalGenToks - 1) / (decodeNs / 1_000_000_000.0)).coerceAtLeast(0.1),
                    prefillTps = nativePrefill ?: (promptToks / (ttftNs / 1_000_000_000.0)).coerceAtLeast(0.1),
                    ttftMs = nativeTtftMs ?: (ttftNs / 1_000_000L),
                    loadTimeMs = loadTimeMs,
                    generatedTokens = finalGenToks,
                    promptTokens = finalPromptToks,
                    shiftedTurnCount = trimmedCtx.trimmedTurnCount,
                    keptPrefixTokens = trimmedCtx.keptPrefixTokens,
                    didShiftNow = trimmedCtx.didShiftNow,
                    didReuseShiftAnchor = trimmedCtx.didReuseAnchor,
                    didCloneCheckpoint = didCloneCheckpoint,
                    nativeContextTokens = nativeCtxCount,
                    majorFaultDelta = majfltDelta,
                    swapMb = memAfter.swapMb,
                    thinkingSoFar = finalThinking,
                    isThinking = false
                )
            )
        }
    }



    /**
     * OpenAI + llama.cpp compatible chat completion runner with:
     * - Persistent resident Engine in RAM
     * - Warm KV cache hit when ChatterUI appends the next user message to the existing transcript
     * - InitialMessages seeding when chat history is switched, edited, or regenerated
     * - Stop-sequence trimming
     */
    @OptIn(ExperimentalApi::class)
    suspend fun runServerChatCompletion(
        modelPath: String,
        backendMode: BackendMode,
        messages: List<ApiMessageInput>,
        config: TuningConfig,
        sampling: ApiSamplingOverride,
        onStatusEvent: () -> Unit,
        onTokenDelta: (String) -> Unit
    ): ApiCompletionStats = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            applyNativeEngineFlags(config, hasNeuroPilotNpuCached())

            val systemParts = messages
                .filter { it.role.equals("system", ignoreCase = true) || it.role.equals("developer", ignoreCase = true) }
                .map { it.content.trim() }
                .filter { it.isNotEmpty() }
            val systemPrompt = systemParts.joinToString("\n\n").ifEmpty { null }

            val nonSystem = messages.filter {
                !it.role.equals("system", ignoreCase = true) && !it.role.equals("developer", ignoreCase = true)
            }

            val historyList: List<Pair<String, String>>
            val finalPrompt: String
            if (nonSystem.isNotEmpty() && nonSystem.last().role.equals("user", ignoreCase = true)) {
                historyList = nonSystem.dropLast(1).map { normalizeRole(it.role) to it.content }
                finalPrompt = nonSystem.last().content
            } else if (nonSystem.isNotEmpty()) {
                historyList = nonSystem.map { normalizeRole(it.role) to it.content }
                finalPrompt = "Continue."
            } else {
                historyList = emptyList()
                finalPrompt = "Hello."
            }

            val effectiveBackend = resolveChatEngineBackend(backendMode)
            return@withLock runServerChatSingleUnlocked(
                modelPath = modelPath,
                effectiveBackend = effectiveBackend,
                systemPrompt = systemPrompt,
                historyList = historyList,
                finalPrompt = finalPrompt,
                config = config,
                sampling = sampling,
                onStatusEvent = onStatusEvent,
                onTokenDelta = onTokenDelta
            )
        }
    }

    @OptIn(ExperimentalApi::class)
    private suspend fun runServerChatSingleUnlocked(
        modelPath: String,
        effectiveBackend: BackendMode,
        systemPrompt: String?,
        historyList: List<Pair<String, String>>,
        finalPrompt: String,
        config: TuningConfig,
        sampling: ApiSamplingOverride,
        onStatusEvent: () -> Unit,
        onTokenDelta: (String) -> Unit
    ): ApiCompletionStats {
        val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, config)
        applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

        val key = buildSessionKey(modelPath, effectiveBackend, resolvedConfig)

            val effTopK = sampling.topK ?: resolvedConfig.topK
            val effTopP = sampling.topP ?: resolvedConfig.topP.toDouble()
            val effTemp = sampling.temperature ?: resolvedConfig.temperature.toDouble()
            val effMaxOut = sampling.maxOutputTokens?.takeIf { it > 0 }
            val thinkingCfg = ThinkingConfig(enableThinking = resolvedConfig.enableThinking)
            val samplerSig = "${effTopK}_${effTopP}_${effTemp}_${resolvedConfig.enableThinking}"
            val shouldPinCpu = effectiveBackend == BackendMode.CPU && resolvedConfig.pinBigCoresOnly

            if (chatSessionKey != key || chatEngine == null) {
                closeChatSessionUnsafe()
                onStatusEvent()
                val specCfg = mapSpeculativeConfig(resolvedConfig)
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val engine = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                        maxNumTokens = resolvedConfig.maxContextTokens,
                        activationDataType = mapActivationType(resolvedConfig.activationType),
                        speculativeDecodingConfig = specCfg
                    )
                )
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    } else {
                        CpuAffinityHelper.restoreAllCores()
                    }
                    initializeEngineWithNpuGuard(engine, effectiveBackend, resolvedConfig, "serverChat")
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    }
                }
                chatEngine = engine
                chatSessionKey = key
            }

            val serverAnchor = if (
                chatConversation != null &&
                chatOwnerKey == "server" &&
                chatSystemPrompt == systemPrompt &&
                chatSamplerSignature == samplerSig &&
                chatMaxOutSignature == effMaxOut
            ) {
                chatTranscript.toList()
            } else {
                null
            }
            val effectiveServerHistory = HybridOptimizer.trimHistoryForContextBudget(
                systemPrompt = systemPrompt.orEmpty(),
                fullHistory = historyList,
                newPrompt = finalPrompt,
                maxContextTokens = resolvedConfig.maxContextTokens,
                smartTrimEnabled = resolvedConfig.smartContextTrim,
                warmAnchorHistory = serverAnchor,
                keepFirstGreeting = resolvedConfig.contextShiftKeepGreeting,
                discardPct = resolvedConfig.contextShiftDiscardPct
            ).history

            val canReuseWarmKv = chatConversation != null &&
                chatOwnerKey == "server" &&
                chatSystemPrompt == systemPrompt &&
                chatSamplerSignature == samplerSig &&
                chatMaxOutSignature == effMaxOut &&
                chatTranscript == effectiveServerHistory

            if (!canReuseWarmKv) {
                closeConversationOnlyUnsafe()
                onStatusEvent()
                val engine = chatEngine ?: throw IllegalStateException("Engine failed to stay initialized.")
                val specCfg = mapSpeculativeConfig(resolvedConfig)
                val initialMsgs = effectiveServerHistory.map { (role, text) ->
                    if (role == "assistant") Message.model(text) else Message.user(text)
                }
                val conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = systemPrompt?.let { Contents.of(it) },
                        initialMessages = initialMsgs,
                        samplerConfig = SamplerConfig(
                            topK = effTopK,
                            topP = effTopP,
                            temperature = effTemp
                        ),
                        maxOutputToken = effMaxOut,
                        speculativeDecodingConfig = specCfg,
                        thinkingConfig = thinkingCfg
                    )
                )
                chatConversation = conversation
                chatOwnerKey = "server"
                chatSystemPrompt = systemPrompt
                chatSamplerSignature = samplerSig
                chatMaxOutSignature = effMaxOut
                chatTranscript.addAll(effectiveServerHistory)
            }

            val conv = chatConversation ?: throw IllegalStateException("Conversation failed to initialize.")
            val sendStartNs = System.nanoTime()
            var firstTokenNs: Long? = null
            var lastTokenNs = 0L
            var chunkCount = 0
            val fullBuilder = StringBuilder()
            val pendingBuffer = StringBuilder()
            val stops = sampling.stopSequences.filter { it.isNotEmpty() }
            val maxStopLen = stops.maxOfOrNull { it.length } ?: 0
            var hitStop = false

            withWorkerPriority(config.boostWorkerPriority) {
                runCatching {
                    conv.sendMessageAsync(finalPrompt, thinkingConfig = thinkingCfg).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        if (hitStop) return@collect
                        val textChunk = chunk.toString()
                        if (textChunk.isNotEmpty()) {
                            val nowNs = System.nanoTime()
                            if (firstTokenNs == null) firstTokenNs = nowNs
                            lastTokenNs = nowNs
                            chunkCount++
                            if (maxStopLen == 0) {
                                fullBuilder.append(textChunk)
                                onTokenDelta(textChunk)
                            } else {
                                pendingBuffer.append(textChunk)
                                val current = pendingBuffer.toString()
                                val matchedStop = stops.firstOrNull { current.contains(it) }
                                if (matchedStop != null) {
                                    val cutIdx = current.indexOf(matchedStop)
                                    val safeTail = current.substring(0, cutIdx)
                                    if (safeTail.isNotEmpty()) {
                                        fullBuilder.append(safeTail)
                                        onTokenDelta(safeTail)
                                    }
                                    pendingBuffer.clear()
                                    hitStop = true
                                    runCatching { conv.cancelProcess() }
                                } else {
                                    val hold = (maxStopLen - 1).coerceAtLeast(0)
                                    if (pendingBuffer.length > hold) {
                                        val flushCount = pendingBuffer.length - hold
                                        val toEmit = pendingBuffer.substring(0, flushCount)
                                        pendingBuffer.delete(0, flushCount)
                                        fullBuilder.append(toEmit)
                                        onTokenDelta(toEmit)
                                    }
                                }
                            }
                        }
                    }
                }.onFailure { err ->
                    if (!hitStop) throw err
                }
            }

            if (!hitStop && pendingBuffer.isNotEmpty()) {
                val remainder = pendingBuffer.toString()
                fullBuilder.append(remainder)
                onTokenDelta(remainder)
                pendingBuffer.clear()
            }

            val endNs = if (lastTokenNs > 0L) lastTokenNs else System.nanoTime()
            val ttftNs = ((firstTokenNs ?: endNs) - sendStartNs).coerceAtLeast(1_000_000L)
            val decodeNs = (endNs - (firstTokenNs ?: endNs)).coerceAtLeast(1_000_000L)
            val outputText = fullBuilder.toString()

            if (!hitStop) {
                chatTranscript.add("user" to finalPrompt)
                chatTranscript.add("assistant" to outputText)
            } else {
                // Keep KV clean when truncated by external stop sequence
                closeConversationOnlyUnsafe()
            }

            val estPromptTokens = estimateTokens((systemPrompt ?: "") + historyList.joinToString("") { it.second } + finalPrompt)
            val estGenTokens = estimateTokens(outputText).coerceAtLeast(chunkCount).coerceAtLeast(1)

            var nativePrefillTps: Double? = null
            var nativeDecodeTps: Double? = null
            var nativeTtftMs: Long? = null
            var nativePrefillCount: Int? = null
            var nativeDecodeCount: Int? = null
            runCatching {
                val info = conv.getBenchmarkInfo()
                if (info.lastPrefillTokensPerSecond > 0.0) nativePrefillTps = info.lastPrefillTokensPerSecond
                if (info.lastDecodeTokensPerSecond > 0.0) nativeDecodeTps = info.lastDecodeTokensPerSecond
                if (info.timeToFirstTokenInSecond > 0.0) nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
                if (info.lastPrefillTokenCount > 0) nativePrefillCount = info.lastPrefillTokenCount
                if (info.lastDecodeTokenCount > 0) nativeDecodeCount = info.lastDecodeTokenCount
            }

            val pTokens = nativePrefillCount ?: estPromptTokens
            val dTokens = nativeDecodeCount ?: estGenTokens
            val ttftMs = nativeTtftMs ?: (ttftNs / 1_000_000L)
            val decodeMs = (decodeNs / 1_000_000L).coerceAtLeast(1L)
            val pTps = nativePrefillTps ?: (pTokens / (ttftNs / 1_000_000_000.0)).coerceAtLeast(0.1)
            val dTps = nativeDecodeTps ?: (max(1, dTokens - 1) / (decodeNs / 1_000_000_000.0)).coerceAtLeast(0.1)

            return ApiCompletionStats(
                fullText = outputText,
                promptTokens = pTokens,
                generatedTokens = dTokens,
                prefillTps = pTps,
                decodeTps = dTps,
                prefillMs = ttftMs,
                decodeMs = decodeMs,
                ttftMs = ttftMs,
                finishReason = if (effMaxOut != null && dTokens >= effMaxOut) "length" else "stop"
            )
    }

    /**
     * Raw prompt completion runner for `/completion` (llama.cpp native) and `/v1/completions`.
     */
    @OptIn(ExperimentalApi::class)
    suspend fun runServerRawCompletion(
        modelPath: String,
        backendMode: BackendMode,
        prompt: String,
        config: TuningConfig,
        sampling: ApiSamplingOverride,
        onStatusEvent: () -> Unit,
        onTokenDelta: (String) -> Unit
    ): ApiCompletionStats = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            applyNativeEngineFlags(config, hasNeuroPilotNpuCached())
            val effectiveBackend = resolveChatEngineBackend(backendMode)
            return@withLock runServerRawSingleUnlocked(
                modelPath = modelPath,
                effectiveBackend = effectiveBackend,
                prompt = prompt,
                config = config,
                sampling = sampling,
                onStatusEvent = onStatusEvent,
                onTokenDelta = onTokenDelta
            )
        }
    }

    @OptIn(ExperimentalApi::class)
    private suspend fun runServerRawSingleUnlocked(
        modelPath: String,
        effectiveBackend: BackendMode,
        prompt: String,
        config: TuningConfig,
        sampling: ApiSamplingOverride,
        onStatusEvent: () -> Unit,
        onTokenDelta: (String) -> Unit
    ): ApiCompletionStats {
            val resolvedConfig = HybridOptimizer.resolveConfigForBackend(effectiveBackend, config)
            applyNativeEngineFlags(resolvedConfig, hasNeuroPilotNpuCached())

            val key = buildSessionKey(modelPath, effectiveBackend, resolvedConfig)
            val shouldPinCpu = effectiveBackend == BackendMode.CPU && resolvedConfig.pinBigCoresOnly

            if (chatSessionKey != key || chatEngine == null) {
                closeChatSessionUnsafe()
                onStatusEvent()
                val specCfg = mapSpeculativeConfig(resolvedConfig)
                val backend = resolveLiteRtBackend(effectiveBackend, resolvedConfig)
                val engine = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        cacheDir = cacheDirFor(effectiveBackend, resolvedConfig),
                        maxNumTokens = resolvedConfig.maxContextTokens,
                        activationDataType = mapActivationType(resolvedConfig.activationType),
                        speculativeDecodingConfig = specCfg
                    )
                )
                withWorkerPriority(resolvedConfig.boostWorkerPriority) {
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    } else {
                        CpuAffinityHelper.restoreAllCores()
                    }
                    initializeEngineWithNpuGuard(engine, effectiveBackend, resolvedConfig, "serverRaw")
                    if (shouldPinCpu) {
                        CpuAffinityHelper.applyMaskToSelf(resolvedConfig.cpuAffinityMask)
                    }
                }
                chatEngine = engine
                chatSessionKey = key
            }

            // Reset any chat conversation before raw session so KV doesn't conflict
            closeConversationOnlyUnsafe()
            val engine = chatEngine ?: throw IllegalStateException("Engine failed to stay initialized.")
            val specCfg = mapSpeculativeConfig(config)
            val effTopK = sampling.topK ?: config.topK
            val effTopP = sampling.topP ?: config.topP.toDouble()
            val effTemp = sampling.temperature ?: config.temperature.toDouble()
            val effMaxOut = sampling.maxOutputTokens?.takeIf { it > 0 }

            val sessionCfg = SessionConfig(
                SamplerConfig(topK = effTopK, topP = effTopP, temperature = effTemp),
                null,
                specCfg.mode != SpeculativeDecodingMode.OFF,
                specCfg,
                effMaxOut,
                false
            )

            val fullBuilder = StringBuilder()
            val pendingBuffer = StringBuilder()
            val stops = sampling.stopSequences.filter { it.isNotEmpty() }
            val maxStopLen = stops.maxOfOrNull { it.length } ?: 0
            var hitStop = false
            val sendStartNs = System.nanoTime()
            var prefillDoneNs = sendStartNs
            var lastTokenNs = 0L
            var chunkCount = 0

            var nativePrefillTps: Double? = null
            var nativeDecodeTps: Double? = null
            var nativeTtftMs: Long? = null
            var nativePrefillCount: Int? = null
            var nativeDecodeCount: Int? = null

            withWorkerPriority(config.boostWorkerPriority) {
                engine.createSession(sessionCfg).use { session ->
                    session.runPrefill(listOf(InputData.Text(prompt)))
                    currentCoroutineContext().ensureActive()
                    prefillDoneNs = System.nanoTime()
                    onStatusEvent()
                    runCatching {
                        session.runDecodeAsync().collect { chunk ->
                            currentCoroutineContext().ensureActive()
                            if (hitStop) return@collect
                            if (chunk.isNotEmpty()) {
                                lastTokenNs = System.nanoTime()
                                chunkCount++
                                if (maxStopLen == 0) {
                                    fullBuilder.append(chunk)
                                    onTokenDelta(chunk)
                                } else {
                                    pendingBuffer.append(chunk)
                                    val current = pendingBuffer.toString()
                                    val matchedStop = stops.firstOrNull { current.contains(it) }
                                    if (matchedStop != null) {
                                        val cutIdx = current.indexOf(matchedStop)
                                        val safeTail = current.substring(0, cutIdx)
                                        if (safeTail.isNotEmpty()) {
                                            fullBuilder.append(safeTail)
                                            onTokenDelta(safeTail)
                                        }
                                        pendingBuffer.clear()
                                        hitStop = true
                                        runCatching { session.cancelProcess() }
                                    } else {
                                        val hold = (maxStopLen - 1).coerceAtLeast(0)
                                        if (pendingBuffer.length > hold) {
                                            val flushCount = pendingBuffer.length - hold
                                            val toEmit = pendingBuffer.substring(0, flushCount)
                                            pendingBuffer.delete(0, flushCount)
                                            fullBuilder.append(toEmit)
                                            onTokenDelta(toEmit)
                                        }
                                    }
                                }
                            }
                        }
                    }.onFailure { err ->
                        if (!hitStop) throw err
                    }
                    runCatching {
                        val info = session.getBenchmarkInfo()
                        if (info.lastPrefillTokensPerSecond > 0.0) nativePrefillTps = info.lastPrefillTokensPerSecond
                        if (info.lastDecodeTokensPerSecond > 0.0) nativeDecodeTps = info.lastDecodeTokensPerSecond
                        if (info.timeToFirstTokenInSecond > 0.0) nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
                        if (info.lastPrefillTokenCount > 0) nativePrefillCount = info.lastPrefillTokenCount
                        if (info.lastDecodeTokenCount > 0) nativeDecodeCount = info.lastDecodeTokenCount
                    }
                }
            }

            if (!hitStop && pendingBuffer.isNotEmpty()) {
                val remainder = pendingBuffer.toString()
                fullBuilder.append(remainder)
                onTokenDelta(remainder)
            }

            val endNs = if (lastTokenNs > 0L) lastTokenNs else System.nanoTime()
            val ttftNs = (prefillDoneNs - sendStartNs).coerceAtLeast(1_000_000L)
            val decodeNs = (endNs - prefillDoneNs).coerceAtLeast(1_000_000L)
            val outputText = fullBuilder.toString()
            val pTokens = nativePrefillCount ?: estimateTokens(prompt)
            val dTokens = nativeDecodeCount ?: estimateTokens(outputText).coerceAtLeast(chunkCount).coerceAtLeast(1)
            val ttftMs = nativeTtftMs ?: (ttftNs / 1_000_000L)
            val decodeMs = (decodeNs / 1_000_000L).coerceAtLeast(1L)

            return ApiCompletionStats(
                fullText = outputText,
                promptTokens = pTokens,
                generatedTokens = dTokens,
                prefillTps = nativePrefillTps ?: (pTokens / (ttftNs / 1_000_000_000.0)).coerceAtLeast(0.1),
                decodeTps = nativeDecodeTps ?: (max(1, dTokens - 1) / (decodeNs / 1_000_000_000.0)).coerceAtLeast(0.1),
                prefillMs = ttftMs,
                decodeMs = decodeMs,
                ttftMs = ttftMs,
                finishReason = if (effMaxOut != null && dTokens >= effMaxOut) "length" else "stop"
            )
    }

    private fun normalizeRole(raw: String): String = when (raw.trim().lowercase()) {
        "assistant", "model" -> "assistant"
        else -> "user"
    }

    fun findExistingImportedModel(): ImportedModelInfo? {
        val file = modelsDir.listFiles()
            ?.filter { StorageCleanupManager.isValidMainModelFile(it) }
            ?.maxByOrNull { it.lastModified() }
            ?: return null
        return ImportedModelInfo(
            fileName = file.name,
            localPath = file.absolutePath,
            sizeBytes = file.length()
        )
    }

    suspend fun importModelFromUri(
        uri: Uri,
        onProgress: (fileName: String, copiedBytes: Long, totalBytes: Long) -> Unit
    ): ImportedModelInfo = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "gemma_model.litertlm"
        var totalSize = -1L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        totalSize = cursor.getLong(sizeIdx)
                    }
                }
            }

        val sanitized = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (!sanitized.lowercase().endsWith(".litertlm")) {
            throw IllegalArgumentException(
                "Please select a valid .litertlm model file (selected: $displayName)."
            )
        }

        val stat = StatFs(context.filesDir.absolutePath)
        val freeBytes = stat.availableBytes
        if (totalSize > 0 && totalSize > freeBytes - (200L * 1024L * 1024L)) {
            val needGb = String.format("%.2f", totalSize / 1_073_741_824.0)
            val freeGb = String.format("%.2f", freeBytes / 1_073_741_824.0)
            throw IllegalStateException(
                "Not enough free storage to import ($needGb GB required, $freeGb GB available)."
            )
        }

        val destFile = File(modelsDir, sanitized)
        val tempFile = File(modelsDir, "$sanitized.part")
        modelsDir.listFiles()?.forEach { existing ->
            if (existing.absolutePath != tempFile.absolutePath && existing.name.endsWith(".part")) {
                existing.delete()
            }
        }

        var copied = 0L
        try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var lastEmit = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L || read == 0) {
                            onProgress(displayName, copied, max(totalSize, copied))
                            lastEmit = now
                        }
                    }
                    output.flush()
                }
            } ?: throw IllegalStateException("Unable to open the selected document stream.")

            if (copied < 1024L) {
                throw IllegalStateException("Selected file appears empty or unreadable.")
            }

            modelsDir.listFiles()?.forEach { existing ->
                if (existing.absolutePath != tempFile.absolutePath &&
                    existing.absolutePath != destFile.absolutePath &&
                    !StorageCleanupManager.isValidListeningModelFile(existing)
                ) {
                    existing.delete()
                }
            }

            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(displayName, copied, copied)

            ImportedModelInfo(
                fileName = displayName,
                localPath = destFile.absolutePath,
                sizeBytes = destFile.length()
            )
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
    }

    @OptIn(ExperimentalApi::class)
    private fun applyNativeEngineFlags(config: TuningConfig, hasNeuroPilot: Boolean) {
        // Enable native C++ LiteRT-LM benchmark instrumentation & mark durations
        ExperimentalFlags.enableBenchmark = true
        // Switch CPU execution to Armv9 YNNPACK microkernels (vs legacy XNNPACK)
        ExperimentalFlags.enableYnnpack = config.enableYnnpack
        // Enable GPU IR-compiled execution graph for Mali-G615 MC6
        ExperimentalFlags.gpuUseIrModel = config.gpuUseIrModel
        // Trim non-essential channel tokens from KV cache reads during decode
        ExperimentalFlags.filterChannelContentFromKvCache = config.filterKvChannels
        // Sync speculative decoding global experimental flag
        ExperimentalFlags.enableSpeculativeDecoding = config.speculativeMode != SpeculativeMode.OFF
        // Enable MediaTek NPU HW optimizations when NeuroPilot libraries are present
        if (hasNeuroPilot) {
            ExperimentalFlags.enableNeonForNpuGreedySampling = true
            ExperimentalFlags.useHwMaskingForNpu = true
            ExperimentalFlags.useHwCacheUpdateForNpu = true
            ExperimentalFlags.useHwPleForNpu = true
        }
    }

    private fun resolveLiteRtBackend(effectiveBackend: BackendMode, config: TuningConfig): Backend {
        return when (effectiveBackend) {
            BackendMode.GPU -> Backend.GPU()
            BackendMode.NPU -> {
                val dispatchDir = MediaTekNpuProbe.resolveDispatchDir(context, config.npuDispatchSource)
                val probe = MediaTekNpuProbe.scanEnvironment(context, config.npuDispatchSource)
                if (!probe.activeDispatchHasSo) {
                    val hint = if (config.npuDispatchSource == NpuDispatchSource.LOCAL_TMP_STAGED) {
                        " or SELinux denied reading $dispatchDir. Switch Dispatch Source to Bundled APK (2.5.0) or copy libs to App-Private."
                    } else {
                        ". Rebuild with useLegacyPackaging = true and litert-npu-runtime-mediatek."
                    }
                    val msg = "Missing ${MediaTekNpuProbe.DISPATCH_SO} in $dispatchDir$hint"
                    MediaTekNpuProbe.appendAbiLog("Backend.NPU", "ERROR", msg)
                    throw IllegalStateException(msg)
                }
                if (!probe.hasAnySystemNeuronLib) {
                    val msg = "No MediaTek NeuroPilot runtime found on this device (/system_ext/lib64 or /vendor/lib64/mt6897)."
                    MediaTekNpuProbe.appendAbiLog("Backend.NPU", "ERROR", msg)
                    throw IllegalStateException(msg)
                }
                MediaTekNpuProbe.appendAbiLog(
                    "Backend.NPU",
                    "INFO",
                    "Using Backend.NPU(dispatchDir=$dispatchDir, source=${config.npuDispatchSource.name})"
                )
                Backend.NPU(nativeLibraryDir = dispatchDir)
            }
            else -> Backend.CPU(numOfThreads = config.cpuThreads)
        }
    }

    private fun resolveVisionBackend(
        effectiveBackend: BackendMode,
        config: TuningConfig,
        needVision: Boolean
    ): Backend? {
        if (!needVision) return null
        if (config.offloadVisionAudioToNpu || effectiveBackend == BackendMode.NPU) {
            val npuResult = runCatching { resolveLiteRtBackend(BackendMode.NPU, config) }
            if (npuResult.isSuccess) {
                MediaTekNpuProbe.appendAbiLog(
                    "HybridVision",
                    "INFO",
                    "Vision tower routed to NPU (source=${config.npuDispatchSource.name})"
                )
                return npuResult.getOrNull()
            }
            val errMsg = npuResult.exceptionOrNull()?.message ?: "NPU dispatch unavailable"
            MediaTekNpuProbe.appendAbiLog("HybridVision", "WARN", "Vision NPU fallback to GPU/CPU: $errMsg")
            if (effectiveBackend == BackendMode.NPU) {
                throw npuResult.exceptionOrNull()!!
            }
        }
        return if (effectiveBackend == BackendMode.GPU) {
            Backend.GPU()
        } else {
            Backend.CPU(numOfThreads = config.cpuThreads)
        }
    }

    private fun resolveAudioBackend(
        effectiveBackend: BackendMode,
        config: TuningConfig,
        needAudio: Boolean
    ): Backend? {
        if (!needAudio) return null
        if (config.offloadVisionAudioToNpu || effectiveBackend == BackendMode.NPU) {
            val npuResult = runCatching { resolveLiteRtBackend(BackendMode.NPU, config) }
            if (npuResult.isSuccess) {
                MediaTekNpuProbe.appendAbiLog(
                    "HybridAudio",
                    "INFO",
                    "Audio tower routed to NPU (source=${config.npuDispatchSource.name})"
                )
                return npuResult.getOrNull()
            }
            val errMsg = npuResult.exceptionOrNull()?.message ?: "NPU dispatch unavailable"
            MediaTekNpuProbe.appendAbiLog("HybridAudio", "WARN", "Audio NPU fallback to CPU: $errMsg")
            if (effectiveBackend == BackendMode.NPU) {
                throw npuResult.exceptionOrNull()!!
            }
        }
        return Backend.CPU(numOfThreads = config.cpuThreads)
    }

    private fun initializeEngineWithNpuGuard(
        engine: Engine,
        effectiveBackend: BackendMode,
        config: TuningConfig,
        contextTag: String,
        usesMultimodalNpu: Boolean = false
    ) {
        if (effectiveBackend == BackendMode.NPU || usesMultimodalNpu) {
            val dispatchDir = MediaTekNpuProbe.resolveDispatchDir(context, config.npuDispatchSource)
            val modeLabel = if (effectiveBackend == BackendMode.NPU) "Backend.NPU" else "$effectiveBackend+MultimodalNPU"
            MediaTekNpuProbe.appendAbiLog(
                contextTag,
                "INFO",
                "Engine.initialize($modeLabel) dispatchDir=$dispatchDir"
            )
            MediaTekNpuProbe.markNativeStep(
                context,
                "Engine.initialize($modeLabel) [$contextTag] dir=$dispatchDir"
            )
            try {
                engine.initialize()
                MediaTekNpuProbe.appendAbiLog(contextTag, "OK", "Engine.initialize($modeLabel) succeeded")
            } catch (t: Throwable) {
                val cls = MediaTekNpuProbe.classifyAbiOrDelegateError(t)
                MediaTekNpuProbe.appendAbiLog(
                    contextTag,
                    "ERROR",
                    "[${cls.category}] ${cls.headline}: ${t.localizedMessage ?: t.javaClass.simpleName} | ${cls.remediation}"
                )
                throw IllegalStateException(
                    "${cls.headline}: ${t.localizedMessage ?: t.javaClass.simpleName}. ${cls.remediation}",
                    t
                )
            } finally {
                MediaTekNpuProbe.clearNativeStep(context)
            }
        } else {
            engine.initialize()
        }
    }

    private fun mapActivationType(type: EngineActivationType): ActivationDataType? = when (type) {
        EngineActivationType.AUTO -> null
        EngineActivationType.FLOAT16 -> ActivationDataType.FLOAT16
        EngineActivationType.INT16 -> ActivationDataType.INT16
        EngineActivationType.INT8 -> ActivationDataType.INT8
        EngineActivationType.FLOAT32 -> ActivationDataType.FLOAT32
    }

    private fun mapSpeculativeConfig(config: TuningConfig): SpeculativeDecodingConfig {
        val mode = when (config.speculativeMode) {
            SpeculativeMode.OFF -> SpeculativeDecodingMode.OFF
            SpeculativeMode.ADAPTIVE -> SpeculativeDecodingMode.ADAPTIVE
            SpeculativeMode.ON -> SpeculativeDecodingMode.ON
        }
        val lenience = if (config.speculativeMode == SpeculativeMode.OFF) null else config.speculativeLenience
        return SpeculativeDecodingConfig(mode = mode, lenience = lenience)
    }

    suspend fun runSingleBackend(
        modelPath: String,
        mode: BackendMode,
        prompt: String,
        config: TuningConfig,
        onProgress: (InferenceProgress) -> Unit
    ): InferenceResult = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            runSingleBackendUnlocked(modelPath, mode, prompt, config, onProgress)
        }
    }

    private suspend fun runSingleBackendUnlocked(
        modelPath: String,
        mode: BackendMode,
        prompt: String,
        config: TuningConfig,
        onProgress: (InferenceProgress) -> Unit
    ): InferenceResult {
        val snapStart = HardwareTelemetryProbe.capture(context)
        val promptTokensEst = estimateTokens(prompt)
        closeChatSessionUnsafe()
        applyNativeEngineFlags(config, snapStart.hasNeuroPilotNpu)

        return when (mode) {
            BackendMode.CPU -> {
                val cpuCfg = HybridOptimizer.resolveCpuDecodeConfig(config)
                applyNativeEngineFlags(cpuCfg, snapStart.hasNeuroPilotNpu)
                executeSingleEngine(
                    modelPath = modelPath,
                    mode = BackendMode.CPU,
                    backend = Backend.CPU(numOfThreads = cpuCfg.cpuThreads),
                    prompt = prompt,
                    promptTokensEst = promptTokensEst,
                    config = cpuCfg,
                    snapStart = snapStart,
                    handoffMs = null,
                    onProgress = onProgress
                )
            }

            BackendMode.GPU -> {
                val gpuCfg = HybridOptimizer.resolveGpuPrefillConfig(config)
                applyNativeEngineFlags(gpuCfg, snapStart.hasNeuroPilotNpu)
                CpuAffinityHelper.restoreAllCores()
                executeSingleEngine(
                    modelPath = modelPath,
                    mode = BackendMode.GPU,
                    backend = Backend.GPU(),
                    prompt = prompt,
                    promptTokensEst = promptTokensEst,
                    config = gpuCfg,
                    snapStart = snapStart,
                    handoffMs = null,
                    onProgress = onProgress
                )
            }

            BackendMode.HYBRID -> executeHybridSplit(
                modelPath = modelPath,
                prompt = prompt,
                promptTokensEst = promptTokensEst,
                config = config,
                snapStart = snapStart,
                onProgress = onProgress
            )

            BackendMode.NPU -> {
                val npuCfg = HybridOptimizer.resolveNpuConfig(config)
                applyNativeEngineFlags(npuCfg, hasNeuroPilot = true)
                CpuAffinityHelper.restoreAllCores()
                val npuBackend = resolveLiteRtBackend(BackendMode.NPU, npuCfg)
                executeSingleEngine(
                    modelPath = modelPath,
                    mode = BackendMode.NPU,
                    backend = npuBackend,
                    prompt = prompt,
                    promptTokensEst = promptTokensEst,
                    config = npuCfg,
                    snapStart = snapStart,
                    handoffMs = null,
                    forceRawSession = true,
                    useGreedySampler = true,
                    onProgress = onProgress
                )
            }
        }
    }

    @OptIn(ExperimentalApi::class)
    private suspend fun executeSingleEngine(
        modelPath: String,
        mode: BackendMode,
        backend: Backend,
        prompt: String,
        promptTokensEst: Int,
        config: TuningConfig,
        snapStart: com.example.model.HardwareSnapshot,
        handoffMs: Long?,
        maxOutputTokens: Int? = null,
        forceRawSession: Boolean = false,
        useGreedySampler: Boolean = false,
        onProgress: (InferenceProgress) -> Unit
    ): InferenceResult = withWorkerPriority(config.boostWorkerPriority) {
        onProgress(InferenceProgress(phase = SlotRunPhase.LOADING_ENGINE))
        val loadStartNs = System.nanoTime()

        val speculativeCfg = mapSpeculativeConfig(config)
        val cacheMode = if (mode == BackendMode.HYBRID) BackendMode.CPU else mode
        val engineConfig = EngineConfig(
            modelPath = modelPath,
            backend = backend,
            cacheDir = cacheDirFor(cacheMode, config),
            maxNumTokens = config.maxContextTokens,
            activationDataType = mapActivationType(config.activationType),
            speculativeDecodingConfig = speculativeCfg
        )

        val samplerCfg = if (useGreedySampler) {
            SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0)
        } else {
            SamplerConfig(
                topK = HybridOptimizer.resolveEffectiveTopK(config.topK, config),
                topP = config.topP.toDouble(),
                temperature = config.temperature.toDouble()
            )
        }

        val shouldPinCpu = (mode == BackendMode.CPU || mode == BackendMode.HYBRID) && config.pinBigCoresOnly
        val engine = Engine(engineConfig)
        try {
            if (shouldPinCpu) {
                CpuAffinityHelper.applyMaskToSelf(config.cpuAffinityMask)
            }
            initializeEngineWithNpuGuard(engine, mode, config, "executeSingleEngine")
            if (shouldPinCpu) {
                // Pin spawned XNNPACK/YNNPACK threadpool workers strictly to Dimensity 8300-Ultra big cores
                CpuAffinityHelper.applyMaskToSelf(config.cpuAffinityMask)
            }
            currentCoroutineContext().ensureActive()
            val wallLoadMs = (System.nanoTime() - loadStartNs) / 1_000_000L

            onProgress(InferenceProgress(phase = SlotRunPhase.PREFILLING, loadTimeMs = wallLoadMs))

            val outputBuilder = StringBuilder()
            var firstTokenNs: Long? = null
            var lastTokenNs = 0L
            var chunkCount = 0
            val sendStartNs = System.nanoTime()

            var nativePrefillTps: Double? = null
            var nativeDecodeTps: Double? = null
            var nativeInitMs: Long? = null
            var nativeTtftMs: Long? = null
            var nativePrefillCount: Int? = null
            var nativeDecodeCount: Int? = null
            var nativeMarksSummary: String? = null

            val useSession = forceRawSession || config.useRawSessionPath
            if (useSession) {
                val sessionCfg = SessionConfig(
                    samplerCfg,
                    null,
                    speculativeCfg.mode != SpeculativeDecodingMode.OFF,
                    speculativeCfg,
                    maxOutputTokens,
                    false
                )
                engine.createSession(sessionCfg).use { session ->
                    if (mode == BackendMode.NPU) {
                        MediaTekNpuProbe.markNativeStep(context, "Session.runPrefill(Backend.NPU)")
                    }
                    try {
                        session.runPrefill(listOf(InputData.Text(prompt)))
                    } finally {
                        if (mode == BackendMode.NPU) {
                            MediaTekNpuProbe.clearNativeStep(context)
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    val prefillDoneNs = System.nanoTime()
                    firstTokenNs = prefillDoneNs
                    val ttftSoFarMs = (prefillDoneNs - sendStartNs) / 1_000_000L
                    onProgress(
                        InferenceProgress(
                            phase = SlotRunPhase.DECODING,
                            loadTimeMs = wallLoadMs,
                            ttftMs = ttftSoFarMs,
                            handoffMs = handoffMs
                        )
                    )
                    if (mode == BackendMode.NPU) {
                        MediaTekNpuProbe.markNativeStep(context, "Session.runDecodeAsync(Backend.NPU)")
                    }
                    try {
                        var lastEmitNs = 0L
                        session.runDecodeAsync().collect { chunk ->
                            currentCoroutineContext().ensureActive()
                            if (chunk.isNotEmpty()) {
                                val nowNs = System.nanoTime()
                                lastTokenNs = nowNs
                                outputBuilder.append(chunk)
                                chunkCount++
                                if (chunkCount == 1 || nowNs - lastEmitNs >= 50_000_000L) {
                                    lastEmitNs = nowNs
                                    val textSnap = outputBuilder.toString()
                                    val estToks = estimateTokens(textSnap).coerceAtLeast(chunkCount)
                                    val decodeSec = ((nowNs - prefillDoneNs).coerceAtLeast(1_000_000L)) / 1_000_000_000.0
                                    val liveTps = if (chunkCount >= 2) (estToks / decodeSec).coerceAtLeast(0.1) else null
                                    onProgress(
                                        InferenceProgress(
                                            phase = SlotRunPhase.DECODING,
                                            textSoFar = textSnap,
                                            generatedTokens = estToks,
                                            loadTimeMs = wallLoadMs,
                                            ttftMs = ttftSoFarMs,
                                            handoffMs = handoffMs,
                                            liveDecodeTps = liveTps
                                        )
                                    )
                                }
                            }
                        }
                    } finally {
                        if (mode == BackendMode.NPU) {
                            MediaTekNpuProbe.clearNativeStep(context)
                        }
                    }

                    runCatching {
                        val info = session.getBenchmarkInfo()
                        if (info.lastPrefillTokensPerSecond > 0.0) nativePrefillTps = info.lastPrefillTokensPerSecond
                        if (info.lastDecodeTokensPerSecond > 0.0) nativeDecodeTps = info.lastDecodeTokensPerSecond
                        if (info.initTimeInSecond > 0.0) nativeInitMs = (info.initTimeInSecond * 1000.0).toLong()
                        if (info.timeToFirstTokenInSecond > 0.0) nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
                        if (info.lastPrefillTokenCount > 0) nativePrefillCount = info.lastPrefillTokenCount
                        if (info.lastDecodeTokenCount > 0) nativeDecodeCount = info.lastDecodeTokenCount
                        if (info.markDurationsInSecond.isNotEmpty()) {
                            nativeMarksSummary = info.markDurationsInSecond.entries
                                .joinToString(" • ") { (k, v) -> "$k: ${(v * 1000.0).toInt()}ms" }
                        }
                    }
                }
            } else {
                val thinkingCfg = ThinkingConfig(enableThinking = config.enableThinking)
                val conversationConfig = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are running on-device via LiteRT-LM for a benchmark. Answer concisely and directly."
                    ),
                    samplerConfig = samplerCfg,
                    speculativeDecodingConfig = speculativeCfg,
                    thinkingConfig = thinkingCfg
                )

                engine.createConversation(conversationConfig).use { conversation ->
                    var lastEmitNs = 0L
                    conversation.sendMessageAsync(prompt, thinkingConfig = thinkingCfg).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        val textChunk = chunk.toString()
                        if (textChunk.isNotEmpty()) {
                            val nowNs = System.nanoTime()
                            val firstNs = firstTokenNs ?: nowNs.also { firstTokenNs = it }
                            lastTokenNs = nowNs
                            outputBuilder.append(textChunk)
                            chunkCount++
                            if (chunkCount == 1 || nowNs - lastEmitNs >= 50_000_000L) {
                                lastEmitNs = nowNs
                                val ttftMs = (firstNs - sendStartNs) / 1_000_000L
                                val textSnap = outputBuilder.toString()
                                val estToks = estimateTokens(textSnap).coerceAtLeast(chunkCount)
                                val decodeSec = ((nowNs - firstNs).coerceAtLeast(1_000_000L)) / 1_000_000_000.0
                                val liveTps = if (chunkCount >= 2) (estToks / decodeSec).coerceAtLeast(0.1) else null
                                onProgress(
                                    InferenceProgress(
                                        phase = SlotRunPhase.DECODING,
                                        textSoFar = textSnap,
                                        generatedTokens = estToks,
                                        loadTimeMs = wallLoadMs,
                                        ttftMs = ttftMs,
                                        handoffMs = handoffMs,
                                        liveDecodeTps = liveTps
                                    )
                                )
                            }
                        }
                    }

                    runCatching {
                        val info = conversation.getBenchmarkInfo()
                        if (info.lastPrefillTokensPerSecond > 0.0) nativePrefillTps = info.lastPrefillTokensPerSecond
                        if (info.lastDecodeTokensPerSecond > 0.0) nativeDecodeTps = info.lastDecodeTokensPerSecond
                        if (info.initTimeInSecond > 0.0) nativeInitMs = (info.initTimeInSecond * 1000.0).toLong()
                        if (info.timeToFirstTokenInSecond > 0.0) nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
                        if (info.lastPrefillTokenCount > 0) nativePrefillCount = info.lastPrefillTokenCount
                        if (info.lastDecodeTokenCount > 0) nativeDecodeCount = info.lastDecodeTokenCount
                        if (info.markDurationsInSecond.isNotEmpty()) {
                            nativeMarksSummary = info.markDurationsInSecond.entries
                                .joinToString(" • ") { (k, v) -> "$k: ${(v * 1000.0).toInt()}ms" }
                        }
                    }
                }
            }

            val endNs = if (lastTokenNs > 0L) lastTokenNs else System.nanoTime()
            val ttftNs = ((firstTokenNs ?: endNs) - sendStartNs).coerceAtLeast(1_000_000L)
            val decodeNs = (endNs - (firstTokenNs ?: endNs)).coerceAtLeast(1_000_000L)
            val outputText = outputBuilder.toString()
            val generatedTokens = nativeDecodeCount
                ?: estimateTokens(outputText).coerceAtLeast(chunkCount).coerceAtLeast(1)

            val wallPrefillTps = (promptTokensEst / (ttftNs / 1_000_000_000.0)).coerceAtLeast(0.1)
            val wallDecodeTps = (max(1, generatedTokens - 1) / (decodeNs / 1_000_000_000.0)).coerceAtLeast(0.1)

            val snapEnd = HardwareTelemetryProbe.capture(context)
            val ramDeltaMb = (snapStart.availableRamMb - snapEnd.availableRamMb).coerceAtLeast(0L)

            InferenceResult(
                backendMode = mode,
                outputText = outputText,
                promptTokensEst = promptTokensEst,
                prefillTokensActual = nativePrefillCount,
                generatedTokens = generatedTokens,
                prefillTps = nativePrefillTps ?: wallPrefillTps,
                decodeTps = nativeDecodeTps ?: wallDecodeTps,
                ttftMs = nativeTtftMs ?: (ttftNs / 1_000_000L),
                loadTimeMs = nativeInitMs ?: wallLoadMs,
                handoffMs = handoffMs,
                ramDeltaMb = ramDeltaMb,
                tempStartC = snapStart.batteryTempC,
                tempEndC = snapEnd.batteryTempC,
                thermalStatusLabel = snapEnd.thermalStatusLabel,
                isNativeBenchmark = nativePrefillTps != null && nativeDecodeTps != null,
                nativeMarksSummary = nativeMarksSummary
            )
        } finally {
            runCatching { engine.close() }
            if (shouldPinCpu) {
                CpuAffinityHelper.restoreAllCores()
            }
        }
    }

    /**
     * Explicit GPU-prefill (IR • FP16) -> handoff -> CPU-decode (YNN • 3T • AUTO) hybrid pipeline.
     * Single-backend .litertlm Engine instances cannot share raw GPU KV pointers across Kotlin,
     * so each phase uses its own winning native flags and separate disk cache (gpu_ir_float16 vs cpu_ynn_auto).
     * Phase 1 uses raw Session.runPrefill to avoid ConversationConfig/template overhead during the GPU burst.
     */
    @OptIn(ExperimentalApi::class)
    private suspend fun executeHybridSplit(
        modelPath: String,
        prompt: String,
        promptTokensEst: Int,
        config: TuningConfig,
        snapStart: com.example.model.HardwareSnapshot,
        onProgress: (InferenceProgress) -> Unit
    ): InferenceResult {
        onProgress(InferenceProgress(phase = SlotRunPhase.LOADING_ENGINE))
        val gpuConfig = HybridOptimizer.resolveGpuPrefillConfig(config)
        val cpuConfig = HybridOptimizer.resolveCpuDecodeConfig(config)
        val gpuLoadStartNs = System.nanoTime()
        var gpuPrefillTps: Double? = null
        var gpuPrefillCount: Int? = null
        var gpuPrefillWallMs = 0L
        var gpuLoadMs = 0L
        var gpuMarks: String? = null
        val gpuSpecCfg = mapSpeculativeConfig(gpuConfig)

        applyNativeEngineFlags(gpuConfig, snapStart.hasNeuroPilotNpu)
        CpuAffinityHelper.restoreAllCores()

        val gpuEngine = Engine(
            EngineConfig(
                modelPath = modelPath,
                backend = Backend.GPU(),
                cacheDir = cacheDirFor(BackendMode.GPU, gpuConfig),
                maxNumTokens = gpuConfig.maxContextTokens,
                activationDataType = mapActivationType(gpuConfig.activationType),
                speculativeDecodingConfig = gpuSpecCfg
            )
        )
        try {
            withWorkerPriority(gpuConfig.boostWorkerPriority) {
                gpuEngine.initialize()
                gpuLoadMs = (System.nanoTime() - gpuLoadStartNs) / 1_000_000L
                currentCoroutineContext().ensureActive()

                onProgress(InferenceProgress(phase = SlotRunPhase.PREFILLING, loadTimeMs = gpuLoadMs))
                val prefillStartNs = System.nanoTime()
                val sessionCfg = SessionConfig(
                    SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                    null,
                    gpuSpecCfg.mode != SpeculativeDecodingMode.OFF,
                    gpuSpecCfg,
                    1,
                    false
                )
                gpuEngine.createSession(sessionCfg).use { session ->
                    session.runPrefill(listOf(InputData.Text(prompt)))
                    gpuPrefillWallMs = (System.nanoTime() - prefillStartNs) / 1_000_000L
                    runCatching {
                        val info = session.getBenchmarkInfo()
                        if (info.lastPrefillTokensPerSecond > 0.0) {
                            gpuPrefillTps = info.lastPrefillTokensPerSecond
                        }
                        if (info.lastPrefillTokenCount > 0) {
                            gpuPrefillCount = info.lastPrefillTokenCount
                        }
                        if (info.markDurationsInSecond.isNotEmpty()) {
                            gpuMarks = "GPU ${gpuConfig.activationType.label}: " +
                                info.markDurationsInSecond.entries.joinToString(" • ") { (k, v) -> "$k=${(v * 1000.0).toInt()}ms" }
                        }
                    }
                }
            }
        } finally {
            runCatching { gpuEngine.close() }
        }

        currentCoroutineContext().ensureActive()
        val handoffStartNs = System.nanoTime()
        onProgress(InferenceProgress(phase = SlotRunPhase.HANDOFF, loadTimeMs = gpuLoadMs))

        // Switch native flags cleanly to the winning CPU decode configuration (YNN • 3T • AUTO • 0xf0)
        applyNativeEngineFlags(cpuConfig, snapStart.hasNeuroPilotNpu)

        val cpuResult = executeSingleEngine(
            modelPath = modelPath,
            mode = BackendMode.HYBRID,
            backend = Backend.CPU(numOfThreads = cpuConfig.cpuThreads),
            prompt = prompt,
            promptTokensEst = promptTokensEst,
            config = cpuConfig,
            snapStart = snapStart,
            handoffMs = (System.nanoTime() - handoffStartNs) / 1_000_000L,
            forceRawSession = true,
            onProgress = onProgress
        )

        val measuredHandoffMs = ((System.nanoTime() - handoffStartNs) / 1_000_000L).coerceAtLeast(0L)
        val hybridPrefillTps = gpuPrefillTps ?: if (gpuPrefillWallMs > 0L) {
            (promptTokensEst / (gpuPrefillWallMs / 1000.0)).coerceAtLeast(0.1)
        } else {
            cpuResult.prefillTps
        }
        val combinedMarks = listOfNotNull(
            "Split: ${if (gpuConfig.gpuUseIrModel) "IR" else "Std"} ${gpuConfig.activationType.label} -> ${if (cpuConfig.enableYnnpack) "YNN" else "XNN"} ${cpuConfig.cpuThreads}T ${cpuConfig.cpuActivationType.label}",
            gpuMarks,
            cpuResult.nativeMarksSummary
        ).joinToString(" | ")

        return cpuResult.copy(
            backendMode = BackendMode.HYBRID,
            prefillTokensActual = gpuPrefillCount ?: cpuResult.prefillTokensActual,
            prefillTps = hybridPrefillTps,
            loadTimeMs = gpuLoadMs + cpuResult.loadTimeMs,
            ttftMs = gpuPrefillWallMs + measuredHandoffMs,
            handoffMs = measuredHandoffMs,
            isNativeBenchmark = gpuPrefillTps != null || cpuResult.isNativeBenchmark,
            nativeMarksSummary = combinedMarks
        )
    }

    fun buildGpuTuneCandidates(
        baseConfig: TuningConfig,
        prefillTokens: Int,
        decodeTokens: Int,
        hasSpeculativeSupport: Boolean
    ): List<GpuTuneCandidate> {
        val safeCtx = max(baseConfig.maxContextTokens, prefillTokens + decodeTokens + 512)
        val compactCtx = max(1536, prefillTokens + decodeTokens + 128)
        return listOf(
            GpuTuneCandidate(
                id = "std_auto",
                label = "Std • AUTO",
                detail = "Stock MLDrift OpenCL graph • native activation • KV full",
                gpuUseIrModel = false,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = false,
                maxContextTokens = safeCtx
            ),
            GpuTuneCandidate(
                id = "std_fp16",
                label = "Std • FP16",
                detail = "Standard OpenCL • forced FP16 (targets mali_f16 wave kernels)",
                gpuUseIrModel = false,
                activationType = EngineActivationType.FLOAT16,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = false,
                maxContextTokens = safeCtx
            ),
            GpuTuneCandidate(
                id = "ir_auto",
                label = "IR • AUTO",
                detail = "GPU IR-compiled graph • native activation • KV full",
                gpuUseIrModel = true,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = false,
                maxContextTokens = safeCtx
            ),
            GpuTuneCandidate(
                id = "ir_fp16",
                label = "IR • FP16",
                detail = "GPU IR graph • FP16 activations • KV filtered",
                gpuUseIrModel = true,
                activationType = EngineActivationType.FLOAT16,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx
            ),
            GpuTuneCandidate(
                id = "ir_int8",
                label = "IR • INT8",
                detail = "GPU IR graph • INT8 activations (lower Mali BW) • KV filtered",
                gpuUseIrModel = true,
                activationType = EngineActivationType.INT8,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx
            ),
            if (hasSpeculativeSupport) {
                GpuTuneCandidate(
                    id = "spec_adaptive",
                    label = "MTP • Adaptive",
                    detail = "Model supports speculative decoding • Adaptive mode",
                    gpuUseIrModel = false,
                    activationType = EngineActivationType.AUTO,
                    speculativeMode = SpeculativeMode.ADAPTIVE,
                    filterKvChannels = true,
                    maxContextTokens = compactCtx
                )
            } else {
                GpuTuneCandidate(
                    id = "compact_kv",
                    label = "Std • Compact KV",
                    detail = "Tight ${compactCtx}-tok KV buffer • reduced Mali RAM pressure",
                    gpuUseIrModel = false,
                    activationType = EngineActivationType.AUTO,
                    speculativeMode = SpeculativeMode.OFF,
                    filterKvChannels = true,
                    maxContextTokens = compactCtx
                )
            }
        )
    }

    suspend fun runSingleGpuCandidate(
        modelPath: String,
        candidate: GpuTuneCandidate,
        baseConfig: TuningConfig,
        prefillTokens: Int,
        decodeTokens: Int
    ): InferenceResult = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeChatSessionUnsafe()
            val snapStart = HardwareTelemetryProbe.capture(context)
            val tuned = baseConfig.copy(
                preferredBackend = BackendMode.GPU,
                gpuUseIrModel = candidate.gpuUseIrModel,
                activationType = candidate.activationType,
                speculativeMode = candidate.speculativeMode,
                filterKvChannels = candidate.filterKvChannels,
                maxContextTokens = candidate.maxContextTokens,
                enableDiskCache = true,
                boostWorkerPriority = true,
                useRawSessionPath = true
            )
            applyNativeEngineFlags(tuned, snapStart.hasNeuroPilotNpu)

            val prompt = buildSyntheticPrefillPrompt(prefillTokens)
            executeSingleEngine(
                modelPath = modelPath,
                mode = BackendMode.GPU,
                backend = Backend.GPU(),
                prompt = prompt,
                promptTokensEst = prefillTokens,
                config = tuned,
                snapStart = snapStart,
                handoffMs = null,
                maxOutputTokens = decodeTokens,
                forceRawSession = true,
                useGreedySampler = candidate.useGreedySampler,
                onProgress = {}
            )
        }
    }

    private fun buildSyntheticPrefillPrompt(targetTokens: Int): String {
        val seed = "Analyze mobile GPU matrix multiplication, OpenCL workgroup occupancy, LPDDR5X cache line utilization, " +
            "half-precision wave matrix kernels, sliding-window KV-cache sharing across transformer layers, and thermal throttling limits. "
        val targetChars = (targetTokens * 3.7).toInt().coerceAtLeast(120)
        val sb = StringBuilder(targetChars + seed.length)
        while (sb.length < targetChars) {
            sb.append(seed)
        }
        sb.append("Summarize the key bottleneck in three concise technical points.")
        return sb.toString()
    }

    data class CpuCandidateRunResult(
        val inference: InferenceResult,
        val bigCoreAvgMhz: Int?,
        val affinityResult: String
    )

    /**
     * 8-config sweep tailored specifically for Poco X6 Pro 5G (Dimensity 8300-Ultra / MT6897):
     * 1x Cortex-A715 Prime (3.35 GHz) + 3x Cortex-A715 (3.20 GHz) + 4x Cortex-A510 (2.2 GHz).
     * Goal: eliminate A510 barrier stragglers & weight-read overhead to break 20+ t/s decode.
     */
    fun buildCpuTuneCandidates(
        baseConfig: TuningConfig,
        prefillTokens: Int,
        decodeTokens: Int,
        hasSpeculativeSupport: Boolean
    ): List<CpuTuneCandidate> {
        val safeCtx = max(baseConfig.maxContextTokens, prefillTokens + decodeTokens + 512)
        val compactCtx = max(1536, prefillTokens + decodeTokens + 128)
        return listOf(
            CpuTuneCandidate(
                id = "xnn_4t_auto",
                label = "XNN • 4T • AUTO",
                detail = "XNNPACK qdu8_bf16_qb4w • pinned 4× A715 (0xf0)",
                enableYnnpack = false,
                cpuThreads = 4,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = false,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "ynn_4t_auto",
                label = "YNN • 4T • AUTO",
                detail = "LiteRT-LM 0.21 YNNPACK • pinned 4× A715 (0xf0)",
                enableYnnpack = true,
                cpuThreads = 4,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = false,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "ynn_4t_int8",
                label = "YNN • 4T • INT8+KV",
                detail = "YNNPACK • INT8 activations + KV trim • 4× A715",
                enableYnnpack = true,
                cpuThreads = 4,
                activationType = EngineActivationType.INT8,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "xnn_4t_int8",
                label = "XNN • 4T • INT8+KV",
                detail = "XNNPACK • INT8 activations + KV trim • 4× A715",
                enableYnnpack = false,
                cpuThreads = 4,
                activationType = EngineActivationType.INT8,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "ynn_3t_auto",
                label = "YNN • 3T • Headroom",
                detail = "3× A715 worker threads • 1× A715 free for OS/GC",
                enableYnnpack = true,
                cpuThreads = 3,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "ynn_3t_int8",
                label = "YNN • 3T • INT8+KV",
                detail = "Winning 3T headroom + INT8 activations for lower DRAM BW",
                enableYnnpack = true,
                cpuThreads = 3,
                activationType = EngineActivationType.INT8,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "xnn_3t_auto",
                label = "XNN • 3T • Headroom",
                detail = "Low-barrier 3T XNNPACK • 4× A715 pinned",
                enableYnnpack = false,
                cpuThreads = 3,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
            ),
            CpuTuneCandidate(
                id = "ynn_6t_kv",
                label = "YNN • 6T • Hybrid Cluster",
                detail = "4× A715 + 2× A510 (0xfc) • tests A510 help vs barrier",
                enableYnnpack = true,
                cpuThreads = 6,
                activationType = EngineActivationType.AUTO,
                speculativeMode = SpeculativeMode.OFF,
                filterKvChannels = true,
                maxContextTokens = safeCtx,
                affinityMask = CpuAffinityHelper.MASK_6_CORES
            ),
            if (hasSpeculativeSupport) {
                CpuTuneCandidate(
                    id = "cpu_mtp_4t",
                    label = "MTP • 4T • Adaptive",
                    detail = "Speculative decoding on 4× A715 (20–30+ t/s target)",
                    enableYnnpack = true,
                    cpuThreads = 4,
                    activationType = EngineActivationType.AUTO,
                    speculativeMode = SpeculativeMode.ADAPTIVE,
                    filterKvChannels = true,
                    maxContextTokens = compactCtx,
                    affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
                )
            } else {
                CpuTuneCandidate(
                    id = "xnn_4t_compact",
                    label = "XNN • 4T • Compact KV",
                    detail = "Tight ${compactCtx}-tok KV buffer • lower L3/RAM churn",
                    enableYnnpack = false,
                    cpuThreads = 4,
                    activationType = EngineActivationType.AUTO,
                    speculativeMode = SpeculativeMode.OFF,
                    filterKvChannels = true,
                    maxContextTokens = compactCtx,
                    affinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
                )
            }
        )
    }

    suspend fun runSingleCpuCandidate(
        modelPath: String,
        candidate: CpuTuneCandidate,
        baseConfig: TuningConfig,
        prefillTokens: Int,
        decodeTokens: Int,
        pinBigCores: Boolean
    ): CpuCandidateRunResult = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            closeChatSessionUnsafe()
            val snapStart = HardwareTelemetryProbe.capture(context)
            val tuned = baseConfig.copy(
                preferredBackend = BackendMode.CPU,
                cpuThreads = candidate.cpuThreads,
                enableYnnpack = candidate.enableYnnpack,
                activationType = candidate.activationType,
                speculativeMode = candidate.speculativeMode,
                filterKvChannels = candidate.filterKvChannels,
                maxContextTokens = candidate.maxContextTokens,
                enableDiskCache = true,
                boostWorkerPriority = true,
                pinBigCoresOnly = pinBigCores,
                cpuAffinityMask = candidate.affinityMask,
                useRawSessionPath = true
            )
            applyNativeEngineFlags(tuned, snapStart.hasNeuroPilotNpu)

            val affinityStatus = if (pinBigCores) {
                CpuAffinityHelper.applyMaskToSelf(candidate.affinityMask)
            } else {
                "${CpuAffinityHelper.readAllowedCpusList().ifEmpty { "0-7" }} (UNPINNED)"
            }
            val mhzStart = CpuAffinityHelper.readBigCoreAvgMhz()
            val prompt = buildSyntheticPrefillPrompt(prefillTokens)

            val result = executeSingleEngine(
                modelPath = modelPath,
                mode = BackendMode.CPU,
                backend = Backend.CPU(numOfThreads = candidate.cpuThreads),
                prompt = prompt,
                promptTokensEst = prefillTokens,
                config = tuned,
                snapStart = snapStart,
                handoffMs = null,
                maxOutputTokens = decodeTokens,
                forceRawSession = true,
                useGreedySampler = candidate.useGreedySampler,
                onProgress = {}
            )
            val mhzEnd = CpuAffinityHelper.readBigCoreAvgMhz()
            val avgMhz = listOfNotNull(mhzStart, mhzEnd).takeIf { it.isNotEmpty() }?.average()?.toInt()

            CpuCandidateRunResult(
                inference = result,
                bigCoreAvgMhz = avgMhz,
                affinityResult = affinityStatus
            )
        }
    }

    private fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return max(1, (text.length / 3.7).toInt())
    }
}
