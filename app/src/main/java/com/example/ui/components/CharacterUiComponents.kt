package com.example.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.MonoMetricMedium
import java.io.File
import java.util.Locale
import kotlin.math.abs

private val TEMP_PRESETS = listOf(
    "Precise" to 0.2f,
    "Balanced" to 0.7f,
    "Creative" to 1.0f,
    "Wild" to 1.25f
)

@Composable
fun CharacterAvatar(
    name: String,
    avatarPath: String?,
    size: Dp = 52.dp,
    isCircle: Boolean = false,
    modifier: Modifier = Modifier
) {
    val shape = if (isCircle) CircleShape else RoundedCornerShape(14.dp)
    val bitmap = remember(avatarPath) {
        if (avatarPath.isNullOrBlank()) null
        else runCatching {
            val file = File(avatarPath)
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() else null
        }.getOrNull()
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "$name portrait",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        val colorScheme = MaterialTheme.colorScheme
        val gradientColors = remember(name, colorScheme.primary, colorScheme.tertiary, colorScheme.secondary) {
            when (abs(name.hashCode()) % 4) {
                0 -> listOf(colorScheme.primaryContainer, colorScheme.tertiaryContainer)
                1 -> listOf(colorScheme.secondaryContainer, colorScheme.primaryContainer)
                2 -> listOf(colorScheme.tertiaryContainer, colorScheme.secondaryContainer)
                else -> listOf(colorScheme.primary.copy(alpha = 0.28f), colorScheme.secondary.copy(alpha = 0.28f))
            }
        }
        val initials = remember(name) {
            name.trim()
                .split("\\s+".toRegex())
                .filter { it.isNotEmpty() }
                .take(2)
                .joinToString("") { it.first().uppercaseChar().toString() }
                .ifEmpty { "C" }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(Brush.linearGradient(gradientColors))
        ) {
            Text(
                text = initials,
                style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onPrimaryContainer
            )
        }
    }
}

/**
 * Renders character roleplay text with rich Markdown formatting (bold, italic actions,
 * grayed-out lines, quotes, lists, tables, and code blocks).
 */
@Composable
fun RoleplayFormattedText(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier
) {
    FormattedMessageText(
        text = text,
        color = color,
        style = style,
        modifier = modifier,
        italicRoleplayTint = true
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemperatureDialog(
    title: String,
    subtitle: String,
    currentTemp: Float,
    allowResetToDefault: Boolean = false,
    globalDefaultTemp: Float = 0.7f,
    onDismiss: () -> Unit,
    onResetToDefault: () -> Unit = {},
    onConfirm: (Float) -> Unit
) {
    var draftTemp by remember(currentTemp) { mutableFloatStateOf(currentTemp.coerceIn(0f, 1.5f)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Temperature",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = String.format(Locale.US, "%.2f", draftTemp),
                        style = MonoMetricMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = draftTemp,
                    onValueChange = { raw ->
                        draftTemp = ((raw * 20f).toInt() / 20f).coerceIn(0f, 1.5f)
                    },
                    valueRange = 0f..1.5f,
                    modifier = Modifier.testTag("temp_dialog_slider")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TEMP_PRESETS.forEach { (label, value) ->
                        FilterChip(
                            selected = kotlin.math.abs(draftTemp - value) < 0.03f,
                            onClick = { draftTemp = value },
                            label = { Text("$label ${String.format(Locale.US, "%.1f", value)}") }
                        )
                    }
                }
                if (allowResetToDefault) {
                    TextButton(onClick = {
                        onResetToDefault()
                        onDismiss()
                    }) {
                        Text("Use global default (${String.format(Locale.US, "%.2f", globalDefaultTemp)})")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(draftTemp)
                    onDismiss()
                },
                modifier = Modifier.testTag("temp_dialog_apply")
            ) {
                Text(stringResource(R.string.btn_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}
