package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LiveMonitorConfig
import com.example.ui.theme.MonoMetricSmall
import java.util.Locale

/**
 * Agnite RT brand mark rendering the repeat-loop arrows in dark gray with a fiery crimson flame.
 */
@Composable
fun AgniteLogoMark(
    size: Dp = 32.dp,
    useRasterAsset: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (useRasterAsset) {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_agnite_fg),
            contentDescription = "Agnite RT logo",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.24f))
        )
    } else {
        Canvas(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.24f))
                .background(Color(0xFF1B1C21))
        ) {
            val w = this.size.width
            val h = this.size.height
            val stroke = w * 0.1f
            drawRoundRect(
                color = Color(0xFF52565E),
                topLeft = Offset(w * 0.18f, h * 0.2f),
                size = Size(w * 0.64f, h * 0.6f),
                cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            val flame = Path().apply {
                moveTo(w * 0.5f, h * 0.30f)
                cubicTo(w * 0.66f, h * 0.44f, w * 0.66f, h * 0.66f, w * 0.5f, h * 0.70f)
                cubicTo(w * 0.34f, h * 0.66f, w * 0.34f, h * 0.44f, w * 0.5f, h * 0.30f)
                close()
            }
            drawPath(flame, color = Color(0xFFE53935))
            val core = Path().apply {
                moveTo(w * 0.5f, h * 0.46f)
                cubicTo(w * 0.58f, h * 0.54f, w * 0.58f, h * 0.65f, w * 0.5f, h * 0.67f)
                cubicTo(w * 0.42f, h * 0.65f, w * 0.42f, h * 0.54f, w * 0.5f, h * 0.46f)
                close()
            }
            drawPath(core, color = Color(0xFFFF8F00))
        }
    }
}

