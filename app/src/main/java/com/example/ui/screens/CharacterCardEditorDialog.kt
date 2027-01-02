package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.CharacterCardEntity
import com.example.model.AlternativeSwipeCodec
import com.example.ui.components.CharacterAvatar
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import com.example.util.CharacterFolderScanner
import com.example.util.TokenBudgetStatus
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterCardEditorDialog(
    initialCard: CharacterCardEntity?,
    globalTemperature: Float,
    globalTopP: Float,
    globalTopK: Int,
    userPersonaName: String = "User",
    maxContextTokens: Int = 4096,
    onDismiss: () -> Unit,
    onSave: (
        existingId: String?,
        name: String,
        avatarUri: Uri?,
        keepExistingAvatar: Boolean,
        existingAvatarPath: String?,
        description: String,
        personality: String,
        scenario: String,
        firstMes: String,
        mesExample: String,
        systemPrompt: String,
        postHistoryInstructions: String,
        creatorNotes: String,
        tagsCsv: String,
        temperatureOverride: Float?,
        topPOverride: Float?,
        topKOverride: Int?,
        enableFileSending: Boolean
    ) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var name by remember(initialCard) { mutableStateOf(initialCard?.name ?: "") }
    var description by remember(initialCard) { mutableStateOf(initialCard?.description ?: "") }
    var personality by remember(initialCard) { mutableStateOf(initialCard?.personality ?: "") }
    var scenario by remember(initialCard) { mutableStateOf(initialCard?.scenario ?: "") }
    var firstMes by remember(initialCard) { mutableStateOf(initialCard?.firstMes ?: "") }
    var mesExample by remember(initialCard) { mutableStateOf(initialCard?.mesExample ?: "") }
    var systemPrompt by remember(initialCard) { mutableStateOf(initialCard?.systemPrompt ?: "") }
    var postHistory by remember(initialCard) { mutableStateOf(initialCard?.postHistoryInstructions ?: "") }
    var creatorNotes by remember(initialCard) { mutableStateOf(initialCard?.creatorNotes ?: "") }
    var tagsCsv by remember(initialCard) { mutableStateOf(initialCard?.tagsCsv ?: "") }

    var pickedAvatarUri by remember(initialCard) { mutableStateOf<Uri?>(null) }
    var keepExistingAvatar by remember(initialCard) { mutableStateOf(initialCard?.avatarPath != null) }

    var useCustomSampler by remember(initialCard) {
        mutableStateOf(
            initialCard?.temperatureOverride != null ||
                initialCard?.topPOverride != null ||
                initialCard?.topKOverride != null
        )
    }
    var customTemp by remember(initialCard) {
        mutableFloatStateOf(initialCard?.temperatureOverride ?: globalTemperature)
    }
    var customTopP by remember(initialCard) {
        mutableFloatStateOf(initialCard?.topPOverride ?: globalTopP)
    }
    var customTopK by remember(initialCard) {
        mutableIntStateOf(initialCard?.topKOverride ?: globalTopK)
    }
    var enableFileSending by remember(initialCard) {
        mutableStateOf(initialCard?.enableFileSending ?: false)
    }

    val tokenBreakdown = remember(
        name, description, personality, scenario, firstMes, mesExample, systemPrompt, postHistory, userPersonaName
    ) {
        val draft = CharacterCardEntity(
            id = initialCard?.id ?: "draft",
            name = name.ifBlank { "Character" },
            description = description,
            personality = personality,
            scenario = scenario,
            firstMes = firstMes,
            mesExample = mesExample,
            systemPrompt = systemPrompt,
            postHistoryInstructions = postHistory
        )
        CharacterFolderScanner.estimateCardTokens(draft, userPersonaName)
    }
    val defTokens = tokenBreakdown.first
    val greetingTokens = tokenBreakdown.second
    val totalTokens = defTokens + greetingTokens
    val pctOfCtx = CharacterFolderScanner.computePercentOfContext(totalTokens, maxContextTokens)
    val budgetStatus = CharacterFolderScanner.classifyTokenBudget(defTokens, greetingTokens, maxContextTokens)
    val descTokens = remember(description) { AlternativeSwipeCodec.estimateTokens(description) }
    val persTokens = remember(personality) { AlternativeSwipeCodec.estimateTokens(personality) }
    val scenTokens = remember(scenario) { AlternativeSwipeCodec.estimateTokens(scenario) }
    val greetFieldTokens = remember(firstMes) { AlternativeSwipeCodec.estimateTokens(firstMes) }
    val exTokens = remember(mesExample) { AlternativeSwipeCodec.estimateTokens(mesExample) }
    val sysTokens = remember(systemPrompt) { AlternativeSwipeCodec.estimateTokens(systemPrompt) }
    val postTokens = remember(postHistory) { AlternativeSwipeCodec.estimateTokens(postHistory) }

    // Zero-permission Android Photo Picker
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedAvatarUri = uri
            keepExistingAvatar = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(if (initialCard == null) "Create Character Card" else "Edit ${initialCard.name}")
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close editor")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                onSave(
                                    initialCard?.id,
                                    name,
                                    pickedAvatarUri,
                                    keepExistingAvatar,
                                    initialCard?.avatarPath,
                                    description,
                                    personality,
                                    scenario,
                                    firstMes,
                                    mesExample,
                                    systemPrompt,
                                    postHistory,
                                    creatorNotes,
                                    tagsCsv,
                                    if (useCustomSampler) customTemp else null,
                                    if (useCustomSampler) customTopP else null,
                                    if (useCustomSampler) customTopK else null,
                                    enableFileSending
                                )
                            },
                            enabled = name.isNotBlank(),
                            modifier = Modifier.testTag("save_character_button")
                        ) {
                            Text("Save")
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Avatar Picker Row
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CharacterAvatar(
                            name = name.ifBlank { "?" },
                            avatarPath = if (keepExistingAvatar) initialCard?.avatarPath else null,
                            size = 64.dp
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (pickedAvatarUri != null) {
                                    "New portrait selected"
                                } else if (keepExistingAvatar) {
                                    "Portrait image attached"
                                } else {
                                    "Optional portrait (PNG/JPG)"
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Image, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pick Image")
                                }
                                if (pickedAvatarUri != null || keepExistingAvatar) {
                                    IconButton(
                                        onClick = {
                                            pickedAvatarUri = null
                                            keepExistingAvatar = false
                                        }
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Remove portrait image",
                                            tint = colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Live Token Count Summary
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_editor_token_summary")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Estimated Token Count",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "~$totalTokens total tok (def ~$defTokens • greeting ~$greetingTokens)",
                                style = MonoMetricSmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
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
                            contentColor = pillFg,
                            modifier = Modifier.testTag("card_editor_token_pct_pill")
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Character Name *") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_editor_name")
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description / Bio") },
                    placeholder = { Text("Appearance, background, voice. Supports {{char}} and {{user}}.") },
                    supportingText = { Text("~$descTokens tok", style = MonoMetricSmall) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_editor_description")
                )

                OutlinedTextField(
                    value = personality,
                    onValueChange = { personality = it },
                    label = { Text("Personality") },
                    placeholder = { Text("Traits, quirks, speaking style…") },
                    supportingText = { Text("~$persTokens tok", style = MonoMetricSmall) },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = scenario,
                    onValueChange = { scenario = it },
                    label = { Text("Scenario") },
                    placeholder = { Text("Setting, context, current situation…") },
                    supportingText = { Text("~$scenTokens tok", style = MonoMetricSmall) },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = firstMes,
                    onValueChange = { firstMes = it },
                    label = { Text("First Message (Greeting)") },
                    placeholder = { Text("*Waves warmly.* Hey {{user}}, ready to explore?") },
                    supportingText = { Text("~$greetFieldTokens tok", style = MonoMetricSmall) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_editor_first_mes")
                )

                // Per-Character Sampler Overrides
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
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
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Custom Temperature & Sampler", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "Overrides global defaults only when chatting with this card",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = useCustomSampler,
                                onCheckedChange = { useCustomSampler = it },
                                modifier = Modifier.testTag("card_editor_custom_sampler_switch")
                            )
                        }

                        if (useCustomSampler) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Temperature", style = MaterialTheme.typography.labelLarge)
                                Text(String.format(Locale.US, "%.2f", customTemp), style = MonoMetricMedium, color = colorScheme.primary)
                            }
                            Slider(
                                value = customTemp,
                                onValueChange = { customTemp = ((it * 20f).toInt() / 20f).coerceIn(0f, 1.5f) },
                                valueRange = 0f..1.5f
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Top-P", style = MaterialTheme.typography.labelLarge)
                                Text(String.format(Locale.US, "%.2f", customTopP), style = MonoMetricMedium, color = colorScheme.primary)
                            }
                            Slider(
                                value = customTopP,
                                onValueChange = { customTopP = ((it * 20f).toInt() / 20f).coerceIn(0.1f, 1f) },
                                valueRange = 0.1f..1f
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Top-K", style = MaterialTheme.typography.labelLarge)
                                Text("$customTopK", style = MonoMetricMedium, color = colorScheme.primary)
                            }
                            Slider(
                                value = customTopK.toFloat(),
                                onValueChange = { customTopK = it.roundToInt().coerceIn(1, 64) },
                                valueRange = 1f..64f
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = mesExample,
                    onValueChange = { mesExample = it },
                    label = { Text("Example Dialogue (mes_example)") },
                    supportingText = { Text("~$exTokens tok", style = MonoMetricSmall) },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("Custom System Prompt (optional)") },
                    placeholder = { Text("Leave blank to use default roleplay prompt") },
                    supportingText = { Text("~$sysTokens tok", style = MonoMetricSmall) },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = postHistory,
                    onValueChange = { postHistory = it },
                    label = { Text("Post-History Instructions (optional)") },
                    supportingText = { Text("~$postTokens tok", style = MonoMetricSmall) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = tagsCsv,
                    onValueChange = { tagsCsv = it },
                    label = { Text("Tags (comma separated)") },
                    placeholder = { Text("fantasy, sci-fi, assistant") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = creatorNotes,
                    onValueChange = { creatorNotes = it },
                    label = { Text("Creator Notes") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Allow File Sending",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "Enable attaching images, audio clips, and documents in chats with this character.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = enableFileSending,
                            onCheckedChange = { enableFileSending = it },
                            modifier = Modifier.testTag("card_editor_file_sending_switch")
                        )
                    }
                }

                Button(
                    onClick = {
                        onSave(
                            initialCard?.id,
                            name,
                            pickedAvatarUri,
                            keepExistingAvatar,
                            initialCard?.avatarPath,
                            description,
                            personality,
                            scenario,
                            firstMes,
                            mesExample,
                            systemPrompt,
                            postHistory,
                            creatorNotes,
                            tagsCsv,
                            if (useCustomSampler) customTemp else null,
                            if (useCustomSampler) customTopP else null,
                            if (useCustomSampler) customTopK else null,
                            enableFileSending
                        )
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(if (initialCard == null) "Create Character" else "Save Changes")
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
