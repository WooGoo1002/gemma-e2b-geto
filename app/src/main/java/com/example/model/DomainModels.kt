package com.example.model

enum class BackendMode(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    CPU(
        label = "Tuned CPU",
        shortLabel = "CPU",
        description = "XNNPACK / YNNPACK on Cortex-A715 big cores"
    ),
    GPU(
        label = "OpenCL GPU",
        shortLabel = "GPU",
        description = "Arm Mali-G615 MC6 OpenCL compute path"
    ),
    HYBRID(
        label = "Hybrid Split",
        shortLabel = "Hybrid",
        description = "GPU prefill burst + tuned CPU decode handoff"
    )
}

object RecordBaselines {
    // Target Poco X6 Pro 5G records provided by the user
    const val CPU_DECODE_TPS = 15.0
    const val CPU_PREFILL_TPS = 150.0
    const val GPU_DECODE_TPS = 10.0
    const val GPU_PREFILL_TPS = 400.0

    // Dimensity 8300-Ultra (MT6897) LPDDR5X-8533 physical specs
    const val PEAK_BANDWIDTH_GBPS = 68.2
    const val SUSTAINED_BANDWIDTH_GBPS = 50.0
    const val L3_CACHE_MB = 4.0

    // Gemma 4 E2B 4-bit LiteRT-LM architectural specs
    const val TOTAL_PARAMS_B = 5.1
    const val EFFECTIVE_ACTIVE_PARAMS_B = 2.3
    const val DISK_SIZE_GB_EST = 2.58
    const val TOTAL_LAYERS = 35
    const val KV_SHARED_LAYERS = 20
    const val SLIDING_WINDOW_TOKENS = 512
    const val ACTIVE_WEIGHTS_GB_PER_TOK = 1.32
}

enum class EngineActivationType(val label: String, val bandwidthFactor: Double) {
    AUTO("Auto", 1.0),
    FLOAT16("FP16", 1.0),
    INT16("INT16", 0.96),
    INT8("INT8", 0.84),
    FLOAT32("FP32", 1.38)
}

enum class SpeculativeMode(val label: String, val decodeMultiplier: Double) {
    OFF("Off", 1.0),
    ADAPTIVE("Adaptive", 1.32),
    ON("On", 1.42)
}

data class TuningConfig(
    val presetName: String = "Hybrid • IR FP16 + YNN 3T",
    val preferredBackend: BackendMode = BackendMode.HYBRID,
    val cpuThreads: Int = 3,
    val maxContextTokens: Int = 2048,
    val promptTokensModel: Int = 512,
    val enableDiskCache: Boolean = true,
    val enableSlidingWindowOpt: Boolean = true,
    val enableYnnpack: Boolean = true,
    val gpuUseIrModel: Boolean = true,
    val filterKvChannels: Boolean = true,
    val activationType: EngineActivationType = EngineActivationType.AUTO,
    val gpuActivationType: EngineActivationType = EngineActivationType.FLOAT16,
    val cpuActivationType: EngineActivationType = EngineActivationType.AUTO,
    val smartContextTrim: Boolean = true,
    val contextShiftKeepGreeting: Boolean = true,
    val contextShiftDiscardPct: Int = 25,
    val speculativeMode: SpeculativeMode = SpeculativeMode.OFF,
    val speculativeLenience: Float = 0.0f,
    val boostWorkerPriority: Boolean = true,
    val pinBigCoresOnly: Boolean = true,
    val cpuAffinityMask: String = "0xf0",
    val useRawSessionPath: Boolean = false,
    val benchmarkPrefillTokens: Int = 512,
    val benchmarkDecodeTokens: Int = 128,
    val temperature: Float = 0.7f,
    val topK: Int = 16,
    val topP: Float = 0.9f,
    val enableThinking: Boolean = false,
    val enableKvCloneCheckpoint: Boolean = true,
    val enableL3TopKGuard: Boolean = true
)

data class BackendEstimate(
    val mode: BackendMode,
    val prefillTps: Double,
    val decodeTps: Double,
    val ttftMs: Double,
    val effectiveBandwidthGbps: Double,
    val bandwidthEfficiencyPct: Double,
    val arithmeticIntensity: Double,
    val thermalRisk: String,
    val note: String
)

