package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engine.HybridOptimizer
import com.example.R
import com.example.model.BandwidthMetrics
import com.example.model.HardwareSnapshot
import com.example.model.RecordBaselines
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import java.util.Locale

/**
 * Surfaces real LPDDR5X DRAM bandwidth utilization, Weight-vs-KV read split,
 * kernel RSS/zRAM/page-fault risk, and LiteRT-LM 0.21.0 bandwidth mitigations.
 */
@Composable
fun BandwidthWallCard(
    tuningConfig: TuningConfig,
    hardware: HardwareSnapshot,
    measuredDecodeTps: Double?,
    contextTokensUsed: Int,
    hasSpeculativeSupport: Boolean,
    majorFaultDelta: Long,
    canUndoBandwidth: Boolean = false,
    onToggleKvClone: () -> Unit,
    onToggleL3TopKGuard: () -> Unit,
    onApplyBandwidthMax: () -> Unit,
    onUndoBandwidth: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val procMem = hardware.processMemory
    val report = BandwidthMetrics.analyze(
        decodeTps = measuredDecodeTps ?: 0.0,
        contextTokensUsed = contextTokensUsed,
        config = tuningConfig,
        majorFaultDelta = majorFaultDelta,
        swapMb = procMem.swapMb
    )
    val effectiveTopK = BandwidthMetrics.effectiveTopK(tuningConfig.topK, tuningConfig.enableL3TopKGuard)
    val hasAlert = report.hasSwapPressure || report.hasMajorFaultRisk
    val isBwMaxActive = tuningConfig.enableKvCloneCheckpoint &&
        tuningConfig.enableL3TopKGuard &&
        tuningConfig.filterKvChannels &&
        tuningConfig.enableSlidingWindowOpt &&
        tuningConfig.smartContextTrim &&
        (!hasSpeculativeSupport || tuningConfig.speculativeMode != SpeculativeMode.OFF)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("bandwidth_wall_card")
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
                        imageVector = if (hasAlert) Icons.Rounded.WarningAmber else Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = if (hasAlert) colorScheme.error else colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "LPDDR5X Bandwidth Wall",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Peak ${RecordBaselines.PEAK_BANDWIDTH_GBPS} • Sustained ${RecordBaselines.SUSTAINED_BANDWIDTH_GBPS} GB/s",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = report.bottleneckLabel,
                    containerColor = if (hasAlert) colorScheme.errorContainer else colorScheme.surfaceContainerHighest,
                    contentColor = if (hasAlert) colorScheme.onErrorContainer else colorScheme.onSurfaceVariant
                )
            }

            // Achieved bandwidth readout + KV traffic split bar
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = "EST. EFFECTIVE BUS READ",
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (measuredDecodeTps != null && measuredDecodeTps > 0.0) {
                                    "${String.format(Locale.US, "%.1f", report.achievedGbps)} GB/s"
                                } else {
                                    "--.- GB/s"
                                },
                                style = MonoMetricMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (measuredDecodeTps != null) colorScheme.primary else colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${String.format(Locale.US, "%.0f", report.sustainedUtilizationPct)}% of sustained",
                                style = MonoMetricSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "KV tax ${String.format(Locale.US, "%.1f", report.kvTrafficSharePct)}% • ~${String.format(Locale.US, "%.0f", report.estimatedKvActiveMb)} MB",
                                style = MonoMetricSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { (report.sustainedUtilizationPct / 100.0).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(99.dp)),
                        color = if (hasAlert) colorScheme.error else colorScheme.tertiary,
                        trackColor = colorScheme.surfaceContainerHighest
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "RSS ${procMem.rssMb} MB • Swap ${procMem.swapMb} MB",
                            style = MonoMetricSmall,
                            color = if (report.hasSwapPressure) colorScheme.error else colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "majflt ${procMem.majorFaults} (+$majorFaultDelta)",
                            style = MonoMetricSmall,
                            color = if (report.hasMajorFaultRisk) colorScheme.error else colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Toggle: Zero-re-prefill KV clone checkpointing
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "KV Clone Checkpoints",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Conversation.clone() skips history re-prefill on swipes & retries (drops under low RAM)",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = tuningConfig.enableKvCloneCheckpoint,
                    onCheckedChange = { onToggleKvClone() },
                    modifier = Modifier.testTag("switch_kv_clone_checkpoint")
                )
            }

            // Toggle: L3-cache safe Top-K guard
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "L3-Cache Top-K Guard (≤${BandwidthMetrics.L3_CACHE_SAFE_TOP_K})",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Caps active Top-K to $effectiveTopK so 262k-vocab sampling avoids thrashing 4 MB L3",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = tuningConfig.enableL3TopKGuard,
                    onCheckedChange = { onToggleL3TopKGuard() },
                    modifier = Modifier.testTag("switch_l3_topk_guard")
                )
            }

            FilledTonalButton(
                onClick = onApplyBandwidthMax,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("apply_bandwidth_max_button")
            ) {
                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isBwMaxActive) {
                        "Bandwidth Max Active"
                    } else if (hasSpeculativeSupport) {
                        "Apply Bandwidth Max (+MTP)"
                    } else {
                        stringResource(R.string.btn_apply_bw_max)
                    }
                )
            }

            if (canUndoBandwidth || HybridOptimizer.isBandwidthOptimizationActive(tuningConfig)) {
                OutlinedButton(
                    onClick = onUndoBandwidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("undo_bandwidth_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (canUndoBandwidth) R.string.btn_undo_bw else R.string.btn_revert_bw_baseline
                        )
                    )
                }
            }
        }
    }
}
