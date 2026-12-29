package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CpuAutoTuneState
import com.example.model.CpuTuneCandidate
import com.example.model.GpuTuneStatus
import com.example.model.HardwareSnapshot
import com.example.model.TuningConfig
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall

private const val TARGET_DECODE_WALL = 20.0

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CpuLabCard(
    modelReady: Boolean,
    hardware: HardwareSnapshot,
    tuningConfig: TuningConfig,
    cpuTuneState: CpuAutoTuneState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onTogglePinBigCores: () -> Unit,
    onToggleYnnpack: () -> Unit,
    onApplyPocoPreset: () -> Unit,
    onStartCpuAutoTune: () -> Unit,
    onStopCpuAutoTune: () -> Unit,
    onApplyCandidate: (CpuTuneCandidate) -> Unit,
    onClearCpuCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val bigCores = hardware.cores.filter { it.coreIndex in 4..7 }
    val bigClockText = if (bigCores.isNotEmpty()) {
        val avg = bigCores.map { it.currentMhz }.average().toInt()
        val max = bigCores.maxOf { it.maxMhz }
        "A715 ${avg}/${max} MHz"
    } else {
        "A715 3.35/3.20 GHz"
    }
    val activeSummary = "${if (tuningConfig.enableYnnpack) "YNN" else "XNN"} • ${tuningConfig.cpuThreads}T • ${tuningConfig.activationType.label} • ${if (tuningConfig.pinBigCoresOnly) tuningConfig.cpuAffinityMask else "ALL"}"

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Collapsible Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("cpu_lab_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Poco X6 Pro CPU Lab (20+ t/s)",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = if (cpuTuneState.isRunning) {
                                cpuTuneState.progressLabel.ifBlank { "Sweep running…" }
                            } else {
                                "$activeSummary • Tap to ${if (expanded) "collapse" else "quick-set or sweep"}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (cpuTuneState.isRunning) colorScheme.secondary else colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPill(
                        text = if (cpuTuneState.isRunning) {
                            "${cpuTuneState.completedCount}/${cpuTuneState.totalCount}"
                        } else {
                            "CACHE ${String.format("%.0f", cpuTuneState.cpuCacheSizeMb)} MB"
                        },
                        containerColor = if (cpuTuneState.isRunning) colorScheme.secondaryContainer else colorScheme.surfaceContainerHighest,
                        contentColor = if (cpuTuneState.isRunning) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse CPU lab" else "Expand CPU lab",
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Live big-core clock + affinity badge
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = bigClockText,
                            containerColor = colorScheme.surfaceContainer,
                            contentColor = colorScheme.onSurface
                        )
                        StatusPill(
                            text = "MASK ${if (tuningConfig.pinBigCoresOnly) tuningConfig.cpuAffinityMask.uppercase() else "0xFF (ALL)"}",
                            containerColor = if (tuningConfig.pinBigCoresOnly) {
                                colorScheme.secondaryContainer
                            } else {
                                colorScheme.surfaceContainer
                            },
                            contentColor = if (tuningConfig.pinBigCoresOnly) {
                                colorScheme.onSecondaryContainer
                            } else {
                                colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    // Instant toggles
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = tuningConfig.pinBigCoresOnly,
                            onClick = onTogglePinBigCores,
                            label = { Text("Pin 4× A715") },
                            modifier = Modifier.testTag("toggle_pin_big_cores")
                        )
                        FilterChip(
                            selected = tuningConfig.enableYnnpack,
                            onClick = onToggleYnnpack,
                            label = { Text(if (tuningConfig.enableYnnpack) "YNNPACK" else "XNNPACK") },
                            modifier = Modifier.testTag("toggle_ynnpack_cpu")
                        )
                        FilledTonalButton(
                            onClick = onApplyPocoPreset,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("apply_poco_20_preset")
                        ) {
                            Text("Poco 20+ Preset")
                        }
                    }

                    // Instant-Apply CPU Configs (no sweep required!)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Quick Apply CPU Profile (no test required)",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSurface
                        )
                        cpuTuneState.candidates.forEach { candidate ->
                            val isActive = tuningConfig.enableYnnpack == candidate.enableYnnpack &&
                                tuningConfig.cpuThreads == candidate.cpuThreads &&
                                tuningConfig.activationType == candidate.activationType &&
                                tuningConfig.filterKvChannels == candidate.filterKvChannels &&
                                tuningConfig.cpuAffinityMask.equals(candidate.affinityMask, ignoreCase = true)
                            CpuCandidateRow(
                                candidate = candidate,
                                isActive = isActive,
                                isBestDecode = candidate.id == cpuTuneState.bestDecodeId,
                                onApply = { onApplyCandidate(candidate) }
                            )
                        }
                    }

                    // Optional Sweep Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (cpuTuneState.isRunning) {
                            Button(
                                onClick = onStopCpuAutoTune,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colorScheme.error,
                                    contentColor = colorScheme.onError
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("cpu_autotune_stop")
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.btn_stop))
                            }
                        } else {
                            OutlinedButton(
                                onClick = onStartCpuAutoTune,
                                enabled = modelReady,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("cpu_autotune_start")
                            ) {
                                Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Benchmark All (Optional)")
                            }
                        }

                        OutlinedButton(
                            onClick = onClearCpuCache,
                            enabled = !cpuTuneState.isRunning && cpuTuneState.cpuCacheSizeMb > 0.05,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("cpu_clear_cache")
                        ) {
                            Icon(
                                Icons.Rounded.CleaningServices,
                                contentDescription = stringResource(R.string.btn_clear_cache),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (cpuTuneState.isRunning || cpuTuneState.progressLabel.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (cpuTuneState.isRunning && cpuTuneState.totalCount > 0) {
                                LinearProgressIndicator(
                                    progress = { cpuTuneState.completedCount.toFloat() / cpuTuneState.totalCount.toFloat() },
                                    color = colorScheme.secondary,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Text(
                                text = cpuTuneState.progressLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CpuCandidateRow(
    candidate: CpuTuneCandidate,
    isActive: Boolean,
    isBestDecode: Boolean,
    onApply: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val brokeWall = (candidate.decodeTps ?: 0.0) >= TARGET_DECODE_WALL

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = when {
            isActive -> colorScheme.primaryContainer.copy(alpha = 0.5f)
            brokeWall -> colorScheme.primaryContainer.copy(alpha = 0.65f)
            isBestDecode -> colorScheme.secondaryContainer.copy(alpha = 0.55f)
            else -> colorScheme.surfaceContainer
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = candidate.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface
                        )
                        if (isActive) {
                            StatusPill(
                                text = "ACTIVE",
                                containerColor = colorScheme.primary,
                                contentColor = colorScheme.onPrimary
                            )
                        } else if (brokeWall) {
                            StatusPill(
                                text = "20+ WALL",
                                containerColor = colorScheme.primary,
                                contentColor = colorScheme.onPrimary
                            )
                        } else if (isBestDecode) {
                            StatusPill(
                                text = "BEST CPU",
                                containerColor = colorScheme.secondary,
                                contentColor = colorScheme.onSecondary
                            )
                        }
                    }
                    Text(
                        text = candidate.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                when (candidate.status) {
                    GpuTuneStatus.RUNNING -> CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colorScheme.secondary
                    )
                    else -> if (isActive) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Active CPU profile",
                            tint = colorScheme.primary,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    } else {
                        FilledTonalButton(
                            onClick = onApply,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("apply_cpu_${candidate.id}")
                        ) {
                            Text(stringResource(R.string.btn_apply))
                        }
                    }
                }
            }

            if (candidate.status == GpuTuneStatus.DONE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Decode ${String.format("%.1f", candidate.decodeTps ?: 0.0)} t/s",
                        style = MonoMetricMedium,
                        color = if (brokeWall) colorScheme.primary else colorScheme.secondary
                    )
                    Text(
                        text = "Prefill ${String.format("%.0f", candidate.prefillTps ?: 0.0)} t/s",
                        style = MonoMetricMedium,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = candidate.bigCoreAvgMhz?.let { "${it} MHz" } ?: "${candidate.ttftMs ?: 0}ms",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            } else if (candidate.errorMessage != null) {
                Text(
                    text = candidate.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
