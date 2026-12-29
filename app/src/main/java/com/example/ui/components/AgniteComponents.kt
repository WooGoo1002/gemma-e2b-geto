package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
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
 * Compact live token speed & context usage monitor shown in both Assistant and Character chats.
 */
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
    testTag: String = "token_monitor_strip",
    modifier: Modifier = Modifier
) {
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

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (displayedTps != null) {
                            "${String.format(Locale.US, "%.1f", displayedTps)} t/s"
                        } else {
                            "--.- t/s"
                        },
                        style = MonoMetricSmall,
                        fontWeight = FontWeight.Bold,
                        color = speedColor,
                        maxLines = 1
                    )
                    Text(
                        text = if (isStreaming) {
                            "• $lastGeneratedTokens tok live"
                        } else if (lastGeneratedTokens > 0) {
                            "• $lastGeneratedTokens tok"
                        } else {
                            "• ready"
                        },
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (ttftMs != null && ttftMs > 0L) {
                        Text(
                            text = "• ${ttftMs}ms",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (achievedBandwidthGbps != null && achievedBandwidthGbps > 0.0) {
                        Text(
                            text = "${String.format(Locale.US, "%.1f", achievedBandwidthGbps)} GB/s",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.testTag("${testTag}_bw_badge")
                        )
                    }
                    if (didCloneCheckpoint) {
                        Text(
                            text = "KV Clone",
                            style = MonoMetricSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.primary,
                            maxLines = 1,
                            modifier = Modifier.testTag("${testTag}_clone_badge")
                        )
                    }
                    if (shiftedTurnCount > 0) {
                        Text(
                            text = "Shift -$shiftedTurnCount",
                            style = MonoMetricSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.tertiary,
                            maxLines = 1,
                            modifier = Modifier.testTag("${testTag}_shift_badge")
                        )
                    }
                    Text(
                        text = "$contextTokensUsed / $safeMax ctx",
                        style = MonoMetricSmall,
                        color = if (nearLimit) colorScheme.error else colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            LinearProgressIndicator(
                progress = { usageRatio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = if (nearLimit) colorScheme.error else if (isStreaming) colorScheme.primary else colorScheme.secondary,
                trackColor = colorScheme.surfaceContainerHighest
            )
        }
    }
}
