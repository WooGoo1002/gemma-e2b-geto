package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.data.local.CharacterCardEntity
import com.example.engine.CondenseLevel
import com.example.engine.ContextCondenser
import com.example.engine.ShortenedCardPreview
import com.example.ui.theme.MonoMetricSmall
import com.example.util.CharacterFolderScanner
import com.example.util.TokenBudgetStatus

/**
 * Dialog that uses the warm on-device LiteRT-LM model to create a **shortened copy** of a
 * character card (leaving the original untouched), reporting before/after token savings and
 * per-field deltas before saving.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShortenCardDialog(
    card: CharacterCardEntity,
    userName: String,
    maxContextTokens: Int,
    hasLoadedModel: Boolean,
    isRunning: Boolean,
    progressLabel: String?,
    progressFraction: Float,
    errorMessage: String?,
    preview: ShortenedCardPreview?,
    onStartShorten: (level: CondenseLevel, includeGreetingAndExamples: Boolean) -> Unit,
    onCancelRunning: () -> Unit,
    onSaveCopy: (ShortenedCardPreview, openInEditor: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var selectedLevel by remember(card.id) { mutableStateOf(CondenseLevel.BALANCED) }
    var includeGreetingAndExamples by remember(card.id) { mutableStateOf(false) }

    val (defTok, greetTok) = remember(card, userName) {
        CharacterFolderScanner.estimateCardTokens(card, userName)
    }
    val totalTok = defTok + greetTok
    val pct = remember(totalTok, maxContextTokens) {
        CharacterFolderScanner.computePercentOfContext(totalTok, maxContextTokens)
    }
    val status = remember(defTok, greetTok, maxContextTokens) {
        CharacterFolderScanner.classifyTokenBudget(defTok, greetTok, maxContextTokens)
    }
    val eligibleFields = remember(card, includeGreetingAndExamples) {
        ContextCondenser.buildCardShortenPlan(card, includeGreetingAndExamples)
    }

    AlertDialog(
        onDismissRequest = {
            if (isRunning) onCancelRunning()
            onDismiss()
        },
        icon = {
            Icon(
                imageVector = Icons.Rounded.Compress,
                contentDescription = null,
                tint = colorScheme.primary
            )
        },
        title = { Text("Shorten Copy • ${card.name}") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Current Card Budget",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.onSurface
                            )
                            val badgeColor = when (status) {
                                TokenBudgetStatus.OK -> colorScheme.primaryContainer
                                TokenBudgetStatus.NEAR_CAP -> colorScheme.tertiaryContainer
                                TokenBudgetStatus.OVER_CAP -> colorScheme.errorContainer
                            }
                            val badgeTextColor = when (status) {
                                TokenBudgetStatus.OK -> colorScheme.onPrimaryContainer
                                TokenBudgetStatus.NEAR_CAP -> colorScheme.onTertiaryContainer
                                TokenBudgetStatus.OVER_CAP -> colorScheme.onErrorContainer
                            }
                            StatusPill(
                                text = "$pct% of $maxContextTokens",
                                containerColor = badgeColor,
                                contentColor = badgeTextColor
                            )
                        }
                        Text(
                            text = "~$totalTok total tok (def ~$defTok • greeting ~$greetTok)",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Saves a copy named \"${ContextCondenser.makeShortenedCardName(card.name)}\" with a \"Shorten\" tag. Your original card stays untouched.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!hasLoadedModel) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Load a local model first in Chat to shorten cards on-device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                if (preview != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shorten_card_result_summary")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (preview.savedTokens > 0) {
                                        "~${preview.beforeTokens} → ~${preview.afterTokens} tok (−${preview.savedTokens} tok, −${preview.savedPercent}%)"
                                    } else {
                                        "Could not reduce further (~${preview.beforeTokens} tok kept)"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onSurface
                                )
                            }
                            if (preview.fieldDeltas.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    preview.fieldDeltas.forEach { d ->
                                        val label = if (d.replaced) {
                                            "${d.field.shortLabel}: ${d.originalTokens}→${d.newTokens}"
                                        } else {
                                            "${d.field.shortLabel}: kept (${d.originalTokens})"
                                        }
                                        StatusPill(
                                            text = label,
                                            containerColor = if (d.replaced) {
                                                colorScheme.secondaryContainer
                                            } else {
                                                colorScheme.surfaceContainerHighest
                                            },
                                            contentColor = if (d.replaced) {
                                                colorScheme.onSecondaryContainer
                                            } else {
                                                colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                            HorizontalDivider()
                            Text(
                                text = "Shortened Description Preview",
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = preview.shortenedCard.description.ifBlank { preview.shortenedCard.scenario }.take(420),
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                        }
                    }
                } else if (isRunning) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shorten_card_progress_box")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = progressLabel ?: "Compressing card with local model…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSecondaryContainer
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Compression Target", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CondenseLevel.entries.forEach { level ->
                                FilterChip(
                                    selected = selectedLevel == level,
                                    onClick = { selectedLevel = level },
                                    label = { Text(level.shortLabel) },
                                    modifier = Modifier.testTag("shorten_level_${level.name.lowercase()}")
                                )
                            }
                        }
                        Text(
                            text = selectedLevel.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.primary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Also tighten greeting & examples", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Off by default to preserve opening voice & dialogue formatting",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = includeGreetingAndExamples,
                            onCheckedChange = { includeGreetingAndExamples = it },
                            modifier = Modifier.testTag("shorten_include_greeting_switch")
                        )
                    }

                    Text(
                        text = if (eligibleFields.isEmpty()) {
                            "All card fields are already compact (< ${ContextCondenser.MIN_CARD_FIELD_TOKENS} tokens each)."
                        } else {
                            "Will shorten ${eligibleFields.size} section(s): ${eligibleFields.joinToString { "${it.field.shortLabel} (${it.originalTokens}t)" }}"
                        },
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            when {
                preview != null -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { onSaveCopy(preview, true) },
                            modifier = Modifier.testTag("shorten_save_and_edit_button")
                        ) {
                            Text("Save & Edit")
                        }
                        Button(
                            onClick = { onSaveCopy(preview, false) },
                            modifier = Modifier.testTag("shorten_save_copy_button")
                        ) {
                            Text("Save Copy")
                        }
                    }
                }
                isRunning -> {
                    TextButton(
                        onClick = onCancelRunning,
                        modifier = Modifier.testTag("shorten_stop_button")
                    ) {
                        Text("Stop")
                    }
                }
                else -> {
                    Button(
                        onClick = { onStartShorten(selectedLevel, includeGreetingAndExamples) },
                        enabled = hasLoadedModel && eligibleFields.isNotEmpty(),
                        modifier = Modifier.testTag("shorten_start_button")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Shorten Copy")
                    }
                }
            }
        },
        dismissButton = {
            if (!isRunning) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        }
    )
}
