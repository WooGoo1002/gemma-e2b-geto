package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.EdgeTuneApp
import com.example.data.local.BenchmarkRun
import com.example.data.local.CharacterCardEntity
import com.example.data.local.CharacterChatSessionEntity
import com.example.data.local.CharacterMessageEntity
import com.example.data.local.CharacterSessionSummary
import com.example.data.local.TuningPreset
import com.example.engine.HardwareTelemetryProbe
import com.example.engine.HybridOptimizer
import com.example.engine.InferenceResult
import com.example.engine.canShareWarmEngine
import com.example.model.AlternativeSwipeCodec
import com.example.model.BackendMode
import com.example.model.BandwidthMetrics
import com.example.model.BestRecords
import com.example.model.CharacterCardCodec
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
import com.example.model.LocalServerConfig
import com.example.model.LocalServerState
import com.example.model.ModelDiagnostics
import com.example.model.ModelImportState
import com.example.model.RaceSlotState
import com.example.model.RecordBaselines
import com.example.model.RooflineCalculator
import com.example.model.RooflineReport
import com.example.model.SlotRunPhase
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import com.example.server.LocalServerService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
import java.util.UUID

enum class ArenaRunMode { SINGLE, RACE_ALL_THREE }

enum class HistoryFilter(val label: String) {
    ALL("All"),
    CPU("CPU"),
    GPU("GPU"),
    HYBRID("Hybrid"),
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
            bestHybridPrefill = runs.filter { it.backendMode == "HYBRID" }.maxOfOrNull { it.prefillTps }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BestRecords())

    private val _tuningConfig = container.tuningConfig
    val tuningConfig: StateFlow<TuningConfig> = _tuningConfig.asStateFlow()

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
            BackendMode.HYBRID to RaceSlotState(BackendMode.HYBRID)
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

    private val _chatFontSizeSp = MutableStateFlow(settingsStore.loadChatFontSizeSp())
    val chatFontSizeSp: StateFlow<Int> = _chatFontSizeSp.asStateFlow()

    fun setChatFontSizeSp(fontSizeSp: Int) {
        val clamped = fontSizeSp.coerceIn(12, 24)
        _chatFontSizeSp.value = clamped
        settingsStore.saveChatFontSizeSp(clamped)
    }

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
                        lastPreview = last?.content?.replace("\n", " ")?.trim().orEmpty(),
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

    private val _characterLiveStats = MutableStateFlow(LiveTokenStats())
    val characterLiveStats: StateFlow<LiveTokenStats> = _characterLiveStats.asStateFlow()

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
        }
        container.apiServerManager.refreshNetworkUrls(container.serverConfig.value.port)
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
        activeInferenceJob = viewModelScope.launch {
            try {
                for (mode in targets) {
                    refreshTelemetry()
                    try {
                        val result = runner.runSingleBackend(
                            modelPath = ready.localPath,
                            mode = mode,
                            prompt = prompt,
                            config = config
                        ) { progress ->
                            _raceSlots.update { current ->
                                current.toMutableMap().apply {
                                    val prev = current[mode] ?: RaceSlotState(mode)
                                    put(
                                        mode,
                                        prev.copy(
                                            phase = progress.phase,
                                            streamedText = progress.textSoFar.ifEmpty { prev.streamedText },
                                            generatedTokens = progress.generatedTokens.coerceAtLeast(prev.generatedTokens),
                                            loadTimeMs = progress.loadTimeMs ?: prev.loadTimeMs,
                                            ttftMs = progress.ttftMs ?: prev.ttftMs,
                                            handoffMs = progress.handoffMs ?: prev.handoffMs
                                        )
                                    )
                                }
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

    fun applyBandwidthMaxPreset() {
        val hasSpec = _modelDiagnostics.value?.hasSpeculativeSupport ?: false
        updateTuning { current -> HybridOptimizer.applyBandwidthMaxPreset(current, hasSpec) }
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

    fun startNewChat() {
        stopChat()
        _chatMessages.value = emptyList()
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
                        )
                    }
                }
            }
        }
    }

    fun regenerateLastAssistantReply() {
        if (_isChatStreaming.value) return
        val current = _chatMessages.value
        val lastUserIdx = current.indexOfLast { it.role == ChatRole.USER }
        if (lastUserIdx < 0) return
        val prompt = current[lastUserIdx].text
        val lastMsg = current.lastOrNull()
        if (lastMsg != null && lastMsg.role == ChatRole.ASSISTANT && !lastMsg.isError) {
            val priorHistory = current.take(lastUserIdx)
                .filter { !it.isError && it.text.isNotBlank() && !it.isStreaming }
                .map { (if (it.role == ChatRole.ASSISTANT) "assistant" else "user") to it.text }
            streamAssistantTurn(
                prompt = prompt,
                priorHistory = priorHistory,
                targetAssistantId = lastMsg.id,
                appendAlternative = true
            )
        } else {
            sendChatMessage(overrideText = prompt)
        }
    }

    fun sendChatMessage(overrideText: String? = null) {
        val text = (overrideText ?: _chatDraft.value).trim()
        if (text.isEmpty() || _isChatStreaming.value) return
        val ready = _modelState.value as? ModelImportState.Ready ?: return
        _chatDraft.value = ""

        val backend = _chatBackend.value
        val priorHistory = _chatMessages.value
            .filter { !it.isError && it.text.isNotBlank() && !it.isStreaming }
            .map { (if (it.role == ChatRole.ASSISTANT) "assistant" else "user") to it.text }

        val userMsg = ChatMessage(
            id = nextChatId++,
            role = ChatRole.USER,
            text = text,
            tokenCount = AlternativeSwipeCodec.estimateTokens(text)
        )
        val assistantId = nextChatId++
        val assistantMsg = ChatMessage(
            id = assistantId,
            role = ChatRole.ASSISTANT,
            text = "",
            isStreaming = true,
            backendMode = backend,
            alternatives = listOf(""),
            activeAlternativeIndex = 0
        )
        _chatMessages.update { it + userMsg + assistantMsg }
        streamAssistantTurn(
            prompt = text,
            priorHistory = priorHistory,
            targetAssistantId = assistantId,
            appendAlternative = false,
            readyModel = ready
        )
    }

    private fun streamAssistantTurn(
        prompt: String,
        priorHistory: List<Pair<String, String>>,
        targetAssistantId: Long,
        appendAlternative: Boolean,
        readyModel: ModelImportState.Ready? = _modelState.value as? ModelImportState.Ready
    ) {
        val ready = readyModel ?: return
        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopCharacterChat()

        val backend = _chatBackend.value
        val config = _tuningConfig.value

        val existingAlts: List<String>
        val existingMeta: List<SwipeMetric>
        val activeIndex: Int
        if (appendAlternative) {
            val target = _chatMessages.value.firstOrNull { it.id == targetAssistantId } ?: return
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
                            alternativeMetrics = existingMeta
                        )
                    } else m
                }
            }
        } else {
            existingAlts = listOf("")
            existingMeta = listOf(SwipeMetric(backendMode = backend.name))
            activeIndex = 0
        }

        _isChatStreaming.value = true
        _chatLoadingEngine.value = false
        _chatLiveStats.update { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

        activeChatJob = viewModelScope.launch {
            try {
                runner.sendChatMessage(
                    modelPath = ready.localPath,
                    backendMode = backend,
                    prompt = prompt,
                    config = config,
                    ownerKey = "temp_assistant",
                    systemInstruction = "You are a helpful, clear, and concise on-device AI assistant.",
                    initialHistory = priorHistory
                ) { update ->
                    _chatLoadingEngine.value = update.isLoadingEngine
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
                        lastGeneratedTokens = update.generatedTokens.coerceAtLeast(if (update.textSoFar.isEmpty()) 0 else AlternativeSwipeCodec.estimateTokens(update.textSoFar)),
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
                                    alternativeMetrics = nextMeta
                                )
                            } else msg
                        }
                    }
                }
            } catch (e: CancellationException) {
                _chatMessages.update { list ->
                    list.map { msg ->
                        if (msg.id == targetAssistantId) {
                            val stoppedText = msg.text.ifBlank { "Stopped." }
                            val nextAlts = msg.safeAlternatives.toMutableList()
                            if (activeIndex in nextAlts.indices) nextAlts[activeIndex] = stoppedText
                            msg.copy(isStreaming = false, text = stoppedText, alternatives = nextAlts)
                        } else msg
                    }
                }
                throw e
            } catch (e: Exception) {
                _chatMessages.update { list ->
                    list.map { msg ->
                        if (msg.id == targetAssistantId) {
                            val errText = e.localizedMessage ?: "Failed to generate reply."
                            val nextAlts = msg.safeAlternatives.toMutableList()
                            if (activeIndex in nextAlts.indices) nextAlts[activeIndex] = errText
                            msg.copy(isStreaming = false, isError = true, text = errText, alternatives = nextAlts)
                        } else msg
                    }
                }
            } finally {
                _isChatStreaming.value = false
                _chatLoadingEngine.value = false
                _chatLiveStats.update { it.copy(liveDecodeTps = null) }
                _isEngineWarm.value = runner.isEngineWarm()
            }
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
        _characterChatDraft.value = ""
        viewModelScope.launch {
            val sessionId = ensureActiveSession(characterId)
            _activeSessionId.value = sessionId
            val card = repository.getCharacterById(characterId)
            val msgs = repository.getSessionMessages(characterId, sessionId)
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
            if (_activeCharacterId.value == characterId) {
                _activeSessionId.value = newSessionId
            }
            _characterLiveStats.value = LiveTokenStats()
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
            if (_activeCharacterId.value == characterId) {
                _activeSessionId.value = sessionId
            }
            _characterLiveStats.value = LiveTokenStats()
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
                }
            } else if (_activeSessionId.value == sessionId) {
                val nextId = remaining.first().id
                repository.setCharacterActiveSession(characterId, nextId)
                if (_activeCharacterId.value == characterId) {
                    _activeSessionId.value = nextId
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
        _generatingCharacterId.value = null
        _isCharacterChatStreaming.value = false
        _characterChatLoadingEngine.value = false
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
                activeSessionId = prev?.activeSessionId,
                createdAtMs = prev?.createdAtMs ?: now,
                updatedAtMs = now,
                lastChattedAtMs = prev?.lastChattedAtMs ?: 0L
            )
            repository.saveCharacter(entity)
            onSaved(id)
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
            _characterLiveStats.value = LiveTokenStats()
            runner.resetConversationOnly()
            _isEngineWarm.value = runner.isEngineWarm()
        }
    }

    fun deleteCharacterMessage(messageId: Long) {
        viewModelScope.launch {
            repository.deleteCharacterMessage(messageId)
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
        if (text.isEmpty() || _generatingCharacterId.value == characterId) return

        cancelInference()
        stopGpuAutoTune()
        stopCpuAutoTune()
        stopChat()
        if (_generatingCharacterId.value != null && _generatingCharacterId.value != characterId) {
            stopCharacterChat()
        }
        _characterChatDraft.value = ""

        _generatingCharacterId.value = characterId
        _isCharacterChatStreaming.value = true
        _characterChatLoadingEngine.value = false
        _characterLiveStats.update { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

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
            val session = repository.getSessionById(sessionId)
            val existingMsgs = repository.getSessionMessages(characterId, sessionId)
            val priorHistory = existingMsgs
                .filter { !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }
            val pinnedPairs = existingMsgs
                .filter { it.isPinned && !it.isError && it.content.isNotBlank() }
                .map { it.role to it.content }

            // Auto-title fresh chats on first user turn
            if (existingMsgs.none { it.role == "user" }) {
                repository.renameSession(sessionId, AlternativeSwipeCodec.buildSessionTitle(text))
            }

            repository.addCharacterMessage(
                CharacterMessageEntity(
                    characterId = characterId,
                    sessionId = sessionId,
                    role = "user",
                    content = text,
                    tokenCount = AlternativeSwipeCodec.estimateTokens(text)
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

            val sysPrompt = CharacterCardCodec.buildSystemPrompt(
                card = card,
                userName = _userPersonaName.value,
                userPersonaDescription = _userPersonaDescription.value,
                memoryNote = session?.memoryNote.orEmpty(),
                pinnedMessages = pinnedPairs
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
                priorHistory = priorHistory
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
        _characterLiveStats.update { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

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
            val prompt = msgs[lastUserIdx].content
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

            val sysPrompt = CharacterCardCodec.buildSystemPrompt(
                card = card,
                userName = _userPersonaName.value,
                userPersonaDescription = _userPersonaDescription.value,
                memoryNote = session?.memoryNote.orEmpty(),
                pinnedMessages = pinnedPairs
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
                priorHistory = priorHistory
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
        _characterLiveStats.update { it.copy(liveDecodeTps = null, lastGeneratedTokens = 0) }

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

            val sysPrompt = CharacterCardCodec.buildSystemPrompt(
                card = card,
                userName = _userPersonaName.value,
                userPersonaDescription = _userPersonaDescription.value,
                memoryNote = session?.memoryNote.orEmpty(),
                pinnedMessages = pinnedPairs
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
        priorHistory: List<Pair<String, String>>
    ) {
        val backend = _chatBackend.value
        val config = _tuningConfig.value
        val persistMutex = Mutex()
        var lastPersistNs = 0L
        var writeSeq = 0L
        var lastWrittenSeq = -1L
        var latestText = basePrefixText
        var latestDecode: Double? = null
        var latestPrefill: Double? = null
        var latestTtft: Long? = null
        var latestTokCount: Int? = null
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
            isError: Boolean = false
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
                    metrics = metaMutable.toList()
                )
            }
        }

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
                topKOverride = card.topKOverride
            ) { update ->
                _characterChatLoadingEngine.value = update.isLoadingEngine
                latestText = if (basePrefixText.isNotEmpty()) basePrefixText + update.textSoFar else update.textSoFar
                latestDecode = update.decodeTps ?: latestDecode
                latestPrefill = update.prefillTps ?: latestPrefill
                latestTtft = update.ttftMs ?: latestTtft
                val estTokens = update.generatedTokens.takeIf { it > 0 }
                    ?: AlternativeSwipeCodec.estimateTokens(latestText).takeIf { it > 0 }
                latestTokCount = estTokens ?: latestTokCount
                val nextCharCtxTokens = update.nativeContextTokens ?: update.promptTokens.coerceAtLeast(_characterLiveStats.value.promptTokens)
                val nextCharDecodeTps = latestDecode ?: _characterLiveStats.value.lastDecodeTps
                val charBwGbps = nextCharDecodeTps?.takeIf { it > 0.0 }?.let { tps ->
                    BandwidthMetrics.analyze(
                        decodeTps = tps,
                        contextTokensUsed = nextCharCtxTokens,
                        config = config,
                        majorFaultDelta = update.majorFaultDelta,
                        swapMb = update.swapMb
                    ).achievedGbps
                }
                _characterLiveStats.value = LiveTokenStats(
                    liveDecodeTps = if (!update.done) update.decodeTps else null,
                    lastDecodeTps = nextCharDecodeTps,
                    lastGeneratedTokens = latestTokCount ?: 0,
                    lastTtftMs = latestTtft ?: _characterLiveStats.value.lastTtftMs,
                    promptTokens = nextCharCtxTokens,
                    shiftedTurnCount = update.shiftedTurnCount,
                    keptPrefixTokens = update.keptPrefixTokens,
                    didReuseShiftAnchor = update.didReuseShiftAnchor,
                    didCloneCheckpoint = update.didCloneCheckpoint,
                    achievedBandwidthGbps = charBwGbps,
                    nativeContextTokens = update.nativeContextTokens ?: _characterLiveStats.value.nativeContextTokens,
                    majorFaultDelta = if (update.done) update.majorFaultDelta else _characterLiveStats.value.majorFaultDelta,
                    swapMb = if (update.done) update.swapMb else _characterLiveStats.value.swapMb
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
                    viewModelScope.launch {
                        persistSnapshot(seq, snapText, snapDecode, snapPrefill, snapTtft, snapTok)
                    }
                }
            }
            persistSnapshot(++writeSeq, latestText, latestDecode, latestPrefill, latestTtft, latestTokCount)
            repository.touchSession(sessionId)
        } catch (e: CancellationException) {
            persistSnapshot(++writeSeq, latestText.ifBlank { "Stopped." }, latestDecode, latestPrefill, latestTtft, latestTokCount)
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
            _characterLiveStats.update { it.copy(liveDecodeTps = null) }
            if (_generatingCharacterId.value == characterId) {
                _generatingCharacterId.value = null
                _isCharacterChatStreaming.value = false
                _characterChatLoadingEngine.value = false
            }
        }
    }

    private fun applyCompletedResult(mode: BackendMode, result: InferenceResult) {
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
                        ramDeltaMb = result.ramDeltaMb,
                        tempStartC = result.tempStartC,
                        tempEndC = result.tempEndC,
                        isNativeBenchmark = result.isNativeBenchmark,
                        nativeMarksSummary = result.nativeMarksSummary
                    )
                )
            }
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

    override fun onCleared() {
        activeInferenceJob?.cancel()
        activeGpuTuneJob?.cancel()
        activeCpuTuneJob?.cancel()
        activeChatJob?.cancel()
        activeCharacterChatJob?.cancel()
        activeImportJob?.cancel()
        activePreloadJob?.cancel()
        super.onCleared()
    }
}
