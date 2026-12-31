package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.BenchmarkRun
import com.example.data.local.TuningPreset
import com.example.model.BackendEstimate
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.RecordBaselines
import com.example.model.RooflineReport
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import com.example.ui.components.RooflineComparisonChart
import com.example.ui.components.StatusPill
import com.example.ui.components.backendAccent
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import kotlin.math.roundToInt

@Composable
fun RooflineScreen(
    config: TuningConfig,
    report: RooflineReport,
    presets: List<TuningPreset>,
    measuredRuns: List<BenchmarkRun>,
    onUpdateTuning: ((TuningConfig) -> TuningConfig) -> Unit,
    onApplyPreset: (TuningPreset) -> Unit,
    onSavePreset: (String) -> Unit,
    onApplyAndGoToArena: () -> Unit,
    onOpenPlaybook: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    var showSaveDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 1000.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Roofline & Tuning Lab",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Gemma 4 E2B (2.3B active / 5.1B total) • 12 GB LPDDR5X",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenPlaybook,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_playbook_button")
                    ) {
                        Icon(Icons.Rounded.Code, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Playbook")
                    }
                    StatusPill(
                        text = stringResource(R.string.badge_estimated),
                        containerColor = colorScheme.surfaceContainerHighest,
                        contentColor = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Interactive Canvas Roofline Chart
        item {
            RooflineComparisonChart(
                report = report,
                measuredRuns = measuredRuns
            )
        }

        // 3-Way Estimated Breakdown Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EstimateSummaryCard(report.cpu, modifier = Modifier.weight(1f))
                EstimateSummaryCard(report.gpu, modifier = Modifier.weight(1f))
                EstimateSummaryCard(report.hybrid, modifier = Modifier.weight(1f))
            }
        }

        // Memory Budget Pill Summary
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "KV Cache ${String.format("%.1f", report.kvCacheMb)} MB",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "PLE ${String.format("%.2f", report.pleFootprintGb)} GB",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Peak ${String.format("%.0f", report.theoreticalDecodeCeilingTps)} t/s",
                        style = MonoMetricSmall,
                        color = colorScheme.primary
                    )
                }
            }
        }

        // Presets Strip
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Tuning Presets",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )
                    OutlinedButton(
                        onClick = { showSaveDialog = true },
                        modifier = Modifier.testTag("save_preset_button")
                    ) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Preset")
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(presets, key = { it.id }) { preset ->
                        val selected = config.presetName == preset.name
                        FilterChip(
                            selected = selected,
                            onClick = { onApplyPreset(preset) },
                            leadingIcon = if (selected) {
                                { Icon(Icons.Rounded.Check, contentDescription = null) }
                            } else null,
                            label = { Text(preset.name) },
                            modifier = Modifier.testTag("preset_chip_${preset.id}")
                        )
                    }
                }
            }
        }

        // Manual Tuning Sliders
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Manual Engine Parameters",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )

                    // CPU Threads
                    val threadHint = when {
                        config.cpuThreads == 4 -> "Sweet spot: 4x Cortex-A715 (zero A510 stall)"
                        config.cpuThreads < 4 -> "Uses ${config.cpuThreads}x A715 cores (lower power/heat)"
                        else -> "Warning: spills onto A510 + L3 contention"
                    }
                    SliderRow(
                        label = "CPU Threads (numOfThreads)",
                        valueLabel = "${config.cpuThreads}T",
                        hint = threadHint,
                        value = config.cpuThreads.toFloat(),
                        valueRange = 1f..8f,
                        steps = 6,
                        onValueChange = { v ->
                            onUpdateTuning { it.copy(cpuThreads = v.roundToInt(), presetName = "Custom") }
                        },
                        testTag = "slider_cpu_threads"
                    )

                    // Context Length
                    SliderRow(
                        label = "Max Context Window (maxNumTokens)",
                        valueLabel = "${config.maxContextTokens}",
                        hint = "Gemma 4 E2B shares KV on 20/35 layers",
                        value = config.maxContextTokens.toFloat(),
                        valueRange = 512f..8192f,
                        steps = 14,
                        onValueChange = { v ->
                            val snapped = ((v / 512f).roundToInt() * 512).coerceIn(512, 8192)
                            onUpdateTuning { it.copy(maxContextTokens = snapped, presetName = "Custom") }
                        },
                        testTag = "slider_context_tokens"
                    )

                    // Modeled Prompt Length
                    SliderRow(
                        label = "Modeled Prompt Length",
                        valueLabel = "${config.promptTokensModel} tok",
                        hint = "Affects estimated GPU vs CPU TTFT crossover",
                        value = config.promptTokensModel.toFloat(),
                        valueRange = 64f..2048f,
                        steps = 14,
                        onValueChange = { v ->
                            val snapped = ((v / 64f).roundToInt() * 64).coerceIn(64, 2048)
                            onUpdateTuning { it.copy(promptTokensModel = snapped) }
                        },
                        testTag = "slider_prompt_length"
                    )

                    // Sampler Controls
                    SliderRow(
                        label = "Temperature",
                        valueLabel = String.format("%.2f", config.temperature),
                        hint = "0.0 deterministic benchmark • 0.7 natural output",
                        value = config.temperature,
                        valueRange = 0f..1.5f,
                        steps = 14,
                        onValueChange = { v ->
                            onUpdateTuning { it.copy(temperature = v, presetName = "Custom") }
                        },
                        testTag = "slider_temperature"
                    )

                    SliderRow(
                        label = "Top-K",
                        valueLabel = "${config.topK}",
                        hint = "Smaller pool trims tiny sampling overhead",
                        value = config.topK.toFloat(),
                        valueRange = 1f..64f,
                        steps = 0,
                        onValueChange = { v ->
                            onUpdateTuning { it.copy(topK = v.roundToInt(), presetName = "Custom") }
                        },
                        testTag = "slider_topk"
                    )

                    // Real LiteRT-LM 0.21.0 ThinkingConfig, ExperimentalFlags & ActivationDataType
                    ToggleSettingRow(
                        title = "Thinking Mode (Gemma 4)",
                        subtitle = "Disabled by default for faster direct answers. Turn on to allow internal reasoning tokens.",
                        checked = config.enableThinking,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(enableThinking = checked) }
                        },
                        testTag = "switch_thinking_mode"
                    )
                    ToggleSettingRow(
                        title = "YNNPACK Armv9 CPU Backend",
                        subtitle = "ExperimentalFlags.enableYnnpack — tuned microkernels for Cortex-A715",
                        checked = config.enableYnnpack,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(enableYnnpack = checked, presetName = "Custom") }
                        },
                        testTag = "switch_ynnpack"
                    )
                    ToggleSettingRow(
                        title = "GPU IR Compiled Graph",
                        subtitle = "ExperimentalFlags.gpuUseIrModel — Mali-G615 MC6 OpenCL IR path",
                        checked = config.gpuUseIrModel,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(gpuUseIrModel = checked, presetName = "Custom") }
                        },
                        testTag = "switch_gpu_ir"
                    )
                    ToggleSettingRow(
                        title = "Filter Channel Content from KV Cache",
                        subtitle = "Trims non-output channel tokens to cut KV bandwidth reads",
                        checked = config.filterKvChannels,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(filterKvChannels = checked, presetName = "Custom") }
                        },
                        testTag = "switch_kv_filter"
                    )
                    ToggleSettingRow(
                        title = "Context Shift (${config.contextShiftDiscardPct}% chunk • n_keep)",
                        subtitle = "Shifts out old turns past n_keep (card, memory, pins${if (config.contextShiftKeepGreeting) " & greeting" else ""}) and reuses warm KV between shifts",
                        checked = config.smartContextTrim,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(smartContextTrim = checked) }
                        },
                        testTag = "switch_roofline_smart_context"
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "GPU / CPU Activation Precision",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            "Hybrid uses GPU ${config.gpuActivationType.label} + CPU ${config.cpuActivationType.label}. Tap below to override both.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(EngineActivationType.entries) { act ->
                                FilterChip(
                                    selected = config.activationType == act,
                                    onClick = {
                                        onUpdateTuning {
                                            it.copy(
                                                activationType = act,
                                                gpuActivationType = act,
                                                cpuActivationType = act,
                                                presetName = "Custom"
                                            )
                                        }
                                    },
                                    label = { Text(act.label) },
                                    modifier = Modifier.testTag("activation_chip_${act.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Speculative Decoding / MTP (Native)",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            "Passes SpeculativeDecodingConfig directly to LiteRT-LM (works on MTP-capable bundles)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpeculativeMode.entries.forEach { sm ->
                                FilterChip(
                                    selected = config.speculativeMode == sm,
                                    onClick = {
                                        onUpdateTuning { it.copy(speculativeMode = sm, presetName = "Custom") }
                                    },
                                    label = { Text(sm.label) },
                                    modifier = Modifier.testTag("spec_chip_${sm.name.lowercase()}")
                                )
                            }
                        }
                        if (config.speculativeMode != SpeculativeMode.OFF) {
                            SliderRow(
                                label = "Draft Lenience",
                                valueLabel = String.format("%.2f", config.speculativeLenience),
                                hint = "0.0 strict lossless • higher accepts more speculative drafts",
                                value = config.speculativeLenience,
                                valueRange = 0f..0.5f,
                                steps = 9,
                                onValueChange = { v ->
                                    onUpdateTuning { it.copy(speculativeLenience = v, presetName = "Custom") }
                                },
                                testTag = "slider_spec_lenience"
                            )
                        }
                    }

                    ToggleSettingRow(
                        title = "Persistent Disk Cache (cacheDir)",
                        subtitle = "Caches compiled OpenCL shaders & packed weights across runs",
                        checked = config.enableDiskCache,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(enableDiskCache = checked, presetName = "Custom") }
                        },
                        testTag = "switch_disk_cache"
                    )
                    ToggleSettingRow(
                        title = "512-Token Sliding Window Model",
                        subtitle = "Reflects E2B 4:1 local:global attention KV savings",
                        checked = config.enableSlidingWindowOpt,
                        onCheckedChange = { checked ->
                            onUpdateTuning { it.copy(enableSlidingWindowOpt = checked) }
                        },
                        testTag = "switch_sliding_window"
                    )

                    Button(
                        onClick = onApplyAndGoToArena,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("apply_to_arena_button")
                    ) {
                        Icon(Icons.Rounded.RocketLaunch, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Apply to Live Arena")
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save Tuning Preset") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Preset name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        onSavePreset(newPresetName)
                        newPresetName = ""
                        showSaveDialog = false
                    },
                    enabled = newPresetName.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@Composable
private fun EstimateSummaryCard(
    est: BackendEstimate,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val accent = backendAccent(est.mode, colorScheme)
    val beatsBoth = when (est.mode) {
        BackendMode.CPU -> est.decodeTps > RecordBaselines.CPU_DECODE_TPS && est.prefillTps > RecordBaselines.CPU_PREFILL_TPS
        BackendMode.GPU -> est.decodeTps > RecordBaselines.GPU_DECODE_TPS && est.prefillTps > RecordBaselines.GPU_PREFILL_TPS
        BackendMode.HYBRID -> est.decodeTps > RecordBaselines.CPU_DECODE_TPS && est.prefillTps > RecordBaselines.GPU_PREFILL_TPS
        BackendMode.NPU -> est.decodeTps > RecordBaselines.CPU_DECODE_TPS && est.prefillTps > RecordBaselines.GPU_PREFILL_TPS
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = est.mode.shortLabel,
                style = MaterialTheme.typography.titleSmall,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${String.format("%.1f", est.decodeTps)}",
                style = MonoMetricMedium,
                color = colorScheme.onSurface
            )
            Text(
                text = "dec t/s*",
                style = MonoMetricSmall,
                color = colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${String.format("%.0f", est.prefillTps)} pre*",
                style = MonoMetricSmall,
                color = colorScheme.onSurface
            )
            Text(
                text = "TTFT ${est.ttftMs.toInt()}ms",
                style = MonoMetricSmall,
                color = colorScheme.onSurfaceVariant
            )
            Text(
                text = "${String.format("%.0f", est.bandwidthEfficiencyPct)}% BW",
                style = MonoMetricSmall,
                color = if (beatsBoth) colorScheme.primary else colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueLabel: String,
    hint: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    testTag: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(valueLabel, style = MonoMetricMedium, color = MaterialTheme.colorScheme.primary)
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
