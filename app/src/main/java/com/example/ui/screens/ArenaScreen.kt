package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.Gemma4SectionRole
import com.example.engine.NpuAbiLogEntry
import com.example.engine.NpuProbeReport
import com.example.engine.NpuSectionArtifactStatus
import com.example.model.BackendMode
import com.example.model.BestRecords
import com.example.model.CpuAutoTuneState
import com.example.model.CpuTuneCandidate
import com.example.model.GpuAutoTuneState
import com.example.model.GpuTuneCandidate
import com.example.model.HardwareSnapshot
import com.example.model.LiveMonitorConfig
import com.example.model.ModelDiagnostics
import com.example.model.ModelImportState
import com.example.model.NpuDispatchSource
import com.example.model.RaceSlotState
import com.example.model.RecordBaselines
import com.example.model.SlotRunPhase
import com.example.model.TuningConfig
import com.example.ui.components.AgniteLogoMark
import com.example.ui.components.BandwidthWallCard
import com.example.ui.components.CpuLabCard
import com.example.ui.components.GpuLabCard
import com.example.ui.components.LiveMonitorSettingsDialog
import com.example.ui.components.NpuLabCard
import com.example.ui.components.RecordTargetCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TokenMonitorStrip
import com.example.ui.components.backendAccent
import com.example.ui.components.backendContainer
import com.example.ui.components.backendOnContainer
import com.example.ui.components.formatFileSize
import com.example.ui.theme.MonoMetricLarge
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import com.example.ui.viewmodel.ArenaRunMode
import com.example.ui.viewmodel.LiveTokenStats
import com.example.util.StorageBreakdown
import com.example.util.StorageCleanupManager

private val QUICK_BENCH_PROMPTS = listOf(
    "Short Decode" to "List 5 concrete ways memory bandwidth limits mobile LLM token generation.",
    "Long Prefill" to "Compare Cortex-A715 CPU clusters, Arm Mali-G615 GPU OpenCL execution, and MediaTek APU 780 acceleration for running a 4-bit quantized multimodal transformer on a smartphone with 12 GB LPDDR5X RAM. Explain prefill arithmetic intensity versus single-token decode latency, KV cache sharing across layers, sliding window attention, and thermal throttling limits in structured concise bullet points.",
    "Code Burst" to "Write a minimal Kotlin function that computes moving average latency and tokens per second from timestamps."
)