/**
 * Compact live token speed & context usage monitor shown in Assistant chat, Character chat, and Arena.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TokenMonitorStrip(
    isStreaming: Boolean,
    liveDecodeTps: Double?,
    lastDecodeTps: Double?,
    lastGeneratedTokens: Int,
    contextTokensUsed: Int,
    maxContextTokens: Int,
    ttftMs: Long? = null,
    shiftedTurnCount: Int = 0,
    achievedBandwidthGbps: Double? = null,
    didCloneCheckpoint: Boolean = false,
    monitorConfig: LiveMonitorConfig = LiveMonitorConfig(),
    onCustomizeClick: (() -> Unit)? = null,
    testTag: String = "token_monitor_strip",
    modifier: Modifier = Modifier
) {
    if (!monitorConfig.visible) return

    val colorScheme = MaterialTheme.colorScheme
    val displayedTps = if (isStreaming) (liveDecodeTps ?: lastDecodeTps) else lastDecodeTps
    val safeMax = maxContextTokens.coerceAtLeast(1)
    val usageRatio = (contextTokensUsed.toFloat() / safeMax.toFloat()).coerceIn(0f, 1f)
    val nearLimit = usageRatio >= 0.85f
    val speedColor = when {
        isStreaming -> colorScheme.primary
        displayedTps != null -> colorScheme.secondary
        else -> colorScheme.onSurfaceVariant
    }

    val hasAnyRowItem = monitorConfig.showTps ||
        monitorConfig.showTokenCount ||
        (monitorConfig.showTtft && ttftMs != null && ttftMs > 0L) ||
        (monitorConfig.showBandwidth && achievedBandwidthGbps != null && achievedBandwidthGbps > 0.0) ||
        (monitorConfig.showKvCloneBadge && didCloneCheckpoint) ||
        (monitorConfig.showShiftBadge && shiftedTurnCount > 0) ||
        monitorConfig.showContextCounter

    if (!hasAnyRowItem && !monitorConfig.showContextBar && onCustomizeClick == null) return

    val clickModifier = if (onCustomizeClick != null) {
        Modifier.clickable(
            onClickLabel = stringResource(R.string.cd_customize_live_monitor),
            onClick = onCustomizeClick
        )
    } else {
        Modifier
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(clickModifier)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (hasAnyRowItem || onCustomizeClick != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (monitorConfig.showTps) {
                            Text(
                                text = if (displayedTps != null) {
                                    "${String.format(Locale.US, "%.1f", displayedTps)} t/s"
                                } else {
                                    "--.- t/s"
                                },
                                style = MonoMetricSmall,
                                fontWeight = FontWeight.Bold,
                                color = speedColor,
                                maxLines = 1,
                                modifier = Modifier.testTag("${testTag}_tps")
                            )
                        }
                        if (monitorConfig.showTokenCount) {
                            Text(
                                text = if (isStreaming) {
                                    "$lastGeneratedTokens tok live"
                                } else if (lastGeneratedTokens > 0) {
                                    "$lastGeneratedTokens tok"
                                } else {
                                    "ready"
                                },
                                style = MonoMetricSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("${testTag}_tokens")
                            )
                        }
                        if (monitorConfig.showTtft && ttftMs != null && ttftMs > 0L) {
                            Text(
                                text = "${ttftMs}ms TTFT",
                                style = MonoMetricSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.testTag("${testTag}_ttft")
                            )
                        }
                        if (monitorConfig.showBandwidth && achievedBandwidthGbps != null && achievedBandwidthGbps > 0.0) {
                            Text(
                                text = "${String.format(Locale.US, "%.1f", achievedBandwidthGbps)} GB/s",
                                style = MonoMetricSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.testTag("${testTag}_bw_badge")
                            )
                        }
                        if (monitorConfig.showKvCloneBadge && didCloneCheckpoint) {
                            Text(
                                text = "KV Clone",
                                style = MonoMetricSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.primary,
                                maxLines = 1,
                                modifier = Modifier.testTag("${testTag}_clone_badge")
                            )
                        }
                        if (monitorConfig.showShiftBadge && shiftedTurnCount > 0) {
                            Text(
                                text = "Shift -$shiftedTurnCount",
                                style = MonoMetricSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.tertiary,
                                maxLines = 1,
                                modifier = Modifier.testTag("${testTag}_shift_badge")
                            )
                        }
                        if (monitorConfig.showContextCounter) {
                            Text(
                                text = "$contextTokensUsed / $safeMax ctx",
                                style = MonoMetricSmall,
                                color = if (nearLimit) colorScheme.error else colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.testTag("${testTag}_ctx")
                            )
                        }
                    }
                    if (onCustomizeClick != null) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = stringResource(R.string.cd_customize_live_monitor),
                            tint = colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier
                                .size(13.dp)
                                .testTag("${testTag}_settings_button")
                        )
                    }
                }
            }
            if (monitorConfig.showContextBar) {
                LinearProgressIndicator(
                    progress = { usageRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .testTag("${testTag}_ctx_bar"),
                    color = if (nearLimit) colorScheme.error else if (isStreaming) colorScheme.primary else colorScheme.secondary,
                    trackColor = colorScheme.surfaceContainerHighest
                )
            }
        }
    }
}

/**
 * Reusable metric-visibility picker for customizing the Live Monitor strip across Chat,
 * Character Chat, and Arena.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveMonitorToggleChips(
    config: LiveMonitorConfig,
    onUpdate: ((LiveMonitorConfig) -> LiveMonitorConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val enabled = config.visible
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        FilterChip(
            selected = config.showTps,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showTps = !it.showTps) } },
            label = { Text("tok/s") },
            modifier = Modifier.testTag("monitor_toggle_tps")
        )
        FilterChip(
            selected = config.showTokenCount,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showTokenCount = !it.showTokenCount) } },
            label = { Text("Tokens") },
            modifier = Modifier.testTag("monitor_toggle_tokens")
        )
        FilterChip(
            selected = config.showTtft,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showTtft = !it.showTtft) } },
            label = { Text("TTFT") },
            modifier = Modifier.testTag("monitor_toggle_ttft")
        )
        FilterChip(
            selected = config.showBandwidth,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showBandwidth = !it.showBandwidth) } },
            label = { Text("GB/s") },
            modifier = Modifier.testTag("monitor_toggle_bandwidth")
        )
        FilterChip(
            selected = config.showKvCloneBadge,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showKvCloneBadge = !it.showKvCloneBadge) } },
            label = { Text("KV Clone") },
            modifier = Modifier.testTag("monitor_toggle_kv_clone")
        )
        FilterChip(
            selected = config.showShiftBadge,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showShiftBadge = !it.showShiftBadge) } },
            label = { Text("Shift") },
            modifier = Modifier.testTag("monitor_toggle_shift")
        )
        FilterChip(
            selected = config.showContextCounter,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showContextCounter = !it.showContextCounter) } },
            label = { Text("Ctx Count") },
            modifier = Modifier.testTag("monitor_toggle_ctx_count")
        )
        FilterChip(
            selected = config.showContextBar,
            enabled = enabled,
            onClick = { onUpdate { it.copy(showContextBar = !it.showContextBar) } },
            label = { Text("Ctx Bar") },
            modifier = Modifier.testTag("monitor_toggle_ctx_bar")
        )
    }
}

@Composable
fun LiveMonitorSettingsDialog(
    config: LiveMonitorConfig,
    onUpdate: ((LiveMonitorConfig) -> LiveMonitorConfig) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.live_monitor_settings_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show Live Monitor", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Hide completely in Chat & Arena (re-enable in Other Settings & Info)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.visible,
                        onCheckedChange = { checked -> onUpdate { it.copy(visible = checked) } },
                        modifier = Modifier.testTag("monitor_visible_switch")
                    )
                }
                Text(
                    text = "Visible Metrics",
                    style = MaterialTheme.typography.labelLarge
                )
                LiveMonitorToggleChips(config = config, onUpdate = onUpdate)
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("monitor_settings_done_button")
            ) {
                Text("Done")
            }
        }
    )
}
