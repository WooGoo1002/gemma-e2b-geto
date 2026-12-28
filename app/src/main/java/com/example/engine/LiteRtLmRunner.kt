package com.example.engine

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.SlotRunPhase
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.SamplerConfig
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

    private val cacheDirPath: String
        get() = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath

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
        onProgress: (InferenceProgress) -> Unit
    ): InferenceResult {
        onProgress(InferenceProgress(phase = SlotRunPhase.LOADING_ENGINE))
        val loadStartNs = System.nanoTime()

        val speculativeCfg = mapSpeculativeConfig(config)
        val engineConfig = EngineConfig(
            modelPath = modelPath,
            backend = backend,
            cacheDir = if (config.enableDiskCache) cacheDirPath else ":nocache",
            maxNumTokens = config.maxContextTokens,
            activationDataType = mapActivationType(config.activationType),
            speculativeDecodingConfig = speculativeCfg
        )

        val engine = Engine(engineConfig)
        try {
            engine.initialize()
            currentCoroutineContext().ensureActive()
            val wallLoadMs = (System.nanoTime() - loadStartNs) / 1_000_000L

            onProgress(InferenceProgress(phase = SlotRunPhase.PREFILLING, loadTimeMs = wallLoadMs))

            val conversationConfig = ConversationConfig(
                systemInstruction = Contents.of(
                    "You are running on-device via LiteRT-LM for a benchmark. Answer concisely and directly."
                ),
                samplerConfig = SamplerConfig(
                    topK = config.topK,
                    topP = config.topP.toDouble(),
                    temperature = config.temperature.toDouble()
                ),
                speculativeDecodingConfig = speculativeCfg
            )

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
                    if (info.lastPrefillTokensPerSecond > 0.0) {
                        nativePrefillTps = info.lastPrefillTokensPerSecond
                    }
                    if (info.lastDecodeTokensPerSecond > 0.0) {
                        nativeDecodeTps = info.lastDecodeTokensPerSecond
                    }
                    if (info.initTimeInSecond > 0.0) {
                        nativeInitMs = (info.initTimeInSecond * 1000.0).toLong()
                    }
                    if (info.timeToFirstTokenInSecond > 0.0) {
                        nativeTtftMs = (info.timeToFirstTokenInSecond * 1000.0).toLong()
                    }
                    if (info.lastPrefillTokenCount > 0) {
                        nativePrefillCount = info.lastPrefillTokenCount
                    }
                    if (info.lastDecodeTokenCount > 0) {
                        nativeDecodeCount = info.lastDecodeTokenCount
                    }
                    if (info.markDurationsInSecond.isNotEmpty()) {
                        nativeMarksSummary = info.markDurationsInSecond.entries
                            .take(3)
                            .joinToString(" • ") { (k, v) -> "$k: ${(v * 1000.0).toInt()}ms" }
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

            return InferenceResult(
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
                cacheDir = if (config.enableDiskCache) cacheDirPath else ":nocache",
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

    private fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return max(1, (text.length / 3.7).toInt())
    }
}
