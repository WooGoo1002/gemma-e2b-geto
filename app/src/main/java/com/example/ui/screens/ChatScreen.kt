package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ShowChart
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AlternativeSwipeCodec
import com.example.model.BackendMode
import com.example.model.ChatMessage
import com.example.model.ChatRole
import com.example.model.ModelImportState
import com.example.model.TuningConfig
import com.example.ui.components.AgniteLogoMark
import com.example.ui.components.ContextShiftDialog
import com.example.ui.components.FontSizeDialog
import com.example.ui.components.FormattedMessageText
import com.example.ui.components.SwipeAlternativeArrows
import com.example.ui.components.TemperatureDialog
import com.example.ui.components.TokenMonitorStrip
import com.example.ui.components.backendAccent
import com.example.ui.theme.MonoMetricSmall
import com.example.ui.viewmodel.LiveTokenStats
import kotlinx.coroutines.launch
import java.util.Locale

private val STARTER_PROMPTS = listOf(
    "Explain quantum tunneling simply",
    "Write a Kotlin retry helper with backoff",
    "Compare Cortex-A715 vs A510 cores",
    "Plan a focused 2-hour study block"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    modelState: ModelImportState,
    tuningConfig: TuningConfig,
    messages: List<ChatMessage>,
    draft: String,
    selectedBackend: BackendMode,
    liveTokenStats: LiveTokenStats = LiveTokenStats(),
    isStreaming: Boolean,
    isLoadingEngine: Boolean,
    isEngineWarm: Boolean = false,
    isEnginePreloading: Boolean = false,
    onDraftChange: (String) -> Unit,
    onBackendChange: (BackendMode) -> Unit,
    onSend: (String?) -> Unit,
    onStop: () -> Unit,
    onNewChat: () -> Unit,
    onRegenerateLast: () -> Unit = {},
    onCycleAlternative: (Long, Int) -> Unit = { _, _ -> },
    onPickModel: () -> Unit,
    onCopyMessage: () -> Unit,
    onTemperatureChange: (Float) -> Unit = {},
    onToggleThinking: (Boolean) -> Unit = {},
    chatFontSizeSp: Int = 16,
    onFontSizeChange: (Int) -> Unit = {},
    onUpdateContextShift: (Boolean, Boolean, Int) -> Unit = { _, _, _ -> },
    onOpenArena: () -> Unit = {},
    onOpenRoofline: () -> Unit = {},
    onOpenTelemetry: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val modelReady = modelState is ModelImportState.Ready
    var showTempDialog by remember { mutableStateOf(false) }
    var showFontSizeDialog by remember { mutableStateOf(false) }
    var showContextShiftDialog by remember { mutableStateOf(false) }
    var toolsMenuExpanded by remember { mutableStateOf(false) }

    val contextTokensUsed = remember(messages) {
        val sysToks = AlternativeSwipeCodec.estimateTokens(
            "You are a helpful, clear, and concise on-device AI assistant."
        )
        val msgToks = messages.sumOf { it.tokenCount ?: AlternativeSwipeCodec.estimateTokens(it.text) }
        if (messages.isEmpty()) 0 else sysToks + msgToks
    }

    // Stick-to-bottom state: follows live tokens cleanly until the user scrolls up manually.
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
        // Top Header Bar with Agnite RT Brand Mark
        Surface(
            color = colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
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
                                text = "Agnite RT",
                                style = MaterialTheme.typography.titleLarge,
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
                                    is ModelImportState.Ready -> "Temp chat$warmSuffix • ${modelState.fileName}"
                                    is ModelImportState.Importing -> "Importing ${modelState.fileName}…"
                                    is ModelImportState.Error -> "Model load error"
                                    ModelImportState.Unloaded -> "Temporary chat • No model loaded"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isEngineWarm && modelReady) colorScheme.primary else colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.surfaceContainerHighest,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { showTempDialog = true }
                                .testTag("chat_temp_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Thermostat,
                                    contentDescription = "Adjust assistant temperature",
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "T ${String.format(Locale.US, "%.2f", tuningConfig.temperature)}",
                                    style = MonoMetricSmall,
                                    color = colorScheme.onSurface
                                )
                            }
                        }
                        if (!modelReady) {
                            OutlinedButton(
                                onClick = onPickModel,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("chat_import_button")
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
                                    text = { Text("Text Size (${chatFontSizeSp}sp)") },
                                    leadingIcon = { Icon(Icons.Rounded.FormatSize, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        showFontSizeDialog = true
                                    },
                                    modifier = Modifier.testTag("chat_menu_font_size")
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
                                    leadingIcon = { Icon(Icons.Rounded.ShowChart, contentDescription = null) },
                                    onClick = {
                                        toolsMenuExpanded = false
                                        onOpenRoofline()
                                    },
                                    modifier = Modifier.testTag("menu_open_roofline")
                                )
                                DropdownMenuItem(
                                    text = { Text("Telemetry") },
                                    leadingIcon = { Icon(Icons.Rounded.Assessment, contentDescription = null) },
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

                // Compact Backend & Thinking Switcher Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BackendMode.entries.forEach { mode ->
                        val label = when (mode) {
                            BackendMode.CPU -> "CPU ${tuningConfig.cpuThreads}T"
                            BackendMode.GPU -> "GPU"
                            BackendMode.HYBRID -> "Hybrid"
                        }
                        FilterChip(
                            selected = selectedBackend == mode,
                            onClick = { onBackendChange(mode) },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.testTag("chat_backend_${mode.name.lowercase()}")
                        )
                    }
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
                        label = { Text(if (tuningConfig.enableThinking) "Think ON" else "No Think", maxLines = 1) },
                        modifier = Modifier.testTag("chat_thinking_chip")
                    )
                }

                // Live Token Speed & Context Amount Monitor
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
                    testTag = "chat_token_monitor"
                )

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

        // Message Stream or Empty Welcome State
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
                    AgniteLogoMark(size = 64.dp)
                    Text(
                        text = stringResource(R.string.chat_empty_title),
                        style = MaterialTheme.typography.headlineSmall,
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
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            STARTER_PROMPTS.forEach { suggestion ->
                                OutlinedButton(
                                    onClick = { onSend(suggestion) },
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text(suggestion, style = MaterialTheme.typography.labelLarge)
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
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(messages, key = { _, m -> m.id }) { idx, msg ->
                        val isLastAssistant = idx == messages.lastIndex && msg.role == ChatRole.ASSISTANT
                        ChatBubbleItem(
                            message = msg,
                            isLoadingEngine = isLoadingEngine && msg.isStreaming && msg.text.isEmpty(),
                            thinkingEnabled = tuningConfig.enableThinking,
                            canRegenerate = isLastAssistant && !isStreaming && modelReady && messages.any { it.role == ChatRole.USER },
                            fontSizeSp = chatFontSizeSp,
                            onCopy = {
                                clipboard.setText(AnnotatedString(msg.text))
                                onCopyMessage()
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
                        Spacer(modifier = Modifier.height(4.dp))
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

        // Bottom Composer Bar
        Surface(
            color = colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    placeholder = { Text(stringResource(R.string.chat_placeholder)) },
                    maxLines = 4,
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
                        enabled = modelReady && draft.isNotBlank(),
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

    if (showTempDialog) {
        TemperatureDialog(
            title = "Assistant Temperature",
            subtitle = "Saved globally as your default temperature across chats and Arena.",
            currentTemp = tuningConfig.temperature,
            onDismiss = { showTempDialog = false },
            onConfirm = onTemperatureChange
        )
    }

    if (showFontSizeDialog) {
        FontSizeDialog(
            currentSp = chatFontSizeSp,
            onDismiss = { showFontSizeDialog = false },
            onApply = onFontSizeChange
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

@Composable
private fun ChatBubbleItem(
    message: ChatMessage,
    isLoadingEngine: Boolean,
    thinkingEnabled: Boolean,
    canRegenerate: Boolean,
    fontSizeSp: Int = 16,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onPrevAlt: () -> Unit,
    onNextOrGenAlt: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isUser = message.role == ChatRole.USER
    val alts = message.safeAlternatives
    val tokCount = message.tokenCount ?: AlternativeSwipeCodec.estimateTokens(message.text)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 20.dp
            ),
            color = when {
                isUser -> colorScheme.primaryContainer
                message.isError -> colorScheme.errorContainer
                else -> colorScheme.surfaceContainerHigh
            },
            modifier = Modifier.widthIn(max = 620.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!isUser && message.text.isEmpty() && message.isStreaming) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = when {
                                isLoadingEngine -> "Loading engine weights…"
                                thinkingEnabled -> "Thinking…"
                                else -> "Generating…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    FormattedMessageText(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.42f).sp
                        ),
                        color = when {
                            isUser -> colorScheme.onPrimaryContainer
                            message.isError -> colorScheme.onErrorContainer
                            else -> colorScheme.onSurface
                        },
                        italicRoleplayTint = !isUser
                    )
                }
            }
        }

        // Subtle telemetry + swipe arrows + copy row under assistant replies
        if (!isUser && !message.isError && message.text.isNotEmpty() && !message.isStreaming) {
            val accent = message.backendMode?.let { backendAccent(it, colorScheme) }
                ?: colorScheme.onSurfaceVariant
            val metrics = buildList {
                message.backendMode?.let { add(it.shortLabel) }
                message.decodeTps?.let { add("${String.format(Locale.US, "%.1f", it)} t/s") }
                if (tokCount > 0) add("$tokCount tok")
                message.ttftMs?.let { add("${it}ms TTFT") }
            }.joinToString(" • ")

            if (metrics.isNotEmpty()) {
                Text(
                    text = metrics,
                    style = MonoMetricSmall,
                    color = accent,
                    modifier = Modifier.padding(start = 6.dp, top = 3.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(start = 2.dp, top = 1.dp)
            ) {
                if (alts.size > 1 || canRegenerate) {
                    SwipeAlternativeArrows(
                        activeIndex = message.safeActiveIndex,
                        totalCount = alts.size,
                        canGenerateOnNext = canRegenerate,
                        onPrevious = onPrevAlt,
                        onNextOrGenerate = onNextOrGenAlt,
                        testTagPrefix = "assistant_swipe_${message.id}",
                        modifier = Modifier.padding(end = 4.dp)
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
            }
        }
    }
}