data class RooflineReport(
    val cpu: BackendEstimate,
    val gpu: BackendEstimate,
    val hybrid: BackendEstimate,
    val theoreticalDecodeCeilingTps: Double,
    val practicalDecodeCeilingTps: Double,
    val kvCacheMb: Double,
    val pleFootprintGb: Double
)

data class CoreClockInfo(
    val coreIndex: Int,
    val currentMhz: Int,
    val maxMhz: Int,
    val clusterLabel: String
)

data class HardwareSnapshot(
    val deviceName: String = "",
    val socModel: String = "",
    val hardwareBoard: String = "",
    val androidRelease: String = "",
    val totalCores: Int = 0,
    val cores: List<CoreClockInfo> = emptyList(),
    val totalRamMb: Long = 0L,
    val availableRamMb: Long = 0L,
    val isLowMemory: Boolean = false,
    val thermalStatusCode: Int = 0,
    val thermalStatusLabel: String = "Unknown",
    val batteryTempC: Float = 0f,
    val hasOpenCl: Boolean = false,
    val openClSource: String = "Not probed",
    val hasVulkan13: Boolean = false,
    val vulkanLabel: String = "Not probed",
    val hasNeuroPilotNpu: Boolean = false,
    val npuLabel: String = "Not detected",
    val isPocoX6ProMatch: Boolean = false,
    val sampledAtMs: Long = 0L,
    val processMemory: ProcessMemoryStats = ProcessMemoryStats()
)

sealed interface ModelImportState {
    data object Unloaded : ModelImportState
    data class Importing(val fileName: String, val bytesCopied: Long, val totalBytes: Long) : ModelImportState
    data class Ready(val fileName: String, val localPath: String, val sizeBytes: Long) : ModelImportState
    data class Error(val message: String) : ModelImportState
}

enum class SlotRunPhase {
    IDLE, LOADING_ENGINE, PREFILLING, DECODING, HANDOFF, DONE, ERROR, CANCELLED
}

data class RaceSlotState(
    val mode: BackendMode,
    val phase: SlotRunPhase = SlotRunPhase.IDLE,
    val streamedText: String = "",
    val prefillTps: Double? = null,
    val decodeTps: Double? = null,
    val ttftMs: Long? = null,
    val loadTimeMs: Long? = null,
    val handoffMs: Long? = null,
    val generatedTokens: Int = 0,
    val prefillTokensActual: Int? = null,
    val ramDeltaMb: Long? = null,
    val tempStartC: Float? = null,
    val tempEndC: Float? = null,
    val isNativeBenchmark: Boolean = false,
    val nativeMarksSummary: String? = null,
    val errorMessage: String? = null
)

data class BestRecords(
    val bestCpuDecode: Double? = null,
    val bestCpuPrefill: Double? = null,
    val bestGpuDecode: Double? = null,
    val bestGpuPrefill: Double? = null,
    val bestHybridDecode: Double? = null,
    val bestHybridPrefill: Double? = null
)

enum class ChatRole { USER, ASSISTANT }

data class ChatMessage(
    val id: Long,
    val role: ChatRole,
    val text: String,
    val isStreaming: Boolean = false,
    val backendMode: BackendMode? = null,
    val decodeTps: Double? = null,
    val prefillTps: Double? = null,
    val ttftMs: Long? = null,
    val tokenCount: Int? = null,
    val isError: Boolean = false,
    val alternatives: List<String> = emptyList(),
    val activeAlternativeIndex: Int = 0,
    val alternativeMetrics: List<SwipeMetric> = emptyList()
) {
    val safeAlternatives: List<String>
        get() = if (alternatives.isEmpty()) listOf(text) else alternatives
    val safeActiveIndex: Int
        get() = activeAlternativeIndex.coerceIn(0, (safeAlternatives.size - 1).coerceAtLeast(0))
}

data class ModelDiagnostics(
    val modelType: String = "LLM",
    val maxContextTokens: Int = 0,
    val isDynamicContext: Boolean = false,
    val hasSpeculativeSupport: Boolean = false,
    val supportsThinking: Boolean = false,
    val supportsFunctionCalling: Boolean = false,
    val minRuntimeVersion: String = "",
    val supportedTextBackends: List<String> = emptyList(),
    val gpuCacheSizeMb: Double = 0.0
)

