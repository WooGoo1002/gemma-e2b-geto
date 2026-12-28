package com.example.engine

import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.GpuTuneCandidate
import com.example.model.ModelDiagnostics
import com.example.model.SlotRunPhase
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SessionConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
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
    val handoffMs: Long? = null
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

    suspend fun clearGpuCaches() = withContext(Dispatchers.IO) {
        closeChatSessionUnsafe()
        cacheRootDir.listFiles()?.forEach { child ->
            if (child.name.startsWith("gpu_")) {
                child.deleteRecursively()
            }
        }
        // Also clear legacy cacheDir location if present
        File(context.cacheDir, "litertlm_cache").deleteRecursively()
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
        val speculativeMode: SpeculativeMode
    )

    private var chatSessionKey: ChatSessionKey? = null
    private var chatEngine: Engine? = null
    private var chatConversation: Conversation? = null

    data class ChatTurnUpdate(
        val textSoFar: String,
        val isLoadingEngine: Boolean = false,
        val done: Boolean = false,
        val decodeTps: Double? = null,
        val prefillTps: Double? = null,
        val ttftMs: Long? = null
    )

    suspend fun closeChatSession() = withContext(Dispatchers.IO) {
        closeChatSessionUnsafe()
    }

    private fun closeChatSessionUnsafe() {
        runCatching { chatConversation?.close() }
        runCatching { chatEngine?.close() }
        chatConversation = null
        chatEngine = null
        chatSessionKey = null
    }

    @OptIn(ExperimentalApi::class)
    suspend fun sendChatMessage(
        modelPath: String,
        backendMode: BackendMode,
        prompt: String,
        config: TuningConfig,
        onUpdate: (ChatTurnUpdate) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (backendMode == BackendMode.HYBRID) {
            closeChatSessionUnsafe()
            val res = runSingleBackend(modelPath, BackendMode.HYBRID, prompt, config) { progress ->
                if (progress.phase == SlotRunPhase.LOADING_ENGINE || progress.phase == SlotRunPhase.HANDOFF) {
                    onUpdate(ChatTurnUpdate(textSoFar = progress.textSoFar, isLoadingEngine = true))
                } else {
                    onUpdate(ChatTurnUpdate(textSoFar = progress.textSoFar, ttftMs = progress.ttftMs))
                }
            }
            onUpdate(
                ChatTurnUpdate(
                    textSoFar = res.outputText,
                    done = true,
                    decodeTps = res.decodeTps,
                    prefillTps = res.prefillTps,
                    ttftMs = res.ttftMs
                )
            )
            return@withContext
        }

        val snap = HardwareTelemetryProbe.capture(context)
        applyNativeEngineFlags(config, snap.hasNeuroPilotNpu)

        val key = ChatSessionKey(
            modelPath = modelPath,
            backendMode = backendMode,
            cpuThreads = config.cpuThreads,
            maxContextTokens = config.maxContextTokens,
            enableDiskCache = config.enableDiskCache,
            enableYnnpack = config.enableYnnpack,
            gpuUseIrModel = config.gpuUseIrModel,
            filterKvChannels = config.filterKvChannels,
            activationType = config.activationType,
            speculativeMode = config.speculativeMode
        )

        if (chatSessionKey != key || chatEngine == null || chatConversation == null) {
            closeChatSessionUnsafe()
            onUpdate(ChatTurnUpdate(textSoFar = "", isLoadingEngine = true))
            val specCfg = mapSpeculativeConfig(config)
            val backend = when (backendMode) {
                BackendMode.GPU -> Backend.GPU()
                else -> Backend.CPU(numOfThreads = config.cpuThreads)
            }
            val engine = Engine(
                EngineConfig(
                    modelPath = modelPath,
                    backend = backend,
                    cacheDir = cacheDirFor(backendMode, config),
                    maxNumTokens = config.maxContextTokens,
                    activationDataType = mapActivationType(config.activationType),
                    speculativeDecodingConfig = specCfg
                )
            )
            withWorkerPriority(config.boostWorkerPriority) {
                engine.initialize()
            }
            val conversation = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of("You are a helpful, clear, and concise on-device AI assistant."),
                    samplerConfig = SamplerConfig(
                        topK = config.topK,
                        topP = config.topP.toDouble(),
                        temperature = config.temperature.toDouble()
                    ),
                    speculativeDecodingConfig = specCfg
                )
            )
            chatEngine = engine
            chatConversation = conversation
            chatSessionKey = key
        }

        val conv = chatConversation ?: throw IllegalStateException("Chat conversation failed to initialize.")
        val builder = StringBuilder()
        val sendStartNs = System.nanoTime()
        var firstTokenNs: Long? = null
        var lastTokenNs = 0L
        var chunkCount = 0

        withWorkerPriority(config.boostWorkerPriority) {
            conv.sendMessageAsync(prompt).collect { chunk ->
                currentCoroutineContext().ensureActive()
                val textChunk = chunk.toString()
                if (textChunk.isNotEmpty()) {
                    val nowNs = System.nanoTime()
                    if (firstTokenNs == null) firstTokenNs = nowNs
                    lastTokenNs = nowNs
                    builder.append(textChunk)
                    chunkCount++
                    val ttftMs = ((firstTokenNs ?: nowNs) - sendStartNs) / 1_000_000L
                    onUpdate(ChatTurnUpdate(textSoFar = builder.toString(), ttftMs = ttftMs))
                }
            }
        }

        val endNs = if (lastTokenNs > 0L) lastTokenNs else System.nanoTime()
        val ttftNs = ((firstTokenNs ?: endNs) - sendStartNs).coerceAtLeast(1_000_000L)
        val decodeNs = (endNs - (firstTokenNs ?: endNs)).coerceAtLeast(1_000_000L)
        val outputText = builder.toString()
        val promptToks = estimateTokens(prompt)
        val genToks = estimateTokens(outputText).coerceAtLeast(chunkCount).coerceAtLeast(1)

        var nativePrefill: Double? = null
        var nativeDecode: Double? = null
        var nativeTtftMs: Long? = null
        runCatching {
            val info = conv.getBenchmarkInfo()
            if (info.lastPrefillTokensPerSecond > 0.0) nativePrefill = info.lastPrefillTokensPerSecond
            if (info.lastDecodeTokensPerSecond > 0.0) nativeDecode = info.lastDecodeTokensPerSecond
            if (info.timeToFirstTokenInSecond > 0.0) nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
        }

        onUpdate(
            ChatTurnUpdate(
                textSoFar = outputText,
                done = true,
                decodeTps = nativeDecode ?: (max(1, genToks - 1) / (decodeNs / 1_000_000_000.0)).coerceAtLeast(0.1),
                prefillTps = nativePrefill ?: (promptToks / (ttftNs / 1_000_000_000.0)).coerceAtLeast(0.1),
                ttftMs = nativeTtftMs ?: (ttftNs / 1_000_000L)
            )
        )
    }

    fun findExistingImportedModel(): ImportedModelInfo? {
        val file = modelsDir.listFiles()
            ?.filter { it.isFile && it.length() > 1024L }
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
                    existing.absolutePath != destFile.absolutePath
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
        val snapStart = HardwareTelemetryProbe.capture(context)
        val promptTokensEst = estimateTokens(prompt)
        closeChatSessionUnsafe()
        applyNativeEngineFlags(config, snapStart.hasNeuroPilotNpu)

        when (mode) {
            BackendMode.CPU -> executeSingleEngine(
                modelPath = modelPath,
                mode = BackendMode.CPU,
                backend = Backend.CPU(numOfThreads = config.cpuThreads),
                prompt = prompt,
                promptTokensEst = promptTokensEst,
                config = config,
                snapStart = snapStart,
                handoffMs = null,
                onProgress = onProgress
            )

            BackendMode.GPU -> executeSingleEngine(
                modelPath = modelPath,
                mode = BackendMode.GPU,
                backend = Backend.GPU(),
                prompt = prompt,
                promptTokensEst = promptTokensEst,
                config = config,
                snapStart = snapStart,
                handoffMs = null,
                onProgress = onProgress
            )

            BackendMode.HYBRID -> executeHybridSplit(
                modelPath = modelPath,
                prompt = prompt,
                promptTokensEst = promptTokensEst,
                config = config,
                snapStart = snapStart,
                onProgress = onProgress
            )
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
                topK = config.topK,
                topP = config.topP.toDouble(),
                temperature = config.temperature.toDouble()
            )
        }

        val engine = Engine(engineConfig)
        try {
            engine.initialize()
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
                    session.runPrefill(listOf(InputData.Text(prompt)))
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
                    session.runDecodeAsync().collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        if (chunk.isNotEmpty()) {
                            lastTokenNs = System.nanoTime()
                            outputBuilder.append(chunk)
                            chunkCount++
                            onProgress(
                                InferenceProgress(
                                    phase = SlotRunPhase.DECODING,
                                    textSoFar = outputBuilder.toString(),
                                    generatedTokens = estimateTokens(outputBuilder.toString()).coerceAtLeast(chunkCount),
                                    loadTimeMs = wallLoadMs,
                                    ttftMs = ttftSoFarMs,
                                    handoffMs = handoffMs
                                )
                            )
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
                val conversationConfig = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are running on-device via LiteRT-LM for a benchmark. Answer concisely and directly."
                    ),
                    samplerConfig = samplerCfg,
                    speculativeDecodingConfig = speculativeCfg
                )

                engine.createConversation(conversationConfig).use { conversation ->
                    conversation.sendMessageAsync(prompt).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        val textChunk = chunk.toString()
                        if (textChunk.isNotEmpty()) {
                            val nowNs = System.nanoTime()
                            if (firstTokenNs == null) {
                                firstTokenNs = nowNs
                            }
                            lastTokenNs = nowNs
                            outputBuilder.append(textChunk)
                            chunkCount++
                            val ttftMs = ((firstTokenNs ?: nowNs) - sendStartNs) / 1_000_000L
                            onProgress(
                                InferenceProgress(
                                    phase = SlotRunPhase.DECODING,
                                    textSoFar = outputBuilder.toString(),
                                    generatedTokens = estimateTokens(outputBuilder.toString()).coerceAtLeast(chunkCount),
                                    loadTimeMs = wallLoadMs,
                                    ttftMs = ttftMs,
                                    handoffMs = handoffMs
                                )
                            )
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
        }
    }

    /**
     * Explicit GPU-prefill -> handoff -> CPU-decode hybrid pipeline.
     * Single-backend .litertlm Engine instances cannot share raw GPU KV pointers across Kotlin,
     * so we honestly measure GPU prefill burst (stopping after first token), swap latency, and tuned CPU decode.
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
        val gpuLoadStartNs = System.nanoTime()
        var gpuPrefillTps: Double? = null
        var gpuPrefillCount: Int? = null
        var gpuPrefillWallMs = 0L
        var gpuLoadMs = 0L
        val speculativeCfg = mapSpeculativeConfig(config)

        val gpuEngine = Engine(
            EngineConfig(
                modelPath = modelPath,
                backend = Backend.GPU(),
                cacheDir = cacheDirFor(BackendMode.GPU, config),
                maxNumTokens = config.maxContextTokens,
                activationDataType = mapActivationType(config.activationType),
                speculativeDecodingConfig = speculativeCfg
            )
        )
        try {
            gpuEngine.initialize()
            gpuLoadMs = (System.nanoTime() - gpuLoadStartNs) / 1_000_000L
            currentCoroutineContext().ensureActive()

            onProgress(InferenceProgress(phase = SlotRunPhase.PREFILLING, loadTimeMs = gpuLoadMs))
            val prefillStartNs = System.nanoTime()
            gpuEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of("Compress intent into a single short seed token."),
                    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                    speculativeDecodingConfig = speculativeCfg
                )
            ).use { conv ->
                conv.sendMessageAsync(prompt).firstOrNull { chunk ->
                    currentCoroutineContext().ensureActive()
                    chunk.toString().isNotEmpty()
                }
                gpuPrefillWallMs = (System.nanoTime() - prefillStartNs) / 1_000_000L
                runCatching {
                    val info = conv.getBenchmarkInfo()
                    if (info.lastPrefillTokensPerSecond > 0.0) {
                        gpuPrefillTps = info.lastPrefillTokensPerSecond
                    }
                    if (info.lastPrefillTokenCount > 0) {
                        gpuPrefillCount = info.lastPrefillTokenCount
                    }
                }
            }
        } finally {
            runCatching { gpuEngine.close() }
        }

        currentCoroutineContext().ensureActive()
        val handoffStartNs = System.nanoTime()
        onProgress(InferenceProgress(phase = SlotRunPhase.HANDOFF, loadTimeMs = gpuLoadMs))

        val cpuResult = executeSingleEngine(
            modelPath = modelPath,
            mode = BackendMode.HYBRID,
            backend = Backend.CPU(numOfThreads = config.cpuThreads),
            prompt = prompt,
            promptTokensEst = promptTokensEst,
            config = config,
            snapStart = snapStart,
            handoffMs = (System.nanoTime() - handoffStartNs) / 1_000_000L,
            onProgress = onProgress
        )

        val measuredHandoffMs = ((System.nanoTime() - handoffStartNs) / 1_000_000L).coerceAtLeast(0L)
        val hybridPrefillTps = gpuPrefillTps ?: if (gpuPrefillWallMs > 0L) {
            (promptTokensEst / (gpuPrefillWallMs / 1000.0)).coerceAtLeast(0.1)
        } else {
            cpuResult.prefillTps
        }

        return cpuResult.copy(
            backendMode = BackendMode.HYBRID,
            prefillTokensActual = gpuPrefillCount ?: cpuResult.prefillTokensActual,
            prefillTps = hybridPrefillTps,
            loadTimeMs = gpuLoadMs + cpuResult.loadTimeMs,
            ttftMs = gpuPrefillWallMs + measuredHandoffMs,
            handoffMs = measuredHandoffMs,
            isNativeBenchmark = gpuPrefillTps != null || cpuResult.isNativeBenchmark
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

    private fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return max(1, (text.length / 3.7).toInt())
    }
}