@Composable
fun ArenaScreen(
    modelState: ModelImportState,
    hardware: HardwareSnapshot,
    bestRecords: BestRecords,
    tuningConfig: TuningConfig,
    arenaRunMode: ArenaRunMode,
    promptText: String,
    raceSlots: Map<BackendMode, RaceSlotState>,
    isRunning: Boolean,
    onPickModel: () -> Unit,
    onRunModeChange: (ArenaRunMode) -> Unit,
    onBackendSelect: (BackendMode) -> Unit,
    onPromptChange: (String) -> Unit,
    onStartRun: () -> Unit,
    onStopRun: () -> Unit,
    onOpenRoofline: () -> Unit,
    modelDiagnostics: ModelDiagnostics?,
    gpuAutoTuneState: GpuAutoTuneState,
    onPrefillTokensChange: (Int) -> Unit,
    onToggleRawSession: () -> Unit,
    onToggleBoostPriority: () -> Unit,
    onStartGpuAutoTune: () -> Unit,
    onStopGpuAutoTune: () -> Unit,
    onApplyGpuCandidate: (GpuTuneCandidate) -> Unit,
    onClearGpuCache: () -> Unit,
    cpuAutoTuneState: CpuAutoTuneState,
    onTogglePinBigCores: () -> Unit,
    onToggleYnnpack: () -> Unit,
    onApplyPocoPreset: () -> Unit,
    onStartCpuAutoTune: () -> Unit,
    onStopCpuAutoTune: () -> Unit,
    onApplyCpuCandidate: (CpuTuneCandidate) -> Unit,
    onClearCpuCache: () -> Unit,
    gpuLabExpanded: Boolean = false,
    onToggleGpuLabExpanded: () -> Unit = {},
    cpuLabExpanded: Boolean = false,
    onToggleCpuLabExpanded: () -> Unit = {},
    onApplyHybridWinner: () -> Unit = {},
    onToggleSmartContextTrim: () -> Unit = {},
    lastMeasuredChatDecodeTps: Double? = null,
    lastMeasuredContextTokens: Int = 0,
    lastMajorFaultDelta: Long = 0L,
    canUndoBandwidth: Boolean = false,
    onToggleKvClone: () -> Unit = {},
    onToggleL3TopKGuard: () -> Unit = {},
    onApplyBandwidthMax: () -> Unit = {},
    onUndoBandwidth: () -> Unit = {},
    npuProbe: NpuProbeReport? = null,
    npuCacheSizeMb: Double = 0.0,
    npuLabExpanded: Boolean = false,
    onToggleNpuLabExpanded: () -> Unit = {},
    onProbeNpuLinker: () -> Unit = {},
    onRefreshNpuProbe: () -> Unit = {},
    onDismissNpuCrashBanner: () -> Unit = {},
    onApplyNpuBackend: () -> Unit = {},
    onRunNpuTest: () -> Unit = {},
    onClearNpuCache: () -> Unit = {},
    npuSections: List<NpuSectionArtifactStatus> = emptyList(),
    npuAbiLogs: List<NpuAbiLogEntry> = emptyList(),
    isTestingNpuSections: Boolean = false,
    onSelectNpuDispatchSource: (NpuDispatchSource) -> Unit = {},
    onToggleOffloadVisionAudio: () -> Unit = {},
    onCopyNpuLibsToPrivate: () -> Unit = {},
    onImportNpuSection: () -> Unit = {},
    onTestNpuSection: (Gemma4SectionRole) -> Unit = {},
    onTestAllNpuSections: () -> Unit = {},
    onCopyNpuAbiLogs: () -> Unit = {},
    onClearNpuAbiLogs: () -> Unit = {},
    storageBreakdown: StorageBreakdown = StorageBreakdown(),
    isCleaningStorage: Boolean = false,
    onCleanHeavyStorage: () -> Unit = {},
    arenaLiveStats: LiveTokenStats = LiveTokenStats(),
    liveMonitorConfig: LiveMonitorConfig = LiveMonitorConfig(),
    onUpdateLiveMonitorConfig: ((LiveMonitorConfig) -> LiveMonitorConfig) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val modelReady = modelState is ModelImportState.Ready
    var showMonitorSettings by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWide = maxWidth >= 700.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1100.dp)
                .align(Alignment.TopCenter)
                .testTag("arena_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AgniteLogoMark(size = 36.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Agnite RT",
                                style = MaterialTheme.typography.headlineSmall,
                                color = colorScheme.onSurface
                            )
                        Text(
                            text = if (hardware.isPocoX6ProMatch) {
                                "Poco X6 Pro • Dimensity 8300-Ultra"
                            } else {
                                "${hardware.deviceName} • Target: Poco X6 Pro 5G"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        }
                    }
                    StatusPill(
                        text = "${String.format("%.1f", hardware.batteryTempC)}°C • ${hardware.thermalStatusLabel}",
                        containerColor = if (hardware.thermalStatusCode >= 2) {
                            colorScheme.errorContainer
                        } else {
                            colorScheme.surfaceContainerHighest
                        },
                        contentColor = if (hardware.thermalStatusCode >= 2) {
                            colorScheme.onErrorContainer
                        } else {
                            colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            // Record Tracker Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RecordTargetCard(
                        title = stringResource(R.string.target_cpu_label),
                        baselineDecode = RecordBaselines.CPU_DECODE_TPS,
                        baselinePrefill = RecordBaselines.CPU_PREFILL_TPS,
                        measuredDecode = bestRecords.bestCpuDecode,
                        measuredPrefill = bestRecords.bestCpuPrefill,
                        accentColor = colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                    RecordTargetCard(
                        title = stringResource(R.string.target_gpu_label),
                        baselineDecode = RecordBaselines.GPU_DECODE_TPS,
                        baselinePrefill = RecordBaselines.GPU_PREFILL_TPS,
                        measuredDecode = bestRecords.bestGpuDecode,
                        measuredPrefill = bestRecords.bestGpuPrefill,
                        accentColor = colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Model Import Strip
            item {
                ModelImportCard(
                    modelState = modelState,
                    hardware = hardware,
                    modelDiagnostics = modelDiagnostics,
                    storageBreakdown = storageBreakdown,
                    isCleaningStorage = isCleaningStorage,
                    onCleanHeavyStorage = onCleanHeavyStorage,
                    onPickModel = onPickModel
                )
            }

            // Active Tuning Summary + Run Controls
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerHigh,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (tuningConfig.preferredBackend == BackendMode.NPU) {
                                        "NPU 780 (MT6897) • ${tuningConfig.activationType.label} • KV ${if (tuningConfig.filterKvChannels) "Trim" else "Full"}"
                                    } else {
                                        "${if (tuningConfig.gpuUseIrModel) "IR" else "Std"} ${tuningConfig.gpuActivationType.label} • ${if (tuningConfig.enableYnnpack) "YNN" else "XNN"} ${tuningConfig.cpuThreads}T ${tuningConfig.cpuActivationType.label}${if (tuningConfig.filterKvChannels) " • KV" else ""}"
                                    },
                                    style = MonoMetricSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                onClick = onOpenRoofline,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("open_tuning_button")
                            ) {
                                Text("Tune", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = arenaRunMode == ArenaRunMode.RACE_ALL_THREE,
                                onClick = { onRunModeChange(ArenaRunMode.RACE_ALL_THREE) },
                                shape = SegmentedButtonDefaults.itemShape(0, 2),
                                icon = {
                                    Icon(
                                        Icons.Rounded.Speed,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("mode_race_button")
                            ) {
                                Text("3-Way Race")
                            }
                            SegmentedButton(
                                selected = arenaRunMode == ArenaRunMode.SINGLE,
                                onClick = { onRunModeChange(ArenaRunMode.SINGLE) },
                                shape = SegmentedButtonDefaults.itemShape(1, 2),
                                icon = {
                                    Icon(
                                        Icons.Rounded.Bolt,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("mode_single_button")
                            ) {
                                Text("Single Backend")
                            }
                        }

                        AnimatedVisibility(visible = arenaRunMode == ArenaRunMode.SINGLE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BackendMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = tuningConfig.preferredBackend == mode,
                                        onClick = { onBackendSelect(mode) },
                                        label = { Text(mode.shortLabel) },
                                        modifier = Modifier.testTag("backend_chip_${mode.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        // Quick benchmark prompt chips
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(QUICK_BENCH_PROMPTS) { (label, prompt) ->
                                FilterChip(
                                    selected = promptText == prompt,
                                    onClick = { onPromptChange(prompt) },
                                    label = { Text(label) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = promptText,
                            onValueChange = onPromptChange,
                            label = { Text("Benchmark prompt") },
                            minLines = 2,
                            maxLines = 4,
                            trailingIcon = {
                                if (promptText.isNotEmpty()) {
                                    IconButton(onClick = { onPromptChange("") }) {
                                        Icon(
                                            Icons.Rounded.DeleteSweep,
                                            contentDescription = stringResource(R.string.btn_clear_prompt)
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("prompt_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isRunning) {
                                Button(
                                    onClick = onStopRun,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colorScheme.error,
                                        contentColor = colorScheme.onError
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("stop_run_button")
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.btn_stop))
                                }
                            } else {
                                Button(
                                    onClick = onStartRun,
                                    enabled = modelReady && promptText.isNotBlank(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("start_run_button")
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (arenaRunMode == ArenaRunMode.RACE_ALL_THREE) {
                                            stringResource(R.string.btn_run_race)
                                        } else {
                                            "${stringResource(R.string.btn_run_single)} (${tuningConfig.preferredBackend.shortLabel})"
                                        }
                                    )
                                }
                            }
                        }

                        if (!modelReady) {
                            Text(
                                text = "Import a local .litertlm Gemma 4 E2B file above to run real on-device measurements. Roofline estimates remain available right now in the Roofline tab.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Combined Hybrid Split Optimizer (IR FP16 GPU prefill + YNN 3T CPU decode + Rolling Context)
            item {
                HybridProfileCard(
                    tuningConfig = tuningConfig,
                    onApplyHybridWinner = onApplyHybridWinner,
                    onToggleSmartContextTrim = onToggleSmartContextTrim
                )
            }

            // LPDDR5X RAM Bandwidth Wall Profiler & Deep Controls
            item {
                val bestTps = lastMeasuredChatDecodeTps
                    ?: bestRecords.bestHybridDecode
                    ?: bestRecords.bestCpuDecode
                    ?: bestRecords.bestGpuDecode
                BandwidthWallCard(
                    tuningConfig = tuningConfig,
                    hardware = hardware,
                    measuredDecodeTps = bestTps,
                    contextTokensUsed = lastMeasuredContextTokens.takeIf { it > 0 } ?: tuningConfig.promptTokensModel,
                    hasSpeculativeSupport = modelDiagnostics?.hasSpeculativeSupport ?: false,
                    majorFaultDelta = lastMajorFaultDelta,
                    canUndoBandwidth = canUndoBandwidth,
                    onToggleKvClone = onToggleKvClone,
                    onToggleL3TopKGuard = onToggleL3TopKGuard,
                    onApplyBandwidthMax = onApplyBandwidthMax,
                    onUndoBandwidth = onUndoBandwidth
                )
            }

            // Deep GPU Lab (OpenCL sweep + ModelInfo + Raw Session)
            item {
                GpuLabCard(
                    modelReady = modelReady,
                    diagnostics = modelDiagnostics,
                    tuningConfig = tuningConfig,
                    tuneState = gpuAutoTuneState,
                    expanded = gpuLabExpanded,
                    onToggleExpanded = onToggleGpuLabExpanded,
                    onPrefillTokensChange = onPrefillTokensChange,
                    onToggleRawSession = onToggleRawSession,
                    onToggleBoostPriority = onToggleBoostPriority,
                    onStartAutoTune = onStartGpuAutoTune,
                    onStopAutoTune = onStopGpuAutoTune,
                    onApplyCandidate = onApplyGpuCandidate,
                    onClearCache = onClearGpuCache
                )
            }

            // Poco X6 Pro 5G CPU Lab (Dimensity 8300-Ultra, 20+ t/s target)
            item {
                CpuLabCard(
                    modelReady = modelReady,
                    hardware = hardware,
                    tuningConfig = tuningConfig,
                    cpuTuneState = cpuAutoTuneState,
                    expanded = cpuLabExpanded,
                    onToggleExpanded = onToggleCpuLabExpanded,
                    onTogglePinBigCores = onTogglePinBigCores,
                    onToggleYnnpack = onToggleYnnpack,
                    onApplyPocoPreset = onApplyPocoPreset,
                    onStartCpuAutoTune = onStartCpuAutoTune,
                    onStopCpuAutoTune = onStopCpuAutoTune,
                    onApplyCandidate = onApplyCpuCandidate,
                    onClearCpuCache = onClearCpuCache
                )
            }

            // MediaTek NeuroPilot NPU 780 Lab (MT6897)
            item {
                val effectiveProbe = npuProbe ?: NpuProbeReport(
                    deviceSoc = hardware.socModel.ifBlank { "unknown" },
                    nativeLibraryDir = "",
                    bundledDispatchFound = false,
                    bundledCompilerFound = false,
                    systemLibraries = emptyList(),
                    bundledLibraries = emptyList(),
                    preferredAdapterPath = null
                )
                NpuLabCard(
                    modelReady = modelReady,
                    diagnostics = modelDiagnostics,
                    tuningConfig = tuningConfig,
                    npuProbe = effectiveProbe,
                    npuCacheSizeMb = npuCacheSizeMb,
                    isRunning = isRunning,
                    expanded = npuLabExpanded,
                    onToggleExpanded = onToggleNpuLabExpanded,
                    onProbeLinker = onProbeNpuLinker,
                    onRefreshProbe = onRefreshNpuProbe,
                    onDismissCrashBanner = onDismissNpuCrashBanner,
                    onApplyNpuBackend = onApplyNpuBackend,
                    onRunNpuTest = onRunNpuTest,
                    onClearNpuCache = onClearNpuCache,
                    npuSections = npuSections,
                    abiLogs = npuAbiLogs,
                    isTestingSections = isTestingNpuSections,
                    onSelectDispatchSource = onSelectNpuDispatchSource,
                    onToggleOffloadVisionAudio = onToggleOffloadVisionAudio,
                    onCopyLibsToPrivate = onCopyNpuLibsToPrivate,
                    onImportSection = onImportNpuSection,
                    onTestSection = onTestNpuSection,
                    onTestAllSections = onTestAllNpuSections,
                    onCopyAbiLogs = onCopyNpuAbiLogs,
                    onClearAbiLogs = onClearNpuAbiLogs
                )
            }

            // Side-by-side Results Section
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Live Backend Arena",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Sequential execution prevents 12 GB OOM",
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    TokenMonitorStrip(
                        isStreaming = isRunning,
                        liveDecodeTps = arenaLiveStats.liveDecodeTps,
                        lastDecodeTps = arenaLiveStats.lastDecodeTps,
                        lastGeneratedTokens = arenaLiveStats.lastGeneratedTokens,
                        contextTokensUsed = arenaLiveStats.promptTokens,
                        maxContextTokens = tuningConfig.maxContextTokens,
                        ttftMs = arenaLiveStats.lastTtftMs,
                        achievedBandwidthGbps = arenaLiveStats.achievedBandwidthGbps,
                        monitorConfig = liveMonitorConfig,
                        onCustomizeClick = { showMonitorSettings = true },
                        testTag = "arena_token_monitor"
                    )
                }
            }

            item {
                val modes = listOf(BackendMode.CPU, BackendMode.GPU, BackendMode.HYBRID, BackendMode.NPU)
                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        modes.forEach { mode ->
                            RaceSlotCard(
                                slot = raceSlots[mode] ?: RaceSlotState(mode),
                                cpuThreads = tuningConfig.cpuThreads,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        modes.forEach { mode ->
                            RaceSlotCard(
                                slot = raceSlots[mode] ?: RaceSlotState(mode),
                                cpuThreads = tuningConfig.cpuThreads,
                                modifier = Modifier.width(284.dp)
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }

    if (showMonitorSettings) {
        LiveMonitorSettingsDialog(
            config = liveMonitorConfig,
            onUpdate = onUpdateLiveMonitorConfig,
            onDismiss = { showMonitorSettings = false }
        )
    }
}

@Composable
private fun HybridProfileCard(
    tuningConfig: TuningConfig,
    onApplyHybridWinner: () -> Unit,
    onToggleSmartContextTrim: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isWinnerActive = tuningConfig.gpuUseIrModel &&
        tuningConfig.gpuActivationType == com.example.model.EngineActivationType.FLOAT16 &&
        tuningConfig.enableYnnpack &&
        tuningConfig.cpuThreads == 3 &&
        tuningConfig.cpuActivationType == com.example.model.EngineActivationType.AUTO &&
        tuningConfig.filterKvChannels

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hybrid_profile_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Hybrid Split Profile",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Decoupled GPU prefill + CPU decode flags",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = if (isWinnerActive) "TUNED" else "CUSTOM",
                    containerColor = if (isWinnerActive) colorScheme.primaryContainer else colorScheme.surfaceContainerHighest,
                    contentColor = if (isWinnerActive) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            text = "GPU PREFILL",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.tertiary
                        )
                        Text(
                            text = "${if (tuningConfig.gpuUseIrModel) "IR" else "Std"} • ${tuningConfig.gpuActivationType.label}",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurface
                        )
                    }
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            text = "CPU DECODE",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.secondary
                        )
                        Text(
                            text = "${if (tuningConfig.enableYnnpack) "YNN" else "XNN"} • ${tuningConfig.cpuThreads}T • ${tuningConfig.cpuActivationType.label}",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Context Shift (${tuningConfig.contextShiftDiscardPct}% chunk)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Locks card, memory, pins${if (tuningConfig.contextShiftKeepGreeting) " & greeting" else ""}; reuses warm KV between shifts",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = tuningConfig.smartContextTrim,
                    onCheckedChange = { onToggleSmartContextTrim() },
                    modifier = Modifier.testTag("switch_smart_context_trim")
                )
            }

            if (!isWinnerActive) {
                FilledTonalButton(
                    onClick = onApplyHybridWinner,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("apply_hybrid_winner_button")
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_apply_hybrid_winners))
                }
            }
        }
    }
}

@Composable
private fun ModelImportCard(
    modelState: ModelImportState,
    hardware: HardwareSnapshot,
    modelDiagnostics: ModelDiagnostics?,
    storageBreakdown: StorageBreakdown,
    isCleaningStorage: Boolean,
    onCleanHeavyStorage: () -> Unit,
    onPickModel: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = when (modelState) {
            is ModelImportState.Ready -> colorScheme.primaryContainer.copy(alpha = 0.55f)
            is ModelImportState.Error -> colorScheme.errorContainer.copy(alpha = 0.7f)
            else -> colorScheme.surfaceContainerHigh
        },
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (modelState) {
                is ModelImportState.Unloaded -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = colorScheme.primaryContainer,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Memory,
                                    contentDescription = null,
                                    tint = colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.import_prompt_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.import_prompt_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(
                                text = if (hardware.hasOpenCl) "OpenCL OK" else "No OpenCL",
                                containerColor = colorScheme.surfaceContainerHighest,
                                contentColor = colorScheme.onSurfaceVariant
                            )
                            StatusPill(
                                text = if (hardware.hasNeuroPilotNpu) "APU Ready" else "CPU/GPU",
                                containerColor = colorScheme.surfaceContainerHighest,
                                contentColor = colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = onPickModel,
                            modifier = Modifier.testTag("import_model_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_import_model))
                        }
                    }
                }

                is ModelImportState.Importing -> {
                    val progress = if (modelState.totalBytes > 0L) {
                        (modelState.bytesCopied.toFloat() / modelState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else null
                    Text(
                        text = "Importing ${modelState.fileName}…",
                        style = MaterialTheme.typography.titleSmall,
                        color = colorScheme.onSurface
                    )
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "${formatFileSize(modelState.bytesCopied)} / ${formatFileSize(modelState.totalBytes)}",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                is ModelImportState.Ready -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = modelState.fileName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatFileSize(modelState.sizeBytes)} • Local LiteRT-LM • OpenCL: ${if (hardware.hasOpenCl) "Yes" else "No"}",
                                    style = MonoMetricSmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                                if (modelDiagnostics != null) {
                                    Text(
                                        text = if (modelDiagnostics.hasSpeculativeSupport) {
                                            "MTP Speculative Draft Head: Present"
                                        } else {
                                            "No MTP Draft Head (pre-May 2026 build)"
                                        },
                                        style = MonoMetricSmall,
                                        color = if (modelDiagnostics.hasSpeculativeSupport) {
                                            colorScheme.primary
                                        } else {
                                            colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = onPickModel,
                            modifier = Modifier.testTag("change_model_button")
                        ) {
                            Text(stringResource(R.string.btn_change_model))
                        }
                    }
                }

                is ModelImportState.Error -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = colorScheme.onErrorContainer
                        )
                        Text(
                            text = modelState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedButton(
                        onClick = onPickModel,
                        modifier = Modifier.testTag("retry_import_button")
                    ) {
                        Text(stringResource(R.string.btn_import_model))
                    }
                }
            }

            if (storageBreakdown.reclaimableSafeBytes >= 50L * 1024L * 1024L) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colorScheme.errorContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${StorageCleanupManager.formatBytes(storageBreakdown.reclaimableSafeBytes)} reclaimable bloat",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Compiled caches (${storageBreakdown.engineCacheFolderCount}) & NPU staging — active model stays safe",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onErrorContainer.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onCleanHeavyStorage,
                            enabled = !isCleaningStorage,
                            modifier = Modifier.testTag("arena_clean_storage_button")
                        ) {
                            Text(stringResource(R.string.arena_clean_storage_cta))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RaceSlotCard(
    slot: RaceSlotState,
    cpuThreads: Int,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val accent = backendAccent(slot.mode, colorScheme)
    val badgeBg = backendContainer(slot.mode, colorScheme)
    val badgeFg = backendOnContainer(slot.mode, colorScheme)

    val phaseText = when (slot.phase) {
        SlotRunPhase.IDLE -> "READY"
        SlotRunPhase.LOADING_ENGINE -> "LOADING"
        SlotRunPhase.PREFILLING -> "PREFILLING"
        SlotRunPhase.HANDOFF -> "HANDOFF"
        SlotRunPhase.DECODING -> "DECODING"
        SlotRunPhase.DONE -> if (slot.isNativeBenchmark) "NATIVE METRIC" else "WALL CLOCK"
        SlotRunPhase.ERROR -> "ERROR"
        SlotRunPhase.CANCELLED -> "CANCELLED"
    }

    val beatsTarget = when (slot.mode) {
        BackendMode.CPU -> (slot.decodeTps ?: 0.0) > RecordBaselines.CPU_DECODE_TPS &&
            (slot.prefillTps ?: 0.0) > RecordBaselines.CPU_PREFILL_TPS
        BackendMode.GPU -> (slot.decodeTps ?: 0.0) > RecordBaselines.GPU_DECODE_TPS &&
            (slot.prefillTps ?: 0.0) > RecordBaselines.GPU_PREFILL_TPS
        BackendMode.HYBRID -> (slot.decodeTps ?: 0.0) > RecordBaselines.CPU_DECODE_TPS &&
            (slot.prefillTps ?: 0.0) > RecordBaselines.GPU_PREFILL_TPS
        BackendMode.NPU -> (slot.decodeTps ?: 0.0) > RecordBaselines.CPU_DECODE_TPS &&
            (slot.prefillTps ?: 0.0) > RecordBaselines.CPU_PREFILL_TPS
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = when (slot.mode) {
                            BackendMode.CPU -> Icons.Rounded.Memory
                            BackendMode.GPU -> Icons.Rounded.Bolt
                            BackendMode.HYBRID -> Icons.Rounded.SwapHoriz
                            BackendMode.NPU -> Icons.Rounded.Hub
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = slot.mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold
                    )
                }
                StatusPill(
                    text = if (beatsTarget) "NEW RECORD" else phaseText,
                    containerColor = if (beatsTarget) badgeBg else colorScheme.surfaceContainerHighest,
                    contentColor = if (beatsTarget) badgeFg else colorScheme.onSurfaceVariant
                )
            }

            if (slot.phase in setOf(
                    SlotRunPhase.LOADING_ENGINE,
                    SlotRunPhase.PREFILLING,
                    SlotRunPhase.HANDOFF,
                    SlotRunPhase.DECODING
                )
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = accent
                )
            }

            // Key Speed Readouts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "DECODE",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    val displayDecode = slot.decodeTps ?: slot.liveDecodeTps
                    Text(
                        text = displayDecode?.let { String.format("%.1f", it) } ?: "--",
                        style = MonoMetricLarge,
                        color = if (slot.phase == SlotRunPhase.DECODING && displayDecode != null) accent else colorScheme.onSurface
                    )
                    Text(
                        text = if (slot.phase == SlotRunPhase.DECODING && slot.decodeTps == null && displayDecode != null) {
                            "tok/s live"
                        } else {
                            "tok/s"
                        },
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "PREFILL",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = slot.prefillTps?.let { String.format("%.0f", it) } ?: "--",
                        style = MonoMetricLarge,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "tok/s",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            // Secondary telemetry row
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colorScheme.surfaceContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "TTFT ${slot.ttftMs?.let { "${it}ms" } ?: "--"}",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = when {
                            slot.handoffMs != null -> "Swap ${slot.handoffMs}ms"
                            slot.loadTimeMs != null -> "Load ${slot.loadTimeMs}ms"
                            else -> when (slot.mode) {
                                BackendMode.GPU -> "OpenCL"
                                BackendMode.NPU -> "MT6897"
                                else -> "${cpuThreads}T"
                            }
                        },
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!slot.nativeMarksSummary.isNullOrBlank()) {
                Text(
                    text = slot.nativeMarksSummary,
                    style = MonoMetricSmall,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Scrollable output / error box so all four outputs can be inspected end-to-end
            val outputScrollState = rememberScrollState()
            LaunchedEffect(slot.streamedText.length, slot.phase) {
                if (slot.phase == SlotRunPhase.DECODING && outputScrollState.maxValue > 0) {
                    outputScrollState.scrollTo(outputScrollState.maxValue)
                }
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(164.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(outputScrollState)
                        .padding(10.dp)
                        .testTag("arena_slot_output_${slot.mode.name.lowercase()}")
                ) {
                    val body = when {
                        slot.errorMessage != null -> slot.errorMessage
                        slot.streamedText.isNotEmpty() -> slot.streamedText
                        slot.phase == SlotRunPhase.IDLE -> slot.mode.description
                        slot.phase == SlotRunPhase.LOADING_ENGINE -> "Initializing LiteRT-LM weights…"
                        slot.phase == SlotRunPhase.PREFILLING -> "Running prompt prefill burst…"
                        slot.phase == SlotRunPhase.HANDOFF -> "Switching GPU -> CPU engine…"
                        else -> "Waiting for tokens…"
                    }
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (slot.errorMessage != null) {
                            colorScheme.error
                        } else {
                            colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
