package com.example.ui.components

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.CharacterCardEntity
import com.example.engine.HybridOptimizer
import com.example.model.AlternativeSwipeCodec
import com.example.model.BackendMode
import com.example.model.RoleplayBoostStyle
import com.example.model.TuningConfig
import com.example.ui.theme.MonoMetricSmall
import com.example.util.CharacterFolderScanner
import com.example.util.TokenBudgetStatus
import java.util.Locale

/**
 * Character.AI / JanitorAI style arrow switcher (< 1/3 >) for alternative responses ("swipes").
 * When [canGenerateOnNext] is true and the user is on the last variant, tapping '>' generates a new reply.
 */
@Composable
fun SwipeAlternativeArrows(
    activeIndex: Int,
    totalCount: Int,
    canGenerateOnNext: Boolean,
    enabled: Boolean = true,
    onPrevious: () -> Unit,
    onNextOrGenerate: () -> Unit,
    testTagPrefix: String = "swipe",
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val canPrev = enabled && activeIndex > 0
    val isAtEnd = activeIndex >= totalCount - 1
    val canNext = enabled && (!isAtEnd || canGenerateOnNext)
    val showCounter = totalCount > 1

    Surface(
        shape = CircleShape,
        color = colorScheme.surfaceContainerHighest,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 2.dp)
        ) {
            if (showCounter) {
                Surface(
                    shape = CircleShape,
                    color = colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(enabled = canPrev, onClick = onPrevious)
                        .testTag("${testTagPrefix}_prev")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = stringResource(R.string.cd_prev_alt),
                        tint = if (canPrev) colorScheme.onSurface else colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .size(18.dp)
                    )
                }
                Text(
                    text = "${activeIndex + 1}/$totalCount",
                    style = MonoMetricSmall,
                    color = colorScheme.onSurface,
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .testTag("${testTagPrefix}_counter")
                )
            }
            Surface(
                shape = CircleShape,
                color = if (isAtEnd && canGenerateOnNext) colorScheme.primaryContainer else colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(enabled = canNext, onClick = onNextOrGenerate)
                    .testTag("${testTagPrefix}_next")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    if (!showCounter && canGenerateOnNext) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (canNext) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = stringResource(R.string.cd_next_alt),
                        tint = when {
                            !canNext -> colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            isAtEnd && canGenerateOnNext -> colorScheme.onPrimaryContainer
                            else -> colorScheme.onSurface
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * JanitorAI-style per-session Chat Memory editor (summary facts always injected into context).
 */
@Composable
fun ChatMemoryDialog(
    initialMemory: String,
    characterName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(initialMemory) { mutableStateOf(initialMemory) }
    val estTokens = remember(draft) { AlternativeSwipeCodec.estimateTokens(draft) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Pin plot points, inventory, relationships, or rules so $characterName remembers them in this thread even as the chat grows long.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("e.g. We met at the train station. {{user}} carries a silver compass…") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_memory_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "~$estTokens tokens",
                        style = MonoMetricSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (draft.isNotEmpty()) {
                        TextButton(onClick = { draft = "" }) {
                            Text("Clear")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(draft)
                    onDismiss()
                },
                modifier = Modifier.testTag("chat_memory_save")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

/**
 * Character.AI / JanitorAI-style User Persona template dialog (Name + Appearance/Traits bio).
 */
@Composable
fun UserPersonaDialog(
    initialName: String,
    initialDescription: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var nameDraft by remember(initialName) { mutableStateOf(initialName) }
    var descDraft by remember(initialDescription) { mutableStateOf(initialDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your Persona ({{user}})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Characters see your name and bio inside every roleplay prompt.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("persona_name_input")
                )
                OutlinedTextField(
                    value = descDraft,
                    onValueChange = { descDraft = it },
                    label = { Text("Appearance / Traits (optional)") },
                    placeholder = { Text("Short dark hair, calm detective who hates crowds…") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("persona_desc_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(nameDraft, descDraft)
                    onDismiss()
                },
                modifier = Modifier.testTag("persona_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

/**
 * Character Card bio preview dialog (quick glance inside chat).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharacterBioDialog(
    character: CharacterCardEntity,
    userPersonaName: String = "User",
    maxContextTokens: Int = 4096,
    onDismiss: () -> Unit,
    onEditCard: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val (defTok, greetTok) = remember(character, userPersonaName) {
        CharacterFolderScanner.estimateCardTokens(character, userPersonaName)
    }
    val totalTok = defTok + greetTok
    val pctOfCtx = CharacterFolderScanner.computePercentOfContext(totalTok, maxContextTokens)
    val budgetStatus = CharacterFolderScanner.classifyTokenBudget(defTok, greetTok, maxContextTokens)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CharacterAvatar(
                    name = character.name,
                    avatarPath = character.avatarPath,
                    size = 44.dp,
                    isCircle = true
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(character.name, style = MaterialTheme.typography.titleLarge)
                        if (character.isShortened) {
                            StatusPill(
                                text = "Shorten",
                                containerColor = colorScheme.primaryContainer,
                                contentColor = colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    if (character.creator.isNotBlank()) {
                        Text(
                            text = "by ${character.creator} • v${character.characterVersion}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "~$totalTok tok (def ~$defTok • greet ~$greetTok)",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        val pillBg = when (budgetStatus) {
                            TokenBudgetStatus.OK -> colorScheme.primaryContainer
                            TokenBudgetStatus.NEAR_CAP -> colorScheme.tertiaryContainer
                            TokenBudgetStatus.OVER_CAP -> colorScheme.errorContainer
                        }
                        val pillFg = when (budgetStatus) {
                            TokenBudgetStatus.OK -> colorScheme.onPrimaryContainer
                            TokenBudgetStatus.NEAR_CAP -> colorScheme.onTertiaryContainer
                            TokenBudgetStatus.OVER_CAP -> colorScheme.onErrorContainer
                        }
                        StatusPill(
                            text = "$pctOfCtx% of $maxContextTokens",
                            containerColor = pillBg,
                            contentColor = pillFg
                        )
                    }
                }
                val otherTags = remember(character.tagsCsv) {
                    character.tagsList.filterNot {
                        it.equals("shorten", ignoreCase = true) || it.equals("shortened", ignoreCase = true)
                    }
                }
                if (otherTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        otherTags.forEach { tag ->
                            StatusPill(
                                text = tag,
                                containerColor = colorScheme.secondaryContainer,
                                contentColor = colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
                BioSection("Description", character.description)
                BioSection("Personality", character.personality)
                BioSection("Scenario", character.scenario)
                BioSection("Creator Notes", character.creatorNotes)
                val altCount = remember(character.alternateGreetingsJson) {
                    AlternativeSwipeCodec.decodeAlternateGreetings(character.alternateGreetingsJson).size
                }
                if (altCount > 0) {
                    Text(
                        text = "$altCount alternate greeting${if (altCount == 1) "" else "s"} available via < > arrows.",
                        style = MonoMetricSmall,
                        color = colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onEditCard()
            }) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Edit Card")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun BioSection(label: String, body: String) {
    if (body.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * JanitorAI-style quick Generation Settings panel inside chat.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenerationSettingsDialog(
    tuningConfig: TuningConfig,
    selectedBackend: BackendMode,
    effectiveTemp: Float,
    hasTempOverride: Boolean,
    onDismiss: () -> Unit,
    onBackendChange: (BackendMode) -> Unit,
    onToggleThinking: (Boolean) -> Unit,
    onOpenTempSlider: () -> Unit,
    onOpenFontSize: (() -> Unit)? = null,
    onOpenContextShift: (() -> Unit)? = null,
    onOpenRoleplayBoost: (() -> Unit)? = null,
    rpBoostLabel: String? = null,
    rpBoostActive: Boolean = false
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Generation Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Engine Backend",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    BackendMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedBackend == mode,
                            onClick = { onBackendChange(mode) },
                            label = { Text(mode.shortLabel) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Thinking Mode", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = "Off by default for fast roleplay",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = tuningConfig.enableThinking,
                        onCheckedChange = onToggleThinking
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onOpenTempSlider()
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Temperature", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = if (hasTempOverride) "Custom card override" else "Using global default",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "%.2f", effectiveTemp),
                            style = MonoMetricSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (onOpenFontSize != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenFontSize()
                            }
                            .testTag("gen_settings_font_size")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Text Size", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = "Adjust ›",
                                style = MonoMetricSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                if (onOpenContextShift != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenContextShift()
                            }
                            .testTag("gen_settings_context_shift")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Context Shift", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    text = if (tuningConfig.smartContextTrim) {
                                        "On • Discard ${tuningConfig.contextShiftDiscardPct}% • Keep greeting: ${if (tuningConfig.contextShiftKeepGreeting) "Yes" else "No"}"
                                    } else {
                                        "Off"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "Tune ›",
                                style = MonoMetricSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                if (onOpenRoleplayBoost != null) {
                    val active = if (rpBoostLabel != null) rpBoostActive else tuningConfig.rpBoostEnabled
                    val subtitle = rpBoostLabel ?: if (tuningConfig.rpBoostEnabled) {
                        "On • ${tuningConfig.rpBoostStyle.label} • Layers onto card prompt"
                    } else {
                        "Off • Uses raw card prompt & sampler"
                    }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (active) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenRoleplayBoost()
                            }
                            .testTag("gen_settings_rp_boost")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Roleplay Boost (Gemma 4 E2B)", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Text(
                                text = "Tune ›",
                                style = MonoMetricSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Text(
                    text = "Context: ${tuningConfig.maxContextTokens} tok • Top-K: ${tuningConfig.topK} • Top-P: ${String.format(Locale.US, "%.2f", tuningConfig.topP)} • CPU: ${tuningConfig.cpuThreads}T",
                    style = MonoMetricSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

private val FONT_SIZE_PRESETS = listOf(13, 15, 16, 18, 20, 22)

/**
 * Adjustable chat font size dialog with live preview of message prose and table cells.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FontSizeDialog(
    currentSp: Int,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    var draftSp by remember(currentSp) { mutableIntStateOf(currentSp.coerceIn(12, 24)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chat Text Size") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Size", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${draftSp}sp",
                        style = MonoMetricSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("font_size_value_label")
                    )
                }
                Slider(
                    value = draftSp.toFloat(),
                    onValueChange = { draftSp = it.toInt().coerceIn(12, 24) },
                    valueRange = 12f..24f,
                    steps = 11,
                    modifier = Modifier.testTag("font_size_slider")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FONT_SIZE_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = draftSp == preset,
                            onClick = { draftSp = preset },
                            label = { Text("${preset}sp") },
                            modifier = Modifier.testTag("font_size_preset_$preset")
                        )
                    }
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "*She glances toward the station clock.* \"Still got a few minutes before the last train leaves.\"",
                        fontSize = draftSp.sp,
                        lineHeight = (draftSp * 1.38f).sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onApply(draftSp)
                    onDismiss()
                },
                modifier = Modifier.testTag("font_size_apply_button")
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

/**
 * KoboldCpp-style Context Shift configuration dialog adapted for LiteRT-LM 0.21.0.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContextShiftDialog(
    tuningConfig: TuningConfig,
    shiftedTurnCount: Int = 0,
    keptPrefixTokens: Int = 0,
    didReuseAnchor: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (enabled: Boolean, keepGreeting: Boolean, discardPct: Int) -> Unit
) {
    var enabled by remember(tuningConfig.smartContextTrim) { mutableStateOf(tuningConfig.smartContextTrim) }
    var keepGreeting by remember(tuningConfig.contextShiftKeepGreeting) { mutableStateOf(tuningConfig.contextShiftKeepGreeting) }
    var discardPct by remember(tuningConfig.contextShiftDiscardPct) {
        mutableIntStateOf(tuningConfig.contextShiftDiscardPct.coerceIn(15, 50))
    }

    val colorScheme = MaterialTheme.colorScheme
    val pctPresets = listOf(15, 25, 35, 50)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Context Shift") },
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
                        Text("Enable Context Shift", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Shifts out an old chunk past n_keep before hitting n_ctx (${tuningConfig.maxContextTokens} tok)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        modifier = Modifier.testTag("context_shift_enable_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lock Opening Greeting (n_keep)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Keeps card, persona, memory, pins, and the first greeting scene",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = keepGreeting,
                        enabled = enabled,
                        onCheckedChange = { keepGreeting = it },
                        modifier = Modifier.testTag("context_shift_greeting_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Shift Chunk Size (n_discard)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "$discardPct%",
                            style = MonoMetricSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (enabled) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = discardPct.toFloat(),
                        onValueChange = { raw ->
                            discardPct = ((raw.toInt() + 2) / 5 * 5).coerceIn(15, 50)
                        },
                        valueRange = 15f..50f,
                        steps = 6,
                        enabled = enabled,
                        modifier = Modifier.testTag("context_shift_discard_slider")
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pctPresets.forEach { pct ->
                            FilterChip(
                                selected = discardPct == pct,
                                enabled = enabled,
                                onClick = { discardPct = pct },
                                label = { Text("$pct%") }
                            )
                        }
                    }
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = buildString {
                                append("Status: ")
                                if (shiftedTurnCount > 0) append("$shiftedTurnCount turns shifted")
                                else append("Full chat fits")
                                if (keptPrefixTokens > 0) append(" • n_keep ~$keptPrefixTokens tok")
                                if (didReuseAnchor) append(" • Warm KV hit")
                            },
                            style = MonoMetricSmall,
                            color = colorScheme.primary
                        )
                        Text(
                            text = "LiteRT-LM 0.21.0 does not expose raw llama.cpp RoPE KV-shift kernels, so Context Shift drops a chunk once per boundary and reuses the warm KV cache on turns in between.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(enabled, keepGreeting, discardPct)
                    onDismiss()
                },
                modifier = Modifier.testTag("context_shift_apply_button")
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

/**
 * Community roleplay enhancer for small 2B-4B models (Gemma 4 E2B): layers scene intelligence,
 * anti-slop phrasing, native repetition penalty, and creative sampling on
 * top of each card's existing system prompt without replacing it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoleplayBoostDialog(
    tuningConfig: TuningConfig,
    cardTempOverride: Float? = null,
    characterName: String? = null,
    isCustomForCard: Boolean = false,
    onDismiss: () -> Unit,
    onUseGlobalDefault: (() -> Unit)? = null,
    onSaveAsGlobalDefault: ((com.example.model.RoleplayBoostSettings) -> Unit)? = null,
    onSave: (com.example.model.RoleplayBoostSettings) -> Unit
) {
    var enabled by remember(tuningConfig.rpBoostEnabled) { mutableStateOf(tuningConfig.rpBoostEnabled) }
    var style by remember(tuningConfig.rpBoostStyle) { mutableStateOf(tuningConfig.rpBoostStyle) }
    var sceneGrounding by remember(tuningConfig.rpSceneGroundingEnabled) {
        mutableStateOf(tuningConfig.rpSceneGroundingEnabled)
    }
    var antiSlop by remember(tuningConfig.rpAntiSlopEnabled) { mutableStateOf(tuningConfig.rpAntiSlopEnabled) }
    var creativeSampler by remember(tuningConfig.rpCreativeSamplerEnabled) {
        mutableStateOf(tuningConfig.rpCreativeSamplerEnabled)
    }
    var initiative by remember(tuningConfig.rpInitiativeEnabled) {
        mutableStateOf(tuningConfig.rpInitiativeEnabled)
    }
    var nsfw by remember(tuningConfig.rpNsfwEnabled) {
        mutableStateOf(tuningConfig.rpNsfwEnabled)
    }
    var dynamic by remember(tuningConfig.rpDynamicEnabled) {
        mutableStateOf(tuningConfig.rpDynamicEnabled)
    }

    val currentSettings = com.example.model.RoleplayBoostSettings(
        enabled = enabled,
        style = style,
        antiSlop = antiSlop,
        creativeSampler = creativeSampler,
        sceneGrounding = sceneGrounding,
        initiative = initiative,
        nsfw = nsfw,
        dynamic = dynamic
    )

    val colorScheme = MaterialTheme.colorScheme
    val previewConfig = tuningConfig.copy(
        rpBoostEnabled = enabled,
        rpBoostStyle = style,
        rpSceneGroundingEnabled = sceneGrounding,
        rpAntiSlopEnabled = antiSlop,
        rpCreativeSamplerEnabled = creativeSampler,
        rpInitiativeEnabled = initiative,
        rpNsfwEnabled = nsfw,
        rpDynamicEnabled = dynamic
    )
    val previewSampler = HybridOptimizer.resolveChatSampler(
        config = previewConfig,
        isRoleplayMode = true,
        temperatureOverride = cardTempOverride
    )

    val titleText = if (!characterName.isNullOrBlank()) {
        "Roleplay Boost • $characterName"
    } else {
        "Global Roleplay Boost Default"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(titleText) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!characterName.isNullOrBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (isCustomForCard) colorScheme.secondaryContainer else colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isCustomForCard) "Custom override for $characterName"
                                else "Using Global Default",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isCustomForCard) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCustomForCard && onUseGlobalDefault != null) {
                                TextButton(
                                    onClick = {
                                        onUseGlobalDefault()
                                        onDismiss()
                                    },
                                    modifier = Modifier.testTag("rp_boost_reset_global_button")
                                ) {
                                    Text("Use Default")
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Applies as the fallback for any character card without a custom Roleplay Boost override.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enable Roleplay Boost", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Appends community guidance after your card's existing system prompt",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        modifier = Modifier.testTag("rp_boost_enable_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Style Profile", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        RoleplayBoostStyle.entries.forEach { entry ->
                            FilterChip(
                                selected = style == entry,
                                enabled = enabled,
                                onClick = { style = entry },
                                label = { Text(entry.label) },
                                modifier = Modifier.testTag("rp_boost_style_${entry.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        text = style.tagline,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (enabled) colorScheme.primary else colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("High Initiative", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Character actively leads, makes choices, asks hooks & moves the plot forward",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = initiative,
                        enabled = enabled,
                        onCheckedChange = { initiative = it },
                        modifier = Modifier.testTag("rp_boost_initiative_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Mature / NSFW Writing", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Direct consenting adult fiction & sensory detail without fade-to-black or lectures",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = nsfw,
                        enabled = enabled,
                        onCheckedChange = { nsfw = it },
                        modifier = Modifier.testTag("rp_boost_nsfw_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dynamic Pacing & Tone", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Auto-tunes temp, Top-K & reply intensity per turn to mirror your energy",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = dynamic || style == RoleplayBoostStyle.DYNAMIC,
                        enabled = enabled && style != RoleplayBoostStyle.DYNAMIC,
                        onCheckedChange = { dynamic = it },
                        modifier = Modifier.testTag("rp_boost_dynamic_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Scene Logic & Anti-Godmod", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Tracks objects, spatial continuity, subtext & stops speaking for {{user}}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = sceneGrounding,
                        enabled = enabled,
                        onCheckedChange = { sceneGrounding = it },
                        modifier = Modifier.testTag("rp_boost_scene_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Anti-Slop Repetition Control", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Native repetition penalty (${style.repPenalty}) + bans AI clichés & mood crutches",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = antiSlop,
                        enabled = enabled,
                        onCheckedChange = { antiSlop = it },
                        modifier = Modifier.testTag("rp_boost_antislop_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Creative Sampler Unlock", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Lifts Top-K past L3 ≤ 12 guard & sets higher natural temp/Top-P floor",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = creativeSampler,
                        enabled = enabled,
                        onCheckedChange = { creativeSampler = it },
                        modifier = Modifier.testTag("rp_boost_sampler_switch")
                    )
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = buildString {
                                append("Active RP Sampler: Temp ")
                                append(String.format(Locale.US, "%.2f", previewSampler.temperature))
                                append(" • Top-K ${previewSampler.topK}")
                                append(" • Top-P ${String.format(Locale.US, "%.2f", previewSampler.topP)}")
                                previewSampler.repetitionPenalty?.let {
                                    append(" • Rep ${String.format(Locale.US, "%.2f", it)}")
                                }
                                previewSampler.noRepeatNgramSize?.let {
                                    append(" • ${it}-gram")
                                }
                                if (dynamic || style == RoleplayBoostStyle.DYNAMIC) {
                                    append(" • Dynamic")
                                }
                            },
                            style = MonoMetricSmall,
                            color = colorScheme.primary
                        )
                        Text(
                            text = "Your character card's existing system prompt, persona, memory & pins stay untouched at the top.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!characterName.isNullOrBlank() && onSaveAsGlobalDefault != null) {
                    TextButton(
                        onClick = {
                            onSaveAsGlobalDefault(currentSettings)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("rp_boost_save_global_button")
                    ) {
                        Text("Also save as Global Default")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(currentSettings)
                    onDismiss()
                },
                modifier = Modifier.testTag("rp_boost_apply_button")
            ) {
                Text(if (!characterName.isNullOrBlank()) "Save for Card" else stringResource(R.string.btn_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}
