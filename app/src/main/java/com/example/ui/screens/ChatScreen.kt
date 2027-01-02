package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.MicroWebSearch
import com.example.model.SearchSmartSettings
import com.example.model.AlternativeSwipeCodec
import com.example.model.BackendMode
import com.example.model.ChatMessage
import com.example.model.ChatRole
import com.example.model.ModelImportState
import com.example.model.TuningConfig
import com.example.model.WebSourceRef
import com.example.ui.components.AgniteLogoMark
import com.example.ui.components.ContextShiftDialog
import com.example.ui.components.FormattedMessageText
import com.example.ui.components.SwipeAlternativeArrows
import com.example.ui.components.TemperatureDialog
import com.example.ui.components.ThinkingDisclosureCard
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.Add
import com.example.model.ChatAttachment
import com.example.ui.components.AttachMediaSheet
import com.example.ui.components.MessageAttachmentRow
import com.example.ui.components.PendingAttachmentStrip
import com.example.model.LiveMonitorConfig
import com.example.ui.components.LiveMonitorSettingsDialog
import com.example.ui.components.TokenMonitorStrip
import com.example.ui.components.backendAccent
import com.example.ui.theme.MonoMetricSmall
import com.example.ui.viewmodel.LiveTokenStats
import kotlinx.coroutines.launch
import java.util.Locale

