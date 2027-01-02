package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.EdgeTuneApp
import com.example.data.local.AiChatMessageEntity
import com.example.data.local.AiChatSessionEntity
import com.example.data.local.AiChatSessionSummary
import com.example.data.local.BenchmarkRun
import com.example.data.local.CharacterCardEntity
import com.example.data.local.CharacterChatSessionEntity
import com.example.data.local.CharacterMessageEntity
import com.example.data.local.CharacterSessionSummary
import com.example.data.local.TuningPreset
import com.example.data.local.WebSourceCodec
import com.example.data.local.resolveEffectiveRoleplayBoost
import com.example.engine.CallTarget
import com.example.engine.CallTurnResult
import com.example.engine.CardCondenseField
import com.example.engine.CardFieldDelta
import com.example.engine.CondenseLevel
import com.example.engine.ContextCondenser
import com.example.engine.FrontierPromptOptimizer
import com.example.engine.HardwareTelemetryProbe
import com.example.engine.HybridOptimizer
import com.example.engine.InferenceResult
import com.example.engine.LiveTranscriberController
import com.example.engine.MicroWebSearch
import com.example.engine.ShortenedCardPreview
import com.example.engine.TranscribeUiState
import com.example.engine.Gemma4SectionRole
import com.example.engine.KokoroPackVariant
import com.example.engine.MediaTekNpuProbe
import com.example.engine.NeuralPackState
import com.example.engine.NpuAbiLogEntry
import com.example.engine.NpuProbeReport
import com.example.engine.NpuSectionArtifactStatus
import com.example.engine.NpuSectionRunner
import com.example.engine.VoiceCallController
import com.example.engine.VoiceCallUiState
import com.example.engine.canShareWarmEngine
import com.example.model.AlternativeSwipeCodec
import com.example.model.AppColorTheme
import com.example.model.AppThemeMode
import com.example.model.AttachmentCodec
import com.example.model.BackendMode
import com.example.model.BandwidthMetrics
import com.example.model.BestRecords
import com.example.model.CallTurnBudget
import com.example.model.CallVoiceSettings
import com.example.model.CharacterCardCodec
import com.example.model.ChatAttachment
import com.example.model.ChatExportFormat
import com.example.model.ChatHistoryExporter
import com.example.model.ChatMessage
import com.example.model.ChatRole
import com.example.model.SwipeMetric
import com.example.model.CpuAutoTuneState
import com.example.model.CpuTuneCandidate
import com.example.model.EngineActivationType
import com.example.model.GpuAutoTuneState
import com.example.model.GpuTuneCandidate
import com.example.model.GpuTuneStatus
import com.example.model.HardwareSnapshot
import com.example.model.LiveMonitorConfig
import com.example.model.LocalServerConfig
import com.example.model.LocalServerState
import com.example.model.ModelDiagnostics
import com.example.model.ModelImportState
import com.example.model.NpuDispatchSource
import com.example.model.RaceSlotState
import com.example.model.RecordBaselines
import com.example.model.RoleplayBoostSettings
import com.example.model.RoleplayBoostStyle
import com.example.model.RooflineCalculator
import com.example.model.RooflineReport
import com.example.model.SearchSmartSettings
import com.example.model.SlotRunPhase
import com.example.model.SpeculativeMode
import com.example.model.TranscribeEngineMode
import com.example.model.TranscribeRecordMode
import com.example.model.TuningConfig
import com.example.server.LocalServerService
import com.example.util.AttachmentProcessor
import com.example.util.CharacterFolderScanner
import com.example.util.FolderCardEntry
import com.example.util.StorageBreakdown
import com.example.util.StorageCleanupManager
import com.example.util.StorageCleanupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class ArenaRunMode { SINGLE, RACE_ALL_THREE }

enum class HistoryFilter(val label: String) {
    ALL("All"),
    CPU("CPU"),
    GPU("GPU"),
    HYBRID("Hybrid"),
    NPU("NPU"),
    RECORDS("Beats Record")
}

data class LiveTokenStats(
    val liveDecodeTps: Double? = null,
    val lastDecodeTps: Double? = null,
    val lastGeneratedTokens: Int = 0,
    val lastTtftMs: Long? = null,
    val promptTokens: Int = 0,
    val shiftedTurnCount: Int = 0,
    val keptPrefixTokens: Int = 0,
    val didReuseShiftAnchor: Boolean = false,
    val didCloneCheckpoint: Boolean = false,
    val achievedBandwidthGbps: Double? = null,
    val nativeContextTokens: Int? = null,
    val majorFaultDelta: Long = 0L,
    val swapMb: Long = 0L
)

