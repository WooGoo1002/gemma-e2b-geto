package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BenchmarkRun
import com.example.data.local.EdgeTuneDatabase
import com.example.data.local.EdgeTuneRepository
import com.example.data.local.TuningPreset
import com.example.engine.HardwareTelemetryProbe
import com.example.engine.InferenceResult
import com.example.engine.LiteRtLmRunner
import com.example.model.BackendMode
import com.example.model.BestRecords
import com.example.model.HardwareSnapshot
import com.example.model.ModelImportState
import com.example.model.RaceSlotState
import com.example.model.RecordBaselines
import com.example.model.RooflineCalculator
import com.example.model.RooflineReport
import com.example.model.SlotRunPhase
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ArenaRunMode { SINGLE, RACE_ALL_THREE }

enum class HistoryFilter(val label: String) {
    ALL("All"),
    CPU("CPU"),
    GPU("GPU"),
    HYBRID("Hybrid"),
    RECORDS("Beats Record")
}

class EdgeTuneViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = EdgeTuneRepository(
        EdgeTuneDatabase.getInstance(application).edgeTuneDao()
    )
    private val runner = LiteRtLmRunner(application)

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

    private val _tuningConfig = MutableStateFlow(TuningConfig())
    val tuningConfig: StateFlow<TuningConfig> = _tuningConfig.asStateFlow()

    val rooflineReport: StateFlow<RooflineReport> = _tuningConfig
        .map { RooflineCalculator.calculate(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            RooflineCalculator.calculate(TuningConfig())
        )

    private val _hardwareSnapshot = MutableStateFlow(HardwareTelemetryProbe.capture(application))
    val hardwareSnapshot: StateFlow<HardwareSnapshot> = _hardwareSnapshot.asStateFlow()

    private val _modelState = MutableStateFlow<ModelImportState>(ModelImportState.Unloaded)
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

    init {
        viewModelScope.launch {
            repository.seedBuiltInPresetsIfNeeded()
        }
        runner.findExistingImportedModel()?.let { existing ->
            _modelState.value = ModelImportState.Ready(
                fileName = existing.fileName,
                localPath = existing.localPath,
                sizeBytes = existing.sizeBytes
            )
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
    }

    fun applyPreset(preset: TuningPreset) {
        val backend = runCatching { BackendMode.valueOf(preset.preferredBackend) }
            .getOrDefault(BackendMode.HYBRID)
        _tuningConfig.update { current ->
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
            _tuningConfig.update { it.copy(presetName = trimmed) }
        }
    }

    fun importModel(uri: Uri) {
        cancelInference()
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
        activeImportJob?.cancel()
        super.onCleared()
    }
}