private val STARTER_PROMPTS = listOf(
    "Compare Dimensity 8300 vs Snapdragon 8s Gen 3",
    "Write a Kotlin retry helper with exponential backoff",
    "Explain why RAM bandwidth caps mobile LLM speed",
    "Plan a focused 2-hour deep work block"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    modelState: ModelImportState,
    tuningConfig: TuningConfig,
    messages: List<ChatMessage>,
    activeSessionTitle: String = "New Chat",
    sessionCount: Int = 0,
    webSearchEnabled: Boolean = false,
    frontierModeEnabled: Boolean = true,
    searchSmartSettings: SearchSmartSettings = SearchSmartSettings(),
    draft: String,
    selectedBackend: BackendMode,
    liveTokenStats: LiveTokenStats = LiveTokenStats(),
    isStreaming: Boolean,
    isLoadingEngine: Boolean,
    isEngineWarm: Boolean = false,
    isEnginePreloading: Boolean = false,
    onDraftChange: (String) -> Unit,
    onBackendChange: (BackendMode) -> Unit,
    onToggleWebSearch: (Boolean) -> Unit = {},
    onToggleFrontierMode: (Boolean) -> Unit = {},
    onOpenSearchSmartSettings: () -> Unit = {},
    onSend: (String?) -> Unit,
    onStop: () -> Unit,
    onNewChat: () -> Unit,
    onOpenHistory: () -> Unit = {},
    onExportConversation: () -> Unit = {},
    onRegenerateLast: () -> Unit = {},
    onCycleAlternative: (Long, Int) -> Unit = { _, _ -> },
    onPickModel: () -> Unit,
    onCopyMessage: () -> Unit,
    onTemperatureChange: (Float) -> Unit = {},
    onToggleThinking: (Boolean) -> Unit = {},
    chatFontSizeSp: Int = 16,
    onUpdateContextShift: (Boolean, Boolean, Int) -> Unit = { _, _, _ -> },
    onOpenArena: () -> Unit = {},
    onOpenRoofline: () -> Unit = {},
    onOpenTelemetry: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    pendingAttachments: List<ChatAttachment> = emptyList(),
    imageMaxEdgePx: Int = 768,
    isProcessingAttachment: Boolean = false,
    onImageMaxEdgeChange: (Int) -> Unit = {},
    onPickImageUri: (android.net.Uri) -> Unit = {},
    onPickAudioUri: (android.net.Uri) -> Unit = {},
    onPickDocumentUri: (android.net.Uri) -> Unit = {},
    onRemovePendingAttachment: (String) -> Unit = {},
    onStartCall: () -> Unit = {},
    onOpenVoiceTuning: () -> Unit = {},
    liveMonitorConfig: LiveMonitorConfig = LiveMonitorConfig(),
    onUpdateLiveMonitorConfig: ((LiveMonitorConfig) -> LiveMonitorConfig) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val modelReady = modelState is ModelImportState.Ready
    var showTempDialog by remember { mutableStateOf(false) }
    var showContextShiftDialog by remember { mutableStateOf(false) }
    var showMonitorSettings by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var toolsMenuExpanded by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) onPickImageUri(uri) }
    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPickAudioUri(uri) }
    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPickDocumentUri(uri) }

    val contextTokensUsed = remember(messages) {
        val sysToks = 64
        val msgToks = messages.sumOf { it.tokenCount ?: AlternativeSwipeCodec.estimateTokens(it.text) }
        if (messages.isEmpty()) 0 else sysToks + msgToks
    }

    var stickToBottom by remember { mutableStateOf(true) }
    val showScrollToBottom by remember {
        derivedStateOf { messages.isNotEmpty() && listState.canScrollForward }
    }
    val bottomAnchorIndex = messages.size
    val lastTextLength = messages.lastOrNull()?.text?.length ?: 0

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && listState.canScrollForward) {
            stickToBottom = false
        } else if (!listState.canScrollForward) {
            stickToBottom = true
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.lastOrNull()?.role == ChatRole.USER) {
            stickToBottom = true
        }
    }

    LaunchedEffect(messages.size, lastTextLength, stickToBottom) {
        if (stickToBottom && messages.isNotEmpty()) {
            listState.scrollToItem(bottomAnchorIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 900.dp)
            .imePadding()
    ) {
        // Modern standard AI chat top bar
        Surface(
            color = colorScheme.surface,
            tonalElevation = 0.5.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AgniteLogoMark(size = 32.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (messages.isEmpty()) "Agnite Chat" else activeSessionTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val warmSuffix = when {
                                isEnginePreloading -> " • Warming…"
                                isEngineWarm -> " • Warm"
                                else -> ""
                            }
                            Text(
                                text = when (modelState) {
                                    is ModelImportState.Ready -> buildString {
                                        append(modelState.fileName)
                                        append(warmSuffix)
                                    }
                                    is ModelImportState.Importing -> "Importing ${modelState.fileName}…"
                                    is ModelImportState.Error -> "Model load error"
                                    ModelImportState.Unloaded -> "No model loaded"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isEngineWarm && modelReady) colorScheme.primary else colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onStartCall,
                            modifier = Modifier.testTag("chat_call_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Call,
                                contentDescription = stringResource(R.string.cd_start_call),
                                tint = if (modelReady) colorScheme.primary else colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onOpenHistory,
                            modifier = Modifier.testTag("ai_chat_history_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = stringResource(R.string.cd_chat_history),
                                tint = colorScheme.onSurface
                            )
                        }
                        if (!modelReady) {
                            OutlinedButton(
                                onClick = onPickModel,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("chat_import_button")
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Load")
                            }
                        }
                        IconButton(
                            onClick = onNewChat,
                            enabled = messages.isNotEmpty() || isStreaming,
                            modifier = Modifier.testTag("new_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddComment,
                                contentDescription = stringResource(R.string.cd_new_chat),
                                tint = if (messages.isNotEmpty()) colorScheme.primary else colorScheme.onSurfaceVariant
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { toolsMenuExpanded = true },
                                modifier = Modifier.testTag("chat_tools_menu")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Chat tools and engine lab"
                                )
                            }
                            DropdownMenu(
                                expanded = toolsMenuExpanded,
                                onDismissRequest = { toolsMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Chat History ($sessionCount)") },
                                    leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenHistory()
                                    },
                                    modifier = Modifier.testTag("chat_menu_history")
                                )
                                DropdownMenuItem(
                                    text = { Text("Export Conversation") },
                                    leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                    enabled = messages.isNotEmpty(),
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onExportConversation()
                                    },
                                    modifier = Modifier.testTag("chat_menu_export")
                                )
                                DropdownMenuItem(
                                    text = { Text("Temperature (${String.format(Locale.US, "%.2f", tuningConfig.temperature)})") },
                                    leadingIcon = { Icon(Icons.Rounded.Thermostat, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        showTempDialog = true
                                    },
                                    modifier = Modifier.testTag("chat_menu_temp")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (tuningConfig.smartContextTrim) "Context Shift (On • ${tuningConfig.contextShiftDiscardPct}%)"
                                            else "Context Shift (Off)"
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Rounded.SwapHoriz, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        showContextShiftDialog = true
                                    },
                                    modifier = Modifier.testTag("chat_menu_context_shift")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (searchSmartSettings.smartCondenseEnabled) {
                                                "Search & Smart (${searchSmartSettings.safeTokenBudget}t • Condense)"
                                            } else {
                                                "Search & Smart (${searchSmartSettings.safeTokenBudget}t)"
                                            }
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Rounded.Public, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenSearchSmartSettings()
                                    },
                                    modifier = Modifier.testTag("chat_menu_search_smart")
                                )
                                DropdownMenuItem(
                                    text = { Text("Call Voice (Standard TTS)") },
                                    leadingIcon = { Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenVoiceTuning()
                                    },
                                    modifier = Modifier.testTag("chat_menu_voice")
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Engine Arena") },
                                    leadingIcon = { Icon(Icons.Rounded.Speed, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenArena()
                                    },
                                    modifier = Modifier.testTag("menu_open_arena")
                                )
                                DropdownMenuItem(
                                    text = { Text("Roofline & Tuning") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ShowChart, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenRoofline()
                                    },
                                    modifier = Modifier.testTag("menu_open_roofline")
                                )
                                DropdownMenuItem(
                                    text = { Text("Other Settings & Info") },
                                    leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenTelemetry()
                                    },
                                    modifier = Modifier.testTag("menu_open_telemetry")
                                )
                                DropdownMenuItem(
                                    text = { Text("Local API Host") },
                                    leadingIcon = { Icon(Icons.Rounded.Lan, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenServer()
                                    },
                                    modifier = Modifier.testTag("menu_open_server")
                                )
                            }
                        }
                    }
                }

                // Compact control chips row: Backend + Think + Smart (Frontier) + Web Search
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = webSearchEnabled,
                        onClick = { onToggleWebSearch(!webSearchEnabled) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(if (webSearchEnabled) "Web ON" else "Web", maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colorScheme.primaryContainer,
                            selectedLabelColor = colorScheme.onPrimaryContainer,
                            selectedLeadingIconColor = colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("chat_web_search_chip")
                    )
                    FilterChip(
                        selected = frontierModeEnabled,
                        onClick = { onToggleFrontierMode(!frontierModeEnabled) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(if (frontierModeEnabled) "Smart ON" else "Smart", maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colorScheme.secondaryContainer,
                            selectedLabelColor = colorScheme.onSecondaryContainer,
                            selectedLeadingIconColor = colorScheme.onSecondaryContainer
                        ),
                        modifier = Modifier.testTag("chat_frontier_chip")
                    )
                    FilterChip(
                        selected = tuningConfig.enableThinking,
                        onClick = { onToggleThinking(!tuningConfig.enableThinking) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Psychology,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(if (tuningConfig.enableThinking) "Think ON" else "Think", maxLines = 1) },
                        modifier = Modifier.testTag("chat_thinking_chip")
                    )
                    BackendMode.entries.forEach { mode ->
                        val label = when (mode) {
                            BackendMode.CPU -> "CPU ${tuningConfig.cpuThreads}T"
                            BackendMode.GPU -> "GPU"
                            BackendMode.HYBRID -> "Hybrid"
                            BackendMode.NPU -> "NPU"
                        }
                        FilterChip(
                            selected = selectedBackend == mode,
                            onClick = { onBackendChange(mode) },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.testTag("chat_backend_${mode.name.lowercase()}")
                        )
                    }
                }

                TokenMonitorStrip(
                    isStreaming = isStreaming,
                    liveDecodeTps = liveTokenStats.liveDecodeTps,
                    lastDecodeTps = liveTokenStats.lastDecodeTps,
                    lastGeneratedTokens = liveTokenStats.lastGeneratedTokens,
                    contextTokensUsed = liveTokenStats.nativeContextTokens ?: contextTokensUsed,
                    maxContextTokens = tuningConfig.maxContextTokens,
                    ttftMs = liveTokenStats.lastTtftMs,
                    shiftedTurnCount = liveTokenStats.shiftedTurnCount,
                    achievedBandwidthGbps = liveTokenStats.achievedBandwidthGbps,
                    didCloneCheckpoint = liveTokenStats.didCloneCheckpoint,
                    monitorConfig = liveMonitorConfig,
                    onCustomizeClick = { showMonitorSettings = true },
                    testTag = "chat_token_monitor"
                )

                if (showMonitorSettings) {
                    LiveMonitorSettingsDialog(
                        config = liveMonitorConfig,
                        onUpdate = onUpdateLiveMonitorConfig,
                        onDismiss = { showMonitorSettings = false }
                    )
                }

                AnimatedVisibility(visible = modelState is ModelImportState.Importing) {
                    val importing = modelState as? ModelImportState.Importing
                    if (importing != null) {
                        val p = if (importing.totalBytes > 0L) {
                            (importing.bytesCopied.toFloat() / importing.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else null
                        if (p != null) {
                            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        // Message Stream or Centered Standard AI Empty State
        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AgniteLogoMark(size = 56.dp)
                    Text(
                        text = stringResource(R.string.chat_empty_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.chat_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    if (!modelReady) {
                        Button(
                            onClick = onPickModel,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("chat_empty_import_button")
                        ) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.btn_import_model))
                        }
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            STARTER_PROMPTS.forEach { suggestion ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = colorScheme.surfaceContainerHigh,
                                    tonalElevation = 1.dp,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { onSend(suggestion) }
                                ) {
                                    Text(
                                        text = suggestion,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    itemsIndexed(messages, key = { _, m -> m.id }) { idx, msg ->
                        val isLastAssistant = idx == messages.lastIndex && msg.role == ChatRole.ASSISTANT
                        StandardAiMessageItem(
                            message = msg,
                            isLoadingEngine = isLoadingEngine && msg.isStreaming && msg.text.isEmpty(),
                            thinkingEnabled = tuningConfig.enableThinking,
                            canRegenerate = isLastAssistant && !isStreaming && modelReady && messages.any { it.role == ChatRole.USER },
                            fontSizeSp = chatFontSizeSp,
                            onCopy = {
                                clipboard.setText(AnnotatedString(msg.text))
                                onCopyMessage()
                            },
                            onOpenSource = { src ->
                                if (MicroWebSearch.isSafeHttpUrl(src.url)) {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(src.url))
                                        context.startActivity(intent)
                                    }
                                }
                            },
                            onRegenerate = onRegenerateLast,
                            onPrevAlt = { onCycleAlternative(msg.id, -1) },
                            onNextOrGenAlt = {
                                val atEnd = msg.safeActiveIndex >= msg.safeAlternatives.lastIndex
                                if (atEnd && isLastAssistant && modelReady) {
                                    onRegenerateLast()
                                } else {
                                    onCycleAlternative(msg.id, +1)
                                }
                            }
                        )
                    }
                    item(key = "bottom_anchor") {
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToBottom,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 12.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            stickToBottom = true
                            coroutineScope.launch {
                                listState.animateScrollToItem(bottomAnchorIndex)
                            }
                        },
                        containerColor = colorScheme.secondaryContainer,
                        contentColor = colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chat_scroll_bottom_fab")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Scroll to latest message"
                        )
                    }
                }
            }
        }

        // Standard AI chat bottom composer
        Surface(
            color = colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PendingAttachmentStrip(
                    attachments = pendingAttachments,
                    onRemove = onRemovePendingAttachment
                )
                if (isProcessingAttachment) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Preparing attachment…",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = { showAttachSheet = true },
                        enabled = !isStreaming,
                        modifier = Modifier.testTag("chat_attach_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.cd_attach_file),
                            tint = if (pendingAttachments.isNotEmpty()) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        placeholder = {
                            Text(
                                if (webSearchEnabled) "Ask with live Micro-RAG web search…"
                                else stringResource(R.string.chat_placeholder)
                            )
                        },
                        maxLines = 5,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colorScheme.surface,
                            unfocusedContainerColor = colorScheme.surface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_input")
                    )

                    if (isStreaming) {
                        FilledIconButton(
                            onClick = onStop,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = colorScheme.error,
                                contentColor = colorScheme.onError
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("chat_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = stringResource(R.string.cd_stop_inference)
                            )
                        }
                    } else {
                        FilledIconButton(
                            onClick = { onSend(null) },
                            enabled = modelReady && (draft.isNotBlank() || pendingAttachments.isNotEmpty()) && !isProcessingAttachment,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("chat_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.cd_send_message)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAttachSheet) {
        AttachMediaSheet(
            imageMaxEdgePx = imageMaxEdgePx,
            onImageMaxEdgeChange = onImageMaxEdgeChange,
            onPickImage = {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPickAudio = {
                audioPicker.launch(arrayOf("audio/*"))
            },
            onPickDocument = {
                documentPicker.launch(
                    arrayOf(
                        "application/pdf",
                        "text/*",
                        "application/json",
                        "application/xml",
                        "application/octet-stream"
                    )
                )
            },
            onDismiss = { showAttachSheet = false }
        )
    }

    if (showTempDialog) {
        TemperatureDialog(
            title = "Assistant Temperature",
            subtitle = "Saved globally as your default temperature (Smart Mode adapts it per task).",
            currentTemp = tuningConfig.temperature,
            onDismiss = { showTempDialog = false },
            onConfirm = onTemperatureChange
        )
    }

    if (showContextShiftDialog) {
        ContextShiftDialog(
            tuningConfig = tuningConfig,
            shiftedTurnCount = liveTokenStats.shiftedTurnCount,
            keptPrefixTokens = liveTokenStats.keptPrefixTokens,
            didReuseAnchor = liveTokenStats.didReuseShiftAnchor,
            onDismiss = { showContextShiftDialog = false },
            onSave = onUpdateContextShift
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StandardAiMessageItem(
    message: ChatMessage,
    isLoadingEngine: Boolean,
    thinkingEnabled: Boolean,
    canRegenerate: Boolean,
    fontSizeSp: Int = 16,
    onCopy: () -> Unit,
    onOpenSource: (WebSourceRef) -> Unit,
    onRegenerate: () -> Unit,
    onPrevAlt: () -> Unit,
    onNextOrGenAlt: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isUser = message.role == ChatRole.USER
    val alts = message.safeAlternatives
    val tokCount = message.tokenCount ?: AlternativeSwipeCodec.estimateTokens(message.text)

    if (isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 20.dp,
                    topEnd = 20.dp,
                    bottomStart = 20.dp,
                    bottomEnd = 6.dp
                ),
                color = colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 560.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (message.attachments.isNotEmpty()) {
                        MessageAttachmentRow(attachments = message.attachments)
                    }
                    if (message.text.isNotBlank()) {
                        FormattedMessageText(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.42f).sp
                            ),
                            color = colorScheme.onPrimaryContainer,
                            italicRoleplayTint = false
                        )
                    }
                }
            }
        }
        return
    }

    // Standard open-canvas AI assistant message layout with compact header mark + citation chips
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AgniteLogoMark(size = 20.dp)
            Text(
                text = "Agnite",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface
            )
            message.statusNote?.takeIf { it.isNotBlank() }?.let { note ->
                Surface(
                    shape = CircleShape,
                    color = colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = note,
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        val thoughtText = message.thinkingText.orEmpty()
        val activelyThinking = message.isStreaming && (message.isThinking || (thoughtText.isNotBlank() && message.text.isEmpty()))
        if (thoughtText.isNotBlank() || activelyThinking) {
            ThinkingDisclosureCard(
                thinkingText = thoughtText,
                isActivelyThinking = activelyThinking,
                fontSizeSp = fontSizeSp,
                modifier = Modifier.padding(start = 28.dp)
            )
        }

        if (message.text.isEmpty() && message.isStreaming) {
            if (!activelyThinking) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(start = 28.dp, top = 2.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = when {
                            !message.statusNote.isNullOrBlank() -> message.statusNote
                            isLoadingEngine -> "Loading engine weights…"
                            thinkingEnabled -> "Thinking…"
                            else -> "Generating…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            val contentModifier = Modifier
                .fillMaxWidth()
                .padding(start = 28.dp)
            if (message.isError) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colorScheme.errorContainer,
                    modifier = contentModifier
                ) {
                    FormattedMessageText(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.42f).sp
                        ),
                        color = colorScheme.onErrorContainer,
                        italicRoleplayTint = false,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                FormattedMessageText(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.46f).sp
                    ),
                    color = colorScheme.onSurface,
                    italicRoleplayTint = false,
                    modifier = contentModifier
                )
            }
        }

        if (message.sources.isNotEmpty() && !message.isStreaming) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 28.dp, top = 2.dp)
            ) {
                message.sources.forEach { src ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onOpenSource(src) }
                            .testTag("chat_source_chip_${src.index}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "[${src.index}]",
                                style = MonoMetricSmall,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.primary
                            )
                            Text(
                                text = src.domain.ifEmpty { src.title.take(18) },
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = "Open source ${src.domain}",
                                tint = colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }

        if (!message.isError && message.text.isNotEmpty() && !message.isStreaming) {
            val accent = message.backendMode?.let { backendAccent(it, colorScheme) }
                ?: colorScheme.onSurfaceVariant
            val metrics = buildList {
                message.backendMode?.let { add(it.shortLabel) }
                message.decodeTps?.let { add("${String.format(Locale.US, "%.1f", it)} t/s") }
                if (tokCount > 0) add("$tokCount tok")
                message.ttftMs?.let { add("${it}ms TTFT") }
            }.joinToString(" • ")

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(start = 18.dp)
            ) {
                if (alts.size > 1 || canRegenerate) {
                    SwipeAlternativeArrows(
                        activeIndex = message.safeActiveIndex,
                        totalCount = alts.size,
                        canGenerateOnNext = canRegenerate,
                        onPrevious = onPrevAlt,
                        onNextOrGenerate = onNextOrGenAlt,
                        testTagPrefix = "assistant_swipe_${message.id}",
                        modifier = Modifier.padding(end = 2.dp)
                    )
                }
                if (canRegenerate) {
                    IconButton(onClick = onRegenerate) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Generate alternative reply",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
                IconButton(onClick = onCopy) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_message),
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (metrics.isNotEmpty()) {
                    Text(
                        text = metrics,
                        style = MonoMetricSmall,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}
