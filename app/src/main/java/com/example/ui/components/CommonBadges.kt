package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.BackendMode
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall

fun backendAccent(mode: BackendMode, colorScheme: ColorScheme): Color = when (mode) {
    BackendMode.HYBRID -> colorScheme.primary
    BackendMode.CPU -> colorScheme.secondary
    BackendMode.GPU -> colorScheme.tertiary
    BackendMode.NPU -> lerp(colorScheme.primary, colorScheme.tertiary, 0.5f)
}

fun backendContainer(mode: BackendMode, colorScheme: ColorScheme): Color = when (mode) {
    BackendMode.HYBRID -> colorScheme.primaryContainer
    BackendMode.CPU -> colorScheme.secondaryContainer
    BackendMode.GPU -> colorScheme.tertiaryContainer
    BackendMode.NPU -> lerp(colorScheme.primaryContainer, colorScheme.tertiaryContainer, 0.5f)
}

fun backendOnContainer(mode: BackendMode, colorScheme: ColorScheme): Color = when (mode) {
    BackendMode.HYBRID -> colorScheme.onPrimaryContainer
    BackendMode.CPU -> colorScheme.onSecondaryContainer
    BackendMode.GPU -> colorScheme.onTertiaryContainer
    BackendMode.NPU -> lerp(colorScheme.onPrimaryContainer, colorScheme.onTertiaryContainer, 0.5f)
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun RecordTargetCard(
    title: String,
    baselineDecode: Double,
    baselinePrefill: Double,
    measuredDecode: Double?,
    measuredPrefill: Double?,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val beatsBoth = measuredDecode != null && measuredPrefill != null &&
        measuredDecode > baselineDecode && measuredPrefill > baselinePrefill
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                StatusPill(
                    text = when {
                        beatsBoth -> "BEATEN"
                        measuredDecode != null -> "MEASURED"
                        else -> "TARGET"
                    },
                    containerColor = if (beatsBoth) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (beatsBoth) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Decode",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (measuredDecode != null) {
                            "${String.format("%.1f", measuredDecode)} t/s"
                        } else {
                            "-- t/s"
                        },
                        style = MonoMetricMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "vs ${baselineDecode.toInt()} t/s",
                        style = MonoMetricSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Prefill",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (measuredPrefill != null) {
                            "${String.format("%.0f", measuredPrefill)} t/s"
                        } else {
                            "-- t/s"
                        },
                        style = MonoMetricMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "vs ${baselinePrefill.toInt()} t/s",
                        style = MonoMetricSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val gb = bytes / 1_073_741_824.0
    if (gb >= 1.0) return "${String.format("%.2f", gb)} GB"
    val mb = bytes / 1_048_576.0
    return "${String.format("%.1f", mb)} MB"
}
