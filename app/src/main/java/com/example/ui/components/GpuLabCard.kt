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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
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
import com.example.model.GpuAutoTuneState
import com.example.model.GpuTuneCandidate
import com.example.model.GpuTuneStatus
import com.example.model.ModelDiagnostics
import com.example.model.TuningConfig
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall

private val PREFILL_SIZES = listOf(256, 512, 1024)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GpuLabCard(
    modelReady: Boolean,
    diagnostics: ModelDiagnostics?,
    tuningConfig: TuningConfig,
    tuneState: GpuAutoTuneState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onPrefillTokensChange: (Int) -> Unit,
    onToggleRawSession: () -> Unit,
    onToggleBoostPriority: () -> Unit,
    onStartAutoTune: () -> Unit,
    onStopAutoTune: () -> Unit,
    onApplyCandidate: (GpuTuneCandidate) -> Unit,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val activeSummary = "${if (tuningConfig.gpuUseIrModel) "IR" else "Std"} • ${tuningConfig.activationType.label}${if (tuningConfig.filterKvChannels) " • KV-" else ""}"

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
                    .testTag("gpu_lab_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Deep GPU Lab (OpenCL)",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = if (tuneState.isRunning) {
                                tuneState.progressLabel.ifBlank { "Sweep running…" }
                            } else {
                                "$activeSummary • Tap to ${if (expanded) "collapse" else "quick-set or sweep"}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (tuneState.isRunning) colorScheme.tertiary else colorScheme.onSurfaceVariant,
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
                        text = if (tuneState.isRunning) {
                            "${tuneState.completedCount}/${tuneState.totalCount}"
                        } else {
                            "CACHE ${String.format("%.0f", diagnostics?.gpuCacheSizeMb ?: 0.0)} MB"
                        },
                        containerColor = if (tuneState.isRunning) colorScheme.tertiaryContainer else colorScheme.surfaceContainerHighest,
                        contentColor = if (tuneState.isRunning) colorScheme.onTertiaryContainer else colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse GPU lab" else "Expand GPU lab",
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Real ModelInfo diagnostics chips
                    if (diagnostics != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (diagnostics.maxContextTokens > 0) {
                                StatusPill(
                                    text = "CTX ${diagnostics.maxContextTokens}${if (diagnostics.isDynamicContext) " DYN" else ""}",
                                    containerColor = colorScheme.surfaceContainer,
                                    contentColor = colorScheme.onSurface
                                )
                            }
                            StatusPill(
                                text = if (diagnostics.hasSpeculativeSupport) "MTP SUPPORTED" else "NO MTP",
                                containerColor = if (diagnostics.hasSpeculativeSupport) {
                                    colorScheme.tertiaryContainer
                                } else {
                                    colorScheme.surfaceContainer
                                },
                                contentColor = if (diagnostics.hasSpeculativeSupport) {
                                    colorScheme.onTertiaryContainer
                                } else {
                                    colorScheme.onSurfaceVariant
                                }
                            )
                            if (diagnostics.supportedTextBackends.isNotEmpty()) {
                                StatusPill(
                                    text = diagnostics.supportedTextBackends.joinToString("/"),
                                    containerColor = colorScheme.surfaceContainer,
                                    contentColor = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Instant runtime switches
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = tuningConfig.boostWorkerPriority,
                            onClick = onToggleBoostPriority,
                            label = { Text("Urgent Priority") },
                            modifier = Modifier.testTag("toggle_urgent_priority")
                        )
                        FilterChip(
                            selected = tuningConfig.useRawSessionPath,
                            onClick = onToggleRawSession,
                            label = { Text("Raw Session Path") },
                            modifier = Modifier.testTag("toggle_raw_session")
                        )
                    }

                    // Instant-Apply GPU Configs (no sweep required!)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Quick Apply GPU Profile (no test required)",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSurface
                        )
                        tuneState.candidates.forEach { candidate ->
                            val isActive = tuningConfig.gpuUseIrModel == candidate.gpuUseIrModel &&
                                tuningConfig.activationType == candidate.activationType &&
                                tuningConfig.filterKvChannels == candidate.filterKvChannels &&
                                tuningConfig.speculativeMode == candidate.speculativeMode
                            GpuCandidateRow(
                                candidate = candidate,
                                isActive = isActive,
                                isBestPrefill = candidate.id == tuneState.bestPrefillId,
                                isBestDecode = candidate.id == tuneState.bestDecodeId,
                                onApply = { onApplyCandidate(candidate) }
                            )
                        }
                    }

                    // Optional Sweep Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sweep prefill:",
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PREFILL_SIZES.forEach { size ->
                                FilterChip(
                                    selected = tuningConfig.benchmarkPrefillTokens == size,
                                    onClick = { onPrefillTokensChange(size) },
                                    label = { Text("${size}t") },
                                    enabled = !tuneState.isRunning,
                                    modifier = Modifier.testTag("gpu_prefill_$size")
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (tuneState.isRunning) {
                            Button(
                                onClick = onStopAutoTune,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colorScheme.error,
                                    contentColor = colorScheme.onError
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("gpu_autotune_stop")
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.btn_stop))
                            }
                        } else {
                            OutlinedButton(
                                onClick = onStartAutoTune,
                                enabled = modelReady,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("gpu_autotune_start")
                            ) {
                                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Benchmark All (Optional)")
                            }
                        }

                        OutlinedButton(
                            onClick = onClearCache,
                            enabled = !tuneState.isRunning && (diagnostics?.gpuCacheSizeMb ?: 0.0) > 0.05,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("gpu_clear_cache")
                        ) {
                            Icon(
                                Icons.Rounded.CleaningServices,
                                contentDescription = stringResource(R.string.btn_clear_cache),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (tuneState.isRunning || tuneState.progressLabel.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (tuneState.isRunning && tuneState.totalCount > 0) {
                                LinearProgressIndicator(
                                    progress = { tuneState.completedCount.toFloat() / tuneState.totalCount.toFloat() },
                                    color = colorScheme.tertiary,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Text(
                                text = tuneState.progressLabel,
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
private fun GpuCandidateRow(
    candidate: GpuTuneCandidate,
    isActive: Boolean,
    isBestPrefill: Boolean,
    isBestDecode: Boolean,
    onApply: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isWinner = isBestPrefill || isBestDecode

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = when {
            isActive -> colorScheme.primaryContainer.copy(alpha = 0.5f)
            isWinner -> colorScheme.tertiaryContainer.copy(alpha = 0.55f)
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
                        } else if (isBestPrefill) {
                            StatusPill(
                                text = "BEST PREFILL",
                                containerColor = colorScheme.tertiary,
                                contentColor = colorScheme.onTertiary
                            )
                        } else if (isBestDecode) {
                            StatusPill(
                                text = "BEST DECODE",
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
                        color = colorScheme.tertiary
                    )
                    else -> if (isActive) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Active GPU profile",
                            tint = colorScheme.primary,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    } else {
                        FilledTonalButton(
                            onClick = onApply,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("apply_gpu_${candidate.id}")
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
                        text = "Prefill ${String.format("%.0f", candidate.prefillTps ?: 0.0)} t/s",
                        style = MonoMetricMedium,
                        color = colorScheme.tertiary
                    )
                    Text(
                        text = "Decode ${String.format("%.1f", candidate.decodeTps ?: 0.0)} t/s",
                        style = MonoMetricMedium,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "${candidate.ttftMs ?: 0}ms",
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
