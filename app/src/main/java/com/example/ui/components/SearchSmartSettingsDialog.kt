package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.model.SearchSmartSettings
import com.example.ui.theme.MonoMetricSmall
import kotlin.math.roundToInt

/**
 * Configures Web Search & Smart mode: allows higher token budgets on web evidence and optionally
 * activates the same on-device model condenser used by **Shorten Card** to compress a much larger
 * raw web retrieval pool into dense, citation-grounded facts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSmartSettingsDialog(
    initialSettings: SearchSmartSettings,
    maxContextTokens: Int,
    hasLoadedModel: Boolean,
    onSave: (SearchSmartSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var tokenBudget by remember(initialSettings) { mutableIntStateOf(initialSettings.safeTokenBudget) }
    var smartCondense by remember(initialSettings) { mutableStateOf(initialSettings.smartCondenseEnabled) }
    var deepFetch by remember(initialSettings) { mutableStateOf(initialSettings.deepPageFetchEnabled) }
    var readerFallback by remember(initialSettings) { mutableStateOf(initialSettings.readerFallbackEnabled) }

    val preview = SearchSmartSettings(
        tokenBudget = tokenBudget,
        smartCondenseEnabled = smartCondense,
        deepPageFetchEnabled = deepFetch,
        readerFallbackEnabled = readerFallback
    )
    val pctOfCtx = ((preview.safeTokenBudget.toFloat() / maxContextTokens.coerceAtLeast(512).toFloat()) * 100f)
        .roundToInt()
        .coerceAtLeast(1)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Public,
                contentDescription = null,
                tint = colorScheme.primary
            )
        },
        title = { Text("Search & Smart Settings") },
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
                                text = "Evidence Token Budget",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = "${preview.safeTokenBudget} tok (~$pctOfCtx% ctx)",
                                style = MonoMetricSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.primary
                            )
                        }
                        if (preview.smartCondenseEnabled) {
                            Text(
                                text = "Pulls up to ~${preview.effectiveRawPoolBudget} raw web tok → condenses into ≤${preview.safeTokenBudget} tok",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = "Extractive mode packs top-scored snippets straight into ≤${preview.safeTokenBudget} tok.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SearchSmartSettings.BUDGET_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = tokenBudget == preset,
                                onClick = { tokenBudget = preset },
                                label = { Text("$preset") },
                                modifier = Modifier.testTag("search_budget_preset_$preset")
                            )
                        }
                    }
                    Slider(
                        value = tokenBudget.toFloat(),
                        onValueChange = { tokenBudget = ((it / 20f).roundToInt() * 20).coerceIn(SearchSmartSettings.MIN_TOKEN_BUDGET, SearchSmartSettings.MAX_TOKEN_BUDGET) },
                        valueRange = SearchSmartSettings.MIN_TOKEN_BUDGET.toFloat()..SearchSmartSettings.MAX_TOKEN_BUDGET.toFloat(),
                        modifier = Modifier.testTag("search_budget_slider")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Model-Condense Search", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = if (hasLoadedModel) {
                                "Uses the same local condenser as Shorten Card to pack far more facts & preserve [1] citations"
                            } else {
                                "Same condenser as Shorten Card (load a model to activate; falls back cleanly when off)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = smartCondense,
                        onCheckedChange = { smartCondense = it },
                        modifier = Modifier.testTag("search_smart_condense_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Deep Page Fetch", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Always reads up to 3 direct articles and ranks passages with BM25 (fast 3s cap)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = deepFetch,
                        onCheckedChange = { deepFetch = it },
                        modifier = Modifier.testTag("search_deep_fetch_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Reader Mode Fallback", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Uses r.jina.ai text reader only when a direct page blocks scraping (3s cap)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = readerFallback,
                        onCheckedChange = { readerFallback = it },
                        modifier = Modifier.testTag("search_reader_fallback_switch")
                    )
                }

                Text(
                    text = "Tip: Leave Model-Condense OFF for fastest replies. When ON, it only runs if the retrieved pool exceeds your budget by >15%.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(preview) },
                modifier = Modifier.testTag("search_smart_save_button")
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