@OptIn(ExperimentalCoroutinesApi::class)
class EdgeTuneViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as EdgeTuneApp).container
    private val settingsStore = container.settingsStore
    private val repository = container.repository
    private val runner = container.runner

    private var activeInferenceJob: Job? = null
    private var activeImportJob: Job? = null

    val allRuns: StateFlow<List<BenchmarkRun>> = repository.runs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val presets: StateFlow<List<TuningPreset>> = repository.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bestRecords: StateFlow<BestRecords> = allRuns.map { runs ->
        BestRecords(
            bestCpuDecode = runs.filter { it.backendMode == "CPU" }.maxOfOrNull { it.decodeTps },
            bestCpuPrefill = runs.filter { it.backendMode == "CPU" }.maxOfOrNull { it.prefillTps },
            bestGpuDecode = runs.filter { it.backendMode == "GPU" }.maxOfOrNull { it.decodeTps },
            bestGpuPrefill = runs.filter { it.backendMode == "GPU" }.maxOfOrNull { it.prefillTps },
            bestHybridDecode = runs.filter { it.backendMode == "HYBRID" }.maxOfOrNull { it.decodeTps },
            bestHybridPrefill = runs.filter { it.backendMode == "HYBRID" }.maxOfOrNull { it.prefillTps },
            bestNpuDecode = runs.filter { it.backendMode == "NPU" }.maxOfOrNull { it.decodeTps },
            bestNpuPrefill = runs.filter { it.backendMode == "NPU" }.maxOfOrNull { it.prefillTps }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BestRecords())

    private val _tuningConfig = container.tuningConfig
    val tuningConfig: StateFlow<TuningConfig> = _tuningConfig.asStateFlow()

    private val _preBandwidthBackup = MutableStateFlow<TuningConfig?>(null)
    val canUndoBandwidthTuning: StateFlow<Boolean> = _preBandwidthBackup
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val serverConfig: StateFlow<LocalServerConfig> = container.serverConfig.asStateFlow()
    val serverState: StateFlow<LocalServerState> = container.serverState.asStateFlow()

    val rooflineReport: StateFlow<RooflineReport> = _tuningConfig
        .map { RooflineCalculator.calculate(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            RooflineCalculator.calculate(container.tuningConfig.value)
        )

    private val _hardwareSnapshot = MutableStateFlow(HardwareTelemetryProbe.capture(application))
    val hardwareSnapshot: StateFlow<HardwareSnapshot> = _hardwareSnapshot.asStateFlow()

    private val _modelState = container.modelState
    val modelState: StateFlow<ModelImportState> = _modelState.asStateFlow()

    private val _arenaRunMode = MutableStateFlow(ArenaRunMode.RACE_ALL_THREE)
    val arenaRunMode: StateFlow<ArenaRunMode> = _arenaRunMode.asStateFlow()

    private val _promptText = MutableStateFlow(
        "Explain in 4 concise bullet points why memory bandwidth dominates LLM decode speed on mobile SoCs."
    )
    val promptText: StateFlow<String> = _promptText.asStateFlow()

    private val _raceSlots = MutableStateFlow(
        mapOf(
            BackendMode.CPU to RaceSlotState(BackendMode.CPU),
            BackendMode.GPU to RaceSlotState(BackendMode.GPU),
            BackendMode.HYBRID to RaceSlotState(BackendMode.HYBRID),
            BackendMode.NPU to RaceSlotState(BackendMode.NPU)
        )
    )
    val raceSlots: StateFlow<Map<BackendMode, RaceSlotState>> = _raceSlots.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _chatDraft = MutableStateFlow("")
    val chatDraft: StateFlow<String> = _chatDraft.asStateFlow()

    private val _chatBackend = MutableStateFlow(settingsStore.loadChatBackend())
    val chatBackend: StateFlow<BackendMode> = _chatBackend.asStateFlow()

    private val _userPersonaName = MutableStateFlow(settingsStore.loadUserPersonaName())
    val userPersonaName: StateFlow<String> = _userPersonaName.asStateFlow()

    private val _userPersonaDescription = MutableStateFlow(settingsStore.loadUserPersonaDescription())
    val userPersonaDescription: StateFlow<String> = _userPersonaDescription.asStateFlow()

    private val _gpuLabExpanded = MutableStateFlow(settingsStore.loadGpuLabExpanded())
    val gpuLabExpanded: StateFlow<Boolean> = _gpuLabExpanded.asStateFlow()

    private val _cpuLabExpanded = MutableStateFlow(settingsStore.loadCpuLabExpanded())
    val cpuLabExpanded: StateFlow<Boolean> = _cpuLabExpanded.asStateFlow()

    private val _npuLabExpanded = MutableStateFlow(settingsStore.loadNpuLabExpanded())
    val npuLabExpanded: StateFlow<Boolean> = _npuLabExpanded.asStateFlow()

    private val _npuProbeReport = MutableStateFlow(
        MediaTekNpuProbe.scanEnvironment(application, container.tuningConfig.value.npuDispatchSource)
    )
    val npuProbeReport: StateFlow<NpuProbeReport> = _npuProbeReport.asStateFlow()

    private val _npuCacheSizeMb = MutableStateFlow(runner.getNpuCacheSizeMb())
    val npuCacheSizeMb: StateFlow<Double> = _npuCacheSizeMb.asStateFlow()

    private val _npuSections = MutableStateFlow(MediaTekNpuProbe.scanStagedSections(application))
    val npuSections: StateFlow<List<NpuSectionArtifactStatus>> = _npuSections.asStateFlow()

    private val _npuAbiLogs = MutableStateFlow(MediaTekNpuProbe.getAbiLogs())
    val npuAbiLogs: StateFlow<List<NpuAbiLogEntry>> = _npuAbiLogs.asStateFlow()

    private val _isTestingNpuSections = MutableStateFlow(false)
    val isTestingNpuSections: StateFlow<Boolean> = _isTestingNpuSections.asStateFlow()

    private val _storageBreakdown = MutableStateFlow(StorageBreakdown())
    val storageBreakdown: StateFlow<StorageBreakdown> = _storageBreakdown.asStateFlow()

    private val _isCleaningStorage = MutableStateFlow(false)
    val isCleaningStorage: StateFlow<Boolean> = _isCleaningStorage.asStateFlow()

    private val _chatFontSizeSp = MutableStateFlow(settingsStore.loadChatFontSizeSp())
    val chatFontSizeSp: StateFlow<Int> = _chatFontSizeSp.asStateFlow()

    private val _liveMonitorConfig = MutableStateFlow(settingsStore.loadLiveMonitorConfig())
    val liveMonitorConfig: StateFlow<LiveMonitorConfig> = _liveMonitorConfig.asStateFlow()

    private val _arenaLiveStats = MutableStateFlow(LiveTokenStats())
    val arenaLiveStats: StateFlow<LiveTokenStats> = _arenaLiveStats.asStateFlow()

    private val _characterFolderUri = MutableStateFlow(settingsStore.loadCharacterFolderUri())
    val characterFolderUri: StateFlow<String?> = _characterFolderUri.asStateFlow()

    private val _folderCards = MutableStateFlow<List<FolderCardEntry>>(emptyList())
    val folderCards: StateFlow<List<FolderCardEntry>> = _folderCards.asStateFlow()

    private val _isScanningFolder = MutableStateFlow(false)
    val isScanningFolder: StateFlow<Boolean> = _isScanningFolder.asStateFlow()

    private val _folderScanProgress = MutableStateFlow(0 to 0)
    val folderScanProgress: StateFlow<Pair<Int, Int>> = _folderScanProgress.asStateFlow()

    private val _folderScanError = MutableStateFlow<String?>(null)
    val folderScanError: StateFlow<String?> = _folderScanError.asStateFlow()

    private var folderScanJob: Job? = null

    fun updateLiveMonitorConfig(transform: (LiveMonitorConfig) -> LiveMonitorConfig) {
        val next = transform(_liveMonitorConfig.value)
        _liveMonitorConfig.value = next
        settingsStore.saveLiveMonitorConfig(next)
    }

    fun setChatFontSizeSp(fontSizeSp: Int) {
        val clamped = fontSizeSp.coerceIn(12, 24)
        _chatFontSizeSp.value = clamped
        settingsStore.saveChatFontSizeSp(clamped)
    }

    private val _appThemeMode = MutableStateFlow(settingsStore.loadAppThemeMode())
    val appThemeMode: StateFlow<AppThemeMode> = _appThemeMode.asStateFlow()

    fun setAppThemeMode(mode: AppThemeMode) {
        _appThemeMode.value = mode
        settingsStore.saveAppThemeMode(mode)
    }

    private val _appColorTheme = MutableStateFlow(settingsStore.loadAppColorTheme())
    val appColorTheme: StateFlow<AppColorTheme> = _appColorTheme.asStateFlow()

    fun setAppColorTheme(theme: AppColorTheme) {
        _appColorTheme.value = theme
        settingsStore.saveAppColorTheme(theme)
    }

    private val _webSearchEnabled = MutableStateFlow(settingsStore.loadWebSearchEnabled())
    val webSearchEnabled: StateFlow<Boolean> = _webSearchEnabled.asStateFlow()

    fun setWebSearchEnabled(enabled: Boolean) {
        _webSearchEnabled.value = enabled
        settingsStore.saveWebSearchEnabled(enabled)
    }

    private val _frontierModeEnabled = MutableStateFlow(settingsStore.loadFrontierModeEnabled())
    val frontierModeEnabled: StateFlow<Boolean> = _frontierModeEnabled.asStateFlow()

    fun setFrontierModeEnabled(enabled: Boolean) {
        _frontierModeEnabled.value = enabled
        settingsStore.saveFrontierModeEnabled(enabled)
    }

    private val _searchSmartSettings = MutableStateFlow(settingsStore.loadSearchSmartSettings())
    val searchSmartSettings: StateFlow<SearchSmartSettings> = _searchSmartSettings.asStateFlow()

    fun setSearchSmartSettings(settings: SearchSmartSettings) {
        val clean = settings.copy(tokenBudget = settings.safeTokenBudget)
        _searchSmartSettings.value = clean
        settingsStore.saveSearchSmartSettings(clean)
    }

    // Bounded in-memory [DeepFetch] trace per assistant message ID for Logcat & chat exports (no Room migration needed)
    private val deepFetchDiagnosticsByMsgId = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<Long, List<String>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<String>>?): Boolean = size > 40
        }
    )

    // On-device Shorten Card (Copy) state
    data class ShortenCardState(
        val isRunning: Boolean = false,
        val progressLabel: String? = null,
        val progressFraction: Float = 0f,
        val errorMessage: String? = null,
        val preview: ShortenedCardPreview? = null
    )

    private val _shortenCardState = MutableStateFlow(ShortenCardState())
    val shortenCardState: StateFlow<ShortenCardState> = _shortenCardState.asStateFlow()
    private var shortenCardJob: Job? = null

    // Persistent AI Chat History State
    private val _activeAiSessionId = MutableStateFlow(settingsStore.loadActiveAiChatSessionId())
    val activeAiSessionId: StateFlow<String?> = _activeAiSessionId.asStateFlow()

    val aiChatSessions: StateFlow<List<AiChatSessionSummary>> = combine(
        repository.aiChatSessions,
        repository.allAiChatMessages
    ) { sessions, allMsgs ->
        val grouped = allMsgs.groupBy { it.sessionId }
        sessions.map { s ->
            val sMsgs = grouped[s.id].orEmpty()
            val last = sMsgs.lastOrNull()
            AiChatSessionSummary(
                session = s,
                messageCount = sMsgs.size,
                lastPreview = last?.content?.replace("\n", " ")?.trim()
                    ?.ifEmpty { AttachmentCodec.compactSummaryTag(last.attachmentsList) }.orEmpty(),
                lastRole = last?.role,
                hasWebSources = sMsgs.any { it.sourcesJson.isNotBlank() && it.sourcesJson != "[]" }
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeAiSession: StateFlow<AiChatSessionEntity?> = combine(
        aiChatSessions,
        _activeAiSessionId
    ) { list, sid ->
        sid?.let { id -> list.firstOrNull { it.session.id == id }?.session }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _isChatStreaming = MutableStateFlow(false)
    val isChatStreaming: StateFlow<Boolean> = _isChatStreaming.asStateFlow()

    private val _chatLoadingEngine = MutableStateFlow(false)
    val chatLoadingEngine: StateFlow<Boolean> = _chatLoadingEngine.asStateFlow()

    private val _chatLiveStats = MutableStateFlow(LiveTokenStats())
    val chatLiveStats: StateFlow<LiveTokenStats> = _chatLiveStats.asStateFlow()

    private val _isEngineWarm = MutableStateFlow(runner.isEngineWarm())
    val isEngineWarm: StateFlow<Boolean> = _isEngineWarm.asStateFlow()

    private val _isEnginePreloading = MutableStateFlow(false)
    val isEnginePreloading: StateFlow<Boolean> = _isEnginePreloading.asStateFlow()

    // Character Shelf & Persistent Character Chat state
    val characters: StateFlow<List<CharacterCardEntity>> = repository.characters
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeCharacterId = MutableStateFlow<String?>(null)
    val activeCharacterId: StateFlow<String?> = _activeCharacterId.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    val activeCharacterSessions: StateFlow<List<CharacterSessionSummary>> = _activeCharacterId
        .flatMapLatest { charId ->
            if (charId == null) flowOf(emptyList())
            else combine(
                repository.observeSessions(charId),
                repository.observeAllCharacterMessages(charId)
            ) { sessions, allMsgs ->
                val grouped = allMsgs.groupBy { it.sessionId }
                sessions.map { s ->
                    val sMsgs = grouped[s.id].orEmpty()
                    val last = sMsgs.lastOrNull()
                    CharacterSessionSummary(
                        session = s,
                        messageCount = sMsgs.size,
                        lastPreview = last?.content?.replace("\n", " ")?.trim()
                            ?.ifEmpty { AttachmentCodec.compactSummaryTag(last.attachmentsList) }.orEmpty(),
                        lastRole = last?.role
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeSession: StateFlow<CharacterChatSessionEntity?> = combine(
        activeCharacterSessions,
        _activeSessionId
    ) { list, sid ->
        sid?.let { id -> list.firstOrNull { it.session.id == id }?.session }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val activeCharacterMessages: StateFlow<List<CharacterMessageEntity>> = combine(
        _activeCharacterId,
        _activeSessionId
    ) { cid, sid -> cid to sid }
        .flatMapLatest { (cid, sid) ->
            if (cid == null || sid == null) flowOf(emptyList())
            else repository.observeSessionMessages(cid, sid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _characterChatDraft = MutableStateFlow("")
    val characterChatDraft: StateFlow<String> = _characterChatDraft.asStateFlow()

    private val _generatingCharacterId = MutableStateFlow<String?>(null)
    val generatingCharacterId: StateFlow<String?> = _generatingCharacterId.asStateFlow()

    private val _isCharacterChatStreaming = MutableStateFlow(false)
    val isCharacterChatStreaming: StateFlow<Boolean> = _isCharacterChatStreaming.asStateFlow()

    private val _characterChatLoadingEngine = MutableStateFlow(false)
    val characterChatLoadingEngine: StateFlow<Boolean> = _characterChatLoadingEngine.asStateFlow()

    private val characterLiveStatsBySession = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, LiveTokenStats>(24, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LiveTokenStats>?): Boolean = size > 48
        }
    )
    private var generatingSessionId: String? = null

    private val _characterLiveStats = MutableStateFlow(LiveTokenStats())
    val characterLiveStats: StateFlow<LiveTokenStats> = _characterLiveStats.asStateFlow()

    private fun getSessionLiveStats(sessionId: String?): LiveTokenStats =
        if (sessionId.isNullOrBlank()) LiveTokenStats() else (characterLiveStatsBySession[sessionId] ?: LiveTokenStats())

    private fun setSessionLiveStats(sessionId: String?, stats: LiveTokenStats) {
        if (!sessionId.isNullOrBlank()) {
            characterLiveStatsBySession[sessionId] = stats
        }
        if (sessionId != null && _activeSessionId.value == sessionId) {
            _characterLiveStats.value = stats
        }
    }

    private fun updateSessionLiveStats(sessionId: String?, transform: (LiveTokenStats) -> LiveTokenStats) {
        if (sessionId.isNullOrBlank()) return
        val next = transform(characterLiveStatsBySession[sessionId] ?: LiveTokenStats())
        characterLiveStatsBySession[sessionId] = next
        if (_activeSessionId.value == sessionId) {
            _characterLiveStats.value = next
        }
    }

    private fun restoreCharacterLiveStats(sessionId: String?, messages: List<CharacterMessageEntity> = emptyList()) {
        val existing = if (sessionId.isNullOrBlank()) null else characterLiveStatsBySession[sessionId]
        val resolved = existing ?: messages.lastOrNull {
            it.role == "assistant" && !it.isError && (it.decodeTps != null || it.ttftMs != null || it.tokenCount != null)
        }?.let { last ->
            LiveTokenStats(
                lastDecodeTps = last.decodeTps,
                lastGeneratedTokens = last.tokenCount ?: 0,
                lastTtftMs = last.ttftMs
            )
        } ?: LiveTokenStats()
        if (!sessionId.isNullOrBlank() && existing == null && (resolved.lastDecodeTps != null || resolved.lastTtftMs != null || resolved.lastGeneratedTokens > 0)) {
            characterLiveStatsBySession[sessionId] = resolved
        }
        if (sessionId == null || _activeSessionId.value == sessionId) {
            _characterLiveStats.value = resolved
        }
    }

    // Multimodal Attachments (AI Chat & opt-in Character Cards)
    private val _chatPendingAttachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    val chatPendingAttachments: StateFlow<List<ChatAttachment>> = _chatPendingAttachments.asStateFlow()

    private val _characterPendingAttachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    val characterPendingAttachments: StateFlow<List<ChatAttachment>> = _characterPendingAttachments.asStateFlow()

    private val _isProcessingAttachment = MutableStateFlow(false)
    val isProcessingAttachment: StateFlow<Boolean> = _isProcessingAttachment.asStateFlow()

    private val _imageMaxEdgePx = MutableStateFlow(settingsStore.loadImageMaxEdgePx())
    val imageMaxEdgePx: StateFlow<Int> = _imageMaxEdgePx.asStateFlow()

    // Live Chunked Transcribe
    private val transcriber = LiveTranscriberController(getApplication(), runner, viewModelScope)
    val transcribeState: StateFlow<TranscribeUiState> = transcriber.state

    private val _transcribeEngineMode = MutableStateFlow(settingsStore.loadTranscribeEngineMode())
    val transcribeEngineMode: StateFlow<TranscribeEngineMode> = _transcribeEngineMode.asStateFlow()

    private val _transcribeRecordMode = MutableStateFlow(settingsStore.loadTranscribeRecordMode())
    val transcribeRecordMode: StateFlow<TranscribeRecordMode> = _transcribeRecordMode.asStateFlow()

    private val _transcribeNoiseGate = MutableStateFlow(settingsStore.loadTranscribeNoiseGateEnabled())
    val transcribeNoiseGate: StateFlow<Boolean> = _transcribeNoiseGate.asStateFlow()

    private val _transcribeMaxChunkSec = MutableStateFlow(settingsStore.loadTranscribeMaxChunkSec())
    val transcribeMaxChunkSec: StateFlow<Int> = _transcribeMaxChunkSec.asStateFlow()

    private val _listeningModelPath = MutableStateFlow(settingsStore.loadListeningModelPath())
    val listeningModelPath: StateFlow<String?> = _listeningModelPath.asStateFlow()

    private val _isImportingListeningModel = MutableStateFlow(false)
    val isImportingListeningModel: StateFlow<Boolean> = _isImportingListeningModel.asStateFlow()

    // Low-Latency Call Mode (Character.AI-style + pipelined streaming TTS)
    private val voiceCall = VoiceCallController(getApplication(), viewModelScope)
    val callState: StateFlow<VoiceCallUiState> = voiceCall.state
    val neuralPackState: StateFlow<NeuralPackState> = voiceCall.neuralPackState

    private val _tempCallVoice = MutableStateFlow(
        CallVoiceSettings.standardTempDefault(
            pitch = settingsStore.loadTempCallPitch(),
            rate = settingsStore.loadTempCallRate(),
            voiceName = settingsStore.loadTempCallVoiceName()
        )
    )
    val tempCallVoice: StateFlow<CallVoiceSettings> = _tempCallVoice.asStateFlow()

    private val _callBargeInEnabled = MutableStateFlow(settingsStore.loadCallBargeInEnabled())
    val callBargeInEnabled: StateFlow<Boolean> = _callBargeInEnabled.asStateFlow()

    private val _callFillerEnabled = MutableStateFlow(settingsStore.loadCallFillerEnabled())
    val callFillerEnabled: StateFlow<Boolean> = _callFillerEnabled.asStateFlow()

    private val _callShowCaptions = MutableStateFlow(settingsStore.loadCallShowCaptions())
    val callShowCaptions: StateFlow<Boolean> = _callShowCaptions.asStateFlow()

    private val _modelDiagnostics = MutableStateFlow<ModelDiagnostics?>(null)
    val modelDiagnostics: StateFlow<ModelDiagnostics?> = _modelDiagnostics.asStateFlow()

    private val _gpuAutoTuneState = MutableStateFlow(
        GpuAutoTuneState(
            prefillTokensUsed = container.tuningConfig.value.benchmarkPrefillTokens,
            candidates = runner.buildGpuTuneCandidates(
                baseConfig = container.tuningConfig.value,
                prefillTokens = container.tuningConfig.value.benchmarkPrefillTokens,
                decodeTokens = container.tuningConfig.value.benchmarkDecodeTokens,
                hasSpeculativeSupport = false
            )
        )
    )
    val gpuAutoTuneState: StateFlow<GpuAutoTuneState> = _gpuAutoTuneState.asStateFlow()

    private val _cpuAutoTuneState = MutableStateFlow(
        CpuAutoTuneState(
            prefillTokensUsed = 256,
            decodeTokensUsed = container.tuningConfig.value.benchmarkDecodeTokens.coerceAtLeast(128),
            cpuCacheSizeMb = runner.getCpuCacheSizeMb(),
            candidates = runner.buildCpuTuneCandidates(
                baseConfig = container.tuningConfig.value,
                prefillTokens = 256,
                decodeTokens = container.tuningConfig.value.benchmarkDecodeTokens.coerceAtLeast(128),
                hasSpeculativeSupport = false
            )
        )
    )
    val cpuAutoTuneState: StateFlow<CpuAutoTuneState> = _cpuAutoTuneState.asStateFlow()

    private var activeChatJob: Job? = null
    private var activeCharacterChatJob: Job? = null
    private var activeGpuTuneJob: Job? = null
    private var activeCpuTuneJob: Job? = null
    private var activePreloadJob: Job? = null
    private var nextChatId = 1L

    init {
        viewModelScope.launch {
            repository.seedBuiltInPresetsIfNeeded()
            val savedSid = _activeAiSessionId.value
            if (savedSid != null) {
                val existing = repository.getAiChatSessionById(savedSid)
                if (existing != null) {
                    loadAiSessionMessages(savedSid)
                } else {
                    _activeAiSessionId.value = null
                    settingsStore.saveActiveAiChatSessionId(null)
                }
            }
        }
        container.apiServerManager.refreshNetworkUrls(container.serverConfig.value.port)
        refreshStorageBreakdown()
        (_modelState.value as? ModelImportState.Ready)?.let { existing ->
            refreshModelDiagnostics(existing.localPath)
            preloadActiveChatEngineIfIdle()
        }
    }

    /**
     * Lazily warms the active chat engine in RAM when idle so the user's next turn skips cold load.
     */
    fun preloadActiveChatEngineIfIdle() {
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        if (_isRunning.value || _isChatStreaming.value || _generatingCharacterId.value != null ||
            _gpuAutoTuneState.value.isRunning || _cpuAutoTuneState.value.isRunning ||
            transcribeState.value.isRecording || transcribeState.value.isFinalizing ||
            container.serverState.value.activeRequests > 0
        ) {
            return
        }
        val backend = _chatBackend.value
        val config = _tuningConfig.value
        activePreloadJob?.cancel()
        activePreloadJob = viewModelScope.launch {
            _isEnginePreloading.value = true
            try {
                runner.preloadChatEngine(ready.localPath, backend, config)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore background warm-up failures; actual send will surface any real error.
            } finally {
                _isEngineWarm.value = runner.isEngineWarm()
                _isEnginePreloading.value = false
            }
        }
    }

    private fun refreshStaticCandidatesIfIdle(hasSpec: Boolean = _modelDiagnostics.value?.hasSpeculativeSupport ?: false) {
        val cfg = _tuningConfig.value
        if (!_gpuAutoTuneState.value.isRunning && _gpuAutoTuneState.value.completedCount == 0) {
            val cands = runner.buildGpuTuneCandidates(cfg, cfg.benchmarkPrefillTokens, cfg.benchmarkDecodeTokens, hasSpec)
            _gpuAutoTuneState.update {
                it.copy(
                    prefillTokensUsed = cfg.benchmarkPrefillTokens,
                    totalCount = cands.size,
                    candidates = cands
                )
            }
        }
        if (!_cpuAutoTuneState.value.isRunning && _cpuAutoTuneState.value.completedCount == 0) {
            val decToks = cfg.benchmarkDecodeTokens.coerceAtLeast(128)
            val cands = runner.buildCpuTuneCandidates(cfg, 256, decToks, hasSpec)
            _cpuAutoTuneState.update {
                it.copy(
                    prefillTokensUsed = 256,
                    decodeTokensUsed = decToks,
                    totalCount = cands.size,
                    candidates = cands
                )
            }
        }
    }

    fun setGpuLabExpanded(expanded: Boolean) {
        _gpuLabExpanded.value = expanded
        settingsStore.saveGpuLabExpanded(expanded)
    }

    fun setCpuLabExpanded(expanded: Boolean) {
        _cpuLabExpanded.value = expanded
        settingsStore.saveCpuLabExpanded(expanded)
    }

    fun setNpuLabExpanded(expanded: Boolean) {
        _npuLabExpanded.value = expanded
        settingsStore.saveNpuLabExpanded(expanded)
    }

    fun refreshNpuProbe() {
        val app = getApplication<Application>()
        val source = _tuningConfig.value.npuDispatchSource
        val currentCrash = _npuProbeReport.value.previousCrashStep
        val fresh = MediaTekNpuProbe.scanEnvironment(app, source)
        _npuProbeReport.value = if (fresh.previousCrashStep == null && currentCrash != null) {
            fresh.copy(previousCrashStep = currentCrash)
        } else {
            fresh
        }
        _npuCacheSizeMb.value = runner.getNpuCacheSizeMb()
        _npuSections.value = MediaTekNpuProbe.scanStagedSections(app, _npuSections.value)
        _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
    }

    fun probeNpuLinker() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val source = _tuningConfig.value.npuDispatchSource
            val report = withContext(Dispatchers.IO) {
                MediaTekNpuProbe.probeLinker(app, source)
            }
            _npuProbeReport.value = report
            _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
        }
    }

    fun setNpuDispatchSource(source: NpuDispatchSource) {
        updateTuning { it.copy(npuDispatchSource = source) }
        MediaTekNpuProbe.appendAbiLog("DispatchSource", "INFO", "Selected dispatchDir=${MediaTekNpuProbe.resolveDispatchDir(getApplication(), source)}")
        refreshNpuProbe()
    }

    fun toggleOffloadVisionAudioToNpu() {
        val next = !_tuningConfig.value.offloadVisionAudioToNpu
        updateTuning { it.copy(offloadVisionAudioToNpu = next) }
        MediaTekNpuProbe.appendAbiLog(
            "MultimodalRouting",
            "INFO",
            if (next) "Hybrid Multimodal NPU Offload ENABLED (Vision & Audio -> NPU; Section0/3 -> CPU/GPU)"
            else "Hybrid Multimodal NPU Offload DISABLED"
        )
        _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
    }

    fun copyStagedDispatchLibsToPrivate(onComplete: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val (ok, detail) = withContext(Dispatchers.IO) {
                MediaTekNpuProbe.copyStagedLibsToPrivate(getApplication())
            }
            if (ok) {
                updateTuning { it.copy(npuDispatchSource = NpuDispatchSource.APP_PRIVATE_COPY) }
            }
            refreshNpuProbe()
            onComplete(ok, detail)
        }
    }

    fun importNpuSection(uri: Uri, onComplete: (Result<NpuSectionArtifactStatus>) -> Unit) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { MediaTekNpuProbe.importSectionFromUri(getApplication(), uri) }
            }
            refreshNpuProbe()
            onComplete(res)
        }
    }

    fun testNpuSection(role: Gemma4SectionRole) {
        if (_isTestingNpuSections.value) return
        val current = _npuSections.value.firstOrNull { it.role == role } ?: return
        viewModelScope.launch {
            _isTestingNpuSections.value = true
            try {
                _npuSections.update { list ->
                    list.map { if (it.role == role) it.copy(isTesting = true, errorNote = null) else it }
                }
                val source = _tuningConfig.value.npuDispatchSource
                val updated = withContext(Dispatchers.IO) {
                    NpuSectionRunner.testSectionExecution(getApplication(), current, source)
                }
                _npuSections.update { list ->
                    list.map { if (it.role == role) updated else it }
                }
            } finally {
                _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
                _isTestingNpuSections.value = false
            }
        }
    }

    fun testAllNpuSections() {
        if (_isTestingNpuSections.value) return
        val targets = _npuSections.value.filter { it.role.isNpuTarget && it.readable }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            _isTestingNpuSections.value = true
            try {
                val source = _tuningConfig.value.npuDispatchSource
                for (sec in targets) {
                    _npuSections.update { list ->
                        list.map { if (it.role == sec.role) it.copy(isTesting = true, errorNote = null) else it }
                    }
                    val updated = withContext(Dispatchers.IO) {
                        NpuSectionRunner.testSectionExecution(getApplication(), sec, source)
                    }
                    _npuSections.update { list ->
                        list.map { if (it.role == sec.role) updated else it }
                    }
                    _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
                }
            } finally {
                _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
                _isTestingNpuSections.value = false
            }
        }
    }

    fun clearNpuAbiLogs() {
        MediaTekNpuProbe.clearAbiLogs()
        _npuAbiLogs.value = emptyList()
    }

    fun dismissNpuCrashBanner() {
        MediaTekNpuProbe.clearNativeStep(getApplication())
        _npuProbeReport.update { it.copy(previousCrashStep = null) }
    }

    fun clearNpuCache() {
        cancelInference()
        stopChat()
        stopCharacterChat()
        viewModelScope.launch {
            runner.clearNpuCaches()
            _npuCacheSizeMb.value = runner.getNpuCacheSizeMb()
            refreshModelDiagnostics()
            refreshStorageBreakdown()
        }
    }

    fun applyNpuBackend() {
        updateTuning { current ->
            HybridOptimizer.resolveNpuConfig(current).copy(
                presetName = "NPU 780 (MT6897)"
            )
        }
    }

    fun runNpuBenchmarkNow() {
        applyNpuBackend()
        _arenaRunMode.value = ArenaRunMode.SINGLE
        startBenchmark()
    }

    fun setUserPersonaName(name: String) {
        val clean = name.trim().ifEmpty { "User" }
        _userPersonaName.value = clean
        settingsStore.saveUserPersonaName(clean)
    }

    fun setUserPersona(name: String, description: String) {
        val cleanName = name.trim().ifEmpty { "User" }
        val cleanDesc = description.trim()
        _userPersonaName.value = cleanName
        _userPersonaDescription.value = cleanDesc
        settingsStore.saveUserPersonaName(cleanName)
        settingsStore.saveUserPersonaDescription(cleanDesc)
    }

    fun updateServerConfig(transform: (LocalServerConfig) -> LocalServerConfig) {
        container.serverConfig.update(transform)
        settingsStore.saveServerConfig(container.serverConfig.value)
        container.apiServerManager.refreshNetworkUrls(container.serverConfig.value.port)
    }

    fun startLocalServer() {
        val app = getApplication<Application>()
        val intent = Intent(app, LocalServerService::class.java)
        ContextCompat.startForegroundService(app, intent)
    }

    fun stopLocalServer() {
        val app = getApplication<Application>()
        app.stopService(Intent(app, LocalServerService::class.java))
        viewModelScope.launch {
            container.apiServerManager.stop()
        }
    }

    fun clearServerLogs() {
        container.apiServerManager.clearLogs()
    }

    fun refreshModelDiagnostics(modelPath: String? = (_modelState.value as? ModelImportState.Ready)?.localPath) {
        if (modelPath == null) {
            _modelDiagnostics.value = null
            return
        }
        viewModelScope.launch {
            val diag = runner.inspectModel(modelPath)
            _modelDiagnostics.value = diag
            refreshStaticCandidatesIfIdle(diag.hasSpeculativeSupport)
        }
    }

    fun refreshTelemetry() {
        _hardwareSnapshot.value = HardwareTelemetryProbe.capture(getApplication())
        refreshNpuProbe()
        refreshStorageBreakdown()
    }

    fun setArenaRunMode(mode: ArenaRunMode) {
        _arenaRunMode.value = mode
    }

    fun setPromptText(text: String) {
        _promptText.value = text
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun updateTuning(transform: (TuningConfig) -> TuningConfig) {
        _tuningConfig.update(transform)
        settingsStore.saveTuningConfig(_tuningConfig.value)
    }

    fun applyPreset(preset: TuningPreset) {
        val backend = runCatching { BackendMode.valueOf(preset.preferredBackend) }
            .getOrDefault(BackendMode.HYBRID)
        updateTuning { current ->
            current.copy(
                presetName = preset.name,
                preferredBackend = backend,
                cpuThreads = preset.cpuThreads,
                maxContextTokens = preset.maxContextTokens,
                enableDiskCache = preset.enableDiskCache,
                enableSlidingWindowOpt = preset.enableSlidingWindowOpt,
                speculativeMode = if (preset.enableMtpProjection) SpeculativeMode.ADAPTIVE else SpeculativeMode.OFF,
                temperature = preset.temperature,
                topK = preset.topK,
                topP = preset.topP
            )
        }
    }

    fun saveCurrentAsPreset(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val cfg = _tuningConfig.value
        viewModelScope.launch {
            repository.savePreset(
                TuningPreset(
                    name = trimmed,
                    preferredBackend = cfg.preferredBackend.name,
                    cpuThreads = cfg.cpuThreads,
                    maxContextTokens = cfg.maxContextTokens,
                    enableDiskCache = cfg.enableDiskCache,
                    enableSlidingWindowOpt = cfg.enableSlidingWindowOpt,
                    enableMtpProjection = cfg.speculativeMode != SpeculativeMode.OFF,
                    temperature = cfg.temperature,
                    topK = cfg.topK,
                    topP = cfg.topP,
                    notes = "Custom preset • ${cfg.cpuThreads}T • ${cfg.activationType.label} • MTP ${cfg.speculativeMode.label}",
                    isBuiltIn = false
                )
            )
            updateTuning { it.copy(presetName = trimmed) }
        }
    }

    fun importModel(uri: Uri) {
        cancelInference()
        stopChat()
        activePreloadJob?.cancel()
        viewModelScope.launch {
            runner.closeChatSession()
            _isEngineWarm.value = runner.isEngineWarm()
        }
        activeImportJob?.cancel()
        activeImportJob = viewModelScope.launch {
            _modelState.value = ModelImportState.Importing("Reading document…", 0L, -1L)
            try {
                val info = runner.importModelFromUri(uri) { name, copied, total ->
                    _modelState.value = ModelImportState.Importing(name, copied, total)
                }
                _modelState.value = ModelImportState.Ready(
                    fileName = info.fileName,
                    localPath = info.localPath,
                    sizeBytes = info.sizeBytes
                )
                refreshModelDiagnostics(info.localPath)
                refreshStorageBreakdown()
                preloadActiveChatEngineIfIdle()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _modelState.value = ModelImportState.Error(
                    e.localizedMessage ?: "Failed to import .litertlm file."
                )
            }
        }
    }

    fun startBenchmark() {
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        val prompt = _promptText.value.trim()
        if (prompt.isEmpty()) return

        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        val config = _tuningConfig.value
        val targets = if (_arenaRunMode.value == ArenaRunMode.RACE_ALL_THREE) {
            listOf(BackendMode.CPU, BackendMode.GPU, BackendMode.HYBRID)
        } else {
            listOf(config.preferredBackend)
        }

        // Reset only the targeted slots
        _raceSlots.update { map ->
            map.toMutableMap().apply {
                targets.forEach { mode ->
                    put(mode, RaceSlotState(mode = mode, phase = SlotRunPhase.IDLE))
                }
            }
        }

        _isRunning.value = true
        _arenaLiveStats.value = LiveTokenStats(
            promptTokens = AlternativeSwipeCodec.estimateTokens(prompt)
        )
        activeInferenceJob = viewModelScope.launch {
            try {
                for (mode in targets) {
                    refreshTelemetry()
                    val promptEst = AlternativeSwipeCodec.estimateTokens(prompt)
                    _arenaLiveStats.update {
                        it.copy(
                            liveDecodeTps = null,
                            lastGeneratedTokens = 0,
                            promptTokens = promptEst,
                            achievedBandwidthGbps = null
                        )
                    }
                    try {
                        val result = runner.runSingleBackend(
                            modelPath = ready.localPath,
                            mode = mode,
                            prompt = prompt,
                            config = config
                        ) { progress ->
                            val liveBw = progress.liveDecodeTps?.takeIf { it > 0.0 }?.let { tps ->
                                BandwidthMetrics.analyze(
                                    decodeTps = tps,
                                    contextTokensUsed = promptEst + progress.generatedTokens,
                                    config = config
                                ).achievedGbps
                            }
                            _raceSlots.update { current ->
                                current.toMutableMap().apply {
                                    val prev = current[mode] ?: RaceSlotState(mode)
                                    put(
                                        mode,
                                        prev.copy(
                                            phase = progress.phase,
                                            streamedText = progress.textSoFar.ifEmpty { prev.streamedText },
                                            generatedTokens = progress.generatedTokens.coerceAtLeast(prev.generatedTokens),
                                            liveDecodeTps = progress.liveDecodeTps ?: prev.liveDecodeTps,
                                            achievedBandwidthGbps = liveBw ?: prev.achievedBandwidthGbps,
                                            loadTimeMs = progress.loadTimeMs ?: prev.loadTimeMs,
                                            ttftMs = progress.ttftMs ?: prev.ttftMs,
                                            handoffMs = progress.handoffMs ?: prev.handoffMs
                                        )
                                    )
                                }
                            }
                            _arenaLiveStats.update { prev ->
                                prev.copy(
                                    liveDecodeTps = progress.liveDecodeTps ?: prev.liveDecodeTps,
                                    lastGeneratedTokens = progress.generatedTokens.coerceAtLeast(prev.lastGeneratedTokens),
                                    lastTtftMs = progress.ttftMs ?: prev.lastTtftMs,
                                    achievedBandwidthGbps = liveBw ?: prev.achievedBandwidthGbps
                                )
                            }
                        }

                        applyCompletedResult(mode, result)
                        persistResult(ready, config, result)
                    } catch (e: CancellationException) {
                        _raceSlots.update { current ->
                            current.toMutableMap().apply {
                                val prev = current[mode] ?: RaceSlotState(mode)
                                put(mode, prev.copy(phase = SlotRunPhase.CANCELLED))
                            }
                        }
                        throw e
                    } catch (e: Exception) {
                        _raceSlots.update { current ->
                            current.toMutableMap().apply {
                                val prev = current[mode] ?: RaceSlotState(mode)
                                put(
                                    mode,
                                    prev.copy(
                                        phase = SlotRunPhase.ERROR,
                                        errorMessage = e.localizedMessage ?: "Backend execution failed."
                                    )
                                )
                            }
                        }
                    }
                }
            } finally {
                _isRunning.value = false
                refreshTelemetry()
                _npuAbiLogs.value = MediaTekNpuProbe.getAbiLogs()
            }
        }
    }

    fun cancelInference() {
        activeInferenceJob?.cancel()
        activeInferenceJob = null
        _isRunning.value = false
    }

    fun deleteRun(id: Long) {
        viewModelScope.launch { repository.deleteRun(id) }
    }

    fun clearAllRuns() {
        viewModelScope.launch { repository.clearAllRuns() }
    }

    fun setBenchmarkPrefillTokens(tokens: Int) {
        updateTuning { it.copy(benchmarkPrefillTokens = tokens) }
        refreshStaticCandidatesIfIdle()
    }

    fun clearGpuShaderCache() {
        stopGpuAutoTune()
        stopChat()
        stopCharacterChat()
        viewModelScope.launch {
            runner.clearGpuCaches()
            refreshModelDiagnostics()
            refreshStorageBreakdown()
        }
    }

    fun applyGpuCandidate(candidate: GpuTuneCandidate) {
        updateTuning { current ->
            current.copy(
                presetName = "GPU: ${candidate.label}",
                preferredBackend = BackendMode.GPU,
                gpuUseIrModel = candidate.gpuUseIrModel,
                activationType = candidate.activationType,
                gpuActivationType = candidate.activationType,
                speculativeMode = candidate.speculativeMode,
                filterKvChannels = candidate.filterKvChannels,
                maxContextTokens = candidate.maxContextTokens,
                boostWorkerPriority = true
            )
        }
    }

    fun applyHybridWinnerPreset() {
        updateTuning { current -> HybridOptimizer.applyHybridWinnerPreset(current) }
    }

    private fun captureBandwidthBackupIfNeeded() {
        if (_preBandwidthBackup.value == null) {
            _preBandwidthBackup.value = _tuningConfig.value
        }
    }

    fun toggleKvCloneCheckpoint() {
        captureBandwidthBackupIfNeeded()
        updateTuning { it.copy(enableKvCloneCheckpoint = !it.enableKvCloneCheckpoint) }
    }

    fun toggleL3TopKGuard() {
        captureBandwidthBackupIfNeeded()
        updateTuning { it.copy(enableL3TopKGuard = !it.enableL3TopKGuard) }
    }

    fun applyBandwidthMaxPreset() {
        captureBandwidthBackupIfNeeded()
        val hasSpec = _modelDiagnostics.value?.hasSpeculativeSupport ?: false
        updateTuning { current -> HybridOptimizer.applyBandwidthMaxPreset(current, hasSpec) }
    }

    fun undoBandwidthOptimization() {
        val backup = _preBandwidthBackup.value
        updateTuning { current -> HybridOptimizer.revertBandwidthOptimization(current, backup) }
        _preBandwidthBackup.value = null
    }

    fun applyRoleplayBoostSettings(settings: RoleplayBoostSettings) {
        updateTuning { current ->
            current.copy(
                rpBoostEnabled = settings.enabled,
                rpBoostStyle = settings.style,
                rpSceneGroundingEnabled = settings.sceneGrounding,
                rpAntiSlopEnabled = settings.antiSlop,
                rpCreativeSamplerEnabled = settings.creativeSampler,
                rpInitiativeEnabled = settings.initiative,
                rpNsfwEnabled = settings.nsfw,
                rpDynamicEnabled = settings.dynamic
            )
        }
    }

    fun stopGpuAutoTune() {
        activeGpuTuneJob?.cancel()
        activeGpuTuneJob = null
        _gpuAutoTuneState.update { state ->
            if (!state.isRunning) state
            else state.copy(
                isRunning = false,
                progressLabel = "Stopped",
                candidates = state.candidates.map {
                    if (it.status == GpuTuneStatus.RUNNING) it.copy(status = GpuTuneStatus.SKIPPED) else it
                }
            )
        }
    }

    fun startGpuAutoTune() {
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        cancelInference()
        stopCpuAutoTune()
        stopChat()
        stopGpuAutoTune()

        val baseConfig = _tuningConfig.value
        val prefillTokens = baseConfig.benchmarkPrefillTokens
        val decodeTokens = baseConfig.benchmarkDecodeTokens
        val hasSpec = _modelDiagnostics.value?.hasSpeculativeSupport ?: false
        val initialCandidates = runner.buildGpuTuneCandidates(
            baseConfig = baseConfig,
            prefillTokens = prefillTokens,
            decodeTokens = decodeTokens,
            hasSpeculativeSupport = hasSpec
        )

        _gpuAutoTuneState.value = GpuAutoTuneState(
            isRunning = true,
            progressLabel = "Preparing OpenCL sweep (${prefillTokens}p / ${decodeTokens}d)…",
            completedCount = 0,
            totalCount = initialCandidates.size,
            prefillTokensUsed = prefillTokens,
            candidates = initialCandidates
        )

        activeGpuTuneJob = viewModelScope.launch {
            try {
                val results = initialCandidates.toMutableList()
                for (index in results.indices) {
                    val cand = results[index]
                    results[index] = cand.copy(status = GpuTuneStatus.RUNNING)
                    _gpuAutoTuneState.update {
                        it.copy(
                            progressLabel = "Testing ${cand.label} (${index + 1}/${results.size})…",
                            candidates = results.toList()
                        )
                    }
                    refreshTelemetry()
                    try {
                        val res = runner.runSingleGpuCandidate(
                            modelPath = ready.localPath,
                            candidate = cand,
                            baseConfig = baseConfig,
                            prefillTokens = prefillTokens,
                            decodeTokens = decodeTokens
                        )
                        val updated = cand.copy(
                            status = GpuTuneStatus.DONE,
                            prefillTps = res.prefillTps,
                            decodeTps = res.decodeTps,
                            ttftMs = res.ttftMs,
                            initMs = res.loadTimeMs,
                            ramDeltaMb = res.ramDeltaMb,
                            tempDeltaC = res.tempEndC - res.tempStartC,
                            marksSummary = res.nativeMarksSummary,
                            isNativeBenchmark = res.isNativeBenchmark
                        )
                        results[index] = updated
                        persistResult(
                            ready,
                            baseConfig.copy(
                                gpuUseIrModel = cand.gpuUseIrModel,
                                activationType = cand.activationType,
                                speculativeMode = cand.speculativeMode,
                                filterKvChannels = cand.filterKvChannels,
                                maxContextTokens = cand.maxContextTokens
                            ),
                            res
                        )
                    } catch (e: CancellationException) {
                        results[index] = cand.copy(status = GpuTuneStatus.SKIPPED)
                        throw e
                    } catch (e: Exception) {
                        results[index] = cand.copy(
                            status = GpuTuneStatus.ERROR,
                            errorMessage = e.localizedMessage ?: "GPU candidate failed"
                        )
                    }

                    val bestPrefill = results
                        .filter { it.status == GpuTuneStatus.DONE && (it.prefillTps ?: 0.0) > 0.0 }
                        .maxByOrNull { it.prefillTps ?: 0.0 }?.id
                    val bestDecode = results
                        .filter { it.status == GpuTuneStatus.DONE && (it.decodeTps ?: 0.0) > 0.0 }
                        .maxByOrNull { it.decodeTps ?: 0.0 }?.id

                    _gpuAutoTuneState.update {
                        it.copy(
                            completedCount = index + 1,
                            candidates = results.toList(),
                            bestPrefillId = bestPrefill,
                            bestDecodeId = bestDecode
                        )
                    }
                }
                _gpuAutoTuneState.update {
                    it.copy(
                        isRunning = false,
                        progressLabel = "Sweep complete • tap Apply on the winning config"
                    )
                }
            } finally {
                _gpuAutoTuneState.update { it.copy(isRunning = false) }
                refreshModelDiagnostics(ready.localPath)
                refreshTelemetry()
            }
        }
    }

    fun applyPoco20Preset() {
        updateTuning { current ->
            current.copy(
                presetName = "Poco X6 Pro 3T YNN",
                preferredBackend = BackendMode.CPU,
                cpuThreads = 3,
                enableYnnpack = true,
                enableDiskCache = true,
                boostWorkerPriority = true,
                pinBigCoresOnly = true,
                cpuAffinityMask = "0xf0",
                useRawSessionPath = true,
                filterKvChannels = true,
                activationType = EngineActivationType.AUTO,
                cpuActivationType = EngineActivationType.AUTO,
                maxContextTokens = 2048
            )
        }
    }

    fun clearCpuShaderCache() {
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()
        viewModelScope.launch {
            runner.clearCpuCaches()
            _cpuAutoTuneState.update { it.copy(cpuCacheSizeMb = runner.getCpuCacheSizeMb()) }
            refreshModelDiagnostics()
            refreshStorageBreakdown()
        }
    }

    fun applyCpuCandidate(candidate: CpuTuneCandidate) {
        updateTuning { current ->
            current.copy(
                presetName = "CPU: ${candidate.label}",
                preferredBackend = BackendMode.CPU,
                cpuThreads = candidate.cpuThreads,
                enableYnnpack = candidate.enableYnnpack,
                activationType = candidate.activationType,
                cpuActivationType = candidate.activationType,
                speculativeMode = candidate.speculativeMode,
                filterKvChannels = candidate.filterKvChannels,
                maxContextTokens = candidate.maxContextTokens,
                cpuAffinityMask = candidate.affinityMask,
                pinBigCoresOnly = true,
                boostWorkerPriority = true,
                enableDiskCache = true
            )
        }
    }

    fun stopCpuAutoTune() {
        activeCpuTuneJob?.cancel()
        activeCpuTuneJob = null
        _cpuAutoTuneState.update { state ->
            if (!state.isRunning) state
            else state.copy(
                isRunning = false,
                progressLabel = "Stopped",
                candidates = state.candidates.map {
                    if (it.status == GpuTuneStatus.RUNNING) it.copy(status = GpuTuneStatus.SKIPPED) else it
                }
            )
        }
    }

    fun startCpuAutoTune() {
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        cancelInference()
        stopGpuAutoTune()
        stopChat()
        stopCpuAutoTune()

        val baseConfig = _tuningConfig.value
        val prefillTokens = 256
        val decodeTokens = baseConfig.benchmarkDecodeTokens.coerceAtLeast(128)
        val hasSpec = _modelDiagnostics.value?.hasSpeculativeSupport ?: false
        val initialCandidates = runner.buildCpuTuneCandidates(
            baseConfig = baseConfig,
            prefillTokens = prefillTokens,
            decodeTokens = decodeTokens,
            hasSpeculativeSupport = hasSpec
        )

        _cpuAutoTuneState.value = CpuAutoTuneState(
            isRunning = true,
            progressLabel = "Starting Dimensity 8300-Ultra CPU sweep (${prefillTokens}p / ${decodeTokens}d)…",
            completedCount = 0,
            totalCount = initialCandidates.size,
            prefillTokensUsed = prefillTokens,
            decodeTokensUsed = decodeTokens,
            cpuCacheSizeMb = runner.getCpuCacheSizeMb(),
            lastAffinityStatus = "Probing…",
            candidates = initialCandidates
        )

        activeCpuTuneJob = viewModelScope.launch {
            try {
                val results = initialCandidates.toMutableList()
                for (index in results.indices) {
                    val cand = results[index]
                    results[index] = cand.copy(status = GpuTuneStatus.RUNNING)
                    _cpuAutoTuneState.update {
                        it.copy(
                            progressLabel = "Testing ${cand.label} (${index + 1}/${results.size})…",
                            candidates = results.toList()
                        )
                    }
                    refreshTelemetry()
                    try {
                        val runOut = runner.runSingleCpuCandidate(
                            modelPath = ready.localPath,
                            candidate = cand,
                            baseConfig = baseConfig,
                            prefillTokens = prefillTokens,
                            decodeTokens = decodeTokens,
                            pinBigCores = baseConfig.pinBigCoresOnly
                        )
                        val res = runOut.inference
                        results[index] = cand.copy(
                            status = GpuTuneStatus.DONE,
                            prefillTps = res.prefillTps,
                            decodeTps = res.decodeTps,
                            ttftMs = res.ttftMs,
                            initMs = res.loadTimeMs,
                            bigCoreAvgMhz = runOut.bigCoreAvgMhz,
                            affinityResult = runOut.affinityResult,
                            tempDeltaC = res.tempEndC - res.tempStartC,
                            marksSummary = res.nativeMarksSummary
                        )
                        _cpuAutoTuneState.update {
                            it.copy(lastAffinityStatus = runOut.affinityResult)
                        }
                        persistResult(
                            ready,
                            baseConfig.copy(
                                cpuThreads = cand.cpuThreads,
                                enableYnnpack = cand.enableYnnpack,
                                activationType = cand.activationType,
                                speculativeMode = cand.speculativeMode,
                                filterKvChannels = cand.filterKvChannels,
                                maxContextTokens = cand.maxContextTokens
                            ),
                            res
                        )
                    } catch (e: CancellationException) {
                        results[index] = cand.copy(status = GpuTuneStatus.SKIPPED)
                        throw e
                    } catch (e: Exception) {
                        results[index] = cand.copy(
                            status = GpuTuneStatus.ERROR,
                            errorMessage = e.localizedMessage ?: "CPU candidate failed"
                        )
                    }

                    val bestDecode = results
                        .filter { it.status == GpuTuneStatus.DONE && (it.decodeTps ?: 0.0) > 0.0 }
                        .maxByOrNull { it.decodeTps ?: 0.0 }?.id
                    val bestPrefill = results
                        .filter { it.status == GpuTuneStatus.DONE && (it.prefillTps ?: 0.0) > 0.0 }
                        .maxByOrNull { it.prefillTps ?: 0.0 }?.id

                    _cpuAutoTuneState.update {
                        it.copy(
                            completedCount = index + 1,
                            candidates = results.toList(),
                            bestDecodeId = bestDecode,
                            bestPrefillId = bestPrefill,
                            cpuCacheSizeMb = runner.getCpuCacheSizeMb()
                        )
                    }
                }
                val topDecode = results.maxOfOrNull { it.decodeTps ?: 0.0 } ?: 0.0
                _cpuAutoTuneState.update {
                    it.copy(
                        isRunning = false,
                        progressLabel = if (topDecode >= 20.0) {
                            "20+ t/s wall broken (${String.format("%.1f", topDecode)} t/s)! Tap Apply."
                        } else {
                            "Sweep complete (best ${String.format("%.1f", topDecode)} t/s) • tap Apply."
                        }
                    )
                }
            } finally {
                _cpuAutoTuneState.update {
                    it.copy(
                        isRunning = false,
                        cpuCacheSizeMb = runner.getCpuCacheSizeMb()
                    )
                }
                refreshTelemetry()
            }
        }
    }

    fun setChatDraft(text: String) {
        _chatDraft.value = text
    }

    fun setChatBackend(mode: BackendMode) {
        val previous = _chatBackend.value
        if (previous == mode) return
        val sharesEngine = canShareWarmEngine(previous, mode)
        stopChat()
        stopCharacterChat()
        _chatBackend.value = mode
        settingsStore.saveChatBackend(mode)
        if (!sharesEngine) {
            viewModelScope.launch {
                runner.closeChatSession()
                _isEngineWarm.value = runner.isEngineWarm()
                preloadActiveChatEngineIfIdle()
            }
        } else {
            _isEngineWarm.value = runner.isEngineWarm()
            preloadActiveChatEngineIfIdle()
        }
    }

    private suspend fun loadAiSessionMessages(sessionId: String) {
        val entities = repository.getAiChatMessages(sessionId)
        val mapped = entities.map { e ->
            val mode = e.backendMode?.let { runCatching { BackendMode.valueOf(it) }.getOrNull() }
            ChatMessage(
                id = e.id,
                role = if (e.role == "user") ChatRole.USER else ChatRole.ASSISTANT,
                text = e.content,
                isStreaming = false,
                backendMode = mode,
                decodeTps = e.decodeTps,
                prefillTps = e.prefillTps,
                ttftMs = e.ttftMs,
                tokenCount = e.tokenCount,
                isError = e.isError,
                alternatives = e.alternativesList,
                activeAlternativeIndex = e.safeActiveIndex,
                alternativeMetrics = e.alternativesMetrics,
                sources = e.sourcesList,
                thinkingText = e.thinkingText,
                attachments = e.attachmentsList
            )
        }
        nextChatId = (entities.maxOfOrNull { it.id } ?: 0L) + 1L
        _chatMessages.value = mapped
    }

    private suspend fun ensureActiveAiSession(initialTitle: String = "New Chat"): String {
        val existingId = _activeAiSessionId.value
        if (existingId != null && repository.getAiChatSessionById(existingId) != null) {
            return existingId
        }
        val newId = "ai_${UUID.randomUUID().toString().take(12)}"
        val now = System.currentTimeMillis()
        repository.saveAiChatSession(
            AiChatSessionEntity(
                id = newId,
                title = initialTitle,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        _activeAiSessionId.value = newId
        settingsStore.saveActiveAiChatSessionId(newId)
        return newId
    }

    fun selectAiChatSession(sessionId: String) {
        stopChat()
        _activeAiSessionId.value = sessionId
        settingsStore.saveActiveAiChatSessionId(sessionId)
        _chatPendingAttachments.value = emptyList()
        _chatLiveStats.value = LiveTokenStats()
        viewModelScope.launch {
            loadAiSessionMessages(sessionId)
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    fun renameAiChatSession(sessionId: String, title: String) {
        viewModelScope.launch {
            repository.renameAiChatSession(sessionId, title)
        }
    }

    fun deleteAiChatSession(sessionId: String) {
        val wasActive = _activeAiSessionId.value == sessionId
        if (wasActive) stopChat()
        viewModelScope.launch {
            repository.deleteAiChatSession(sessionId)
            if (wasActive) {
                _activeAiSessionId.value = null
                settingsStore.saveActiveAiChatSessionId(null)
                _chatMessages.value = emptyList()
                _chatLiveStats.value = LiveTokenStats()
                runner.resetConversationOnly()
                _isEngineWarm.value = runner.isEngineWarm()
            }
        }
    }

    fun startNewChat() {
        stopChat()
        _activeAiSessionId.value = null
        settingsStore.saveActiveAiChatSessionId(null)
        _chatMessages.value = emptyList()
        _chatPendingAttachments.value = emptyList()
        _chatLiveStats.value = LiveTokenStats()
        viewModelScope.launch {
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    fun stopChat() {
        activeChatJob?.cancel()
        activeChatJob = null
        _isChatStreaming.value = false
        _chatLoadingEngine.value = false
        _chatLiveStats.update { it.copy(liveDecodeTps = null) }
        _chatMessages.update { list ->
            list.map { msg -> if (msg.isStreaming) msg.copy(isStreaming = false) else msg }
        }
    }

    fun cycleAssistantAlternative(messageId: Long, delta: Int) {
        if (_isChatStreaming.value) return
        var updatedMsg: ChatMessage? = null
        _chatMessages.update { list ->
            list.map { msg ->
                if (msg.id != messageId) msg
                else {
                    val alts = msg.safeAlternatives
                    if (alts.size <= 1) msg
                    else {
                        val nextIdx = (msg.safeActiveIndex + delta).coerceIn(0, alts.lastIndex)
                        val meta = msg.alternativeMetrics.getOrNull(nextIdx)
                        val mode = meta?.backendMode?.let { runCatching { BackendMode.valueOf(it) }.getOrNull() } ?: msg.backendMode
                        msg.copy(
                            text = alts[nextIdx],
                            activeAlternativeIndex = nextIdx,
                            backendMode = mode,
                            decodeTps = meta?.decodeTps ?: msg.decodeTps,
                            prefillTps = meta?.prefillTps ?: msg.prefillTps,
                            ttftMs = meta?.ttftMs ?: msg.ttftMs,
                            tokenCount = meta?.tokenCount ?: AlternativeSwipeCodec.estimateTokens(alts[nextIdx])
                        ).also { updatedMsg = it }
                    }
                }
            }
        }
        updatedMsg?.let { m ->
            viewModelScope.launch {
                if (repository.getAiChatMessageById(m.id) != null) {
                    repository.updateAiChatMessageFull(
                        id = m.id,
                        content = m.text,
                        backendMode = m.backendMode?.name,
                        decodeTps = m.decodeTps,
                        prefillTps = m.prefillTps,
                        ttftMs = m.ttftMs,
                        tokenCount = m.tokenCount,
                        isError = m.isError,
                        alternatives = m.safeAlternatives,
                        activeIndex = m.safeActiveIndex,
                        metrics = m.alternativeMetrics,
                        sources = m.sources
                    )
                }
            }
        }
    }

    fun regenerateLastAssistantReply() {
        if (_isChatStreaming.value) return
        val current = _chatMessages.value
        val lastUserIdx = current.indexOfLast { it.role == ChatRole.USER }
        if (lastUserIdx < 0) return
        val lastUserMsg = current[lastUserIdx]
        val prompt = lastUserMsg.text
        val lastMsg = current.lastOrNull()
        val sessionId = _activeAiSessionId.value ?: return
        if (lastMsg != null && lastMsg.role == ChatRole.ASSISTANT && !lastMsg.isError) {
            val priorHistory = current.take(lastUserIdx)
                .filter { !it.isError && it.text.isNotBlank() && !it.isStreaming }
                .map { (if (it.role == ChatRole.ASSISTANT) "assistant" else "user") to it.text }
            streamAssistantTurn(
                sessionId = sessionId,
                prompt = prompt,
                priorHistory = priorHistory,
                targetAssistantId = lastMsg.id,
                appendAlternative = true,
                attachments = lastUserMsg.attachments
            )
        } else {
            sendChatMessage(overrideText = prompt)
        }
    }

    fun sendChatMessage(overrideText: String? = null) {
        val text = (overrideText ?: _chatDraft.value).trim()
        val pending = if (overrideText == null) _chatPendingAttachments.value else emptyList()
        if ((text.isEmpty() && pending.isEmpty()) || _isChatStreaming.value) return
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        if (overrideText == null) {
            _chatDraft.value = ""
            _chatPendingAttachments.value = emptyList()
        }

        val backend = _chatBackend.value
        val priorHistory = _chatMessages.value
            .filter { !it.isError && it.text.isNotBlank() && !it.isStreaming }
            .map { (if (it.role == ChatRole.ASSISTANT) "assistant" else "user") to it.text }

        _isChatStreaming.value = true
        activeChatJob = viewModelScope.launch {
            val titleSource = text.ifBlank { AttachmentCodec.compactSummaryTag(pending) }
            val sessionId = ensureActiveAiSession(initialTitle = WebSourceCodec.autoTitleFromPrompt(titleSource))
            val isFirstTurn = priorHistory.isEmpty()
            if (isFirstTurn) {
                repository.renameAiChatSession(sessionId, WebSourceCodec.autoTitleFromPrompt(titleSource))
            }
            val userTokCount = AlternativeSwipeCodec.estimateTokens(titleSource)
            val userDbId = repository.addAiChatMessage(
                AiChatMessageEntity(
                    sessionId = sessionId,
                    role = "user",
                    content = text,
                    tokenCount = userTokCount,
                    attachmentsJson = AttachmentCodec.encode(pending)
                )
            )
            val assistantDbId = repository.addAiChatMessage(
                AiChatMessageEntity(
                    sessionId = sessionId,
                    role = "assistant",
                    content = "",
                    backendMode = backend.name,
                    alternativesJson = AlternativeSwipeCodec.encodeAlternatives(listOf("")),
                    activeAlternativeIndex = 0
                )
            )
            repository.touchAiChatSession(sessionId)

            val userMsg = ChatMessage(
                id = userDbId,
                role = ChatRole.USER,
                text = text,
                tokenCount = userTokCount,
                attachments = pending
            )
            val assistantMsg = ChatMessage(
                id = assistantDbId,
                role = ChatRole.ASSISTANT,
                text = "",
                isStreaming = true,
                backendMode = backend,
                alternatives = listOf(""),
                activeAlternativeIndex = 0,
                statusNote = if (_webSearchEnabled.value && text.isNotBlank()) "Searching web…" else null
            )
            _chatMessages.update { it + userMsg + assistantMsg }

            executeAssistantTurnSuspend(
                sessionId = sessionId,
                prompt = text,
                priorHistory = priorHistory,
                targetAssistantId = assistantDbId,
                appendAlternative = false,
                ready = ready,
                attachments = pending
            )
        }
    }

    private fun streamAssistantTurn(
        sessionId: String,
        prompt: String,
        priorHistory: List<Pair<String, String>>,
        targetAssistantId: Long,
        appendAlternative: Boolean,
        attachments: List<ChatAttachment> = emptyList(),
        readyModel: ModelImportState.Ready? = _modelState.value as? ModelImportState.Ready
    ) {
        val ready = readyModel ?: return
        _isChatStreaming.value = true
        activeChatJob = viewModelScope.launch {
            executeAssistantTurnSuspend(
                sessionId = sessionId,
                prompt = prompt,
                priorHistory = priorHistory,
                targetAssistantId = targetAssistantId,
                appendAlternative = appendAlternative,
                ready = ready,
                attachments = attachments
            )
        }
    }

    private suspend fun executeAssistantTurnSuspend(
        sessionId: String,
        prompt: String,
        priorHistory: List<Pair<String, String>>,
        targetAssistantId: Long,
        appendAlternative: Boolean,
        ready: ModelImportState.Ready,
        attachments: List<ChatAttachment> = emptyList()
    ) {
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopCharacterChat()

        val backend = _chatBackend.value
        val config = _tuningConfig.value
        val useWebSearch = _webSearchEnabled.value && prompt.isNotBlank()
        val useFrontierMode = _frontierModeEnabled.value

        val existingAlts: List<String>
        val existingMeta: List<SwipeMetric>
        val activeIndex: Int
        if (appendAlternative) {
            val target = _chatMessages.value.firstOrNull { it.id == targetAssistantId } ?: run {
                _isChatStreaming.value = false
                return
            }
            existingAlts = target.safeAlternatives + ""
            existingMeta = target.alternativeMetrics.toMutableList().apply {
                while (size < existingAlts.size - 1) add(SwipeMetric())
                add(SwipeMetric(backendMode = backend.name))
            }
            activeIndex = existingAlts.lastIndex
            _chatMessages.update { list ->
                list.map { m ->
                    if (m.id == targetAssistantId) {
                        m.copy(
                            text = "",
                            isStreaming = true,
                            isError = false,
                            backendMode = backend,
                            alternatives = existingAlts,
                            activeAlternativeIndex = activeIndex,
                            alternativeMetrics = existingMeta,
                            statusNote = if (useWebSearch) "Searching web…" else null
                        )
                    } else m
                }
            }
        } else {
            existingAlts = listOf("")
            existingMeta = listOf(SwipeMetric(backendMode = backend.name))
            activeIndex = 0
        }

        _chatLoadingEngine.value = false
        _chatLiveStats.update { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

        var latestText = ""
        var latestThinking = ""
        var latestDecode: Double? = null
        var latestPrefill: Double? = null
        var latestTtft: Long? = null
        var latestTokCount: Int? = null
        var sources = emptyList<com.example.model.WebSourceRef>()
        var evidencePrefix: String? = null
        var statusNote: String? = null

        try {
            if (useWebSearch) {
                val searchCfg = _searchSmartSettings.value
                val targetBudget = searchCfg.safeTokenBudget
                val rawBudget = searchCfg.effectiveRawPoolBudget
                val resolvedQuery = MicroWebSearch.resolveFollowUpQuery(prompt, priorHistory)
                val bundle = MicroWebSearch.search(
                    rawPrompt = resolvedQuery,
                    tokenBudget = rawBudget,
                    deepPageFetch = searchCfg.deepPageFetchEnabled,
                    useReaderFallback = searchCfg.readerFallbackEnabled
                )
                val combinedDiagnostics = bundle.diagnostics
                if (bundle.hasEvidence) {
                    sources = bundle.sources
                    var finalBlock = bundle.contextBlock
                    var finalTokens = bundle.estimatedTokens
                    var condensedNote: String? = null

                    val condenseThreshold = (targetBudget * 1.15f).toInt()
                    if (searchCfg.smartCondenseEnabled && bundle.estimatedTokens > condenseThreshold) {
                        _chatMessages.update { list ->
                            list.map { m ->
                                if (m.id == targetAssistantId) {
                                    m.copy(sources = sources, statusNote = "Condensing ${bundle.estimatedTokens}t web pool…")
                                } else m
                            }
                        }
                        val condensedRaw = runCatching {
                            runner.condenseTextWithModel(
                                modelPath = ready.localPath,
                                backendMode = backend,
                                config = config,
                                systemInstruction = ContextCondenser.buildWebCondenseSystemPrompt(targetBudget),
                                userContent = ContextCondenser.buildWebCondenseUserPrompt(
                                    userQuestion = prompt,
                                    todayLabel = bundle.todayLabel,
                                    rawEvidenceBlock = bundle.contextBlock,
                                    targetTokens = targetBudget
                                ),
                                maxOutputTokens = (targetBudget + 48).coerceIn(192, 1200),
                                temperature = 0.05f
                            )
                        }.getOrNull()
                        val validated = condensedRaw?.let { raw ->
                            ContextCondenser.finalizeCondensedWebEvidence(
                                rawModelOutput = raw,
                                query = bundle.query,
                                todayLabel = bundle.todayLabel,
                                sources = bundle.sources,
                                rawTokens = bundle.estimatedTokens
                            )
                        }
                        if (validated != null) {
                            finalBlock = validated
                            finalTokens = AlternativeSwipeCodec.estimateTokens(validated)
                            condensedNote = "Web • ${bundle.sources.size} src • ${bundle.estimatedTokens}→${finalTokens} tok"
                        } else {
                            // Graceful fallback: clip cleanly down to targetBudget without losing citations
                            val fallback = MicroWebSearch.distillHits(
                                query = resolvedQuery,
                                hits = bundle.sources.map { ref ->
                                    MicroWebSearch.RawSearchHit(
                                        title = ref.title,
                                        url = ref.url,
                                        snippet = ref.snippet
                                    )
                                },
                                tokenBudget = targetBudget
                            )
                            if (fallback.hasEvidence) {
                                sources = fallback.sources
                                finalBlock = fallback.contextBlock
                                finalTokens = fallback.estimatedTokens
                            }
                        }
                    }

                    if (combinedDiagnostics.isNotEmpty()) {
                        deepFetchDiagnosticsByMsgId[targetAssistantId] = combinedDiagnostics
                    }
                    evidencePrefix = finalBlock
                    val pageHint = when {
                        bundle.deepPagesAttempted > 0 && bundle.deepPagesFetched > 0 ->
                            " • ${bundle.deepPagesFetched}/${bundle.deepPagesAttempted} pages"
                        bundle.deepPagesAttempted > 0 ->
                            " • 0/${bundle.deepPagesAttempted} pages (headlines)"
                        else -> ""
                    }
                    statusNote = condensedNote?.let { "$it$pageHint" }
                        ?: "Web • ${sources.size} src$pageHint • $finalTokens tok"
                } else {
                    if (combinedDiagnostics.isNotEmpty()) {
                        deepFetchDiagnosticsByMsgId[targetAssistantId] = combinedDiagnostics
                    }
                    val reason = bundle.errorMessage?.takeIf { it.isNotBlank() } ?: "no results"
                    statusNote = "Web • $reason"
                }
                _chatMessages.update { list ->
                    list.map { m ->
                        if (m.id == targetAssistantId) {
                            m.copy(sources = sources, statusNote = statusNote)
                        } else m
                    }
                }
            }

            val turnPlan = FrontierPromptOptimizer.buildTurnPlan(
                prompt = prompt,
                hasWebEvidence = !evidencePrefix.isNullOrBlank(),
                frontierModeEnabled = useFrontierMode,
                baseConfig = config
            )
            if (statusNote == null && useFrontierMode && prompt.isNotBlank()) {
                statusNote = "Smart • ${FrontierPromptOptimizer.formatCompactIntentHint(turnPlan.intent)}"
                _chatMessages.update { list ->
                    list.map { m ->
                        if (m.id == targetAssistantId) m.copy(statusNote = statusNote) else m
                    }
                }
            }

            runner.sendChatMessage(
                modelPath = ready.localPath,
                backendMode = backend,
                prompt = prompt,
                config = config,
                ownerKey = "ai_chat_$sessionId",
                systemInstruction = turnPlan.systemInstruction,
                initialHistory = priorHistory,
                samplerOverride = turnPlan.samplerOverride,
                ephemeralPrefix = evidencePrefix,
                attachments = attachments
            ) { update ->
                _chatLoadingEngine.value = update.isLoadingEngine
                latestText = update.textSoFar
                if (update.thinkingSoFar.isNotBlank()) latestThinking = update.thinkingSoFar
                latestDecode = update.decodeTps ?: latestDecode
                latestPrefill = update.prefillTps ?: latestPrefill
                latestTtft = update.ttftMs ?: latestTtft
                val estGen = update.generatedTokens.takeIf { it > 0 }
                    ?: if (update.textSoFar.isEmpty()) 0 else AlternativeSwipeCodec.estimateTokens(update.textSoFar)
                latestTokCount = estGen.takeIf { it > 0 } ?: latestTokCount

                val nextCtxTokens = update.nativeContextTokens ?: update.promptTokens.coerceAtLeast(_chatLiveStats.value.promptTokens)
                val nextDecodeTps = update.decodeTps ?: _chatLiveStats.value.lastDecodeTps
                val bwGbps = nextDecodeTps?.takeIf { it > 0.0 }?.let { tps ->
                    BandwidthMetrics.analyze(
                        decodeTps = tps,
                        contextTokensUsed = nextCtxTokens,
                        config = config,
                        majorFaultDelta = update.majorFaultDelta,
                        swapMb = update.swapMb
                    ).achievedGbps
                }
                _chatLiveStats.value = LiveTokenStats(
                    liveDecodeTps = if (!update.done) update.decodeTps else null,
                    lastDecodeTps = nextDecodeTps,
                    lastGeneratedTokens = estGen,
                    lastTtftMs = update.ttftMs ?: _chatLiveStats.value.lastTtftMs,
                    promptTokens = nextCtxTokens,
                    shiftedTurnCount = update.shiftedTurnCount,
                    keptPrefixTokens = update.keptPrefixTokens,
                    didReuseShiftAnchor = update.didReuseShiftAnchor,
                    didCloneCheckpoint = update.didCloneCheckpoint,
                    achievedBandwidthGbps = bwGbps,
                    nativeContextTokens = update.nativeContextTokens ?: _chatLiveStats.value.nativeContextTokens,
                    majorFaultDelta = if (update.done) update.majorFaultDelta else _chatLiveStats.value.majorFaultDelta,
                    swapMb = if (update.done) update.swapMb else _chatLiveStats.value.swapMb
                )
                _chatMessages.update { list ->
                    list.map { msg ->
                        if (msg.id == targetAssistantId) {
                            val nextAlts = msg.safeAlternatives.toMutableList()
                            val safeIdx = activeIndex.coerceIn(0, nextAlts.lastIndex)
                            nextAlts[safeIdx] = update.textSoFar
                            val nextMeta = msg.alternativeMetrics.toMutableList().apply {
                                while (size < nextAlts.size) add(SwipeMetric())
                                this[safeIdx] = SwipeMetric(
                                    backendMode = backend.name,
                                    decodeTps = update.decodeTps ?: this[safeIdx].decodeTps,
                                    prefillTps = update.prefillTps ?: this[safeIdx].prefillTps,
                                    ttftMs = update.ttftMs ?: this[safeIdx].ttftMs,
                                    tokenCount = update.generatedTokens.takeIf { it > 0 } ?: this[safeIdx].tokenCount
                                )
                            }
                            msg.copy(
                                text = update.textSoFar,
                                isStreaming = !update.done,
                                decodeTps = update.decodeTps ?: msg.decodeTps,
                                prefillTps = update.prefillTps ?: msg.prefillTps,
                                ttftMs = update.ttftMs ?: msg.ttftMs,
                                tokenCount = update.generatedTokens.takeIf { it > 0 } ?: msg.tokenCount,
                                alternatives = nextAlts,
                                activeAlternativeIndex = safeIdx,
                                alternativeMetrics = nextMeta,
                                sources = sources,
                                statusNote = statusNote,
                                thinkingText = update.thinkingSoFar.takeIf { it.isNotBlank() } ?: msg.thinkingText,
                                isThinking = !update.done && update.isThinking
                            )
                        } else msg
                    }
                }
            }

            val finalAlts = existingAlts.toMutableList().apply {
                if (activeIndex in indices) this[activeIndex] = latestText
            }
            val finalMeta = existingMeta.toMutableList().apply {
                while (size < finalAlts.size) add(SwipeMetric())
                this[activeIndex] = SwipeMetric(
                    backendMode = backend.name,
                    decodeTps = latestDecode,
                    prefillTps = latestPrefill,
                    ttftMs = latestTtft,
                    tokenCount = latestTokCount
                )
            }
            repository.updateAiChatMessageFull(
                id = targetAssistantId,
                content = latestText,
                backendMode = backend.name,
                decodeTps = latestDecode,
                prefillTps = latestPrefill,
                ttftMs = latestTtft,
                tokenCount = latestTokCount,
                isError = false,
                alternatives = finalAlts,
                activeIndex = activeIndex,
                metrics = finalMeta,
                sources = sources,
                thinkingText = latestThinking.takeIf { it.isNotBlank() }
            )
            repository.touchAiChatSession(sessionId)
        } catch (e: CancellationException) {
            val stoppedText = latestText.ifBlank { "Stopped." }
            _chatMessages.update { list ->
                list.map { msg ->
                    if (msg.id == targetAssistantId) {
                        val nextAlts = msg.safeAlternatives.toMutableList()
                        if (activeIndex in nextAlts.indices) nextAlts[activeIndex] = stoppedText
                        msg.copy(
                            isStreaming = false,
                            isThinking = false,
                            text = stoppedText,
                            alternatives = nextAlts,
                            sources = sources,
                            thinkingText = latestThinking.takeIf { it.isNotBlank() }
                        )
                    } else msg
                }
            }
            val finalAlts = existingAlts.toMutableList().apply {
                if (activeIndex in indices) this[activeIndex] = stoppedText
            }
            repository.updateAiChatMessageFull(
                id = targetAssistantId,
                content = stoppedText,
                backendMode = backend.name,
                decodeTps = latestDecode,
                prefillTps = latestPrefill,
                ttftMs = latestTtft,
                tokenCount = latestTokCount,
                isError = false,
                alternatives = finalAlts,
                activeIndex = activeIndex,
                metrics = existingMeta,
                sources = sources,
                thinkingText = latestThinking.takeIf { it.isNotBlank() }
            )
            throw e
        } catch (e: Exception) {
            val errText = e.localizedMessage ?: "Failed to generate reply."
            _chatMessages.update { list ->
                list.map { msg ->
                    if (msg.id == targetAssistantId) {
                        val nextAlts = msg.safeAlternatives.toMutableList()
                        if (activeIndex in nextAlts.indices) nextAlts[activeIndex] = errText
                        msg.copy(isStreaming = false, isError = true, text = errText, alternatives = nextAlts, sources = sources)
                    } else msg
                }
            }
            val finalAlts = existingAlts.toMutableList().apply {
                if (activeIndex in indices) this[activeIndex] = errText
            }
            repository.updateAiChatMessageFull(
                id = targetAssistantId,
                content = errText,
                backendMode = backend.name,
                decodeTps = null,
                prefillTps = null,
                ttftMs = null,
                tokenCount = null,
                isError = true,
                alternatives = finalAlts,
                activeIndex = activeIndex,
                metrics = existingMeta,
                sources = sources
            )
        } finally {
            _isChatStreaming.value = false
            _chatLoadingEngine.value = false
            _chatLiveStats.update { it.copy(liveDecodeTps = null) }
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    // -------------------------------------------------------------------------
    // Character Cards (ChatterUI V1/V2/V3) & Character.AI / JanitorAI Chat
    // -------------------------------------------------------------------------

    fun setCharacterChatDraft(text: String) {
        _characterChatDraft.value = text
    }

    private suspend fun buildGreetingEntity(
        card: CharacterCardEntity,
        sessionId: String
    ): CharacterMessageEntity? {
        val userName = _userPersonaName.value
        val alts = mutableListOf<String>()
        if (card.firstMes.isNotBlank()) {
            alts.add(CharacterCardCodec.replaceMacros(card.firstMes.trim(), card.name, userName))
        }
        AlternativeSwipeCodec.decodeAlternateGreetings(card.alternateGreetingsJson).forEach { g ->
            val replaced = CharacterCardCodec.replaceMacros(g, card.name, userName)
            if (replaced.isNotBlank() && !alts.contains(replaced)) {
                alts.add(replaced)
            }
        }
        if (alts.isEmpty()) return null
        val first = alts.first()
        return CharacterMessageEntity(
            characterId = card.id,
            sessionId = sessionId,
            role = "assistant",
            content = first,
            tokenCount = AlternativeSwipeCodec.estimateTokens(first),
            createdAtMs = System.currentTimeMillis(),
            alternativesJson = AlternativeSwipeCodec.encodeAlternatives(alts),
            activeAlternativeIndex = 0,
            alternativesMetaJson = AlternativeSwipeCodec.encodeMetrics(
                alts.map { SwipeMetric(tokenCount = AlternativeSwipeCodec.estimateTokens(it)) }
            )
        )
    }

    private suspend fun ensureActiveSession(characterId: String): String {
        val card = repository.getCharacterById(characterId)
        val sessions = repository.getSessionsForCharacter(characterId)
        val existingActive = card?.activeSessionId?.takeIf { id -> sessions.any { it.id == id } }
        if (existingActive != null) return existingActive

        if (sessions.isNotEmpty()) {
            val pick = sessions.first().id
            repository.setCharacterActiveSession(characterId, pick)
            return pick
        }

        // Migrate any legacy orphan messages into a default session
        val legacyMsgs = repository.getCharacterMessages(characterId).filter { it.sessionId.isBlank() }
        val newSessionId = "session_${UUID.randomUUID().toString().take(12)}"
        val now = System.currentTimeMillis()
        val session = CharacterChatSessionEntity(
            id = newSessionId,
            characterId = characterId,
            title = if (legacyMsgs.isNotEmpty()) "Main Chat" else "New Chat",
            createdAtMs = now,
            updatedAtMs = now
        )
        repository.saveSession(session)
        if (legacyMsgs.isNotEmpty()) {
            repository.addCharacterMessages(legacyMsgs.map { it.copy(sessionId = newSessionId) })
        } else if (card != null) {
            buildGreetingEntity(card, newSessionId)?.let { repository.addCharacterMessage(it) }
        }
        repository.setCharacterActiveSession(characterId, newSessionId)
        return newSessionId
    }

    fun openCharacterChat(characterId: String) {
        _activeCharacterId.value = characterId
        _activeSessionId.value = null
        _characterChatDraft.value = ""
        _characterPendingAttachments.value = emptyList()
        _characterLiveStats.value = LiveTokenStats()
        viewModelScope.launch {
            val sessionId = ensureActiveSession(characterId)
            val card = repository.getCharacterById(characterId)
            val msgs = repository.getSessionMessages(characterId, sessionId)
            if (_activeCharacterId.value == characterId) {
                _activeSessionId.value = sessionId
                restoreCharacterLiveStats(sessionId, msgs)
            }
            if (msgs.isEmpty() && card != null && _generatingCharacterId.value != characterId) {
                buildGreetingEntity(card, sessionId)?.let { repository.addCharacterMessage(it) }
            }
            repository.touchCharacter(characterId)
        }
    }

    /**
     * Leaves the character chat UI without cancelling an in-progress reply,
     * so background generation completes cleanly and persists to Room.
     */
    fun closeCharacterChat() {
        _activeCharacterId.value = null
        _activeSessionId.value = null
        _characterPendingAttachments.value = emptyList()
        _characterLiveStats.value = LiveTokenStats()
    }

    fun createNewCharacterSession(characterId: String, title: String? = null, onCreated: (String) -> Unit = {}) {
        if (_generatingCharacterId.value == characterId) stopCharacterChat()
        viewModelScope.launch {
            val card = repository.getCharacterById(characterId) ?: return@launch
            val existingCount = repository.getSessionsForCharacter(characterId).size
            val newSessionId = "session_${UUID.randomUUID().toString().take(12)}"
            val now = System.currentTimeMillis()
            val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Chat #${existingCount + 1}"
            repository.saveSession(
                CharacterChatSessionEntity(
                    id = newSessionId,
                    characterId = characterId,
                    title = resolvedTitle,
                    createdAtMs = now,
                    updatedAtMs = now
                )
            )
            buildGreetingEntity(card, newSessionId)?.let { repository.addCharacterMessage(it) }
            repository.setCharacterActiveSession(characterId, newSessionId)
            characterLiveStatsBySession[newSessionId] = LiveTokenStats()
            if (_activeCharacterId.value == characterId) {
                _activeSessionId.value = newSessionId
                _characterLiveStats.value = LiveTokenStats()
            }
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
            onCreated(newSessionId)
        }
    }

    fun selectCharacterSession(characterId: String, sessionId: String) {
        if (_generatingCharacterId.value == characterId && _activeSessionId.value != sessionId) {
            stopCharacterChat()
        }
        viewModelScope.launch {
            repository.setCharacterActiveSession(characterId, sessionId)
            val msgs = repository.getSessionMessages(characterId, sessionId)
            if (_activeCharacterId.value == characterId) {
                _activeSessionId.value = sessionId
                restoreCharacterLiveStats(sessionId, msgs)
            }
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    fun renameCharacterSession(sessionId: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameSession(sessionId, newTitle)
        }
    }

    fun updateActiveSessionMemory(memoryNote: String) {
        val sid = _activeSessionId.value ?: return
        viewModelScope.launch {
            repository.updateSessionMemory(sid, memoryNote)
        }
    }

    fun deleteCharacterSession(characterId: String, sessionId: String) {
        if (_generatingCharacterId.value == characterId && _activeSessionId.value == sessionId) {
            stopCharacterChat()
        }
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            characterLiveStatsBySession.remove(sessionId)
            val remaining = repository.getSessionsForCharacter(characterId)
            if (remaining.isEmpty()) {
                val card = repository.getCharacterById(characterId)
                val freshId = "session_${UUID.randomUUID().toString().take(12)}"
                val now = System.currentTimeMillis()
                repository.saveSession(
                    CharacterChatSessionEntity(
                        id = freshId,
                        characterId = characterId,
                        title = "Main Chat",
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                if (card != null) {
                    buildGreetingEntity(card, freshId)?.let { repository.addCharacterMessage(it) }
                }
                repository.setCharacterActiveSession(characterId, freshId)
                if (_activeCharacterId.value == characterId) {
                    _activeSessionId.value = freshId
                    _characterLiveStats.value = LiveTokenStats()
                }
            } else if (_activeSessionId.value == sessionId) {
                val nextId = remaining.first().id
                val nextMsgs = repository.getSessionMessages(characterId, nextId)
                repository.setCharacterActiveSession(characterId, nextId)
                if (_activeCharacterId.value == characterId) {
                    _activeSessionId.value = nextId
                    restoreCharacterLiveStats(nextId, nextMsgs)
                }
            }
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    fun branchCharacterChatFromMessage(target: CharacterMessageEntity, onBranched: () -> Unit = {}) {
        val characterId = target.characterId
        val sourceSessionId = target.sessionId.ifBlank { _activeSessionId.value ?: return }
        if (_generatingCharacterId.value == characterId) stopCharacterChat()
        viewModelScope.launch {
            val msgs = repository.getSessionMessages(characterId, sourceSessionId)
            val cutoffIdx = msgs.indexOfFirst { it.id == target.id }
            if (cutoffIdx < 0) return@launch
            val sourceSession = repository.getSessionById(sourceSessionId)
            val newSessionId = "session_${UUID.randomUUID().toString().take(12)}"
            val now = System.currentTimeMillis()
            val branchTitle = "${sourceSession?.title ?: "Chat"} (Branch)"
            repository.saveSession(
                CharacterChatSessionEntity(
                    id = newSessionId,
                    characterId = characterId,
                    title = branchTitle.take(40),
                    memoryNote = sourceSession?.memoryNote.orEmpty(),
                    createdAtMs = now,
                    updatedAtMs = now
                )
            )
            val copied = msgs.take(cutoffIdx + 1).mapIndexed { idx, m ->
                m.copy(id = 0L, sessionId = newSessionId, createdAtMs = now + idx)
            }
            repository.addCharacterMessages(copied)
            repository.setCharacterActiveSession(characterId, newSessionId)
            if (_activeCharacterId.value == characterId) {
                _activeSessionId.value = newSessionId
            }
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
            onBranched()
        }
    }

    fun rewindCharacterChatToMessage(target: CharacterMessageEntity, onRewound: () -> Unit = {}) {
        val characterId = target.characterId
        val sessionId = target.sessionId.ifBlank { _activeSessionId.value ?: return }
        if (_generatingCharacterId.value == characterId) stopCharacterChat()
        viewModelScope.launch {
            repository.deleteMessagesAfter(characterId, sessionId, target.id)
            repository.touchSession(sessionId)
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
            onRewound()
        }
    }

    fun togglePinCharacterMessage(msg: CharacterMessageEntity) {
        viewModelScope.launch {
            repository.setCharacterMessagePinned(msg.id, !msg.isPinned)
        }
    }

    fun cycleCharacterAlternative(msg: CharacterMessageEntity, delta: Int) {
        if (_generatingCharacterId.value == msg.characterId) return
        val alts = msg.alternativesList
        if (alts.size <= 1) return
        val nextIdx = (msg.safeActiveIndex + delta).coerceIn(0, alts.lastIndex)
        if (nextIdx == msg.safeActiveIndex) return
        val metrics = msg.alternativesMetrics
        val meta = metrics.getOrNull(nextIdx)
        val nextText = alts[nextIdx]
        viewModelScope.launch {
            repository.updateCharacterMessageFull(
                id = msg.id,
                content = nextText,
                backendMode = meta?.backendMode ?: msg.backendMode,
                decodeTps = meta?.decodeTps ?: msg.decodeTps,
                prefillTps = meta?.prefillTps ?: msg.prefillTps,
                ttftMs = meta?.ttftMs ?: msg.ttftMs,
                tokenCount = meta?.tokenCount ?: AlternativeSwipeCodec.estimateTokens(nextText),
                isError = false,
                alternatives = alts,
                activeIndex = nextIdx,
                metrics = metrics
            )
            runner.resetConversationOnly()
        }
    }

    fun stopCharacterChat() {
        activeCharacterChatJob?.cancel()
        activeCharacterChatJob = null
        val genSid = generatingSessionId
        generatingSessionId = null
        _generatingCharacterId.value = null
        _isCharacterChatStreaming.value = false
        _characterChatLoadingEngine.value = false
        updateSessionLiveStats(genSid) { it.copy(liveDecodeTps = null) }
        _characterLiveStats.update { it.copy(liveDecodeTps = null) }
    }

    fun saveCharacterCard(
        existingId: String?,
        name: String,
        avatarUri: Uri?,
        keepExistingAvatar: Boolean,
        existingAvatarPath: String?,
        description: String,
        personality: String,
        scenario: String,
        firstMes: String,
        mesExample: String,
        systemPrompt: String,
        postHistoryInstructions: String,
        creatorNotes: String,
        tagsCsv: String,
        temperatureOverride: Float?,
        topPOverride: Float?,
        topKOverride: Int?,
        enableFileSending: Boolean = false,
        onSaved: (String) -> Unit = {}
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        viewModelScope.launch {
            val id = existingId ?: UUID.randomUUID().toString()
            val prev = existingId?.let { repository.getCharacterById(it) }
            val resolvedAvatar = withContext(Dispatchers.IO) {
                when {
                    avatarUri != null -> CharacterCardCodec.saveAvatarFromUri(getApplication(), avatarUri, id)
                    keepExistingAvatar -> existingAvatarPath
                    else -> {
                        CharacterCardCodec.deleteAvatar(existingAvatarPath)
                        null
                    }
                }
            }
            val now = System.currentTimeMillis()
            val entity = CharacterCardEntity(
                id = id,
                name = cleanName,
                avatarPath = resolvedAvatar,
                description = description.trim(),
                personality = personality.trim(),
                scenario = scenario.trim(),
                firstMes = firstMes.trim(),
                mesExample = mesExample.trim(),
                systemPrompt = systemPrompt.trim(),
                postHistoryInstructions = postHistoryInstructions.trim(),
                creatorNotes = creatorNotes.trim(),
                creator = prev?.creator ?: _userPersonaName.value,
                characterVersion = prev?.characterVersion ?: "1.0",
                tagsCsv = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
                alternateGreetingsJson = prev?.alternateGreetingsJson ?: "[]",
                temperatureOverride = temperatureOverride?.coerceIn(0f, 2f),
                topPOverride = topPOverride?.coerceIn(0.1f, 1f),
                topKOverride = topKOverride?.coerceIn(1, 128),
                rpBoostEnabledOverride = prev?.rpBoostEnabledOverride,
                rpBoostStyleOverride = prev?.rpBoostStyleOverride,
                rpAntiSlopOverride = prev?.rpAntiSlopOverride,
                rpCreativeSamplerOverride = prev?.rpCreativeSamplerOverride,
                rpSceneGroundingOverride = prev?.rpSceneGroundingOverride,
                rpInitiativeOverride = prev?.rpInitiativeOverride,
                rpNsfwOverride = prev?.rpNsfwOverride,
                rpDynamicOverride = prev?.rpDynamicOverride,
                activeSessionId = prev?.activeSessionId,
                enableFileSending = enableFileSending,
                voicePresetId = prev?.voicePresetId,
                voicePitchOverride = prev?.voicePitchOverride,
                voiceRateOverride = prev?.voiceRateOverride,
                voiceNameOverride = prev?.voiceNameOverride,
                callSkipActions = prev?.callSkipActions ?: true,
                createdAtMs = prev?.createdAtMs ?: now,
                updatedAtMs = now,
                lastChattedAtMs = prev?.lastChattedAtMs ?: 0L
            )
            repository.saveCharacter(entity)
            if (!enableFileSending && _activeCharacterId.value == id) {
                _characterPendingAttachments.value = emptyList()
            }
            onSaved(id)
        }
    }

    fun updateCharacterFileSending(characterId: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.updateCharacterFileSending(characterId, enabled)
            if (!enabled && _activeCharacterId.value == characterId) {
                _characterPendingAttachments.value = emptyList()
            }
        }
    }

    fun deleteCharacterCard(card: CharacterCardEntity) {
        if (_generatingCharacterId.value == card.id) {
            stopCharacterChat()
        }
        if (_activeCharacterId.value == card.id) {
            _activeCharacterId.value = null
            _activeSessionId.value = null
        }
        viewModelScope.launch {
            repository.deleteCharacter(card.id)
            withContext(Dispatchers.IO) {
                CharacterCardCodec.deleteAvatar(card.avatarPath)
            }
        }
    }

    fun resetShortenCardState() {
        shortenCardJob?.cancel()
        shortenCardJob = null
        _shortenCardState.value = ShortenCardState()
    }

    fun cancelShortenCard() {
        shortenCardJob?.cancel()
        shortenCardJob = null
        _shortenCardState.update { it.copy(isRunning = false, progressLabel = null, progressFraction = 0f) }
    }

    fun startShortenCard(
        card: CharacterCardEntity,
        level: CondenseLevel,
        includeGreetingAndExamples: Boolean
    ) {
        val ready = _modelState.value as? ModelImportState.Ready
        if (ready == null) {
            _shortenCardState.value = ShortenCardState(
                errorMessage = "Load a local model first in Chat to shorten character cards."
            )
            return
        }
        val plan = ContextCondenser.buildCardShortenPlan(card, includeGreetingAndExamples)
        if (plan.isEmpty()) {
            _shortenCardState.value = ShortenCardState(
                errorMessage = "All selected sections are already compact (< ${ContextCondenser.MIN_CARD_FIELD_TOKENS} tokens)."
            )
            return
        }

        // Pause concurrent generation so the warm LiteRT-LM engine mutex is immediately free
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()

        shortenCardJob?.cancel()
        shortenCardJob = viewModelScope.launch {
            val config = _tuningConfig.value
            val backend = _chatBackend.value
            val userName = _userPersonaName.value
            val maxChunkChars = ContextCondenser.computeSafeChunkChars(config.maxContextTokens)
            val updatedFields = linkedMapOf<CardCondenseField, String>()
            val deltas = mutableListOf<CardFieldDelta>()
            val (beforeDef, beforeGreet) = CharacterFolderScanner.estimateCardTokens(card, userName)
            val beforeTotal = beforeDef + beforeGreet

            _shortenCardState.value = ShortenCardState(
                isRunning = true,
                progressLabel = "Preparing ${plan.size} section(s)…",
                progressFraction = 0.05f
            )

            try {
                for ((idx, item) in plan.withIndex()) {
                    coroutineContext.ensureActive()
                    val stepBase = idx.toFloat() / plan.size.toFloat()
                    val stepSpan = 1f / plan.size.toFloat()
                    _shortenCardState.update {
                        it.copy(
                            progressLabel = "Shortening ${item.field.label} (${idx + 1}/${plan.size})…",
                            progressFraction = (stepBase + stepSpan * 0.15f).coerceIn(0.05f, 0.96f)
                        )
                    }

                    val chunks = ContextCondenser.chunkLongText(item.originalText, maxChunkChars)
                    val macros = ContextCondenser.detectMacros(item.originalText)
                    val sysPrompt = ContextCondenser.buildCardCondenseSystemPrompt(
                        field = item.field,
                        level = level,
                        keepMacros = macros
                    )

                    val condensedParts = mutableListOf<String>()
                    for ((cIdx, chunkText) in chunks.withIndex()) {
                        coroutineContext.ensureActive()
                        val chunkTokens = AlternativeSwipeCodec.estimateTokens(chunkText)
                        val targetTokens = ContextCondenser.computeTargetTokens(chunkTokens, level)
                        if (chunks.size > 1) {
                            _shortenCardState.update {
                                it.copy(
                                    progressLabel = "Shortening ${item.field.label} part ${cIdx + 1}/${chunks.size}…",
                                    progressFraction = (stepBase + stepSpan * (0.2f + 0.7f * (cIdx.toFloat() / chunks.size))).coerceIn(0.05f, 0.96f)
                                )
                            }
                        }
                        val rawOut = runner.condenseTextWithModel(
                            modelPath = ready.localPath,
                            backendMode = backend,
                            config = config,
                            systemInstruction = sysPrompt,
                            userContent = ContextCondenser.buildCardFieldUserPrompt(
                                field = item.field,
                                text = chunkText,
                                targetTokens = targetTokens
                            ),
                            maxOutputTokens = (targetTokens + 80).coerceIn(96, 1200),
                            temperature = 0.10f
                        )
                        val cleaned = ContextCondenser.sanitizeCondensedOutput(rawOut)
                        condensedParts.add(cleaned.ifEmpty { chunkText })
                    }

                    val candidateText = condensedParts.joinToString("\n\n").trim()
                    val accepted = ContextCondenser.shouldAcceptCondensedField(item.originalText, candidateText)
                    if (accepted) {
                        updatedFields[item.field] = candidateText
                        deltas.add(
                            CardFieldDelta(
                                field = item.field,
                                originalTokens = item.originalTokens,
                                newTokens = AlternativeSwipeCodec.estimateTokens(candidateText),
                                replaced = true
                            )
                        )
                    } else {
                        deltas.add(
                            CardFieldDelta(
                                field = item.field,
                                originalTokens = item.originalTokens,
                                newTokens = item.originalTokens,
                                replaced = false
                            )
                        )
                    }
                }

                val draftCopy = ContextCondenser.buildShortenedCardCopy(
                    original = card,
                    updatedFields = updatedFields,
                    beforeTokens = beforeTotal,
                    afterTokens = beforeTotal
                )
                val (afterDef, afterGreet) = CharacterFolderScanner.estimateCardTokens(draftCopy, userName)
                val afterTotal = afterDef + afterGreet
                val finalCopy = ContextCondenser.buildShortenedCardCopy(
                    original = card,
                    updatedFields = updatedFields,
                    newId = draftCopy.id,
                    newAvatarPath = card.avatarPath,
                    beforeTokens = beforeTotal,
                    afterTokens = afterTotal
                )

                _shortenCardState.value = ShortenCardState(
                    isRunning = false,
                    progressFraction = 1f,
                    preview = ShortenedCardPreview(
                        originalCard = card,
                        shortenedCard = finalCopy,
                        level = level,
                        beforeTokens = beforeTotal,
                        afterTokens = afterTotal,
                        fieldDeltas = deltas
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _shortenCardState.value = ShortenCardState(
                    isRunning = false,
                    errorMessage = t.localizedMessage ?: "Failed to shorten card with local model."
                )
            }
        }
    }

    fun saveShortenedCardCopy(
        preview: ShortenedCardPreview,
        onSaved: (CharacterCardEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            val newId = UUID.randomUUID().toString()
            val copiedAvatar = withContext(Dispatchers.IO) {
                CharacterCardCodec.copyAvatarFile(getApplication(), preview.originalCard.avatarPath, newId)
            }
            val now = System.currentTimeMillis()
            val toSave = preview.shortenedCard.copy(
                id = newId,
                avatarPath = copiedAvatar,
                activeSessionId = null,
                createdAtMs = now,
                updatedAtMs = now,
                lastChattedAtMs = 0L
            )
            repository.saveCharacter(toSave)
            _shortenCardState.value = ShortenCardState()
            onSaved(toSave)
        }
    }

    fun updateCharacterTemperature(characterId: String, temp: Float?) {
        val clean = temp?.coerceIn(0f, 2f)
        viewModelScope.launch {
            repository.updateCharacterTemperature(characterId, clean)
        }
    }

    fun importCharacterFromUri(uri: Uri, onResult: (Result<CharacterCardEntity>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = getApplication<Application>().contentResolver
                        .openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException("Could not open selected character card file.")
                    val imported = CharacterCardCodec.parseBytes(bytes)
                    val avatarPath = imported.embeddedPngBytes?.let { pngBytes ->
                        CharacterCardCodec.saveAvatarBytes(getApplication(), pngBytes, imported.card.id)
                    }
                    val finalCard = imported.card.copy(avatarPath = avatarPath)
                    repository.saveCharacter(finalCard)
                    finalCard
                }
            }
            onResult(result)
        }
    }

    fun setCharacterFolderUriAndScan(treeUri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val uriStr = treeUri.toString()
        _characterFolderUri.value = uriStr
        settingsStore.saveCharacterFolderUri(uriStr)
        rescanCharacterFolder(treeUri)
    }

    fun rescanCharacterFolder(explicitUri: Uri? = null, forceRefresh: Boolean = false) {
        val uri = explicitUri ?: _characterFolderUri.value?.let { Uri.parse(it) } ?: return
        folderScanJob?.cancel()
        folderScanJob = viewModelScope.launch {
            _isScanningFolder.value = true
            _folderScanError.value = null
            _folderScanProgress.value = 0 to 0
            try {
                val scanned = CharacterFolderScanner.scanFolder(
                    context = getApplication(),
                    treeUri = uri,
                    userName = _userPersonaName.value,
                    maxContextTokens = _tuningConfig.value.maxContextTokens,
                    forceRefresh = forceRefresh,
                    onProgress = { checked, found ->
                        _folderScanProgress.value = checked to found
                    }
                )
                _folderCards.value = scanned
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                _folderScanError.value = e.localizedMessage
                    ?: "Could not read this folder. Please select it again."
                _folderCards.value = emptyList()
            } finally {
                _isScanningFolder.value = false
            }
        }
    }

    fun exportCharacterJsonToUri(card: CharacterCardEntity, uri: Uri, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = CharacterCardCodec.encodeV2Json(card, pretty = true)
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(json.toByteArray(Charsets.UTF_8))
                        os.flush()
                    } ?: throw IllegalStateException("Unable to open output file.")
                }
            }
            onResult(result)
        }
    }

    fun exportCharacterPngToUri(card: CharacterCardEntity, uri: Uri, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val pngBytes = CharacterCardCodec.buildExportPngBytes(card)
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(pngBytes)
                        os.flush()
                    } ?: throw IllegalStateException("Unable to open output PNG file.")
                }
            }
            onResult(result)
        }
    }

    fun exportCharacterSessionToUri(
        characterId: String,
        sessionId: String,
        format: ChatExportFormat,
        uri: Uri,
        onResult: (Result<Int>) -> Unit
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val card = repository.getCharacterById(characterId)
                        ?: throw IllegalStateException("Character card not found.")
                    val session = repository.getSessionById(sessionId)
                    val messages = repository.getSessionMessages(characterId, sessionId)
                    val payload = ChatHistoryExporter.encodeCharacterChat(
                        character = card,
                        session = session,
                        messages = messages,
                        userName = _userPersonaName.value,
                        format = format
                    )
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(payload.toByteArray(Charsets.UTF_8))
                        os.flush()
                    } ?: throw IllegalStateException("Unable to open output file.")
                    messages.count { !it.isError }
                }
            }
            onResult(result)
        }
    }

    fun exportAiSessionToUri(
        sessionId: String,
        format: ChatExportFormat,
        uri: Uri,
        onResult: (Result<Int>) -> Unit
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val session = repository.getAiChatSessionById(sessionId)
                    val messages = repository.getAiChatMessages(sessionId)
                    val payload = ChatHistoryExporter.encodeAiChat(
                        session = session,
                        messages = messages,
                        format = format,
                        deepFetchDiagnostics = deepFetchDiagnosticsByMsgId.toMap()
                    )
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(payload.toByteArray(Charsets.UTF_8))
                        os.flush()
                    } ?: throw IllegalStateException("Unable to open output file.")
                    messages.count { !it.isError }
                }
            }
            onResult(result)
        }
    }

    fun resetCharacterChat(characterId: String) {
        if (_generatingCharacterId.value == characterId) {
            stopCharacterChat()
        }
        viewModelScope.launch {
            val sessionId = _activeSessionId.value ?: ensureActiveSession(characterId)
            repository.clearSessionMessages(characterId, sessionId)
            val card = repository.getCharacterById(characterId)
            if (card != null) {
                buildGreetingEntity(card, sessionId)?.let { repository.addCharacterMessage(it) }
            }
            repository.touchSession(sessionId)
            characterLiveStatsBySession.remove(sessionId)
            if (_activeSessionId.value == sessionId) {
                _characterLiveStats.value = LiveTokenStats()
            }
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    fun deleteCharacterMessage(messageId: Long) {
        viewModelScope.launch {
            repository.deleteCharacterMessage(messageId)
        }
    }

    fun updateCharacterRoleplayBoost(
        characterId: String,
        settings: RoleplayBoostSettings
    ) {
        viewModelScope.launch {
            repository.updateCharacterRoleplayBoost(
                characterId = characterId,
                enabled = settings.enabled,
                style = settings.style,
                sceneGrounding = settings.sceneGrounding,
                antiSlop = settings.antiSlop,
                creativeSampler = settings.creativeSampler,
                initiative = settings.initiative,
                nsfw = settings.nsfw,
                dynamic = settings.dynamic
            )
        }
    }

    fun resetCharacterRoleplayBoost(characterId: String) {
        viewModelScope.launch {
            repository.updateCharacterRoleplayBoost(
                characterId = characterId,
                enabled = null,
                style = null,
                sceneGrounding = null,
                antiSlop = null,
                creativeSampler = null,
                initiative = null,
                nsfw = null,
                dynamic = null
            )
        }
    }

    fun editCharacterMessage(msg: CharacterMessageEntity, newContent: String) {
        val clean = newContent.trim()
        if (clean.isEmpty()) return
        val alts = msg.alternativesList.toMutableList()
        val idx = msg.safeActiveIndex.coerceIn(0, alts.lastIndex)
        alts[idx] = clean
        val estToks = AlternativeSwipeCodec.estimateTokens(clean)
        val metrics = msg.alternativesMetrics.toMutableList().apply {
            while (size < alts.size) add(SwipeMetric())
            this[idx] = this[idx].copy(tokenCount = estToks)
        }
        viewModelScope.launch {
            repository.updateCharacterMessageFull(
                id = msg.id,
                content = clean,
                backendMode = msg.backendMode,
                decodeTps = msg.decodeTps,
                prefillTps = msg.prefillTps,
                ttftMs = msg.ttftMs,
                tokenCount = estToks,
                isError = false,
                alternatives = alts,
                activeIndex = idx,
                metrics = metrics
            )
            runner.resetConversationOnly()
        }
    }

    fun sendCharacterMessage(overrideText: String? = null) {
        val characterId = _activeCharacterId.value ?: return
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        val text = (overrideText ?: _characterChatDraft.value).trim()
        val allowFiles = characters.value.firstOrNull { it.id == characterId }?.enableFileSending == true
        val pending = if (overrideText == null && allowFiles) _characterPendingAttachments.value else emptyList()
        if ((text.isEmpty() && pending.isEmpty()) || _generatingCharacterId.value == characterId) return

        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        if (_generatingCharacterId.value != null && _generatingCharacterId.value != characterId) {
            stopCharacterChat()
        }
        if (overrideText == null) {
            _characterChatDraft.value = ""
            if (pending.isNotEmpty()) _characterPendingAttachments.value = emptyList()
        }

        _generatingCharacterId.value = characterId
        _isCharacterChatStreaming.value = true
        _characterChatLoadingEngine.value = false
        updateSessionLiveStats(_activeSessionId.value) { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

        activeCharacterChatJob = viewModelScope.launch {
            val sessionId = _activeSessionId.value ?: ensureActiveSession(characterId).also {
                if (_activeCharacterId.value == characterId) _activeSessionId.value = it
            }
            val card = repository.getCharacterById(characterId) ?: run {
                if (_generatingCharacterId.value == characterId) {
                    _generatingCharacterId.value = null
                    _isCharacterChatStreaming.value = false
                }
                return@launch
            }
            val effectiveAttachments = if (card.enableFileSending) pending else emptyList()
            val session = repository.getSessionById(sessionId)
            val existingMsgs = repository.getSessionMessages(characterId, sessionId)
            val priorHistory = existingMsgs
                .filter { !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }
            val pinnedPairs = existingMsgs
                .filter { it.isPinned && !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }

            // Auto-title fresh chats on first user turn
            val titleSource = text.ifBlank { AttachmentCodec.compactSummaryTag(effectiveAttachments) }
            if (existingMsgs.none { it.role == "user" }) {
                repository.renameSession(sessionId, AlternativeSwipeCodec.buildSessionTitle(titleSource))
            }

            repository.addCharacterMessage(
                CharacterMessageEntity(
                    characterId = characterId,
                    sessionId = sessionId,
                    role = "user",
                    content = text,
                    tokenCount = AlternativeSwipeCodec.estimateTokens(titleSource),
                    attachmentsJson = AttachmentCodec.encode(effectiveAttachments)
                )
            )
            val backend = _chatBackend.value
            val assistantMsgId = repository.addCharacterMessage(
                CharacterMessageEntity(
                    characterId = characterId,
                    sessionId = sessionId,
                    role = "assistant",
                    content = "",
                    backendMode = backend.name,
                    alternativesJson = AlternativeSwipeCodec.encodeAlternatives(listOf("")),
                    activeAlternativeIndex = 0
                )
            )
            repository.touchSession(sessionId)
            repository.touchCharacter(characterId)

            val resolvedRp = resolveEffectiveRoleplayBoost(card, _tuningConfig.value)
            val sysPrompt = CharacterCardCodec.buildSystemPrompt(
                card = card,
                userName = _userPersonaName.value,
                userPersonaDescription = _userPersonaDescription.value,
                memoryNote = session?.memoryNote.orEmpty(),
                pinnedMessages = pinnedPairs,
                rpBoostEnabled = resolvedRp.enabled,
                rpBoostStyle = resolvedRp.style,
                rpSceneGrounding = resolvedRp.sceneGrounding,
                rpAntiSlop = resolvedRp.antiSlop,
                rpInitiative = resolvedRp.initiative,
                rpNsfw = resolvedRp.nsfw,
                rpDynamic = resolvedRp.dynamic
            )

            streamIntoCharacterMessage(
                ready = ready,
                characterId = characterId,
                sessionId = sessionId,
                card = card,
                assistantMsgId = assistantMsgId,
                existingAlts = listOf(""),
                existingMetrics = listOf(SwipeMetric(backendMode = backend.name)),
                activeIndex = 0,
                basePrefixText = "",
                prompt = text,
                sysPrompt = sysPrompt,
                priorHistory = priorHistory,
                attachments = effectiveAttachments
            )
        }
    }

    fun regenerateLastCharacterReply() {
        val characterId = _activeCharacterId.value ?: return
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        if (_generatingCharacterId.value == characterId) return

        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()

        _generatingCharacterId.value = characterId
        _isCharacterChatStreaming.value = true
        _characterChatLoadingEngine.value = false
        updateSessionLiveStats(_activeSessionId.value) { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

        activeCharacterChatJob = viewModelScope.launch {
            val sessionId = _activeSessionId.value ?: ensureActiveSession(characterId)
            val card = repository.getCharacterById(characterId) ?: run {
                _generatingCharacterId.value = null
                _isCharacterChatStreaming.value = false
                return@launch
            }
            val session = repository.getSessionById(sessionId)
            val msgs = repository.getSessionMessages(characterId, sessionId)
            val lastUserIdx = msgs.indexOfLast { it.role == "user" }
            if (lastUserIdx < 0) {
                _generatingCharacterId.value = null
                _isCharacterChatStreaming.value = false
                return@launch
            }
            val lastUserMsg = msgs[lastUserIdx]
            val prompt = lastUserMsg.content
            val retryAttachments = if (card.enableFileSending) lastUserMsg.attachmentsList else emptyList()
            val priorHistory = msgs.take(lastUserIdx)
                .filter { !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }
            val pinnedPairs = msgs.take(lastUserIdx)
                .filter { it.isPinned && !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }

            val backend = _chatBackend.value
            val lastAssistant = msgs.lastOrNull()?.takeIf { it.role == "assistant" }
            val assistantMsgId: Long
            val nextAlts: List<String>
            val nextMetrics: List<SwipeMetric>
            if (lastAssistant != null) {
                assistantMsgId = lastAssistant.id
                val prevAlts = if (lastAssistant.isError) emptyList() else lastAssistant.alternativesList
                val prevMeta = if (lastAssistant.isError) emptyList() else lastAssistant.alternativesMetrics
                nextAlts = prevAlts + ""
                nextMetrics = prevMeta.toMutableList().apply {
                    while (size < prevAlts.size) add(SwipeMetric())
                    add(SwipeMetric(backendMode = backend.name))
                }
            } else {
                nextAlts = listOf("")
                nextMetrics = listOf(SwipeMetric(backendMode = backend.name))
                assistantMsgId = repository.addCharacterMessage(
                    CharacterMessageEntity(
                        characterId = characterId,
                        sessionId = sessionId,
                        role = "assistant",
                        content = "",
                        backendMode = backend.name,
                        alternativesJson = AlternativeSwipeCodec.encodeAlternatives(nextAlts),
                        activeAlternativeIndex = 0
                    )
                )
            }

            val resolvedRp = resolveEffectiveRoleplayBoost(card, _tuningConfig.value)
            val sysPrompt = CharacterCardCodec.buildSystemPrompt(
                card = card,
                userName = _userPersonaName.value,
                userPersonaDescription = _userPersonaDescription.value,
                memoryNote = session?.memoryNote.orEmpty(),
                pinnedMessages = pinnedPairs,
                rpBoostEnabled = resolvedRp.enabled,
                rpBoostStyle = resolvedRp.style,
                rpSceneGrounding = resolvedRp.sceneGrounding,
                rpAntiSlop = resolvedRp.antiSlop,
                rpInitiative = resolvedRp.initiative,
                rpNsfw = resolvedRp.nsfw,
                rpDynamic = resolvedRp.dynamic
            )

            streamIntoCharacterMessage(
                ready = ready,
                characterId = characterId,
                sessionId = sessionId,
                card = card,
                assistantMsgId = assistantMsgId,
                existingAlts = nextAlts,
                existingMetrics = nextMetrics,
                activeIndex = nextAlts.lastIndex,
                basePrefixText = "",
                prompt = prompt,
                sysPrompt = sysPrompt,
                priorHistory = priorHistory,
                attachments = retryAttachments
            )
        }
    }

    /**
     * JanitorAI-style Continue: seamlessly extends the last assistant message without losing prior text.
     */
    fun continueCharacterReply() {
        val characterId = _activeCharacterId.value ?: return
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        if (_generatingCharacterId.value == characterId) return

        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()

        _generatingCharacterId.value = characterId
        _isCharacterChatStreaming.value = true
        _characterChatLoadingEngine.value = false
        updateSessionLiveStats(_activeSessionId.value) { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

        activeCharacterChatJob = viewModelScope.launch {
            val sessionId = _activeSessionId.value ?: ensureActiveSession(characterId)
            val card = repository.getCharacterById(characterId) ?: run {
                _generatingCharacterId.value = null
                _isCharacterChatStreaming.value = false
                return@launch
            }
            val session = repository.getSessionById(sessionId)
            val msgs = repository.getSessionMessages(characterId, sessionId)
            val lastAssistant = msgs.lastOrNull()?.takeIf { it.role == "assistant" && !it.isError && it.content.isNotBlank() }
            if (lastAssistant == null) {
                _generatingCharacterId.value = null
                _isCharacterChatStreaming.value = false
                return@launch
            }
            val priorHistory = msgs
                .filter { !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }
            val pinnedPairs = msgs.dropLast(1)
                .filter { it.isPinned && !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }

            val resolvedRp = resolveEffectiveRoleplayBoost(card, _tuningConfig.value)
            val sysPrompt = CharacterCardCodec.buildSystemPrompt(
                card = card,
                userName = _userPersonaName.value,
                userPersonaDescription = _userPersonaDescription.value,
                memoryNote = session?.memoryNote.orEmpty(),
                pinnedMessages = pinnedPairs,
                rpBoostEnabled = resolvedRp.enabled,
                rpBoostStyle = resolvedRp.style,
                rpSceneGrounding = resolvedRp.sceneGrounding,
                rpAntiSlop = resolvedRp.antiSlop,
                rpInitiative = resolvedRp.initiative,
                rpNsfw = resolvedRp.nsfw,
                rpDynamic = resolvedRp.dynamic
            )
            val alts = lastAssistant.alternativesList
            val activeIdx = lastAssistant.safeActiveIndex
            val prefix = lastAssistant.content.trimEnd() + "\n\n"
            streamIntoCharacterMessage(
                ready = ready,
                characterId = characterId,
                sessionId = sessionId,
                card = card,
                assistantMsgId = lastAssistant.id,
                existingAlts = alts,
                existingMetrics = lastAssistant.alternativesMetrics,
                activeIndex = activeIdx,
                basePrefixText = prefix,
                prompt = "Continue seamlessly in character from your previous message without repeating what you already said.",
                sysPrompt = sysPrompt,
                priorHistory = priorHistory
            )
        }
    }

    private suspend fun streamIntoCharacterMessage(
        ready: ModelImportState.Ready,
        characterId: String,
        sessionId: String,
        card: CharacterCardEntity,
        assistantMsgId: Long,
        existingAlts: List<String>,
        existingMetrics: List<SwipeMetric>,
        activeIndex: Int,
        basePrefixText: String,
        prompt: String,
        sysPrompt: String,
        priorHistory: List<Pair<String, String>>,
        attachments: List<ChatAttachment> = emptyList()
    ) {
        val backend = _chatBackend.value
        val resolvedRp = resolveEffectiveRoleplayBoost(card, _tuningConfig.value)
        val config = resolvedRp.applyTo(_tuningConfig.value)
        val depthZeroCue = if (basePrefixText.isEmpty()) {
            CharacterCardCodec.buildDepthZeroCue(
                charName = card.name,
                userName = _userPersonaName.value,
                rpBoostEnabled = resolvedRp.enabled,
                rpBoostStyle = resolvedRp.style,
                rpSceneGrounding = resolvedRp.sceneGrounding,
                rpAntiSlop = resolvedRp.antiSlop,
                rpInitiative = resolvedRp.initiative,
                rpNsfw = resolvedRp.nsfw,
                rpDynamic = resolvedRp.dynamic,
                latestUserMessage = prompt
            )
        } else {
            null
        }
        val persistMutex = Mutex()
        var lastPersistNs = 0L
        var writeSeq = 0L
        var lastWrittenSeq = -1L
        var latestText = basePrefixText
        var latestDecode: Double? = null
        var latestPrefill: Double? = null
        var latestTtft: Long? = null
        var latestTokCount: Int? = null
        var latestThinking = ""
        val altsMutable = existingAlts.toMutableList()
        val safeIdx = activeIndex.coerceIn(0, altsMutable.lastIndex)
        val metaMutable = existingMetrics.toMutableList().apply {
            while (size < altsMutable.size) add(SwipeMetric())
        }

        suspend fun persistSnapshot(
            seq: Long,
            content: String,
            decode: Double?,
            prefill: Double?,
            ttft: Long?,
            tokens: Int?,
            isError: Boolean = false,
            thinking: String? = null
        ) {
            persistMutex.withLock {
                if (seq < lastWrittenSeq) return@withLock
                lastWrittenSeq = seq
                altsMutable[safeIdx] = content
                metaMutable[safeIdx] = SwipeMetric(
                    backendMode = backend.name,
                    decodeTps = if (isError) null else decode,
                    prefillTps = if (isError) null else prefill,
                    ttftMs = if (isError) null else ttft,
                    tokenCount = if (isError) null else tokens
                )
                repository.updateCharacterMessageFull(
                    id = assistantMsgId,
                    content = content,
                    backendMode = backend.name,
                    decodeTps = if (isError) null else decode,
                    prefillTps = if (isError) null else prefill,
                    ttftMs = if (isError) null else ttft,
                    tokenCount = if (isError) null else tokens,
                    isError = isError,
                    alternatives = altsMutable.toList(),
                    activeIndex = safeIdx,
                    metrics = metaMutable.toList(),
                    thinkingText = thinking?.takeIf { it.isNotBlank() }
                )
            }
        }

        generatingSessionId = sessionId
        try {
            // Immediately show active swipe index while loading
            persistSnapshot(++writeSeq, basePrefixText, null, null, null, null)
            runner.sendChatMessage(
                modelPath = ready.localPath,
                backendMode = backend,
                prompt = prompt,
                config = config,
                ownerKey = "char_${characterId}_$sessionId",
                systemInstruction = sysPrompt,
                initialHistory = priorHistory,
                temperatureOverride = card.temperatureOverride,
                topPOverride = card.topPOverride,
                topKOverride = card.topKOverride,
                isRoleplayMode = true,
                ephemeralSuffix = depthZeroCue,
                attachments = attachments
            ) { update ->
                if (_activeSessionId.value == sessionId) {
                    _characterChatLoadingEngine.value = update.isLoadingEngine
                }
                latestText = if (basePrefixText.isNotEmpty()) basePrefixText + update.textSoFar else update.textSoFar
                if (update.thinkingSoFar.isNotBlank()) latestThinking = update.thinkingSoFar
                latestDecode = update.decodeTps ?: latestDecode
                latestPrefill = update.prefillTps ?: latestPrefill
                latestTtft = update.ttftMs ?: latestTtft
                val estTokens = update.generatedTokens.takeIf { it > 0 }
                    ?: AlternativeSwipeCodec.estimateTokens(latestText).takeIf { it > 0 }
                latestTokCount = estTokens ?: latestTokCount
                val prevSessionStats = getSessionLiveStats(sessionId)
                val nextCharCtxTokens = update.nativeContextTokens ?: update.promptTokens.coerceAtLeast(prevSessionStats.promptTokens)
                val nextCharDecodeTps = latestDecode ?: prevSessionStats.lastDecodeTps
                val charBwGbps = nextCharDecodeTps?.takeIf { it > 0.0 }?.let { tps ->
                    BandwidthMetrics.analyze(
                        decodeTps = tps,
                        contextTokensUsed = nextCharCtxTokens,
                        config = config,
                        majorFaultDelta = update.majorFaultDelta,
                        swapMb = update.swapMb
                    ).achievedGbps
                }
                setSessionLiveStats(
                    sessionId,
                    LiveTokenStats(
                        liveDecodeTps = if (!update.done) update.decodeTps else null,
                        lastDecodeTps = nextCharDecodeTps,
                        lastGeneratedTokens = latestTokCount ?: 0,
                        lastTtftMs = latestTtft ?: prevSessionStats.lastTtftMs,
                        promptTokens = nextCharCtxTokens,
                        shiftedTurnCount = update.shiftedTurnCount,
                        keptPrefixTokens = update.keptPrefixTokens,
                        didReuseShiftAnchor = update.didReuseShiftAnchor,
                        didCloneCheckpoint = update.didCloneCheckpoint,
                        achievedBandwidthGbps = charBwGbps,
                        nativeContextTokens = update.nativeContextTokens ?: prevSessionStats.nativeContextTokens,
                        majorFaultDelta = if (update.done) update.majorFaultDelta else prevSessionStats.majorFaultDelta,
                        swapMb = if (update.done) update.swapMb else prevSessionStats.swapMb
                    )
                )
                val nowNs = System.nanoTime()
                val shouldFlush = update.done || (nowNs - lastPersistNs) >= 100_000_000L
                if (shouldFlush) {
                    lastPersistNs = nowNs
                    val seq = ++writeSeq
                    val snapText = latestText
                    val snapDecode = latestDecode
                    val snapPrefill = latestPrefill
                    val snapTtft = latestTtft
                    val snapTok = latestTokCount
                    val snapThinking = latestThinking
                    viewModelScope.launch {
                        persistSnapshot(seq, snapText, snapDecode, snapPrefill, snapTtft, snapTok, thinking = snapThinking)
                    }
                }
            }
            persistSnapshot(++writeSeq, latestText, latestDecode, latestPrefill, latestTtft, latestTokCount, thinking = latestThinking)
            repository.touchSession(sessionId)
        } catch (e: CancellationException) {
            persistSnapshot(++writeSeq, latestText.ifBlank { "Stopped." }, latestDecode, latestPrefill, latestTtft, latestTokCount, thinking = latestThinking)
            throw e
        } catch (e: Exception) {
            persistSnapshot(
                ++writeSeq,
                e.localizedMessage ?: "Failed to generate reply.",
                null,
                null,
                null,
                null,
                isError = true
            )
        } finally {
            _isEngineWarm.value = runner.isEngineWarm()
            updateSessionLiveStats(sessionId) { it.copy(liveDecodeTps = null) }
            if (generatingSessionId == sessionId) {
                generatingSessionId = null
            }
            if (_generatingCharacterId.value == characterId) {
                _generatingCharacterId.value = null
                _isCharacterChatStreaming.value = false
                _characterChatLoadingEngine.value = false
            }
        }
    }

    private fun applyCompletedResult(mode: BackendMode, result: InferenceResult) {
        val cfg = _tuningConfig.value
        val bwGbps = BandwidthMetrics.analyze(
            decodeTps = result.decodeTps,
            contextTokensUsed = (result.prefillTokensActual ?: result.promptTokensEst) + result.generatedTokens,
            config = cfg
        ).achievedGbps
        _raceSlots.update { current ->
            current.toMutableMap().apply {
                put(
                    mode,
                    RaceSlotState(
                        mode = mode,
                        phase = SlotRunPhase.DONE,
                        streamedText = result.outputText,
                        prefillTps = result.prefillTps,
                        decodeTps = result.decodeTps,
                        ttftMs = result.ttftMs,
                        loadTimeMs = result.loadTimeMs,
                        handoffMs = result.handoffMs,
                        generatedTokens = result.generatedTokens,
                        prefillTokensActual = result.prefillTokensActual,
                        liveDecodeTps = result.decodeTps,
                        achievedBandwidthGbps = bwGbps,
                        ramDeltaMb = result.ramDeltaMb,
                        tempStartC = result.tempStartC,
                        tempEndC = result.tempEndC,
                        isNativeBenchmark = result.isNativeBenchmark,
                        nativeMarksSummary = result.nativeMarksSummary
                    )
                )
            }
        }
        _arenaLiveStats.update { prev ->
            prev.copy(
                liveDecodeTps = null,
                lastDecodeTps = result.decodeTps,
                lastGeneratedTokens = result.generatedTokens,
                lastTtftMs = result.ttftMs,
                promptTokens = result.prefillTokensActual ?: result.promptTokensEst,
                achievedBandwidthGbps = bwGbps
            )
        }
    }

    private suspend fun persistResult(
        model: ModelImportState.Ready,
        config: TuningConfig,
        result: InferenceResult
    ) {
        val beatsCpu = result.decodeTps > RecordBaselines.CPU_DECODE_TPS &&
            result.prefillTps > RecordBaselines.CPU_PREFILL_TPS
        val beatsGpu = result.decodeTps > RecordBaselines.GPU_DECODE_TPS &&
            result.prefillTps > RecordBaselines.GPU_PREFILL_TPS
        repository.saveRun(
            BenchmarkRun(
                backendMode = result.backendMode.name,
                modelName = model.fileName,
                modelSizeBytes = model.sizeBytes,
                cpuThreads = config.cpuThreads,
                maxContextTokens = config.maxContextTokens,
                cacheEnabled = config.enableDiskCache,
                promptTokensEst = result.promptTokensEst,
                generatedTokens = result.generatedTokens,
                prefillTps = result.prefillTps,
                decodeTps = result.decodeTps,
                ttftMs = result.ttftMs,
                loadTimeMs = result.loadTimeMs,
                handoffMs = result.handoffMs,
                ramDeltaMb = result.ramDeltaMb,
                tempStartC = result.tempStartC,
                tempEndC = result.tempEndC,
                thermalStatus = result.thermalStatusLabel,
                isNativeBenchmark = result.isNativeBenchmark,
                beatsCpuRecord = beatsCpu,
                beatsGpuRecord = beatsGpu,
                outputSnippet = result.outputText.take(220)
            )
        )
    }

    // -------------------------------------------------------------------------
    // Multimodal Attachments (Images, Audio, Documents/PDFs)
    // -------------------------------------------------------------------------

    fun setImageMaxEdgePx(px: Int) {
        val clamped = px.coerceIn(256, 2048)
        _imageMaxEdgePx.value = clamped
        settingsStore.saveImageMaxEdgePx(clamped)
    }

    fun removeChatPendingAttachment(id: String) {
        _chatPendingAttachments.update { list -> list.filterNot { it.id == id } }
    }

    fun removeCharacterPendingAttachment(id: String) {
        _characterPendingAttachments.update { list -> list.filterNot { it.id == id } }
    }

    fun attachImageToChat(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isProcessingAttachment.value = true
            runCatching {
                AttachmentProcessor.processImage(getApplication(), uri, _imageMaxEdgePx.value)
            }.onSuccess { att ->
                _chatPendingAttachments.update { (it + att).takeLast(6) }
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to attach image.")
            }
            _isProcessingAttachment.value = false
        }
    }

    fun attachAudioToChat(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isProcessingAttachment.value = true
            runCatching {
                AttachmentProcessor.processAudio(getApplication(), uri)
            }.onSuccess { att ->
                _chatPendingAttachments.update { (it + att).takeLast(6) }
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to attach audio.")
            }
            _isProcessingAttachment.value = false
        }
    }

    fun attachDocumentToChat(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isProcessingAttachment.value = true
            runCatching {
                AttachmentProcessor.processDocument(getApplication(), uri, _imageMaxEdgePx.value)
            }.onSuccess { items ->
                _chatPendingAttachments.update { (it + items).takeLast(6) }
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to attach file.")
            }
            _isProcessingAttachment.value = false
        }
    }

    fun attachImageToCharacter(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isProcessingAttachment.value = true
            runCatching {
                AttachmentProcessor.processImage(getApplication(), uri, _imageMaxEdgePx.value)
            }.onSuccess { att ->
                _characterPendingAttachments.update { (it + att).takeLast(6) }
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to attach image.")
            }
            _isProcessingAttachment.value = false
        }
    }

    fun attachAudioToCharacter(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isProcessingAttachment.value = true
            runCatching {
                AttachmentProcessor.processAudio(getApplication(), uri)
            }.onSuccess { att ->
                _characterPendingAttachments.update { (it + att).takeLast(6) }
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to attach audio.")
            }
            _isProcessingAttachment.value = false
        }
    }

    fun attachDocumentToCharacter(uri: Uri, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isProcessingAttachment.value = true
            runCatching {
                AttachmentProcessor.processDocument(getApplication(), uri, _imageMaxEdgePx.value)
            }.onSuccess { items ->
                _characterPendingAttachments.update { (it + items).takeLast(6) }
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to attach file.")
            }
            _isProcessingAttachment.value = false
        }
    }

    // -------------------------------------------------------------------------
    // Live Chunked Transcribe
    // -------------------------------------------------------------------------

    fun setTranscribeEngineMode(mode: TranscribeEngineMode) {
        _transcribeEngineMode.value = mode
        settingsStore.saveTranscribeEngineMode(mode)
    }

    fun setTranscribeRecordMode(mode: TranscribeRecordMode) {
        _transcribeRecordMode.value = mode
        settingsStore.saveTranscribeRecordMode(mode)
    }

    fun setTranscribeNoiseGate(enabled: Boolean) {
        _transcribeNoiseGate.value = enabled
        settingsStore.saveTranscribeNoiseGateEnabled(enabled)
    }

    fun setTranscribeMaxChunkSec(sec: Int) {
        val clamped = sec.coerceIn(6, 30)
        _transcribeMaxChunkSec.value = clamped
        settingsStore.saveTranscribeMaxChunkSec(clamped)
    }

    private fun resolveTranscribeModelPath(): String? {
        val custom = _listeningModelPath.value?.takeIf { File(it).exists() }
        if (custom != null) return custom
        return (_modelState.value as? ModelImportState.Ready)?.localPath
    }

    fun startTranscribing() {
        val mode = _transcribeEngineMode.value
        if (mode == TranscribeEngineMode.CHUNK_EXACT) {
            cancelInference()
            stopGpuAutoTune()
            stopCpuAutoTune()
            stopChat()
            stopCharacterChat()
        }
        transcriber.start(
            engineMode = mode,
            noiseGateEnabled = _transcribeNoiseGate.value,
            maxChunkSec = _transcribeMaxChunkSec.value,
            modelPath = resolveTranscribeModelPath(),
            backendMode = _chatBackend.value,
            tuningConfig = _tuningConfig.value
        )
    }

    fun stopTranscribing() {
        transcriber.stop()
    }

    fun retryTranscribeChunk(chunkIndex: Int) {
        transcriber.retryChunk(
            chunkIndex = chunkIndex,
            modelPath = resolveTranscribeModelPath(),
            backendMode = _chatBackend.value,
            tuningConfig = _tuningConfig.value
        )
    }

    fun clearTranscript() {
        transcriber.clearAll()
    }

    fun toggleTranscribeCleanUp() {
        transcriber.toggleCleanUp()
    }

    fun polishTranscriptWithModel() {
        val modelPath = resolveTranscribeModelPath() ?: return
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()
        transcriber.polishWithModel(
            modelPath = modelPath,
            backendMode = _chatBackend.value,
            tuningConfig = _tuningConfig.value
        )
    }

    fun hasModelForTranscribePolish(): Boolean = resolveTranscribeModelPath() != null

    /**
     * Immediately sends a transcript in Temporary/AI Chat mode and triggers an AI response.
     * Returns true if generation started immediately, or false if no model is loaded (draft kept).
     */
    fun sendTranscriptToChatAndRespond(transcript: String): Boolean {
        val clean = transcript.trim()
        if (clean.isEmpty()) return false
        val ready = _modelState.value as? ModelImportState.Ready
        return if (ready != null) {
            if (_isChatStreaming.value) stopChat()
            sendChatMessage(overrideText = clean)
            true
        } else {
            val existingDraft = _chatDraft.value.trim()
            _chatDraft.value = if (existingDraft.isEmpty()) clean else "$existingDraft\n$clean"
            false
        }
    }

    fun ensureVoiceTtsReady() {
        voiceCall.ensureTtsInitialized()
    }

    fun setCallBargeInEnabled(enabled: Boolean) {
        _callBargeInEnabled.value = enabled
        settingsStore.saveCallBargeInEnabled(enabled)
        voiceCall.updateRuntimeOptions(bargeIn = enabled, fillerCue = _callFillerEnabled.value)
    }

    fun setCallFillerEnabled(enabled: Boolean) {
        _callFillerEnabled.value = enabled
        settingsStore.saveCallFillerEnabled(enabled)
        voiceCall.updateRuntimeOptions(bargeIn = _callBargeInEnabled.value, fillerCue = enabled)
    }

    fun setCallShowCaptions(show: Boolean) {
        _callShowCaptions.value = show
        settingsStore.saveCallShowCaptions(show)
    }

    fun saveTempCallVoice(settings: CallVoiceSettings) {
        val clean = CallVoiceSettings.standardTempDefault(
            pitch = settings.safePitch,
            rate = settings.safeRate,
            voiceName = settings.voiceName
        )
        _tempCallVoice.value = clean
        settingsStore.saveTempCallPitch(clean.safePitch)
        settingsStore.saveTempCallRate(clean.safeRate)
        settingsStore.saveTempCallVoiceName(clean.voiceName)
        if (voiceCall.state.value.target is CallTarget.TempChat) {
            voiceCall.applyVoiceSettings(clean)
        }
    }

    fun saveCharacterCallVoice(characterId: String, settings: CallVoiceSettings) {
        viewModelScope.launch {
            repository.updateCharacterVoiceSettings(
                id = characterId,
                presetId = settings.preset?.id,
                pitch = settings.safePitch,
                rate = settings.safeRate,
                voiceName = settings.voiceName,
                skipActions = settings.skipActions
            )
            val target = voiceCall.state.value.target
            if (target is CallTarget.Character && target.cardId == characterId) {
                voiceCall.applyVoiceSettings(settings.copy(isStandardTts = false))
            }
        }
    }

    fun previewCallVoice(settings: CallVoiceSettings, speakerName: String? = null) {
        val sample = if (speakerName.isNullOrBlank()) {
            "Hey, I'm ready to chat."
        } else {
            "Hey, it's $speakerName. Ready to talk."
        }
        voiceCall.previewVoice(settings, sample)
    }

    fun stopVoicePreview() {
        voiceCall.stopPreview()
    }

    fun ensureVoiceTtsInitialized() {
        voiceCall.ensureTtsInitialized()
    }

    fun clearVoicePreviewError() {
        voiceCall.clearErrorMessage()
    }

    fun downloadNeuralVoicePack(target: KokoroPackVariant = KokoroPackVariant.KITTEN_NANO_V0_8) {
        voiceCall.neuralModelManager.startDownload(target)
    }

    fun importNeuralVoicePack(uri: Uri) {
        voiceCall.neuralModelManager.importFromUri(uri)
    }

    fun cancelNeuralVoicePackTask() {
        voiceCall.neuralModelManager.cancelActiveTask()
    }

    fun deleteNeuralVoicePack() {
        voiceCall.neuralModelManager.deletePack {
            voiceCall.unloadNeuralEngine()
        }
    }

    fun refreshNeuralVoicePack() {
        voiceCall.neuralModelManager.refreshInstalledState()
        voiceCall.refreshActiveEngineLabel()
    }

    fun startTempVoiceCall(onError: (String) -> Unit = {}) {
        val ready = _modelState.value as? ModelImportState.Ready
        if (ready == null) {
            onError("Load a Gemma 4 .litertlm model before starting a call.")
            return
        }
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()

        val backend = _chatBackend.value
        val config = _tuningConfig.value.copy(enableThinking = false)
        val priorHistory = _chatMessages.value
            .filter { !it.isError && it.text.isNotBlank() && !it.isStreaming }
            .map { (if (it.role == ChatRole.ASSISTANT) "assistant" else "user") to it.text }
        val sessionId = _activeAiSessionId.value
        val callAppendix = CallTurnBudget.buildCallSystemAppendix(
            isCharacterMode = false,
            maxTokens = 160,
            includeTurnLengthHint = false
        )

        voiceCall.startCall(
            target = CallTarget.TempChat,
            voiceSettings = _tempCallVoice.value,
            bargeIn = _callBargeInEnabled.value,
            fillerCue = _callFillerEnabled.value,
            prepareBeforeListening = { onStatus ->
                runner.preloadCallSession(
                    modelPath = ready.localPath,
                    backendMode = backend,
                    config = config,
                    ownerKey = "ai_chat_${sessionId ?: "temp"}",
                    systemInstruction = callAppendix,
                    initialHistory = priorHistory,
                    isRoleplayMode = false,
                    onStatus = onStatus
                )
            }
        ) { userText, maxOutputTokens, onDelta, onTtft ->
            executeTempCallTurn(ready, userText, maxOutputTokens, onDelta, onTtft)
        }
    }

    fun startCharacterVoiceCall(card: CharacterCardEntity, onError: (String) -> Unit = {}) {
        val ready = _modelState.value as? ModelImportState.Ready
        if (ready == null) {
            onError("Load a Gemma 4 .litertlm model before calling ${card.name}.")
            return
        }
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()

        val voiceSettings = CallVoiceSettings.forCharacter(card)
        val backend = _chatBackend.value
        voiceCall.startCall(
            target = CallTarget.Character(card.id, card.name, card.avatarPath),
            voiceSettings = voiceSettings,
            bargeIn = _callBargeInEnabled.value,
            fillerCue = _callFillerEnabled.value,
            prepareBeforeListening = { onStatus ->
                onStatus("Loading ${card.name}'s history…")
                val sessionId = _activeSessionId.value ?: ensureActiveSession(card.id).also {
                    if (_activeCharacterId.value == card.id) _activeSessionId.value = it
                }
                val latestCard = repository.getCharacterById(card.id) ?: card
                val session = repository.getSessionById(sessionId)
                val existingMsgs = repository.getSessionMessages(card.id, sessionId)
                val priorHistory = existingMsgs
                    .filter { !it.isError && it.content.isNotBlank() }
                    .map { it.role to it.content }
                val pinnedPairs = existingMsgs
                    .filter { it.isPinned && !it.isError && it.content.isNotBlank() }
                    .map { it.role to it.content }
                val resolvedRp = resolveEffectiveRoleplayBoost(latestCard, _tuningConfig.value)
                val baseSysPrompt = CharacterCardCodec.buildSystemPrompt(
                    card = latestCard,
                    userName = _userPersonaName.value,
                    userPersonaDescription = _userPersonaDescription.value,
                    memoryNote = session?.memoryNote.orEmpty(),
                    pinnedMessages = pinnedPairs,
                    rpBoostEnabled = resolvedRp.enabled,
                    rpBoostStyle = resolvedRp.style,
                    rpSceneGrounding = resolvedRp.sceneGrounding,
                    rpAntiSlop = resolvedRp.antiSlop,
                    rpInitiative = resolvedRp.initiative,
                    rpNsfw = resolvedRp.nsfw,
                    rpDynamic = resolvedRp.dynamic,
                    isCallMode = true
                )
                val callAppendix = CallTurnBudget.buildCallSystemAppendix(
                    isCharacterMode = true,
                    maxTokens = 192,
                    characterName = latestCard.name,
                    includeTurnLengthHint = false
                )
                val sysPrompt = "$baseSysPrompt\n\n$callAppendix"
                val effectiveConfig = resolvedRp.applyTo(_tuningConfig.value).copy(
                    enableThinking = false,
                    temperature = (latestCard.temperatureOverride ?: _tuningConfig.value.temperature).coerceIn(0f, 2f),
                    topP = latestCard.topPOverride ?: _tuningConfig.value.topP,
                    topK = latestCard.topKOverride ?: _tuningConfig.value.topK
                )
                runner.preloadCallSession(
                    modelPath = ready.localPath,
                    backendMode = backend,
                    config = effectiveConfig,
                    ownerKey = "char_${card.id}_$sessionId",
                    systemInstruction = sysPrompt,
                    initialHistory = priorHistory,
                    isRoleplayMode = true,
                    onStatus = onStatus
                )
            }
        ) { userText, maxOutputTokens, onDelta, onTtft ->
            executeCharacterCallTurn(ready, card.id, userText, maxOutputTokens, onDelta, onTtft)
        }
    }

    fun endVoiceCall() {
        voiceCall.endCall()
    }

    fun toggleCallMute() {
        voiceCall.toggleMute()
    }

    fun interruptVoiceCall() {
        voiceCall.interruptAndListen()
    }

    private suspend fun executeTempCallTurn(
        ready: ModelImportState.Ready,
        userText: String,
        maxOutputTokens: Int,
        onDelta: (String) -> Unit,
        onTtft: (Long) -> Unit
    ): CallTurnResult {
        val backend = _chatBackend.value
        val config = _tuningConfig.value.copy(enableThinking = false)
        val priorHistory = _chatMessages.value
            .filter { !it.isError && it.text.isNotBlank() && !it.isStreaming }
            .map { (if (it.role == ChatRole.ASSISTANT) "assistant" else "user") to it.text }

        val sessionId = ensureActiveAiSession(initialTitle = WebSourceCodec.autoTitleFromPrompt(userText))
        if (priorHistory.isEmpty()) {
            repository.renameAiChatSession(sessionId, WebSourceCodec.autoTitleFromPrompt(userText))
        }
        val userTokCount = AlternativeSwipeCodec.estimateTokens(userText)
        val userDbId = repository.addAiChatMessage(
            AiChatMessageEntity(
                sessionId = sessionId,
                role = "user",
                content = userText,
                tokenCount = userTokCount
            )
        )
        val assistantDbId = repository.addAiChatMessage(
            AiChatMessageEntity(
                sessionId = sessionId,
                role = "assistant",
                content = "",
                backendMode = backend.name,
                alternativesJson = AlternativeSwipeCodec.encodeAlternatives(listOf("")),
                activeAlternativeIndex = 0
            )
        )
        repository.touchAiChatSession(sessionId)

        _chatMessages.update {
            it + ChatMessage(id = userDbId, role = ChatRole.USER, text = userText, tokenCount = userTokCount) +
                ChatMessage(
                    id = assistantDbId,
                    role = ChatRole.ASSISTANT,
                    text = "",
                    isStreaming = true,
                    backendMode = backend,
                    alternatives = listOf(""),
                    activeAlternativeIndex = 0,
                    statusNote = "Voice Call • Cap $maxOutputTokens"
                )
        }

        val callPromptAppendix = CallTurnBudget.buildCallSystemAppendix(
            isCharacterMode = false,
            maxTokens = maxOutputTokens,
            includeTurnLengthHint = false
        )
        val turnPlan = FrontierPromptOptimizer.buildTurnPlan(
            prompt = userText,
            hasWebEvidence = false,
            frontierModeEnabled = _frontierModeEnabled.value,
            baseConfig = config
        )
        val sysInstruction = listOfNotNull(turnPlan.systemInstruction, callPromptAppendix)
            .joinToString("\n\n")
        val paceHint = CallTurnBudget.buildCallTurnPaceHint(maxOutputTokens)

        var prevLen = 0
        var latestText = ""
        var latestDecode: Double? = null
        var latestPrefill: Double? = null
        var latestTtft: Long? = null
        var latestTok = 0
        var ttftSent = false

        try {
            runner.sendChatMessage(
                modelPath = ready.localPath,
                backendMode = backend,
                prompt = userText,
                config = config,
                ownerKey = "ai_chat_$sessionId",
                systemInstruction = sysInstruction,
                ephemeralSuffix = paceHint,
                initialHistory = priorHistory,
                samplerOverride = turnPlan.samplerOverride,
                maxOutputTokens = maxOutputTokens
            ) { update ->
                val full = update.textSoFar
                if (full.length > prevLen) {
                    val delta = full.substring(prevLen)
                    prevLen = full.length
                    onDelta(delta)
                }
                latestText = full
                latestDecode = update.decodeTps ?: latestDecode
                latestPrefill = update.prefillTps ?: latestPrefill
                latestTtft = update.ttftMs ?: latestTtft
                if (!ttftSent && update.ttftMs != null) {
                    ttftSent = true
                    onTtft(update.ttftMs)
                }
                latestTok = update.generatedTokens.takeIf { it > 0 }
                    ?: AlternativeSwipeCodec.estimateTokens(full)
                _chatMessages.update { list ->
                    list.map { m ->
                        if (m.id == assistantDbId) {
                            m.copy(
                                text = full,
                                isStreaming = !update.done,
                                decodeTps = latestDecode,
                                prefillTps = latestPrefill,
                                ttftMs = latestTtft,
                                tokenCount = latestTok,
                                alternatives = listOf(full)
                            )
                        } else m
                    }
                }
            }
        } finally {
            val saved = latestText.ifBlank { "…" }
            _chatMessages.update { list ->
                list.map { m ->
                    if (m.id == assistantDbId) m.copy(text = saved, isStreaming = false, alternatives = listOf(saved))
                    else m
                }
            }
            repository.updateAiChatMessageFull(
                id = assistantDbId,
                content = saved,
                backendMode = backend.name,
                decodeTps = latestDecode,
                prefillTps = latestPrefill,
                ttftMs = latestTtft,
                tokenCount = latestTok.takeIf { it > 0 },
                isError = false,
                alternatives = listOf(saved),
                activeIndex = 0,
                metrics = listOf(SwipeMetric(backend.name, latestDecode, latestPrefill, latestTtft, latestTok.takeIf { it > 0 })),
                sources = emptyList(),
                thinkingText = null
            )
            repository.touchAiChatSession(sessionId)
        }
        return CallTurnResult(
            userText = userText,
            assistantText = latestText,
            decodeTps = latestDecode,
            prefillTps = latestPrefill,
            ttftMs = latestTtft,
            ttfaMs = null,
            tokenCount = latestTok,
            maxOutputTokens = maxOutputTokens
        )
    }

    private suspend fun executeCharacterCallTurn(
        ready: ModelImportState.Ready,
        characterId: String,
        userText: String,
        maxOutputTokens: Int,
        onDelta: (String) -> Unit,
        onTtft: (Long) -> Unit
    ): CallTurnResult {
        val sessionId = _activeSessionId.value ?: ensureActiveSession(characterId).also {
            if (_activeCharacterId.value == characterId) _activeSessionId.value = it
        }
        val card = repository.getCharacterById(characterId)
            ?: throw IllegalStateException("Character no longer available.")
        val session = repository.getSessionById(sessionId)
        val existingMsgs = repository.getSessionMessages(characterId, sessionId)
        val priorHistory = existingMsgs
            .filter { !it.isError && it.content.isNotBlank() }
            .map { it.role to it.content }
        val pinnedPairs = existingMsgs
            .filter { it.isPinned && !it.isError && it.content.isNotBlank() }
            .map { it.role to it.content }

        if (existingMsgs.none { it.role == "user" }) {
            repository.renameSession(sessionId, AlternativeSwipeCodec.buildSessionTitle(userText))
        }

        val backend = _chatBackend.value
        repository.addCharacterMessage(
            CharacterMessageEntity(
                characterId = characterId,
                sessionId = sessionId,
                role = "user",
                content = userText,
                tokenCount = AlternativeSwipeCodec.estimateTokens(userText)
            )
        )
        val assistantMsgId = repository.addCharacterMessage(
            CharacterMessageEntity(
                characterId = characterId,
                sessionId = sessionId,
                role = "assistant",
                content = "",
                backendMode = backend.name,
                alternativesJson = AlternativeSwipeCodec.encodeAlternatives(listOf("")),
                activeAlternativeIndex = 0
            )
        )
        repository.touchSession(sessionId)
        repository.touchCharacter(characterId)

        val resolvedRp = resolveEffectiveRoleplayBoost(card, _tuningConfig.value)
        val baseSysPrompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = _userPersonaName.value,
            userPersonaDescription = _userPersonaDescription.value,
            memoryNote = session?.memoryNote.orEmpty(),
            pinnedMessages = pinnedPairs,
            rpBoostEnabled = resolvedRp.enabled,
            rpBoostStyle = resolvedRp.style,
            rpSceneGrounding = resolvedRp.sceneGrounding,
            rpAntiSlop = resolvedRp.antiSlop,
            rpInitiative = resolvedRp.initiative,
            rpNsfw = resolvedRp.nsfw,
            rpDynamic = resolvedRp.dynamic,
            isCallMode = true
        )
        val callAppendix = CallTurnBudget.buildCallSystemAppendix(
            isCharacterMode = true,
            maxTokens = maxOutputTokens,
            characterName = card.name,
            includeTurnLengthHint = false
        )
        val sysPrompt = "$baseSysPrompt\n\n$callAppendix"
        val effectiveConfig = resolvedRp.applyTo(_tuningConfig.value).copy(
            enableThinking = false,
            temperature = (card.temperatureOverride ?: _tuningConfig.value.temperature).coerceIn(0f, 2f),
            topP = card.topPOverride ?: _tuningConfig.value.topP,
            topK = card.topKOverride ?: _tuningConfig.value.topK
        )
        val callDepthZeroCue = CharacterCardCodec.buildDepthZeroCue(
            charName = card.name,
            userName = _userPersonaName.value,
            rpBoostEnabled = resolvedRp.enabled,
            rpBoostStyle = resolvedRp.style,
            rpSceneGrounding = resolvedRp.sceneGrounding,
            rpAntiSlop = resolvedRp.antiSlop,
            rpInitiative = resolvedRp.initiative,
            rpNsfw = resolvedRp.nsfw,
            rpDynamic = resolvedRp.dynamic,
            latestUserMessage = userText,
            isCallMode = true
        )
        val paceHint = CallTurnBudget.buildCallTurnPaceHint(maxOutputTokens)
        val combinedSuffix = listOfNotNull(callDepthZeroCue, paceHint).joinToString(" ")

        var prevLen = 0
        var latestText = ""
        var latestDecode: Double? = null
        var latestPrefill: Double? = null
        var latestTtft: Long? = null
        var latestTok = 0
        var ttftSent = false

        try {
            runner.sendChatMessage(
                modelPath = ready.localPath,
                backendMode = backend,
                prompt = userText,
                config = effectiveConfig,
                ownerKey = "char_${characterId}_$sessionId",
                systemInstruction = sysPrompt,
                ephemeralSuffix = combinedSuffix,
                initialHistory = priorHistory,
                isRoleplayMode = true,
                maxOutputTokens = maxOutputTokens
            ) { update ->
                val full = update.textSoFar
                if (full.length > prevLen) {
                    val delta = full.substring(prevLen)
                    prevLen = full.length
                    onDelta(delta)
                }
                latestText = full
                latestDecode = update.decodeTps ?: latestDecode
                latestPrefill = update.prefillTps ?: latestPrefill
                latestTtft = update.ttftMs ?: latestTtft
                if (!ttftSent && update.ttftMs != null) {
                    ttftSent = true
                    onTtft(update.ttftMs)
                }
                latestTok = update.generatedTokens.takeIf { it > 0 }
                    ?: AlternativeSwipeCodec.estimateTokens(full)
            }
        } finally {
            val saved = latestText.ifBlank { "…" }
            repository.updateCharacterMessageFull(
                id = assistantMsgId,
                content = saved,
                backendMode = backend.name,
                decodeTps = latestDecode,
                prefillTps = latestPrefill,
                ttftMs = latestTtft,
                tokenCount = latestTok.takeIf { it > 0 },
                isError = false,
                alternatives = listOf(saved),
                activeIndex = 0,
                metrics = listOf(SwipeMetric(backend.name, latestDecode, latestPrefill, latestTtft, latestTok.takeIf { it > 0 })),
                thinkingText = null
            )
            repository.touchSession(sessionId)
            repository.touchCharacter(characterId)
        }
        return CallTurnResult(
            userText = userText,
            assistantText = latestText,
            decodeTps = latestDecode,
            prefillTps = latestPrefill,
            ttftMs = latestTtft,
            ttfaMs = null,
            tokenCount = latestTok,
            maxOutputTokens = maxOutputTokens
        )
    }

    fun importListeningModel(uri: Uri, onDone: (Result<String>) -> Unit = {}) {
        viewModelScope.launch {
            _isImportingListeningModel.value = true
            val res = runCatching {
                val info = runner.importListeningModel(uri)
                _listeningModelPath.value = info.localPath
                settingsStore.saveListeningModelPath(info.localPath)
                refreshStorageBreakdown()
                info.fileName
            }
            _isImportingListeningModel.value = false
            onDone(res)
        }
    }

    fun clearListeningModel() {
        val old = _listeningModelPath.value
        _listeningModelPath.value = null
        settingsStore.saveListeningModelPath(null)
        if (!old.isNullOrBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { File(old).delete() }
                refreshStorageBreakdown()
            }
        }
    }

    fun refreshStorageBreakdown() {
        viewModelScope.launch(Dispatchers.IO) {
            val activeMain = (_modelState.value as? ModelImportState.Ready)?.localPath
            val activeAsr = _listeningModelPath.value
            _storageBreakdown.value = StorageCleanupManager.scan(
                context = getApplication(),
                activeMainModelPath = activeMain,
                activeListeningModelPath = activeAsr
            )
        }
    }

    fun cleanHeavyStorageJunk(onComplete: (StorageCleanupResult) -> Unit = {}) {
        if (_isCleaningStorage.value) return
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()
        activePreloadJob?.cancel()
        viewModelScope.launch {
            _isCleaningStorage.value = true
            try {
                runner.closeChatSession()
                _isEngineWarm.value = false
                val activeMain = (_modelState.value as? ModelImportState.Ready)?.localPath
                val activeAsr = _listeningModelPath.value
                val result = withContext(Dispatchers.IO) {
                    StorageCleanupManager.cleanHeavyCachesAndJunk(
                        context = getApplication(),
                        activeMainModelPath = activeMain,
                        activeListeningModelPath = activeAsr
                    )
                }
                _storageBreakdown.value = result.breakdown
                _npuCacheSizeMb.value = runner.getNpuCacheSizeMb()
                _cpuAutoTuneState.update { it.copy(cpuCacheSizeMb = runner.getCpuCacheSizeMb()) }
                _npuSections.value = MediaTekNpuProbe.scanStagedSections(getApplication())
                refreshNpuProbe()
                refreshModelDiagnostics(activeMain)
                onComplete(result)
            } finally {
                _isCleaningStorage.value = false
            }
        }
    }

    fun clearListeningModelsStorage(onComplete: (StorageCleanupResult) -> Unit = {}) {
        if (_isCleaningStorage.value) return
        viewModelScope.launch {
            _isCleaningStorage.value = true
            try {
                val activeMain = (_modelState.value as? ModelImportState.Ready)?.localPath
                _listeningModelPath.value = null
                settingsStore.saveListeningModelPath(null)
                val result = withContext(Dispatchers.IO) {
                    StorageCleanupManager.clearListeningModels(
                        context = getApplication(),
                        activeMainModelPath = activeMain
                    )
                }
                _storageBreakdown.value = result.breakdown
                onComplete(result)
            } finally {
                _isCleaningStorage.value = false
            }
        }
    }

    fun clearAttachmentsStorage(onComplete: (StorageCleanupResult) -> Unit = {}) {
        if (_isCleaningStorage.value) return
        viewModelScope.launch {
            _isCleaningStorage.value = true
            try {
                val activeMain = (_modelState.value as? ModelImportState.Ready)?.localPath
                val activeAsr = _listeningModelPath.value
                val result = withContext(Dispatchers.IO) {
                    StorageCleanupManager.clearAttachments(
                        context = getApplication(),
                        activeMainModelPath = activeMain,
                        activeListeningModelPath = activeAsr
                    )
                }
                _storageBreakdown.value = result.breakdown
                onComplete(result)
            } finally {
                _isCleaningStorage.value = false
            }
        }
    }

    fun clearAllModelsStorage(onComplete: (StorageCleanupResult) -> Unit = {}) {
        if (_isCleaningStorage.value) return
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        stopCharacterChat()
        activePreloadJob?.cancel()
        activeImportJob?.cancel()
        viewModelScope.launch {
            _isCleaningStorage.value = true
            try {
                runner.closeChatSession()
                _isEngineWarm.value = false
                _listeningModelPath.value = null
                settingsStore.saveListeningModelPath(null)
                _modelState.value = ModelImportState.Unloaded
                _modelDiagnostics.value = null
                val result = withContext(Dispatchers.IO) {
                    StorageCleanupManager.clearAllModels(getApplication())
                }
                _storageBreakdown.value = result.breakdown
                _npuCacheSizeMb.value = 0.0
                _cpuAutoTuneState.update { it.copy(cpuCacheSizeMb = 0.0) }
                onComplete(result)
            } finally {
                _isCleaningStorage.value = false
            }
        }
    }

    override fun onCleared() {
        activeInferenceJob?.cancel()
        activeGpuTuneJob?.cancel()
        activeCpuTuneJob?.cancel()
        activeChatJob?.cancel()
        activeCharacterChatJob?.cancel()
        activeImportJob?.cancel()
        activePreloadJob?.cancel()
        transcriber.release()
        voiceCall.release()
        super.onCleared()
    }
}
