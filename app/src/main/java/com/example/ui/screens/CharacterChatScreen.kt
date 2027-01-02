package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.CharacterCardEntity
import com.example.data.local.CharacterChatSessionEntity
import com.example.data.local.CharacterMessageEntity
import com.example.data.local.resolveEffectiveRoleplayBoost
import com.example.model.AlternativeSwipeCodec
import com.example.model.BackendMode
import com.example.model.CharacterCardCodec
import com.example.model.LiveMonitorConfig
import com.example.model.ModelImportState
import com.example.model.RoleplayBoostSettings
import com.example.model.RoleplayBoostStyle
import com.example.model.TuningConfig
import com.example.ui.components.CharacterAvatar
import com.example.ui.components.CharacterBioDialog
import com.example.ui.components.ChatMemoryDialog
import com.example.ui.components.ContextShiftDialog
import com.example.ui.components.GenerationSettingsDialog
import com.example.ui.components.LiveMonitorSettingsDialog
import com.example.ui.components.RoleplayBoostDialog
import com.example.ui.components.RoleplayFormattedText
import com.example.ui.components.StatusPill
import com.example.ui.components.SwipeAlternativeArrows
import com.example.ui.components.TemperatureDialog
import com.example.ui.components.ThinkingDisclosureCard
import com.example.ui.components.TokenMonitorStrip
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import com.example.model.ChatAttachment
import com.example.ui.components.AttachMediaSheet
import com.example.ui.components.MessageAttachmentRow
import com.example.ui.components.PendingAttachmentStrip
import com.example.ui.components.UserPersonaDialog
import com.example.ui.components.backendAccent
import com.example.ui.theme.MonoMetricSmall
import com.example.ui.viewmodel.LiveTokenStats
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun CharacterChatScreen(
    character: CharacterCardEntity,
    activeSession: CharacterChatSessionEntity?,
    sessionCount: Int,
    messages: List<CharacterMessageEntity>,
    draft: String,
    modelState: ModelImportState,
    tuningConfig: TuningConfig,
    selectedBackend: BackendMode,
    userPersonaName: String,
    userPersonaDescription: String,
    liveTokenStats: LiveTokenStats,
    isStreaming: Boolean,
    isLoadingEngine: Boolean,
    isEngineWarm: Boolean = false,
    isEnginePreloading: Boolean = false,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onExportConversation: () -> Unit = {},
    onNewChatThread: () -> Unit,
    onDraftChange: (String) -> Unit,
    onBackendChange: (BackendMode) -> Unit,
    onUpdateTemperature: (Float?) -> Unit,
    onSaveMemory: (String) -> Unit,
    onSavePersona: (String, String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRegenerateLast: () -> Unit,
    onContinueLast: () -> Unit,
    onCycleAlternative: (CharacterMessageEntity, Int) -> Unit,
    onTogglePin: (CharacterMessageEntity) -> Unit,
    onRewindTo: (CharacterMessageEntity) -> Unit,
    onBranchFrom: (CharacterMessageEntity) -> Unit,
    onResetChat: () -> Unit,
    onEditCard: () -> Unit,
    onEditMessage: (CharacterMessageEntity, String) -> Unit,
    onDeleteMessage: (Long) -> Unit,
    onPickModel: () -> Unit,
    onCopyMessage: () -> Unit,
    onToggleThinking: (Boolean) -> Unit = {},
    chatFontSizeSp: Int = 16,
    onUpdateContextShift: (Boolean, Boolean, Int) -> Unit = { _, _, _ -> },
    onUpdateCharacterRoleplayBoost: (RoleplayBoostSettings) -> Unit = {},
    onResetCharacterRoleplayBoost: () -> Unit = {},
    onSaveGlobalRoleplayBoost: (RoleplayBoostSettings) -> Unit = {},
    onOpenOtherSettings: () -> Unit = {},
    pendingAttachments: List<ChatAttachment> = emptyList(),
    imageMaxEdgePx: Int = 768,
    isProcessingAttachment: Boolean = false,
    onToggleFileSending: (Boolean) -> Unit = {},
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
    BackHandler(onBack = onBack)

    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val modelReady = modelState is ModelImportState.Ready
    var showAttachSheet by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) onPickImageUri(uri) }
    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPickAudioUri(uri) }
    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onPickDocumentUri(uri) }
    val effectiveTemp = character.temperatureOverride ?: tuningConfig.temperature
    val effectiveRpBoost = remember(character, tuningConfig) {
        resolveEffectiveRoleplayBoost(character, tuningConfig)
    }
    val effectiveRpConfig = remember(effectiveRpBoost, tuningConfig) {
        effectiveRpBoost.applyTo(tuningConfig)
    }

    var showTempDialog by remember { mutableStateOf(false) }
    var showMemoryDialog by remember { mutableStateOf(false) }
    var showPersonaDialog by remember { mutableStateOf(false) }
    var showBioDialog by remember { mutableStateOf(false) }
    var showGenSettingsDialog by remember { mutableStateOf(false) }
    var showContextShiftDialog by remember { mutableStateOf(false) }
    var showRoleplayBoostDialog by remember { mutableStateOf(false) }
    var showMonitorSettings by remember { mutableStateOf(false) }
    var showMoreOptionsDialog by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var menuShowBackends by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var rewindTarget by remember { mutableStateOf<CharacterMessageEntity?>(null) }
    var editingMessage by remember { mutableStateOf<CharacterMessageEntity?>(null) }

    val pinnedCount = remember(messages) { messages.count { it.isPinned } }
    val hasMemory = !activeSession?.memoryNote.isNullOrBlank()
    val estimatedContextTokens = remember(
        character,
        userPersonaName,
        userPersonaDescription,
        activeSession?.memoryNote,
        messages,
        effectiveRpBoost
    ) {
        val sysToks = AlternativeSwipeCodec.estimateTokens(
            CharacterCardCodec.buildSystemPrompt(
                card = character,
                userName = userPersonaName,
                userPersonaDescription = userPersonaDescription,
                memoryNote = activeSession?.memoryNote.orEmpty(),
                pinnedMessages = messages.filter { it.isPinned }.map { it.role to it.content },
                rpBoostEnabled = effectiveRpBoost.enabled,
                rpBoostStyle = effectiveRpBoost.style,
                rpSceneGrounding = effectiveRpBoost.sceneGrounding,
                rpAntiSlop = effectiveRpBoost.antiSlop,
                rpInitiative = effectiveRpBoost.initiative,
                rpNsfw = effectiveRpBoost.nsfw,
                rpDynamic = effectiveRpBoost.dynamic
            )
        )
        val msgToks = messages.sumOf { it.tokenCount ?: AlternativeSwipeCodec.estimateTokens(it.content) }
        sysToks + msgToks
    }

    // Stick-to-bottom state: follows live streamed tokens without fighting user scroll.
    var stickToBottom by remember { mutableStateOf(true) }
    val showScrollToBottom by remember {
        derivedStateOf { messages.isNotEmpty() && listState.canScrollForward }
    }
    val bottomAnchorIndex = messages.size
    val lastTextLength = messages.lastOrNull()?.content?.length ?: 0

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && listState.canScrollForward) {
            stickToBottom = false
        } else if (!listState.canScrollForward) {
            stickToBottom = true
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.lastOrNull()?.role == "user") {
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
        // Header (Character.AI / JanitorAI layout)
        Surface(
            color = colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("character_chat_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to character shelf"
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showBioDialog = true }
                            .testTag("character_header_bio")
                    ) {
                        CharacterAvatar(
                            name = character.name,
                            avatarPath = character.avatarPath,
                            size = 40.dp,
                            isCircle = true
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = character.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (character.isShortened) {
                                    StatusPill(
                                        text = "Shorten",
                                        containerColor = colorScheme.primaryContainer,
                                        contentColor = colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            val warmSuffix = when {
                                isEnginePreloading -> " • Warming…"
                                isEngineWarm -> " • Warm"
                                else -> ""
                            }
                            val threadLabel = activeSession?.title ?: "Chat"
                            val backendTag = if (selectedBackend == BackendMode.CPU) "CPU ${tuningConfig.cpuThreads}T" else selectedBackend.shortLabel
                            Text(
                                text = "$threadLabel • $backendTag$warmSuffix",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isEngineWarm && modelReady) colorScheme.primary else colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Call Mode Button (Character.AI-style voice call)
                    IconButton(
                        onClick = onStartCall,
                        modifier = Modifier.testTag("character_call_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Call,
                            contentDescription = stringResource(R.string.cd_start_call),
                            tint = if (modelReady) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                    }

                    // Roleplay Boost Toggle / Inspector Icon
                    IconButton(
                        onClick = { showRoleplayBoostDialog = true },
                        modifier = Modifier.testTag("character_rp_boost_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Roleplay Boost settings",
                            tint = if (effectiveRpBoost.enabled) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                    }

                    // Chat History Sub-Page Icon
                    IconButton(
                        onClick = onOpenHistory,
                        modifier = Modifier.testTag("character_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = stringResource(R.string.cd_chat_history),
                            tint = colorScheme.onSurface
                        )
                    }

                    // Inline Temperature Chip
                    Surface(
                        shape = CircleShape,
                        color = if (character.temperatureOverride != null) colorScheme.secondaryContainer else colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { showTempDialog = true }
                            .testTag("character_temp_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Thermostat,
                                contentDescription = "Change character temperature",
                                tint = if (character.temperatureOverride != null) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = String.format(Locale.US, "%.2f", effectiveTemp),
                                style = MonoMetricSmall,
                                color = if (character.temperatureOverride != null) colorScheme.onSecondaryContainer else colorScheme.onSurface
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            menuShowBackends = false
                            menuExpanded = true
                        },
                        modifier = Modifier.testTag("character_chat_menu")
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Character chat options")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = {
                            menuExpanded = false
                            menuShowBackends = false
                        }
                    ) {
                        if (menuShowBackends) {
                            DropdownMenuItem(
                                text = { Text("Back") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                                },
                                onClick = { menuShowBackends = false }
                            )
                            HorizontalDivider()
                            BackendMode.entries.forEach { mode ->
                                val isSelected = selectedBackend == mode
                                val label = when (mode) {
                                    BackendMode.CPU -> "CPU ${tuningConfig.cpuThreads}T"
                                    BackendMode.GPU -> "GPU"
                                    BackendMode.HYBRID -> "Hybrid"
                                    BackendMode.NPU -> "NPU 780"
                                }
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    leadingIcon = {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Selected backend",
                                                tint = colorScheme.primary
                                            )
                                        } else {
                                            Spacer(modifier = Modifier.size(24.dp))
                                        }
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        menuShowBackends = false
                                        onBackendChange(mode)
                                    },
                                    modifier = Modifier.testTag("char_menu_backend_${mode.name.lowercase()}")
                                )
                            }
                        } else {
                            DropdownMenuItem(
                                text = { Text("New Chat Thread") },
                                leadingIcon = { Icon(Icons.Rounded.AddComment, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onNewChatThread()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        when {
                                            pinnedCount > 0 -> "Memory ($pinnedCount pinned)"
                                            hasMemory -> "Memory (Active)"
                                            else -> "Memory"
                                        }
                                    )
                                },
                                leadingIcon = { Icon(Icons.Rounded.Bookmark, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    showMemoryDialog = true
                                },
                                modifier = Modifier.testTag("char_menu_memory")
                            )
                            DropdownMenuItem(
                                text = { Text("Persona ($userPersonaName)") },
                                leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    showPersonaDialog = true
                                },
                                modifier = Modifier.testTag("char_menu_persona")
                            )
                            HorizontalDivider()
                            val activeBackendLabel = when (selectedBackend) {
                                BackendMode.CPU -> "CPU ${tuningConfig.cpuThreads}T"
                                BackendMode.GPU -> "GPU"
                                BackendMode.HYBRID -> "Hybrid"
                                BackendMode.NPU -> "NPU 780"
                            }
                            DropdownMenuItem(
                                text = { Text("Backend: $activeBackendLabel") },
                                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                trailingIcon = { Icon(Icons.Rounded.ChevronRight, contentDescription = null) },
                                onClick = { menuShowBackends = true },
                                modifier = Modifier.testTag("char_menu_backend_picker")
                            )
                            DropdownMenuItem(
                                text = { Text(if (tuningConfig.enableThinking) "Thinking: ON" else "Thinking: Off") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Psychology,
                                        contentDescription = null,
                                        tint = if (tuningConfig.enableThinking) colorScheme.primary else colorScheme.onSurfaceVariant
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onToggleThinking(!tuningConfig.enableThinking)
                                },
                                modifier = Modifier.testTag("char_menu_thinking")
                            )
                            DropdownMenuItem(
                                text = { Text("More Options…") },
                                leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    showMoreOptionsDialog = true
                                },
                                modifier = Modifier.testTag("char_menu_more_options")
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Restart Current Chat", color = colorScheme.error) },
                                leadingIcon = { Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = colorScheme.error) },
                                onClick = {
                                    menuExpanded = false
                                    confirmReset = true
                                }
                            )
                        }
                    }
                }

                // Live Token Speed & Context Amount Monitor
                TokenMonitorStrip(
                    isStreaming = isStreaming,
                    liveDecodeTps = liveTokenStats.liveDecodeTps,
                    lastDecodeTps = liveTokenStats.lastDecodeTps,
                    lastGeneratedTokens = liveTokenStats.lastGeneratedTokens,
                    contextTokensUsed = liveTokenStats.nativeContextTokens ?: estimatedContextTokens,
                    maxContextTokens = tuningConfig.maxContextTokens,
                    ttftMs = liveTokenStats.lastTtftMs,
                    shiftedTurnCount = liveTokenStats.shiftedTurnCount,
                    achievedBandwidthGbps = liveTokenStats.achievedBandwidthGbps,
                    didCloneCheckpoint = liveTokenStats.didCloneCheckpoint,
                    monitorConfig = liveMonitorConfig,
                    onCustomizeClick = { showMonitorSettings = true },
                    testTag = "character_token_monitor",
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        // Message Stream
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
                    val isLastAssistant = idx == messages.lastIndex && msg.role == "assistant"
                    val isCurrentlyStreaming = isStreaming && isLastAssistant
                    val hasUserTurnBefore = messages.take(idx).any { it.role == "user" }
                    CharacterBubbleRow(
                        msg = msg,
                        characterName = character.name,
                        isStreaming = isCurrentlyStreaming,
                        isLoadingEngine = isLoadingEngine && isCurrentlyStreaming && msg.content.isEmpty(),
                        canRegenerate = isLastAssistant && !isStreaming && hasUserTurnBefore && modelReady,
                        canContinue = isLastAssistant && !isStreaming && !msg.isError && msg.content.isNotBlank() && modelReady,
                        canRewind = idx < messages.lastIndex && !isStreaming,
                        fontSizeSp = chatFontSizeSp,
                        onCopy = {
                            clipboard.setText(AnnotatedString(msg.content))
                            onCopyMessage()
                        },
                        onEdit = { editingMessage = msg },
                        onDelete = { onDeleteMessage(msg.id) },
                        onRegenerate = onRegenerateLast,
                        onContinue = onContinueLast,
                        onTogglePin = { onTogglePin(msg) },
                        onRewind = { rewindTarget = msg },
                        onBranch = { onBranchFrom(msg) },
                        onPrevAlt = { onCycleAlternative(msg, -1) },
                        onNextOrGenAlt = {
                            val isAtEnd = msg.safeActiveIndex >= msg.alternativesList.lastIndex
                            if (isAtEnd && isLastAssistant && hasUserTurnBefore && modelReady) {
                                onRegenerateLast()
                            } else {
                                onCycleAlternative(msg, +1)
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
                        .testTag("character_scroll_bottom_fab")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Scroll to latest message"
                    )
                }
            }
        }

        // Composer Bar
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
                if (character.enableFileSending) {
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
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (character.enableFileSending) {
                        IconButton(
                            onClick = { showAttachSheet = true },
                            enabled = !isStreaming,
                            modifier = Modifier.testTag("character_chat_attach")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.cd_attach_file),
                                tint = if (pendingAttachments.isNotEmpty()) colorScheme.primary else colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        placeholder = { Text("Message ${character.name}…") },
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colorScheme.surface,
                            unfocusedContainerColor = colorScheme.surface
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("character_chat_input")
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
                                .testTag("character_chat_stop")
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = stringResource(R.string.cd_stop_inference))
                        }
                    } else {
                        FilledIconButton(
                            onClick = onSend,
                            enabled = modelReady && (draft.isNotBlank() || (character.enableFileSending && pendingAttachments.isNotEmpty())) && !isProcessingAttachment,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("character_chat_send")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.cd_send_message))
                        }
                    }
                }
            }
        }
    }

    if (showAttachSheet && character.enableFileSending) {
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
            title = "${character.name} Temperature",
            subtitle = "Lower = grounded & consistent; higher = more creative roleplay.",
            currentTemp = effectiveTemp,
            allowResetToDefault = character.temperatureOverride != null,
            globalDefaultTemp = tuningConfig.temperature,
            onDismiss = { showTempDialog = false },
            onResetToDefault = { onUpdateTemperature(null) },
            onConfirm = { temp -> onUpdateTemperature(temp) }
        )
    }

    if (showMemoryDialog) {
        ChatMemoryDialog(
            initialMemory = activeSession?.memoryNote.orEmpty(),
            characterName = character.name,
            onDismiss = { showMemoryDialog = false },
            onSave = onSaveMemory
        )
    }

    if (showPersonaDialog) {
        UserPersonaDialog(
            initialName = userPersonaName,
            initialDescription = userPersonaDescription,
            onDismiss = { showPersonaDialog = false },
            onSave = onSavePersona
        )
    }

    if (showBioDialog) {
        CharacterBioDialog(
            character = character,
            userPersonaName = userPersonaName,
            maxContextTokens = tuningConfig.maxContextTokens,
            onDismiss = { showBioDialog = false },
            onEditCard = onEditCard
        )
    }

    if (showGenSettingsDialog) {
        val rpStatusLabel = buildString {
            append(if (effectiveRpBoost.enabled) "On • ${effectiveRpBoost.style.label}" else "Off")
            append(if (effectiveRpBoost.isCustomForCard) " (Card override)" else " (Global default)")
        }
        GenerationSettingsDialog(
            tuningConfig = tuningConfig,
            selectedBackend = selectedBackend,
            effectiveTemp = effectiveTemp,
            hasTempOverride = character.temperatureOverride != null,
            onDismiss = { showGenSettingsDialog = false },
            onBackendChange = onBackendChange,
            onToggleThinking = onToggleThinking,
            onOpenTempSlider = { showTempDialog = true },
            onOpenContextShift = { showContextShiftDialog = true },
            onOpenRoleplayBoost = { showRoleplayBoostDialog = true },
            rpBoostLabel = rpStatusLabel,
            rpBoostActive = effectiveRpBoost.enabled
        )
    }

    if (showRoleplayBoostDialog) {
        RoleplayBoostDialog(
            tuningConfig = effectiveRpConfig,
            cardTempOverride = character.temperatureOverride,
            characterName = character.name,
            isCustomForCard = effectiveRpBoost.isCustomForCard,
            onDismiss = { showRoleplayBoostDialog = false },
            onUseGlobalDefault = onResetCharacterRoleplayBoost,
            onSaveAsGlobalDefault = onSaveGlobalRoleplayBoost,
            onSave = onUpdateCharacterRoleplayBoost
        )
    }

    if (showMonitorSettings) {
        LiveMonitorSettingsDialog(
            config = liveMonitorConfig,
            onUpdate = onUpdateLiveMonitorConfig,
            onDismiss = { showMonitorSettings = false }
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

    if (showMoreOptionsDialog) {
        val voiceLabel = com.example.model.CallVoicePreset.fromId(character.voicePresetId)?.label ?: "Nova"
        val scopeTag = if (effectiveRpBoost.isCustomForCard) "Card" else "Default"
        val rpSubtitle = if (effectiveRpBoost.enabled) {
            "On • ${effectiveRpBoost.style.label} • $scopeTag"
        } else {
            "Off • $scopeTag"
        }
        AlertDialog(
            onDismissRequest = { showMoreOptionsDialog = false },
            title = { Text("Character Options") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "CHARACTER",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.Info,
                        title = "Character Bio",
                        onClick = {
                            showMoreOptionsDialog = false
                            showBioDialog = true
                        }
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.Edit,
                        title = "Edit Character Card",
                        onClick = {
                            showMoreOptionsDialog = false
                            onEditCard()
                        }
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.History,
                        title = "Chat History",
                        subtitle = "$sessionCount thread(s)",
                        onClick = {
                            showMoreOptionsDialog = false
                            onOpenHistory()
                        }
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.Download,
                        title = "Export Conversation",
                        subtitle = "JSONL or plain text",
                        enabled = messages.isNotEmpty(),
                        onClick = {
                            showMoreOptionsDialog = false
                            onExportConversation()
                        },
                        testTag = "char_menu_export_chat"
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    Text(
                        text = "ROLEPLAY & MEDIA",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = "Roleplay Boost",
                        subtitle = rpSubtitle,
                        iconTint = if (effectiveRpBoost.enabled) colorScheme.primary else colorScheme.onSurfaceVariant,
                        onClick = {
                            showMoreOptionsDialog = false
                            showRoleplayBoostDialog = true
                        },
                        testTag = "char_menu_rp_boost"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onToggleFileSending(!character.enableFileSending) }
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                            .testTag("char_menu_file_sending"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AttachFile,
                            contentDescription = null,
                            tint = if (character.enableFileSending) colorScheme.primary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "File Sending",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = character.enableFileSending,
                            onCheckedChange = onToggleFileSending
                        )
                    }
                    CompactOptionRow(
                        icon = Icons.Rounded.RecordVoiceOver,
                        title = "Call Voice",
                        subtitle = voiceLabel,
                        onClick = {
                            showMoreOptionsDialog = false
                            onOpenVoiceTuning()
                        },
                        testTag = "char_menu_voice"
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                    Text(
                        text = "ENGINE & SETTINGS",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    if (!modelReady) {
                        CompactOptionRow(
                            icon = Icons.Rounded.FolderOpen,
                            title = "Load Model (.litertlm)",
                            onClick = {
                                showMoreOptionsDialog = false
                                onPickModel()
                            },
                            testTag = "char_menu_load_model"
                        )
                    }
                    CompactOptionRow(
                        icon = Icons.Rounded.SwapHoriz,
                        title = "Context Shift",
                        subtitle = if (tuningConfig.smartContextTrim) "On • ${tuningConfig.contextShiftDiscardPct}%" else "Off",
                        onClick = {
                            showMoreOptionsDialog = false
                            showContextShiftDialog = true
                        },
                        testTag = "char_menu_context_shift"
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.Tune,
                        title = "Generation Settings",
                        onClick = {
                            showMoreOptionsDialog = false
                            showGenSettingsDialog = true
                        }
                    )
                    CompactOptionRow(
                        icon = Icons.Rounded.Settings,
                        title = "Other Settings & Info",
                        onClick = {
                            showMoreOptionsDialog = false
                            onOpenOtherSettings()
                        },
                        testTag = "char_menu_other_settings"
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoreOptionsDialog = false }) {
                    Text("Done")
                }
            }
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Restart chat with ${character.name}?") },
            text = { Text("Clears this thread and restores the character's first greeting. Other threads in Chat History stay safe.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onResetChat()
                        confirmReset = false
                    }
                ) {
                    Text("Restart", color = colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    rewindTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { rewindTarget = null },
            title = { Text("Rewind chat to here?") },
            text = { Text("All messages after this point in the current thread will be removed. Use Branch instead to keep the old timeline.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRewindTo(target)
                        rewindTarget = null
                    }
                ) {
                    Text("Rewind", color = colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { rewindTarget = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    editingMessage?.let { target ->
        var editDraft by remember(target) { mutableStateOf(target.content) }
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text("Edit Message") },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    minLines = 3,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onEditMessage(target, editDraft)
                        editingMessage = null
                    },
                    enabled = editDraft.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@Composable
private fun CompactOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String? = null,
    iconTint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
    enabled: Boolean = true,
    testTag: String? = null,
    onClick: () -> Unit
) {
    val contentAlpha = if (enabled) 1f else 0.4f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .let { if (testTag != null) it.testTag(testTag) else it },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint.copy(alpha = iconTint.alpha * contentAlpha),
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f * contentAlpha),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun CharacterBubbleRow(
    msg: CharacterMessageEntity,
    characterName: String,
    isStreaming: Boolean,
    isLoadingEngine: Boolean,
    canRegenerate: Boolean,
    canContinue: Boolean,
    canRewind: Boolean,
    fontSizeSp: Int = 16,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRegenerate: () -> Unit,
    onContinue: () -> Unit,
    onTogglePin: () -> Unit,
    onRewind: () -> Unit,
    onBranch: () -> Unit,
    onPrevAlt: () -> Unit,
    onNextOrGenAlt: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isUser = msg.role == "user"
    var moreOpen by remember { mutableStateOf(false) }

    val alts = remember(msg.alternativesJson, msg.content) { msg.alternativesList }
    val activeIdx = msg.safeActiveIndex
    val showSwipeControls = !isUser && !isStreaming && (alts.size > 1 || canRegenerate)
    val tokCount = msg.tokenCount ?: AlternativeSwipeCodec.estimateTokens(msg.content)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (msg.isPinned) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = "Pinned to memory",
                    tint = colorScheme.primary,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "PINNED",
                    style = MonoMetricSmall,
                    color = colorScheme.primary
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 20.dp
            ),
            color = when {
                isUser -> colorScheme.primaryContainer
                msg.isError -> colorScheme.errorContainer
                else -> colorScheme.surfaceContainerHigh
            },
            modifier = Modifier.widthIn(max = 620.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val msgAttachments = remember(msg.attachmentsJson) { msg.attachmentsList }
                if (msgAttachments.isNotEmpty()) {
                    MessageAttachmentRow(attachments = msgAttachments)
                }
                val thoughtText = if (!isUser) msg.thinkingText.orEmpty() else ""
                val activelyThinking = !isUser && isStreaming && thoughtText.isNotBlank() && msg.content.isEmpty()
                if (thoughtText.isNotBlank()) {
                    ThinkingDisclosureCard(
                        thinkingText = thoughtText,
                        isActivelyThinking = activelyThinking,
                        fontSizeSp = fontSizeSp
                    )
                }
                if (!isUser && msg.content.isEmpty() && isStreaming) {
                    if (!activelyThinking) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                text = if (isLoadingEngine) "Loading engine weights…" else "$characterName is typing…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else if (msg.content.isNotBlank() || !isUser) {
                    RoleplayFormattedText(
                        text = msg.content,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.42f).sp
                        ),
                        color = when {
                            isUser -> colorScheme.onPrimaryContainer
                            msg.isError -> colorScheme.onErrorContainer
                            else -> colorScheme.onSurface
                        }
                    )
                }
            }
        }

        if (!isStreaming) {
            // Metrics + Token Count row under assistant replies
            if (!isUser && !msg.isError) {
                val mode = msg.backendMode?.let { runCatching { BackendMode.valueOf(it) }.getOrNull() }
                val accent = mode?.let { backendAccent(it, colorScheme) } ?: colorScheme.onSurfaceVariant
                val metrics = buildList {
                    mode?.let { add(it.shortLabel) }
                    msg.decodeTps?.let { add("${String.format(Locale.US, "%.1f", it)} t/s") }
                    if (tokCount > 0) add("$tokCount tok")
                    msg.ttftMs?.let { add("${it}ms") }
                }.joinToString(" • ")
                if (metrics.isNotEmpty()) {
                    Text(
                        text = metrics,
                        style = MonoMetricSmall,
                        color = accent,
                        modifier = Modifier.padding(start = 8.dp, top = 3.dp)
                    )
                }
            }

            // Actions + Swipe Alternative Arrows (< 1/N >)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 1.dp)
            ) {
                if (showSwipeControls) {
                    SwipeAlternativeArrows(
                        activeIndex = activeIdx,
                        totalCount = alts.size,
                        canGenerateOnNext = canRegenerate,
                        onPrevious = onPrevAlt,
                        onNextOrGenerate = onNextOrGenAlt,
                        testTagPrefix = "char_swipe_${msg.id}",
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
                if (canContinue) {
                    IconButton(
                        onClick = onContinue,
                        modifier = Modifier.testTag("char_continue_${msg.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = stringResource(R.string.cd_continue_reply),
                            tint = colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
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
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit message",
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Box {
                    IconButton(onClick = { moreOpen = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "More message actions",
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = moreOpen,
                        onDismissRequest = { moreOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (msg.isPinned) "Unpin Message" else "Pin to Memory") },
                            leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                            onClick = {
                                moreOpen = false
                                onTogglePin()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Branch New Chat Here") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.CallSplit, contentDescription = null) },
                            onClick = {
                                moreOpen = false
                                onBranch()
                            }
                        )
                        if (canRewind) {
                            DropdownMenuItem(
                                text = { Text("Rewind to Here") },
                                leadingIcon = { Icon(Icons.Rounded.Restore, contentDescription = null) },
                                onClick = {
                                    moreOpen = false
                                    onRewind()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Delete Message", color = colorScheme.error) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = colorScheme.error) },
                            onClick = {
                                moreOpen = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}
