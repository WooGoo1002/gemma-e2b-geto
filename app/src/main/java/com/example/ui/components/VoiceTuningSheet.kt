package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.KokoroPackVariant
import com.example.engine.NeuralPackState
import com.example.model.CallVoicePreset
import com.example.model.CallVoiceSettings
import com.example.model.CleanSystemVoice
import com.example.model.VoiceCatalog
import com.example.ui.theme.MonoMetricSmall

/**
 * Upgraded Voice Tuning sheet:
 * - Character Mode defaults to the Neural (Kokoro-82M) tab with one-tap Download / Put File,
 *   8 curated expressive character voices, and an expandable grouped browser for all 54 voices.
 * - Device TTS tab keeps Android's built-in TTS cleanly organized by human-readable language/accent
 *   with Offline/Online pills and zero cryptic voice codes.
 * - Every single voice row (both Neural and Device TTS) includes an inline >=48dp Play preview button.
 * - Temporary/AI Chat Mode preserves fast Standard TTS with the cleaned grouped voice list.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceTuningSheet(
    title: String,
    isCharacterMode: Boolean,
    initialSettings: CallVoiceSettings,
    cleanSystemVoices: List<CleanSystemVoice>,
    neuralPackState: NeuralPackState,
    previewingVoiceKey: String?,
    bargeInEnabled: Boolean,
    fillerEnabled: Boolean,
    onBargeInChange: (Boolean) -> Unit,
    onFillerChange: (Boolean) -> Unit,
    onDownloadNeuralPack: (KokoroPackVariant) -> Unit,
    onImportNeuralPack: () -> Unit,
    onCancelNeuralTask: () -> Unit,
    onDeleteNeuralPack: () -> Unit,
    onPreview: (CallVoiceSettings) -> Unit,
    onStopPreview: () -> Unit,
    onSave: (CallVoiceSettings) -> Unit,
    onDismiss: () -> Unit,
    previewErrorMessage: String? = null,
    onEnsureTtsReady: () -> Unit = {},
    onDismissPreviewError: () -> Unit = {}
) {
    val colorScheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        onEnsureTtsReady()
    }

    DisposableEffect(Unit) {
        onDispose {
            onStopPreview()
            onDismissPreviewError()
        }
    }

    val initialIsSystemOverride = !initialSettings.voiceName.isNullOrBlank() &&
        !VoiceCatalog.isNeuralVoiceId(initialSettings.voiceName)

    var selectedTab by remember(isCharacterMode, initialSettings.voiceName) {
        mutableIntStateOf(if (isCharacterMode && !initialIsSystemOverride) 0 else 1)
    }

    var selectedPreset by remember(initialSettings) { mutableStateOf(initialSettings.preset ?: CallVoicePreset.NOVA) }
    var pitch by remember(initialSettings) { mutableFloatStateOf(initialSettings.safePitch) }
    var rate by remember(initialSettings) { mutableFloatStateOf(initialSettings.safeRate) }
    var voiceName by remember(initialSettings) { mutableStateOf(initialSettings.voiceName) }
    var skipActions by remember(initialSettings) { mutableStateOf(initialSettings.skipActions) }

    var showAllNeuralVoices by remember { mutableStateOf(false) }
    var selectedNeuralGroup by remember { mutableStateOf("American") }
    var showDeviceVoiceList by remember { mutableStateOf(!isCharacterMode) }

    val readyPack = (neuralPackState as? NeuralPackState.Ready)?.pack
    val packVariant = readyPack?.variant ?: KokoroPackVariant.MULTI_LANG_V1_0
    val activeNeuralSid = VoiceCatalog.resolveNeuralSpeakerId(
        CallVoiceSettings(preset = selectedPreset, voiceName = voiceName, pitch = pitch, rate = rate),
        packVariant
    )
    val isNeuralTabSelected = isCharacterMode && selectedTab == 0

    val draftSettings = CallVoiceSettings(
        preset = if (isCharacterMode) selectedPreset else null,
        pitch = pitch,
        rate = rate,
        voiceName = voiceName,
        skipActions = skipActions,
        isStandardTts = !isCharacterMode
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                        imageVector = Icons.Rounded.RecordVoiceOver,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = {
                        onStopPreview()
                        if (isCharacterMode) {
                            val p = CallVoicePreset.NOVA
                            selectedPreset = p
                            pitch = p.pitch
                            rate = 1.0f
                            voiceName = null
                            skipActions = true
                            selectedTab = 0
                        } else {
                            pitch = 1.0f
                            rate = 1.0f
                            voiceName = null
                        }
                    },
                    modifier = Modifier.testTag("voice_reset_button")
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset")
                }
            }

            if (isCharacterMode) {
                // Clean Engine Selector: Neural (Kokoro-82M) vs Device TTS
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = selectedTab == 0,
                        onClick = {
                            onStopPreview()
                            selectedTab = 0
                            // Clear explicit system voice override when switching back to Neural
                            if (!voiceName.isNullOrBlank() && !VoiceCatalog.isNeuralVoiceId(voiceName)) {
                                voiceName = null
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        icon = {
                            Icon(
                                Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("voice_tab_neural")
                    ) {
                        Text("Neural Voices", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SegmentedButton(
                        selected = selectedTab == 1,
                        onClick = {
                            onStopPreview()
                            selectedTab = 1
                            // Clear neural voice override if switching to Device TTS
                            if (VoiceCatalog.isNeuralVoiceId(voiceName)) {
                                voiceName = null
                            }
                            showDeviceVoiceList = true
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        icon = {
                            Icon(
                                Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("voice_tab_device")
                    ) {
                        Text("Device TTS", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (selectedTab == 0) {
                    // 1. Offline Neural Pack Status / Download / Put File Card
                    NeuralPackBanner(
                        packState = neuralPackState,
                        onDownload = onDownloadNeuralPack,
                        onImport = onImportNeuralPack,
                        onCancel = onCancelNeuralTask,
                        onDelete = onDeleteNeuralPack
                    )

                    if (!previewErrorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voice_preview_error_banner")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = previewErrorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onDismissPreviewError) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss voice error",
                                        tint = colorScheme.onErrorContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    // 2. Curated 8 Neural Character Voices
                    Text(
                        text = if (readyPack != null) {
                            "Featured Character Voices • Tap ▶ to hear"
                        } else {
                            "8 Character Voices (uses Device TTS fallback until pack is installed)"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurfaceVariant
                    )

                    val featuredVoices = remember(packVariant) { VoiceCatalog.featuredFor(packVariant) }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = 2
                    ) {
                        featuredVoices.forEach { voice ->
                            val sid = voice.speakerIdFor(packVariant)
                            val isSelected = if (VoiceCatalog.isNeuralVoiceId(voiceName)) {
                                activeNeuralSid == sid
                            } else {
                                voice.featuredPresetId == selectedPreset.id
                            }
                            val previewKey = if (readyPack != null) "neural:$sid" else "sys:${voiceName ?: "auto"}"
                            val isPlaying = readyPack != null && previewingVoiceKey == previewKey
                            val presetEnum = CallVoicePreset.fromId(voice.featuredPresetId) ?: CallVoicePreset.NOVA

                            Surface(
                                onClick = {
                                    selectedPreset = presetEnum
                                    voiceName = VoiceCatalog.encodeNeuralVoice(sid)
                                    if (readyPack == null) {
                                        pitch = presetEnum.pitch
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
                                border = if (isSelected) BorderStroke(1.5.dp, colorScheme.primary) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("voice_preset_${voice.featuredPresetId ?: voice.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(1.dp)
                                    ) {
                                        Text(
                                            text = voice.displayName,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${voice.gender.first()} • ${voice.accentLabel.substringBefore(' ')}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isSelected) colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                            else colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = voice.vibe,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                                            else colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (isPlaying) {
                                                onStopPreview()
                                            } else {
                                                selectedPreset = presetEnum
                                                voiceName = VoiceCatalog.encodeNeuralVoice(sid)
                                                onPreview(
                                                    CallVoiceSettings(
                                                        preset = presetEnum,
                                                        pitch = if (readyPack == null) presetEnum.pitch else pitch,
                                                        rate = rate,
                                                        voiceName = VoiceCatalog.encodeNeuralVoice(sid),
                                                        skipActions = skipActions,
                                                        isStandardTts = false
                                                    )
                                                )
                                            }
                                        },
                                        modifier = Modifier.testTag("voice_preview_${voice.id}")
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                            contentDescription = if (isPlaying) "Stop preview" else "Preview ${voice.displayName}",
                                            tint = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 3. Expandable "Browse All Voices" grouped cleanly by accent/language (when pack has >8 voices)
                    val availableAll = remember(packVariant) { VoiceCatalog.availableFor(packVariant) }
                    if (availableAll.size > featuredVoices.size) {
                        OutlinedButton(
                            onClick = { showAllNeuralVoices = !showAllNeuralVoices },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("voice_browse_all_toggle")
                        ) {
                            Text(
                                text = if (showAllNeuralVoices) "Hide full voice library"
                                else "Browse all ${availableAll.size} neural voices",
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = if (showAllNeuralVoices) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null
                            )
                        }

                        AnimatedVisibility(visible = showAllNeuralVoices) {
                            val groups = remember(availableAll) {
                                VoiceCatalog.NEURAL_GROUP_ORDER.filter { grp -> availableAll.any { it.group == grp } }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    groups.forEach { grp ->
                                        FilterChip(
                                            selected = selectedNeuralGroup == grp,
                                            onClick = { selectedNeuralGroup = grp },
                                            label = { Text(grp) },
                                            modifier = Modifier.testTag("voice_group_chip_${grp.lowercase()}")
                                        )
                                    }
                                }
                                val inGroup = remember(availableAll, selectedNeuralGroup) {
                                    availableAll.filter { it.group == selectedNeuralGroup }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    inGroup.forEach { v ->
                                        val sid = v.speakerIdFor(packVariant)
                                        val selected = activeNeuralSid == sid && VoiceCatalog.isNeuralVoiceId(voiceName)
                                        val isPlaying = readyPack != null && previewingVoiceKey == "neural:$sid"
                                        Surface(
                                            onClick = {
                                                voiceName = VoiceCatalog.encodeNeuralVoice(sid)
                                                v.featuredPresetId?.let { CallVoicePreset.fromId(it)?.let { p -> selectedPreset = p } }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainer,
                                            border = if (selected) BorderStroke(1.dp, colorScheme.primary) else null,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "${v.displayName}  •  ${v.gender} (${v.accentLabel})",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                        color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = v.vibe,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        if (isPlaying) {
                                                            onStopPreview()
                                                        } else {
                                                            voiceName = VoiceCatalog.encodeNeuralVoice(sid)
                                                            onPreview(
                                                                CallVoiceSettings(
                                                                    preset = selectedPreset,
                                                                    pitch = pitch,
                                                                    rate = rate,
                                                                    voiceName = VoiceCatalog.encodeNeuralVoice(sid),
                                                                    skipActions = skipActions,
                                                                    isStandardTts = false
                                                                )
                                                            )
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                                        contentDescription = if (isPlaying) "Stop preview" else "Preview ${v.displayName}",
                                                        tint = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Cleaned Device TTS Browser (inside Character Mode)
                    CleanSystemVoiceBrowser(
                        voices = cleanSystemVoices,
                        selectedVoiceName = voiceName,
                        previewingVoiceKey = previewingVoiceKey,
                        expanded = showDeviceVoiceList,
                        onToggleExpanded = { showDeviceVoiceList = !showDeviceVoiceList },
                        onSelectVoice = { raw -> voiceName = raw },
                        onPreviewVoice = { raw ->
                            voiceName = raw
                            onPreview(
                                CallVoiceSettings(
                                    preset = selectedPreset,
                                    pitch = pitch,
                                    rate = rate,
                                    voiceName = raw,
                                    skipActions = skipActions,
                                    isStandardTts = false
                                )
                            )
                        },
                        onStopPreview = onStopPreview
                    )
                }
            } else {
                // Temporary / AI Chat Mode: Keep fast Standard TTS + cleaned voice browser
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Standard TTS Mode",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Fast built-in voice for Temporary/AI Chat calls. Tap ▶ on any voice to audition it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSecondaryContainer
                        )
                    }
                }

                CleanSystemVoiceBrowser(
                    voices = cleanSystemVoices,
                    selectedVoiceName = voiceName,
                    previewingVoiceKey = previewingVoiceKey,
                    expanded = showDeviceVoiceList,
                    onToggleExpanded = { showDeviceVoiceList = !showDeviceVoiceList },
                    onSelectVoice = { raw -> voiceName = raw },
                    onPreviewVoice = { raw ->
                        voiceName = raw
                        onPreview(
                            CallVoiceSettings.standardTempDefault(
                                pitch = pitch,
                                rate = rate,
                                voiceName = raw
                            )
                        )
                    },
                    onStopPreview = onStopPreview
                )
            }

            // Speaking Speed Slider
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speaking Speed", style = MaterialTheme.typography.labelLarge)
                    Text("${"%.2f".format(rate)}×", style = MonoMetricSmall, color = colorScheme.primary)
                }
                Slider(
                    value = rate,
                    onValueChange = { rate = it },
                    valueRange = 0.75f..1.35f,
                    modifier = Modifier.testTag("voice_rate_slider")
                )
            }

            // Pitch Slider (clearly notes it applies to Device TTS voices)
            if (!isNeuralTabSelected || readyPack == null) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Pitch", style = MaterialTheme.typography.labelLarge)
                        Text("${"%.2f".format(pitch)}×", style = MonoMetricSmall, color = colorScheme.primary)
                    }
                    Slider(
                        value = pitch,
                        onValueChange = { pitch = it },
                        valueRange = 0.65f..1.45f,
                        modifier = Modifier.testTag("voice_pitch_slider")
                    )
                }
            } else {
                Text(
                    text = "Pitch is built natively into each ${readyPack.variant.displayLabel} voice for natural expression. Adjust Speaking Speed or switch voices to change tone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = colorScheme.outlineVariant)

            // Low-latency Call Behavior Toggles
            if (isCharacterMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Skip *action*, (action) & \"Name:\" prefix",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        "Speaks only spoken dialogue aloud for natural calls",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    }
                    Switch(
                        checked = skipActions,
                        onCheckedChange = { skipActions = it },
                        modifier = Modifier.testTag("voice_skip_actions_switch")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Hands-free Barge-in", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Interrupt AI speech automatically when you start talking",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = bargeInEnabled,
                    onCheckedChange = onBargeInChange,
                    modifier = Modifier.testTag("voice_barge_in_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Thinking Filler Cue", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Says a brief \"Hmm…\" if first token takes over 1.5s",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = fillerEnabled,
                    onCheckedChange = onFillerChange,
                    modifier = Modifier.testTag("voice_filler_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = { onPreview(draftSettings) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("voice_preview_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Preview")
                }
                Button(
                    onClick = {
                        onStopPreview()
                        onSave(draftSettings)
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("voice_save_button")
                ) {
                    Text("Apply Voice")
                }
            }
        }
    }
}

@Composable
private fun NeuralPackBanner(
    packState: NeuralPackState,
    onDownload: (KokoroPackVariant) -> Unit,
    onImport: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    when (packState) {
        is NeuralPackState.Ready -> {
            val sizeMb = (packState.pack.sizeBytes / (1024 * 1024)).coerceAtLeast(1)
            val isFast = packState.pack.variant.isFastEngine
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("neural_pack_ready_card")
            ) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${packState.pack.variant.displayLabel} Ready",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "${packState.pack.estimatedVoiceCount} offline voices • ${sizeMb} MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("neural_pack_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Remove neural voice pack",
                                tint = colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!isFast) {
                            OutlinedButton(
                                onClick = { onDownload(KokoroPackVariant.KITTEN_NANO_V0_8) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("neural_pack_switch_fast_button")
                            ) {
                                Text("Switch to Fast (30 MB)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            TextButton(
                                onClick = { onDownload(KokoroPackVariant.MULTI_LANG_V1_0) },
                                modifier = Modifier.testTag("neural_pack_switch_studio_button")
                            ) {
                                Text("Or try Kokoro Studio (54 voices • heavier)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        is NeuralPackState.Downloading -> {
            val pct = (packState.progressFraction * 100f).toInt()
            val doneMb = packState.bytesDownloaded / (1024f * 1024f)
            val totalMb = packState.totalBytes / (1024f * 1024f)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Downloading ${packState.packLabel}… $pct%",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier.testTag("neural_pack_cancel_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel download", modifier = Modifier.size(18.dp))
                        }
                    }
                    LinearProgressIndicator(
                        progress = { packState.progressFraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "${"%.1f".format(doneMb)} / ${"%.1f".format(totalMb)} MB",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        is NeuralPackState.Extracting -> {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Unpacking neural voices… (${packState.filesExtracted} files)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = packState.currentFile,
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        is NeuralPackState.Error, NeuralPackState.NotInstalled -> {
            val err = (packState as? NeuralPackState.Error)?.message
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (err != null) colorScheme.errorContainer.copy(alpha = 0.65f) else colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (err != null) "Neural Voice Pack Issue" else "Install Fast Neural Voices (Offline)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (err != null) colorScheme.onErrorContainer else colorScheme.onSurface
                    )
                    Text(
                        text = err ?: "Recommended: KittenTTS Nano (30 MB, 8 expressive voices) runs faster than real-time alongside Gemma 4. Kokoro-82M (126 MB, 54 voices) is heavier.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (err != null) colorScheme.onErrorContainer else colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onDownload(KokoroPackVariant.KITTEN_NANO_V0_8) },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("neural_pack_download_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Fast (30 MB)", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onImport,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("neural_pack_import_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Put File", maxLines = 1)
                        }
                    }
                    TextButton(
                        onClick = { onDownload(KokoroPackVariant.MULTI_LANG_V1_0) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("neural_pack_download_kokoro_button")
                    ) {
                        Text("Download Kokoro-82M Studio (126 MB • 54 voices)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanSystemVoiceBrowser(
    voices: List<CleanSystemVoice>,
    selectedVoiceName: String?,
    previewingVoiceKey: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectVoice: (String?) -> Unit,
    onPreviewVoice: (String?) -> Unit,
    onStopPreview: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val activeLabel = voices.firstOrNull { it.rawName == selectedVoiceName }?.displayName
        ?: "Auto (best offline match)"

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onToggleExpanded,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("voice_system_picker")
        ) {
            Text(
                text = "Voice: $activeLabel",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = "Toggle device voice list"
            )
        }

        AnimatedVisibility(visible = expanded) {
            val grouped = remember(voices) {
                voices.groupBy { it.groupLabel }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Auto option
                val autoSelected = selectedVoiceName.isNullOrBlank() || VoiceCatalog.isNeuralVoiceId(selectedVoiceName)
                val autoPlaying = previewingVoiceKey == "sys:auto"
                Surface(
                    onClick = { onSelectVoice(null) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (autoSelected) colorScheme.primaryContainer else colorScheme.surfaceContainer,
                    border = if (autoSelected) BorderStroke(1.dp, colorScheme.primary) else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto (best offline match)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (autoSelected) FontWeight.SemiBold else FontWeight.Medium
                            )
                            Text(
                                text = "Picks the clearest local voice on your phone",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { if (autoPlaying) onStopPreview() else onPreviewVoice(null) }
                        ) {
                            Icon(
                                imageVector = if (autoPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (autoPlaying) "Stop preview" else "Preview default voice",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (voices.isEmpty()) {
                    Text(
                        text = "No extra device voices reported yet. Open a call or tap Preview to initialize Android TTS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                    )
                } else {
                    grouped.forEach { (groupHeader, groupVoices) ->
                        Text(
                            text = groupHeader,
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                        )
                        groupVoices.forEach { v ->
                            val isSelected = selectedVoiceName == v.rawName
                            val isPlaying = previewingVoiceKey == "sys:${v.rawName}"
                            Surface(
                                onClick = { onSelectVoice(v.rawName) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) colorScheme.primaryContainer else colorScheme.surfaceContainer,
                                border = if (isSelected) BorderStroke(1.dp, colorScheme.primary) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = v.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = if (v.isOffline) colorScheme.secondaryContainer else colorScheme.surfaceContainerHighest
                                    ) {
                                        Text(
                                            text = if (v.isOffline) "Offline" else "Online",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (v.isOffline) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { if (isPlaying) onStopPreview() else onPreviewVoice(v.rawName) }
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                            contentDescription = if (isPlaying) "Stop preview" else "Preview ${v.displayName}",
                                            tint = if (isSelected) colorScheme.primary else colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
