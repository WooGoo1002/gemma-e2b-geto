package com.example.ui.components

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
import androidx.compose.material.icons.rounded.CleaningServices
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

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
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
                            text = "Mali-G615 graph, precision, cache & raw Session sweep",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                StatusPill(
                    text = "CACHE ${String.format("%.0f", diagnostics?.gpuCacheSizeMb ?: 0.0)} MB",
                    containerColor = colorScheme.surfaceContainerHighest,
                    contentColor = colorScheme.onSurfaceVariant
                )
            }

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
                    if (diagnostics.minRuntimeVersion.isNotBlank()) {
                        StatusPill(
                            text = "MIN RT ${diagnostics.minRuntimeVersion}",
                            containerColor = colorScheme.surfaceContainer,
                            contentColor = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Standardized prefill size & runtime switches
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Prefill target:",
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PREFILL_SIZES.forEach { size ->
                        FilterChip(
                            selected = tuningConfig.benchmarkPrefillTokens == size,
                            onClick = { onPrefillTokensChange(size) },
                            label = { Text("${size} tok") },
                            enabled = !tuneState.isRunning,
                            modifier = Modifier.testTag("gpu_prefill_$size")
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = tuningConfig.boostWorkerPriority,
                    onClick = onToggleBoostPriority,
                    label = { Text("Urgent Thread Priority") },
                    modifier = Modifier.testTag("toggle_urgent_priority")
                )
                FilterChip(
                    selected = tuningConfig.useRawSessionPath,
                    onClick = onToggleRawSession,
                    label = { Text("Raw Session Path") },
                    modifier = Modifier.testTag("toggle_raw_session")
                )
            }

            // Sweep Controls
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
                    Button(
                        onClick = onStartAutoTune,
                        enabled = modelReady,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.tertiary,
                            contentColor = colorScheme.onTertiary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("gpu_autotune_start")
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("${stringResource(R.string.btn_gpu_autotune)} (6× Sweep)")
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
                    Icon(Icons.Rounded.CleaningServices, contentDescription = stringResource(R.string.btn_clear_cache), modifier = Modifier.size(18.dp))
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

            // Sweep Results Matrix
            if (tuneState.candidates.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tuneState.candidates.forEach { candidate ->
                        val isBestPrefill = candidate.id == tuneState.bestPrefillId
                        val isBestDecode = candidate.id == tuneState.bestDecodeId
                        GpuCandidateRow(
                            candidate = candidate,
                            isBestPrefill = isBestPrefill,
                            isBestDecode = isBestDecode,
                            onApply = { onApplyCandidate(candidate) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GpuCandidateRow(
    candidate: GpuTuneCandidate,
    isBestPrefill: Boolean,
    isBestDecode: Boolean,
    onApply: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isWinner = isBestPrefill || isBestDecode

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isWinner) {
            colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        } else {
            colorScheme.surfaceContainer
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
                Column(modifier = Modifier.weight(1f)) {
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
                        if (isBestPrefill) {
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
                    GpuTuneStatus.DONE -> FilledTonalButton(
                        onClick = onApply,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("apply_gpu_${candidate.id}")
                    ) {
                        Text(stringResource(R.string.btn_apply))
                    }
                    else -> Text(
                        text = candidate.status.name,
                        style = MonoMetricSmall,
                        color = if (candidate.status == GpuTuneStatus.ERROR) {
                            colorScheme.error
                        } else {
                            colorScheme.onSurfaceVariant
                        }
                    )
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
                if (!candidate.marksSummary.isNullOrBlank()) {
                    Text(
                        text = candidate.marksSummary,
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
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