enum class GpuTuneStatus {
    PENDING, RUNNING, DONE, ERROR, SKIPPED
}

data class GpuTuneCandidate(
    val id: String,
    val label: String,
    val detail: String,
    val gpuUseIrModel: Boolean,
    val activationType: EngineActivationType,
    val speculativeMode: SpeculativeMode,
    val filterKvChannels: Boolean,
    val maxContextTokens: Int,
    val useGreedySampler: Boolean = true,
    val status: GpuTuneStatus = GpuTuneStatus.PENDING,
    val prefillTps: Double? = null,
    val decodeTps: Double? = null,
    val ttftMs: Long? = null,
    val initMs: Long? = null,
    val ramDeltaMb: Long? = null,
    val tempDeltaC: Float? = null,
    val marksSummary: String? = null,
    val isNativeBenchmark: Boolean = false,
    val errorMessage: String? = null
)

data class GpuAutoTuneState(
    val isRunning: Boolean = false,
    val progressLabel: String = "",
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val prefillTokensUsed: Int = 512,
    val candidates: List<GpuTuneCandidate> = emptyList(),
    val bestPrefillId: String? = null,
    val bestDecodeId: String? = null
)

data class CpuTuneCandidate(
    val id: String,
    val label: String,
    val detail: String,
    val enableYnnpack: Boolean,
    val cpuThreads: Int,
    val activationType: EngineActivationType,
    val speculativeMode: SpeculativeMode,
    val filterKvChannels: Boolean,
    val maxContextTokens: Int,
    val affinityMask: String = "0xf0",
    val useGreedySampler: Boolean = true,
    val status: GpuTuneStatus = GpuTuneStatus.PENDING,
    val prefillTps: Double? = null,
    val decodeTps: Double? = null,
    val ttftMs: Long? = null,
    val initMs: Long? = null,
    val bigCoreAvgMhz: Int? = null,
    val affinityResult: String? = null,
    val tempDeltaC: Float? = null,
    val marksSummary: String? = null,
    val errorMessage: String? = null
)

data class CpuAutoTuneState(
    val isRunning: Boolean = false,
    val progressLabel: String = "",
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val prefillTokensUsed: Int = 256,
    val decodeTokensUsed: Int = 128,
    val cpuCacheSizeMb: Double = 0.0,
    val lastAffinityStatus: String = "Not tested",
    val candidates: List<CpuTuneCandidate> = emptyList(),
    val bestDecodeId: String? = null,
    val bestPrefillId: String? = null
)

enum class ServerBindMode(val label: String, val host: String) {
    ALL_INTERFACES("Phone + Wi-Fi (0.0.0.0)", "0.0.0.0"),
    LOOPBACK_ONLY("This Phone Only (127.0.0.1)", "127.0.0.1")
}

data class LocalServerConfig(
    val port: Int = 8080,
    val bindMode: ServerBindMode = ServerBindMode.ALL_INTERFACES,
    val backendMode: BackendMode = BackendMode.CPU,
    val spoofLlamaCpp: Boolean = true,
    val spoofedModelId: String = "gemma-4-e2b-it-Q4_K_M.gguf",
    val acceptAnyModelAlias: Boolean = true,
    val apiKey: String = ""
)

data class ServerLogEntry(
    val id: Long,
    val timestampLabel: String,
    val method: String,
    val path: String,
    val statusCode: Int,
    val detail: String
)

data class LocalServerState(
    val isRunning: Boolean = false,
    val isStarting: Boolean = false,
    val isEngineWarm: Boolean = false,
    val activeRequests: Int = 0,
    val totalRequests: Int = 0,
    val activePort: Int = 8080,
    val loopbackBaseUrl: String = "http://127.0.0.1:8080",
    val lanBaseUrl: String? = null,
    val lastError: String? = null,
    val lastDecodeTps: Double? = null,
    val lastPrefillTps: Double? = null,
    val logs: List<ServerLogEntry> = emptyList()
)
