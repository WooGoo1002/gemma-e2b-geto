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
    ),
    NPU(
        label = "NPU 780",
        shortLabel = "NPU",
        description = "MediaTek NeuroPilot NPU 780 (MT6897) via LiteRT Dispatch"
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

enum class RoleplayBoostStyle(
    val label: String,
    val tagline: String,
    val targetTempFloor: Float,
    val targetTopK: Int,
    val targetTopP: Float,
    val repPenalty: Float,
    val ngramSize: Int
) {
    NATURAL(
        label = "Balanced RP",
        tagline = "Organic voice, sensory detail & steady momentum",
        targetTempFloor = 0.85f,
        targetTopK = 44,
        targetTopP = 0.93f,
        repPenalty = 1.05f,
        ngramSize = 0
    ),
    VIVID(
        label = "Vivid Novel",
        tagline = "Rich tactile prose, deep subtext & vivid heat",
        targetTempFloor = 0.90f,
        targetTopK = 52,
        targetTopP = 0.95f,
        repPenalty = 1.06f,
        ngramSize = 0
    ),
    PUNCHY(
        label = "Punchy & Sharp",
        tagline = "Snappy dialogue, kinetic action & zero fluff",
        targetTempFloor = 0.82f,
        targetTopK = 40,
        targetTopP = 0.91f,
        repPenalty = 1.05f,
        ngramSize = 0
    ),
    DYNAMIC(
        label = "Dynamic",
        tagline = "Adapts intensity, pacing & sampler per beat",
        targetTempFloor = 0.86f,
        targetTopK = 46,
        targetTopP = 0.93f,
        repPenalty = 1.05f,
        ngramSize = 0
    )
}

data class RoleplayBoostSettings(
    val enabled: Boolean = false,
    val style: RoleplayBoostStyle = RoleplayBoostStyle.NATURAL,
    val antiSlop: Boolean = true,
    val creativeSampler: Boolean = true,
    val sceneGrounding: Boolean = true,
    val initiative: Boolean = false,
    val nsfw: Boolean = false,
    val dynamic: Boolean = false
)

data class LiveMonitorConfig(
    val visible: Boolean = true,
    val showTps: Boolean = true,
    val showTokenCount: Boolean = true,
    val showTtft: Boolean = true,
    val showBandwidth: Boolean = true,
    val showKvCloneBadge: Boolean = true,
    val showShiftBadge: Boolean = true,
    val showContextCounter: Boolean = true,
    val showContextBar: Boolean = true
)

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class AppColorTheme(
    val label: String,
    val tagline: String,
    val previewLightHex: Long,
    val previewDarkHex: Long
) {
    DYNAMIC("Wallpaper", "Android Material You dynamic colors", 0xFF006970, 0xFF6DD5DF),
    OCEAN_TEAL("Ocean Teal", "Calm cyan-slate signature palette", 0xFF006970, 0xFF6DD5DF),
    COBALT_INDIGO("Cobalt", "Crisp electric blue workstation feel", 0xFF2850A7, 0xFFAEC6FF),
    AMETHYST("Amethyst", "Soft violet glow for night sessions", 0xFF6A3FA0, 0xFFD4BBFF),
    FOREST_SAGE("Forest", "Grounded emerald and warm earth", 0xFF216944, 0xFF8CD7A7),
    SUNSET_AMBER("Amber", "Warm copper highlights, easy on eyes", 0xFF8F4E00, 0xFFFFB96E),
    CRIMSON_ROSE("Crimson", "Bold ruby accent with clean neutral", 0xFFA02749, 0xFFFFB1C1)
}

data class WebSourceRef(
    val index: Int,
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String = ""
)

enum class NpuDispatchSource(
    val label: String,
    val subtitle: String
) {
    BUNDLED_APK(
        label = "Bundled APK (2.5.0)",
        subtitle = "SELinux-safe nativeLibraryDir matching litert-api 2.5.0 ABI"
    ),
    LOCAL_TMP_STAGED(
        label = "/data/local/tmp/gemma4_mt6897",
        subtitle = "Direct staged adb path (may hit SELinux dlopen or 2.4.1 ABI block)"
    ),
    APP_PRIVATE_COPY(
        label = "App Private Copy",
        subtitle = "Copied to filesDir/npu_dispatch/ (Android 10+ W^X blocks dlopen from writable data)"
    )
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
    val enableL3TopKGuard: Boolean = true,
    val offloadVisionAudioToNpu: Boolean = false,
    val npuDispatchSource: NpuDispatchSource = NpuDispatchSource.BUNDLED_APK,
    val rpBoostEnabled: Boolean = false,
    val rpBoostStyle: RoleplayBoostStyle = RoleplayBoostStyle.NATURAL,
    val rpAntiSlopEnabled: Boolean = true,
    val rpCreativeSamplerEnabled: Boolean = true,
    val rpSceneGroundingEnabled: Boolean = true,
    val rpInitiativeEnabled: Boolean = false,
    val rpNsfwEnabled: Boolean = false,
    val rpDynamicEnabled: Boolean = false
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
    val liveDecodeTps: Double? = null,
    val achievedBandwidthGbps: Double? = null,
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
    val bestHybridPrefill: Double? = null,
    val bestNpuDecode: Double? = null,
    val bestNpuPrefill: Double? = null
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
    val alternativeMetrics: List<SwipeMetric> = emptyList(),
    val sources: List<WebSourceRef> = emptyList(),
    val statusNote: String? = null,
    val thinkingText: String? = null,
    val isThinking: Boolean = false,
    val attachments: List<ChatAttachment> = emptyList()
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
    val npuBrand: String = "UNKNOWN",
    val socName: String = "",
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

data class SearchSmartSettings(
    val tokenBudget: Int = DEFAULT_TOKEN_BUDGET,
    val smartCondenseEnabled: Boolean = false,
    val deepPageFetchEnabled: Boolean = false,
    val readerFallbackEnabled: Boolean = false
) {
    val safeTokenBudget: Int
        get() = tokenBudget.coerceIn(MIN_TOKEN_BUDGET, MAX_TOKEN_BUDGET)

    /**
     * When model-condensing is active, MicroWebSearch retrieves an expanded raw pool so the
     * condenser can distill denser facts from more sources into [safeTokenBudget].
     */
    val effectiveRawPoolBudget: Int
        get() = if (smartCondenseEnabled) {
            val scaled = (safeTokenBudget * 1.45f).toInt()
            val maxPool = maxOf(safeTokenBudget, 3600)
            val minPool = minOf(safeTokenBudget + 180, maxPool)
            scaled.coerceIn(minPool, maxPool)
        } else {
            safeTokenBudget
        }

    companion object {
        const val DEFAULT_TOKEN_BUDGET = 760
        const val MIN_TOKEN_BUDGET = 360
        const val MAX_TOKEN_BUDGET = 3000
        val BUDGET_PRESETS = listOf(480, 760, 1400, 2200, 3000)
    }
}

