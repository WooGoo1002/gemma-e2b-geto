package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.engine.ChunkStatus
import com.example.engine.TranscribeUiState
import com.example.engine.TranscriptChunkUi
import com.example.model.ChatAttachment
import com.example.model.ModelImportState
import com.example.model.TranscribeEngineMode
import com.example.model.TranscribeRecordMode
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import java.io.File
import java.util.Locale

private const val HF_LITERT_GEMMA_MODELS_URL = "https://huggingface.co/litert-community"
private val CHUNK_SEC_PRESETS = listOf(12, 18, 25)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranscribeScreen(
    state: TranscribeUiState,
    engineMode: TranscribeEngineMode,
    recordMode: TranscribeRecordMode,
    noiseGateEnabled: Boolean,
    maxChunkSec: Int,
    listeningModelPath: String?,
    isImportingListeningModel: Boolean,
    modelState: ModelImportState,
    onEngineModeChange: (TranscribeEngineMode) -> Unit,
    onRecordModeChange: (TranscribeRecordMode) -> Unit,
    onNoiseGateChange: (Boolean) -> Unit,
    onMaxChunkSecChange: (Int) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onRetryChunk: (Int) -> Unit,
    onClearTranscript: () -> Unit,
    onToggleCleanUp: () -> Unit = {},
    onPolishWithModel: () -> Unit = {},
    hasModelForPolish: Boolean = false,
    onSendToChat: (String) -> Unit,
    onCopied: () -> Unit,
    onImportListeningModel: (Uri) -> Unit,
    onClearListeningModel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val colorScheme = MaterialTheme.colorScheme

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    var showSetupSheet by remember { mutableStateOf(false) }
    var isHoldingPtt by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (!granted) permissionDeniedOnce = true
    }

    val listeningModelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onImportListeningModel(uri) }

    val activeAudioModelLabel = remember(listeningModelPath, modelState) {
        when {
            !listeningModelPath.isNullOrBlank() && File(listeningModelPath).exists() ->
                File(listeningModelPath).name
            modelState is ModelImportState.Ready -> modelState.fileName
            else -> "No .litertlm model loaded"
        }
    }

    val hasAnyAudioModel = (!listeningModelPath.isNullOrBlank() && File(listeningModelPath).exists()) ||
        modelState is ModelImportState.Ready

    val pulseTransition = rememberInfiniteTransition(label = "mic_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )
    val pressScale by animateFloatAsState(
        targetValue = if (isHoldingPtt) 0.93f else 1f,
        animationSpec = spring(),
        label = "press_scale"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 840.dp)
            .testTag("transcribe_screen")
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Transcribe",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colorScheme.onSurface
                )
                Text(
                    text = if (engineMode == TranscribeEngineMode.LIVE_FAST) {
                        if (state.onDeviceSpeechAvailable) "Live Fast • On-device speech" else "Live Fast • Continuous captions"
                    } else {
                        "Chunk Exact • Noise-cut WAV + Gemma 4"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(
                text = engineMode.label,
                containerColor = if (engineMode == TranscribeEngineMode.CHUNK_EXACT) colorScheme.tertiaryContainer else colorScheme.primaryContainer,
                contentColor = if (engineMode == TranscribeEngineMode.CHUNK_EXACT) colorScheme.onTertiaryContainer else colorScheme.onPrimaryContainer
            )
            IconButton(
                onClick = { showSetupSheet = true },
                modifier = Modifier.testTag("transcribe_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = stringResource(R.string.cd_transcribe_model_setup),
                    tint = colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(color = colorScheme.outlineVariant)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!hasMicPermission) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MicOff,
                                contentDescription = null,
                                tint = colorScheme.onSecondaryContainer
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Microphone access needed",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = if (permissionDeniedOnce) "Allow microphone in system settings to record."
                                    else "Used only while recording or holding Push to Talk.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSecondaryContainer
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    if (permissionDeniedOnce) {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                    data = Uri.fromParts("package", context.packageName, null)
                                                }
                                            )
                                        }
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier.testTag("transcribe_grant_mic_button")
                            ) {
                                Text(if (permissionDeniedOnce) "Settings" else "Allow")
                            }
                        }
                    }
                }
            }

            if (!state.errorBanner.isNullOrBlank()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.errorBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            // Live Waveform & Control Deck
            item {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = colorScheme.surfaceContainerHigh,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Top status metrics row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                state.isRecording && state.isSpeechActive -> colorScheme.primary
                                                state.isRecording -> colorScheme.error
                                                state.isFinalizing -> colorScheme.tertiary
                                                else -> colorScheme.outline
                                            }
                                        )
                                )
                                Text(
                                    text = state.statusLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colorScheme.onSurface
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (engineMode == TranscribeEngineMode.CHUNK_EXACT && (state.isRecording || state.activeNoiseCutPct > 0)) {
                                    Text(
                                        text = "${state.activeNoiseCutPct}% cut",
                                        style = MonoMetricSmall,
                                        color = colorScheme.tertiary
                                    )
                                }
                                Text(
                                    text = ChatAttachment.formatDuration(state.elapsedMs),
                                    style = MonoMetricMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.isRecording) colorScheme.error else colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Live Equalizer Waveform Canvas
                        val activeColor = if (state.isSpeechActive) colorScheme.primary else colorScheme.tertiary
                        val idleColor = colorScheme.outlineVariant
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(68.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colorScheme.surfaceContainer)
                                .padding(horizontal = 8.dp, vertical = 10.dp)
                        ) {
                            val bars = state.waveformBars
                            if (bars.isNotEmpty()) {
                                val slotW = size.width / bars.size.toFloat()
                                val barW = (slotW * 0.56f).coerceAtLeast(2f)
                                val midY = size.height / 2f
                                bars.forEachIndexed { idx, amp ->
                                    val h = (size.height * amp.coerceIn(0.08f, 1f)).coerceAtLeast(4f)
                                    val x = idx * slotW + (slotW - barW) / 2f
                                    drawRoundRect(
                                        color = if (state.isRecording && amp > 0.14f) activeColor else idleColor,
                                        topLeft = Offset(x, midY - h / 2f),
                                        size = Size(barW, h),
                                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                                    )
                                }
                            }
                        }

                        // Toggle vs Push-to-Talk selector
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("transcribe_record_mode_row")
                        ) {
                            TranscribeRecordMode.entries.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = recordMode == mode,
                                    onClick = {
                                        if (!state.isRecording) onRecordModeChange(mode)
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = TranscribeRecordMode.entries.size
                                    ),
                                    modifier = Modifier.testTag("transcribe_mode_${mode.name.lowercase()}")
                                ) {
                                    Text(mode.label, maxLines = 1)
                                }
                            }
                        }

                        // Hero Record / Push-to-Talk Button
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            if (state.isRecording) {
                                Box(
                                    modifier = Modifier
                                        .size(94.dp)
                                        .scale(pulseScale)
                                        .clip(CircleShape)
                                        .background(colorScheme.error.copy(alpha = 0.22f))
                                )
                            }

                            if (recordMode == TranscribeRecordMode.TOGGLE) {
                                Surface(
                                    onClick = {
                                        if (!hasMicPermission) {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            return@Surface
                                        }
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (state.isRecording) onStopRecording() else onStartRecording()
                                    },
                                    enabled = !state.isFinalizing,
                                    shape = CircleShape,
                                    color = if (state.isRecording) colorScheme.error else colorScheme.primary,
                                    tonalElevation = 4.dp,
                                    modifier = Modifier
                                        .size(84.dp)
                                        .testTag("transcribe_toggle_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (state.isFinalizing) {
                                            CircularProgressIndicator(
                                                color = colorScheme.onPrimary,
                                                strokeWidth = 3.dp,
                                                modifier = Modifier.size(30.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = if (state.isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                                contentDescription = stringResource(R.string.cd_transcribe_record),
                                                tint = if (state.isRecording) colorScheme.onError else colorScheme.onPrimary,
                                                modifier = Modifier.size(36.dp)
                                            )
                                        }
                                    }
                                }
                            } else {
                                // Push-to-Talk hold button
                                Surface(
                                    shape = RoundedCornerShape(28.dp),
                                    color = when {
                                        isHoldingPtt || state.isRecording -> colorScheme.error
                                        else -> colorScheme.primary
                                    },
                                    tonalElevation = 4.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(68.dp)
                                        .scale(pressScale)
                                        .testTag("transcribe_ptt_button")
                                        .pointerInput(hasMicPermission, state.isFinalizing) {
                                            awaitEachGesture {
                                                awaitFirstDown(requireUnconsumed = false)
                                                if (!hasMicPermission) {
                                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                    waitForUpOrCancellation()
                                                    return@awaitEachGesture
                                                }
                                                if (state.isFinalizing) {
                                                    waitForUpOrCancellation()
                                                    return@awaitEachGesture
                                                }
                                                isHoldingPtt = true
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onStartRecording()
                                                waitForUpOrCancellation()
                                                isHoldingPtt = false
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onStopRecording()
                                            }
                                        }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 16.dp)
                                    ) {
                                        if (state.isFinalizing) {
                                            CircularProgressIndicator(
                                                color = colorScheme.onPrimary,
                                                strokeWidth = 2.5.dp,
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "Finalizing…",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = colorScheme.onPrimary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.Mic,
                                                contentDescription = stringResource(R.string.cd_transcribe_ptt),
                                                tint = if (isHoldingPtt || state.isRecording) colorScheme.onError else colorScheme.onPrimary,
                                                modifier = Modifier.size(26.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = if (isHoldingPtt || state.isRecording) "Release to Finish" else "Hold to Speak",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isHoldingPtt || state.isRecording) colorScheme.onError else colorScheme.onPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = if (recordMode == TranscribeRecordMode.TOGGLE) {
                                if (state.isRecording) "Tap Stop when finished • chunks process live"
                                else "Tap once to record as long as you want"
                            } else {
                                "Hold while speaking • auto noise-cut on release"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Final Verbatim Transcript Card
            item {
                val displayReady = state.finalVerbatimText.isNotBlank() || state.livePartialText.isNotBlank()
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerLow,
                    tonalElevation = 1.dp,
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Verbatim Transcript",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSurface
                                )
                            }
                            if (state.finalVerbatimText.isNotBlank()) {
                                val wordCount = state.finalVerbatimText.split(Regex("\\s+")).count { it.isNotBlank() }
                                Text(
                                    text = "$wordCount words",
                                    style = MonoMetricSmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!displayReady) {
                            Text(
                                text = "Your exact spoken words appear here live as you talk — zero paraphrasing or rewriting.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant
                            )
                        } else {
                            SelectionContainer {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (state.finalVerbatimText.isNotBlank()) {
                                        Text(
                                            text = state.finalVerbatimText,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colorScheme.onSurface,
                                            modifier = Modifier.testTag("transcribe_final_text")
                                        )
                                    }
                                    if (state.livePartialText.isNotBlank()) {
                                        Text(
                                            text = state.livePartialText,
                                            style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                                            color = colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }

                        if (displayReady) {
                            // Clean Up row: deterministic zero-paraphrase cleanup + optional Gemma punctuate
                            if (state.finalVerbatimText.isNotBlank() && !state.isRecording) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilledTonalButton(
                                        onClick = onToggleCleanUp,
                                        enabled = !state.isPolishingWithModel,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("transcribe_cleanup_button")
                                    ) {
                                        Icon(
                                            imageVector = if (state.isCleanedUp) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.AutoFixHigh,
                                            contentDescription = if (state.isCleanedUp) "Restore original transcript" else "Clean up filler words and punctuation",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(if (state.isCleanedUp) "Original" else "Clean Up")
                                    }
                                    if (hasModelForPolish) {
                                        FilterChip(
                                            selected = state.isPolishingWithModel,
                                            onClick = onPolishWithModel,
                                            enabled = !state.isPolishingWithModel,
                                            label = {
                                                Text(
                                                    if (state.isPolishingWithModel) "Punctuating…" else "Gemma Punctuate",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            leadingIcon = {
                                                if (state.isPolishingWithModel) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(14.dp),
                                                        strokeWidth = 1.8.dp
                                                    )
                                                }
                                            },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("transcribe_polish_chip")
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        val txt = listOf(state.finalVerbatimText, state.livePartialText)
                                            .filter { it.isNotBlank() }.joinToString(" ").trim()
                                        if (txt.isNotEmpty()) {
                                            clipboard.setText(AnnotatedString(txt))
                                            onCopied()
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("transcribe_copy_button")
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Copy")
                                }
                                Button(
                                    onClick = {
                                        val txt = state.finalVerbatimText.ifBlank { state.livePartialText }.trim()
                                        if (txt.isNotEmpty()) onSendToChat(txt)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("transcribe_send_chat_button")
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = stringResource(R.string.cd_transcribe_send_chat),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Send")
                                }
                                IconButton(
                                    onClick = onClearTranscript,
                                    modifier = Modifier.testTag("transcribe_clear_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Clear transcript",
                                        tint = colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Listening Model quick banner when Chunk Exact is selected without a model
            if (engineMode == TranscribeEngineMode.CHUNK_EXACT && !hasAnyAudioModel) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.Hearing, contentDescription = null, tint = colorScheme.onTertiaryContainer)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Audio model needed for Chunk Exact",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = "Download or load a Gemma 4 E2B .litertlm file, or switch to Live Fast.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onTertiaryContainer
                                )
                            }
                            FilledTonalButton(onClick = { showSetupSheet = true }) {
                                Text("Setup")
                            }
                        }
                    }
                }
            }

            // Chunk Queue Breakdown
            if (state.chunks.isNotEmpty()) {
                item {
                    Text(
                        text = "Chunks (${state.chunks.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                items(state.chunks, key = { it.index }) { chunk ->
                    ChunkItemCard(
                        chunk = chunk,
                        onRetry = { onRetryChunk(chunk.index) }
                    )
                }
            }
        }
    }

    if (showSetupSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSetupSheet = false },
            sheetState = sheetState,
            containerColor = colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Listening Engine & Model",
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onSurface
                )

                // Engine Mode selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TranscribeEngineMode.entries.forEach { mode ->
                        val selected = engineMode == mode
                        Surface(
                            onClick = { onEngineModeChange(mode) },
                            shape = MaterialTheme.shapes.medium,
                            color = if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("transcribe_engine_${mode.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface
                                )
                                Text(
                                    text = mode.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Noise Gate toggle & Chunk Size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Dynamic Noise Cut (85Hz HPF + VAD)", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Trims fan hum and long silence gaps between phrases",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = noiseGateEnabled,
                        onCheckedChange = onNoiseGateChange,
                        modifier = Modifier.testTag("transcribe_noise_gate_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Max Chunk Length", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CHUNK_SEC_PRESETS.forEach { sec ->
                            FilterChip(
                                selected = maxChunkSec == sec,
                                onClick = { onMaxChunkSecChange(sec) },
                                label = { Text("${sec}s") },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }

                HorizontalDivider(color = colorScheme.outlineVariant)

                // Listening model file card
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Listening Model File (.litertlm)", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "Active: $activeAudioModelLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { listeningModelPicker.launch(arrayOf("*/*")) },
                            enabled = !isImportingListeningModel,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("transcribe_import_model_button")
                        ) {
                            if (isImportingListeningModel) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colorScheme.onPrimary)
                            } else {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Put File")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HF_LITERT_GEMMA_MODELS_URL)))
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("transcribe_download_model_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Download")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                                }.onFailure {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Offline Speech Packs")
                        }
                        if (!listeningModelPath.isNullOrBlank()) {
                            TextButton(onClick = onClearListeningModel) {
                                Text("Use Main Model", color = colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChunkItemCard(
    chunk: TranscriptChunkUi,
    onRetry: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val range = "${ChatAttachment.formatDuration(chunk.startMs)}–${ChatAttachment.formatDuration(chunk.endMs)}"
                val cutTag = if (chunk.noiseCutPct > 0) " • ${chunk.noiseCutPct}% cut" else ""
                Text(
                    text = "Chunk ${chunk.index + 1} • $range$cutTag",
                    style = MonoMetricSmall,
                    color = colorScheme.onSurfaceVariant
                )
                when (chunk.status) {
                    ChunkStatus.QUEUED -> StatusPill("Queued", colorScheme.surfaceContainerHighest, colorScheme.onSurfaceVariant)
                    ChunkStatus.TRANSCRIBING -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp)
                        Text("Decoding…", style = MonoMetricSmall, color = colorScheme.primary)
                    }
                    ChunkStatus.DONE -> StatusPill("Done", colorScheme.secondaryContainer, colorScheme.onSecondaryContainer)
                    ChunkStatus.ERROR -> TextButton(onClick = onRetry) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry chunk", modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Retry", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (chunk.text.isNotBlank()) {
                Text(
                    text = chunk.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurface
                )
            } else if (!chunk.errorMessage.isNullOrBlank()) {
                Text(
                    text = chunk.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.error
                )
            }
        }
    }
}
