package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import com.example.data.local.CharacterCardEntity
import com.example.engine.CallTarget
import com.example.engine.MediaTekNpuProbe
import com.example.model.AppThemeMode
import com.example.model.CallVoiceSettings
import com.example.model.CharacterCardCodec
import com.example.model.ChatExportFormat
import com.example.model.ChatHistoryExporter
import com.example.model.ModelImportState
import com.example.ui.components.CharacterFolderBrowserDialog
import com.example.ui.components.ExportConversationDialog
import com.example.ui.components.ImportCharacterChoiceDialog
import com.example.ui.components.SearchSmartSettingsDialog
import com.example.ui.components.ShortenCardDialog
import com.example.ui.components.VoiceTuningSheet
import com.example.util.CharacterFolderScanner
import com.example.ui.screens.AiChatHistoryScreen
import com.example.ui.screens.ArenaScreen
import com.example.ui.screens.CallModeScreen
import com.example.ui.screens.CharacterCardEditorDialog
import com.example.ui.screens.CharacterChatScreen
import com.example.ui.screens.CharacterHistoryScreen
import com.example.ui.screens.CharactersScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.PlaybookScreen
import com.example.ui.screens.RooflineScreen
import com.example.ui.screens.ServerScreen
import com.example.ui.screens.TelemetryScreen
import com.example.ui.screens.TranscribeScreen
import com.example.ui.theme.EdgeTuneTheme
import com.example.ui.viewmodel.EdgeTuneViewModel
import com.example.util.StorageCleanupManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class EdgeTuneDestination(
    val labelRes: Int,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val testTag: String
) {
    CHAT(R.string.nav_chat, Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline, "nav_chat"),
    CHARACTERS(R.string.nav_characters, Icons.Rounded.Style, Icons.Outlined.Style, "nav_characters"),
    TRANSCRIBE(R.string.nav_transcribe, Icons.Rounded.Mic, Icons.Outlined.MicNone, "nav_transcribe")
}

enum class LabPage(val title: String) {
    ARENA("Engine Arena"),
    ROOFLINE("Roofline & Tuning"),
    TELEMETRY("Other Settings & Info")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: EdgeTuneViewModel = viewModel()
            val appThemeMode by vm.appThemeMode.collectAsStateWithLifecycle()
            val appColorTheme by vm.appColorTheme.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val effectiveDark = when (appThemeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
            }
            val view = LocalView.current
            if (!view.isInEditMode) {
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !effectiveDark
                    controller.isAppearanceLightNavigationBars = !effectiveDark
                }
            }
            EdgeTuneTheme(darkTheme = effectiveDark, colorTheme = appColorTheme) {
                EdgeTuneRoot(vm = vm)
            }
        }
    }
}

@Composable
private fun EdgeTuneRoot(
    vm: EdgeTuneViewModel = viewModel()
) {
    var currentTab by rememberSaveable { mutableStateOf(EdgeTuneDestination.CHAT) }
    var activeLabPage by rememberSaveable { mutableStateOf<LabPage?>(null) }
    var showPlaybookOverlay by rememberSaveable { mutableStateOf(false) }
    var showServerOverlay by rememberSaveable { mutableStateOf(false) }
    var showAiChatHistory by rememberSaveable { mutableStateOf(false) }
    var showCharacterHistory by rememberSaveable { mutableStateOf(false) }
    var showCardEditor by remember { mutableStateOf(false) }
    var showImportChoiceDialog by remember { mutableStateOf(false) }
    var showFolderBrowserDialog by remember { mutableStateOf(false) }
    var importingFolderUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var editingCard by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var pendingExportCard by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var exportDialogTarget by remember { mutableStateOf<PendingChatExport?>(null) }
    var pendingChatExport by remember { mutableStateOf<Pair<PendingChatExport, ChatExportFormat>?>(null) }

    var topToastMessage by remember { mutableStateOf<String?>(null) }
    var topToastJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    fun showTopToast(message: String) {
        topToastJob?.cancel()
        topToastMessage = message
        topToastJob = scope.launch {
            delay(2000L)
            topToastMessage = null
        }
    }

    val modelState by vm.modelState.collectAsStateWithLifecycle()
    val hardware by vm.hardwareSnapshot.collectAsStateWithLifecycle()
    val bestRecords by vm.bestRecords.collectAsStateWithLifecycle()
    val tuningConfig by vm.tuningConfig.collectAsStateWithLifecycle()
    val rooflineReport by vm.rooflineReport.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val allRuns by vm.allRuns.collectAsStateWithLifecycle()
    val arenaRunMode by vm.arenaRunMode.collectAsStateWithLifecycle()
    val promptText by vm.promptText.collectAsStateWithLifecycle()
    val raceSlots by vm.raceSlots.collectAsStateWithLifecycle()
    val isRunning by vm.isRunning.collectAsStateWithLifecycle()
    val historyFilter by vm.historyFilter.collectAsStateWithLifecycle()

    val chatMessages by vm.chatMessages.collectAsStateWithLifecycle()
    val chatDraft by vm.chatDraft.collectAsStateWithLifecycle()
    val chatBackend by vm.chatBackend.collectAsStateWithLifecycle()
    val isChatStreaming by vm.isChatStreaming.collectAsStateWithLifecycle()
    val chatLoadingEngine by vm.chatLoadingEngine.collectAsStateWithLifecycle()
    val chatLiveStats by vm.chatLiveStats.collectAsStateWithLifecycle()
    val isEngineWarm by vm.isEngineWarm.collectAsStateWithLifecycle()
    val isEnginePreloading by vm.isEnginePreloading.collectAsStateWithLifecycle()

    val characters by vm.characters.collectAsStateWithLifecycle()
    val activeCharacterId by vm.activeCharacterId.collectAsStateWithLifecycle()
    val activeSessionId by vm.activeSessionId.collectAsStateWithLifecycle()
    val activeCharacterSessions by vm.activeCharacterSessions.collectAsStateWithLifecycle()
    val activeSession by vm.activeSession.collectAsStateWithLifecycle()
    val activeCharacterMessages by vm.activeCharacterMessages.collectAsStateWithLifecycle()
    val characterChatDraft by vm.characterChatDraft.collectAsStateWithLifecycle()
    val generatingCharacterId by vm.generatingCharacterId.collectAsStateWithLifecycle()
    val isCharacterChatStreaming by vm.isCharacterChatStreaming.collectAsStateWithLifecycle()
    val characterChatLoadingEngine by vm.characterChatLoadingEngine.collectAsStateWithLifecycle()
    val characterLiveStats by vm.characterLiveStats.collectAsStateWithLifecycle()
    val userPersonaName by vm.userPersonaName.collectAsStateWithLifecycle()
    val userPersonaDescription by vm.userPersonaDescription.collectAsStateWithLifecycle()

    val modelDiagnostics by vm.modelDiagnostics.collectAsStateWithLifecycle()
    val gpuAutoTuneState by vm.gpuAutoTuneState.collectAsStateWithLifecycle()
    val cpuAutoTuneState by vm.cpuAutoTuneState.collectAsStateWithLifecycle()
    val gpuLabExpanded by vm.gpuLabExpanded.collectAsStateWithLifecycle()
    val cpuLabExpanded by vm.cpuLabExpanded.collectAsStateWithLifecycle()
    val npuLabExpanded by vm.npuLabExpanded.collectAsStateWithLifecycle()
    val npuProbeReport by vm.npuProbeReport.collectAsStateWithLifecycle()
    val npuCacheSizeMb by vm.npuCacheSizeMb.collectAsStateWithLifecycle()
    val npuSections by vm.npuSections.collectAsStateWithLifecycle()
    val npuAbiLogs by vm.npuAbiLogs.collectAsStateWithLifecycle()
    val isTestingNpuSections by vm.isTestingNpuSections.collectAsStateWithLifecycle()
    val storageBreakdown by vm.storageBreakdown.collectAsStateWithLifecycle()
    val isCleaningStorage by vm.isCleaningStorage.collectAsStateWithLifecycle()
    val chatFontSizeSp by vm.chatFontSizeSp.collectAsStateWithLifecycle()
    val liveMonitorConfig by vm.liveMonitorConfig.collectAsStateWithLifecycle()
    val arenaLiveStats by vm.arenaLiveStats.collectAsStateWithLifecycle()
    val characterFolderUri by vm.characterFolderUri.collectAsStateWithLifecycle()
    val folderCards by vm.folderCards.collectAsStateWithLifecycle()
    val isScanningFolder by vm.isScanningFolder.collectAsStateWithLifecycle()
    val folderScanProgress by vm.folderScanProgress.collectAsStateWithLifecycle()
    val folderScanError by vm.folderScanError.collectAsStateWithLifecycle()
    val appThemeMode by vm.appThemeMode.collectAsStateWithLifecycle()
    val appColorTheme by vm.appColorTheme.collectAsStateWithLifecycle()
    val webSearchEnabled by vm.webSearchEnabled.collectAsStateWithLifecycle()
    val frontierModeEnabled by vm.frontierModeEnabled.collectAsStateWithLifecycle()
    val searchSmartSettings by vm.searchSmartSettings.collectAsStateWithLifecycle()
    val shortenCardState by vm.shortenCardState.collectAsStateWithLifecycle()
    val activeAiSessionId by vm.activeAiSessionId.collectAsStateWithLifecycle()
    val aiChatSessions by vm.aiChatSessions.collectAsStateWithLifecycle()
    val activeAiSession by vm.activeAiSession.collectAsStateWithLifecycle()
    val canUndoBandwidth by vm.canUndoBandwidthTuning.collectAsStateWithLifecycle()

    val serverConfig by vm.serverConfig.collectAsStateWithLifecycle()
    val serverState by vm.serverState.collectAsStateWithLifecycle()

    val chatPendingAttachments by vm.chatPendingAttachments.collectAsStateWithLifecycle()
    val characterPendingAttachments by vm.characterPendingAttachments.collectAsStateWithLifecycle()
    val isProcessingAttachment by vm.isProcessingAttachment.collectAsStateWithLifecycle()
    val imageMaxEdgePx by vm.imageMaxEdgePx.collectAsStateWithLifecycle()

    val transcribeState by vm.transcribeState.collectAsStateWithLifecycle()
    val transcribeEngineMode by vm.transcribeEngineMode.collectAsStateWithLifecycle()
    val transcribeRecordMode by vm.transcribeRecordMode.collectAsStateWithLifecycle()
    val transcribeNoiseGate by vm.transcribeNoiseGate.collectAsStateWithLifecycle()
    val transcribeMaxChunkSec by vm.transcribeMaxChunkSec.collectAsStateWithLifecycle()
    val listeningModelPath by vm.listeningModelPath.collectAsStateWithLifecycle()
    val isImportingListeningModel by vm.isImportingListeningModel.collectAsStateWithLifecycle()

    val callState by vm.callState.collectAsStateWithLifecycle()
    val neuralPackState by vm.neuralPackState.collectAsStateWithLifecycle()
    val tempCallVoice by vm.tempCallVoice.collectAsStateWithLifecycle()
    val callBargeInEnabled by vm.callBargeInEnabled.collectAsStateWithLifecycle()
    val callFillerEnabled by vm.callFillerEnabled.collectAsStateWithLifecycle()
    val callShowCaptions by vm.callShowCaptions.collectAsStateWithLifecycle()

    var pendingCallCard by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var pendingTempCall by remember { mutableStateOf(false) }
    var voiceTuningCard by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var showTempVoiceTuning by remember { mutableStateOf(false) }
    var shortenTargetCard by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var showSearchSmartDialog by remember { mutableStateOf(false) }

    val callMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            pendingCallCard = null
            pendingTempCall = false
            showTopToast("Microphone permission is required for Call Mode")
        } else {
            val targetCard = pendingCallCard
            val wantTemp = pendingTempCall
            pendingCallCard = null
            pendingTempCall = false
            if (targetCard != null) {
                vm.startCharacterVoiceCall(targetCard) { err -> showTopToast(err) }
            } else if (wantTemp) {
                vm.startTempVoiceCall { err -> showTopToast(err) }
            }
        }
    }

    fun launchCallWithMicCheck(card: CharacterCardEntity?) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (card != null) {
                vm.startCharacterVoiceCall(card) { err -> showTopToast(err) }
            } else {
                vm.startTempVoiceCall { err -> showTopToast(err) }
            }
        } else {
            pendingCallCard = card
            pendingTempCall = card == null
            callMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val activeCharacter = remember(characters, activeCharacterId) {
        activeCharacterId?.let { id -> characters.firstOrNull { it.id == id } }
    }

    val copiedMsg = stringResource(R.string.copied_snackbar)
    val serverUrlCopiedMsg = stringResource(R.string.server_url_copied)
    val serverStartedMsg = stringResource(R.string.server_started_snackbar)
    val serverStoppedMsg = stringResource(R.string.server_stopped_snackbar)
    val presetAppliedMsg = stringResource(R.string.preset_applied_snackbar)
    val gpuAppliedMsg = stringResource(R.string.gpu_applied_snackbar)
    val gpuCacheClearedMsg = stringResource(R.string.gpu_cache_cleared_snackbar)
    val cpuAppliedMsg = stringResource(R.string.cpu_applied_snackbar)
    val cpuCacheClearedMsg = stringResource(R.string.cpu_cache_cleared_snackbar)
    val npuAppliedMsg = stringResource(R.string.npu_applied_snackbar)
    val npuCacheClearedMsg = stringResource(R.string.npu_cache_cleared_snackbar)
    val cardImportedMsg = stringResource(R.string.card_imported_snackbar)
    val cardExportedMsg = stringResource(R.string.card_exported_snackbar)
    val tempUpdatedMsg = stringResource(R.string.temp_updated_snackbar)
    val memorySavedMsg = stringResource(R.string.memory_saved_snackbar)
    val personaSavedMsg = stringResource(R.string.persona_saved_snackbar)
    val pinnedMsg = stringResource(R.string.pinned_snackbar)
    val unpinnedMsg = stringResource(R.string.unpinned_snackbar)
    val branchedMsg = stringResource(R.string.branched_snackbar)
    val rewoundMsg = stringResource(R.string.rewound_snackbar)

    val view = LocalView.current
    val keepAwake = isRunning || gpuAutoTuneState.isRunning || cpuAutoTuneState.isRunning ||
        isChatStreaming || isCharacterChatStreaming || serverState.activeRequests > 0 ||
        transcribeState.isRecording || transcribeState.isFinalizing || callState.isActive
    DisposableEffect(view, keepAwake) {
        val window = (view.context as? ComponentActivity)?.window
        if (keepAwake) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Zero-permission SAF pickers
    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importModel(uri)
    }

    val npuSectionPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importNpuSection(uri) { result ->
                result.onSuccess { imported ->
                    showTopToast("${context.getString(R.string.npu_section_imported_snackbar)}: ${imported.role.sectionLabel}")
                }.onFailure { err ->
                    showTopToast(err.localizedMessage ?: "Failed to import .tflite NPU section.")
                }
            }
        }
    }

    val neuralPackPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importNeuralVoicePack(uri)
            showTopToast("Importing neural voice pack…")
        }
    }

    val importCardPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importCharacterFromUri(uri) { result ->
                result.onSuccess { card ->
                    showTopToast("$cardImportedMsg: ${card.name}")
                }.onFailure { err ->
                    showTopToast(err.localizedMessage ?: "Failed to import card.")
                }
            }
        }
    }

    val importFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            vm.setCharacterFolderUriAndScan(treeUri)
            showFolderBrowserDialog = true
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val card = pendingExportCard
        pendingExportCard = null
        if (uri != null && card != null) {
            vm.exportCharacterJsonToUri(card, uri) { result ->
                result.onSuccess {
                    showTopToast("$cardExportedMsg (JSON)")
                }.onFailure { err ->
                    showTopToast(err.localizedMessage ?: "JSON export failed.")
                }
            }
        }
    }

    val exportPngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val card = pendingExportCard
        pendingExportCard = null
        if (uri != null && card != null) {
            vm.exportCharacterPngToUri(card, uri) { result ->
                result.onSuccess {
                    showTopToast("$cardExportedMsg (PNG)")
                }.onFailure { err ->
                    showTopToast(err.localizedMessage ?: "PNG export failed.")
                }
            }
        }
    }

    fun handleChatExportResult(uri: android.net.Uri?) {
        val pending = pendingChatExport
        pendingChatExport = null
        if (uri == null || pending == null) return
        val (target, format) = pending
        val onResult: (Result<Int>) -> Unit = { result ->
            result.onSuccess { count ->
                showTopToast("Exported $count ${if (count == 1) "message" else "messages"} (.${format.extension})")
            }.onFailure { err ->
                showTopToast(err.localizedMessage ?: "Conversation export failed.")
            }
        }
        when (target) {
            is PendingChatExport.AiSession ->
                vm.exportAiSessionToUri(target.sessionId, format, uri, onResult)
            is PendingChatExport.CharacterSession ->
                vm.exportCharacterSessionToUri(target.characterId, target.sessionId, format, uri, onResult)
        }
    }

    val exportChatJsonlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ChatExportFormat.JSONL.mimeType)
    ) { uri -> handleChatExportResult(uri) }

    val exportChatTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ChatExportFormat.PLAIN_TEXT.mimeType)
    ) { uri -> handleChatExportResult(uri) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        vm.startLocalServer()
        showTopToast(serverStartedMsg)
    }

    fun requestStartServer() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        vm.startLocalServer()
        showTopToast(serverStartedMsg)
    }

    val inFullScreenAiHistory = currentTab == EdgeTuneDestination.CHAT &&
        showAiChatHistory &&
        !showServerOverlay &&
        activeLabPage == null
    val inFullScreenCharacterChat = currentTab == EdgeTuneDestination.CHARACTERS &&
        activeCharacter != null &&
        !showServerOverlay &&
        activeLabPage == null
    val hideNavChrome = inFullScreenAiHistory || inFullScreenCharacterChat || showServerOverlay || activeLabPage != null

    // Back handler closes sub-screens/overlays cleanly before returning secondary tabs to Chat
    BackHandler(
        enabled = showServerOverlay || showPlaybookOverlay || activeLabPage != null || showAiChatHistory || showCharacterHistory || inFullScreenCharacterChat || currentTab != EdgeTuneDestination.CHAT
    ) {
        when {
            showServerOverlay -> showServerOverlay = false
            showPlaybookOverlay -> showPlaybookOverlay = false
            activeLabPage != null -> activeLabPage = null
            showAiChatHistory -> showAiChatHistory = false
            showCharacterHistory -> showCharacterHistory = false
            inFullScreenCharacterChat -> vm.closeCharacterChat()
            else -> currentTab = EdgeTuneDestination.CHAT
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail && !hideNavChrome) {
                    NavigationBar {
                        EdgeTuneDestination.entries.forEach { dest ->
                            val selected = currentTab == dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    showPlaybookOverlay = false
                                    showServerOverlay = false
                                    currentTab = dest
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.activeIcon else dest.inactiveIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                if (useNavRail && !hideNavChrome) {
                    NavigationRail {
                        EdgeTuneDestination.entries.forEach { dest ->
                            val selected = currentTab == dest
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    showPlaybookOverlay = false
                                    showServerOverlay = false
                                    currentTab = dest
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.activeIcon else dest.inactiveIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (showServerOverlay) {
                        ServerScreen(
                            modelState = modelState,
                            tuningConfig = tuningConfig,
                            serverConfig = serverConfig,
                            serverState = serverState,
                            onUpdateConfig = vm::updateServerConfig,
                            onStartServer = { requestStartServer() },
                            onStopServer = {
                                vm.stopLocalServer()
                                showTopToast(serverStoppedMsg)
                            },
                            onClearLogs = vm::clearServerLogs,
                            onPickModel = { modelPicker.launch(arrayOf("*/*")) },
                            onUrlCopied = {
                                showTopToast(serverUrlCopiedMsg)
                            },
                            onBack = { showServerOverlay = false }
                        )
                    } else if (activeLabPage != null) {
                        val labPage = activeLabPage!!
                        Column(modifier = Modifier.fillMaxSize()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (showPlaybookOverlay) showPlaybookOverlay = false
                                            else activeLabPage = null
                                        },
                                        modifier = Modifier.testTag("lab_overlay_back_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Back"
                                        )
                                    }
                                    Text(
                                        text = if (showPlaybookOverlay) "Playbook & Scripts" else labPage.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                when (labPage) {
                                    LabPage.ARENA -> ArenaScreen(
                                        modelState = modelState,
                                        hardware = hardware,
                                        bestRecords = bestRecords,
                                        tuningConfig = tuningConfig,
                                        arenaRunMode = arenaRunMode,
                                        promptText = promptText,
                                        raceSlots = raceSlots,
                                        isRunning = isRunning,
                                        onPickModel = { modelPicker.launch(arrayOf("*/*")) },
                                        onRunModeChange = vm::setArenaRunMode,
                                        onBackendSelect = { mode ->
                                            vm.updateTuning { it.copy(preferredBackend = mode, presetName = "Custom") }
                                        },
                                        onPromptChange = vm::setPromptText,
                                        onStartRun = vm::startBenchmark,
                                        onStopRun = vm::cancelInference,
                                        onOpenRoofline = { activeLabPage = LabPage.ROOFLINE },
                                        modelDiagnostics = modelDiagnostics,
                                        gpuAutoTuneState = gpuAutoTuneState,
                                        onPrefillTokensChange = vm::setBenchmarkPrefillTokens,
                                        onToggleRawSession = {
                                            vm.updateTuning { it.copy(useRawSessionPath = !it.useRawSessionPath) }
                                        },
                                        onToggleBoostPriority = {
                                            vm.updateTuning { it.copy(boostWorkerPriority = !it.boostWorkerPriority) }
                                        },
                                        onStartGpuAutoTune = vm::startGpuAutoTune,
                                        onStopGpuAutoTune = vm::stopGpuAutoTune,
                                        onApplyGpuCandidate = { candidate ->
                                            vm.applyGpuCandidate(candidate)
                                            showTopToast(gpuAppliedMsg)
                                        },
                                        onClearGpuCache = {
                                            vm.clearGpuShaderCache()
                                            showTopToast(gpuCacheClearedMsg)
                                        },
                                        cpuAutoTuneState = cpuAutoTuneState,
                                        onTogglePinBigCores = {
                                            vm.updateTuning { it.copy(pinBigCoresOnly = !it.pinBigCoresOnly) }
                                        },
                                        onToggleYnnpack = {
                                            vm.updateTuning { it.copy(enableYnnpack = !it.enableYnnpack) }
                                        },
                                        onApplyPocoPreset = {
                                            vm.applyPoco20Preset()
                                            showTopToast(cpuAppliedMsg)
                                        },
                                        onStartCpuAutoTune = vm::startCpuAutoTune,
                                        onStopCpuAutoTune = vm::stopCpuAutoTune,
                                        onApplyCpuCandidate = { candidate ->
                                            vm.applyCpuCandidate(candidate)
                                            showTopToast(cpuAppliedMsg)
                                        },
                                        onClearCpuCache = {
                                            vm.clearCpuShaderCache()
                                            showTopToast(cpuCacheClearedMsg)
                                        },
                                        gpuLabExpanded = gpuLabExpanded,
                                        onToggleGpuLabExpanded = { vm.setGpuLabExpanded(!gpuLabExpanded) },
                                        cpuLabExpanded = cpuLabExpanded,
                                        onToggleCpuLabExpanded = { vm.setCpuLabExpanded(!cpuLabExpanded) },
                                        onApplyHybridWinner = {
                                            vm.applyHybridWinnerPreset()
                                            showTopToast(context.getString(R.string.hybrid_applied_snackbar))
                                        },
                                        onToggleSmartContextTrim = {
                                            vm.updateTuning { it.copy(smartContextTrim = !it.smartContextTrim) }
                                        },
                                        lastMeasuredChatDecodeTps = chatLiveStats.lastDecodeTps ?: characterLiveStats.lastDecodeTps,
                                        lastMeasuredContextTokens = maxOf(chatLiveStats.promptTokens, characterLiveStats.promptTokens),
                                        lastMajorFaultDelta = maxOf(chatLiveStats.majorFaultDelta, characterLiveStats.majorFaultDelta),
                                        canUndoBandwidth = canUndoBandwidth,
                                        onToggleKvClone = { vm.toggleKvCloneCheckpoint() },
                                        onToggleL3TopKGuard = { vm.toggleL3TopKGuard() },
                                        onApplyBandwidthMax = {
                                            vm.applyBandwidthMaxPreset()
                                            showTopToast(context.getString(R.string.bw_max_applied_snackbar))
                                        },
                                        onUndoBandwidth = {
                                            vm.undoBandwidthOptimization()
                                            showTopToast(context.getString(R.string.bw_undone_snackbar))
                                        },
                                        npuProbe = npuProbeReport,
                                        npuCacheSizeMb = npuCacheSizeMb,
                                        npuLabExpanded = npuLabExpanded,
                                        onToggleNpuLabExpanded = { vm.setNpuLabExpanded(!npuLabExpanded) },
                                        onProbeNpuLinker = vm::probeNpuLinker,
                                        onRefreshNpuProbe = vm::refreshNpuProbe,
                                        onDismissNpuCrashBanner = vm::dismissNpuCrashBanner,
                                        onApplyNpuBackend = {
                                            vm.applyNpuBackend()
                                            showTopToast(npuAppliedMsg)
                                        },
                                        onRunNpuTest = vm::runNpuBenchmarkNow,
                                        onClearNpuCache = {
                                            vm.clearNpuCache()
                                            showTopToast(npuCacheClearedMsg)
                                        },
                                        npuSections = npuSections,
                                        npuAbiLogs = npuAbiLogs,
                                        isTestingNpuSections = isTestingNpuSections,
                                        onSelectNpuDispatchSource = vm::setNpuDispatchSource,
                                        onToggleOffloadVisionAudio = {
                                            vm.toggleOffloadVisionAudioToNpu()
                                            showTopToast(
                                                if (!tuningConfig.offloadVisionAudioToNpu) "Multimodal NPU offload enabled"
                                                else "Multimodal NPU offload disabled"
                                            )
                                        },
                                        onCopyNpuLibsToPrivate = {
                                            vm.copyStagedDispatchLibsToPrivate { _, msg ->
                                                showTopToast(msg)
                                            }
                                        },
                                        onImportNpuSection = { npuSectionPicker.launch(arrayOf("*/*")) },
                                        onTestNpuSection = vm::testNpuSection,
                                        onTestAllNpuSections = vm::testAllNpuSections,
                                        onCopyNpuAbiLogs = {
                                            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                            cm?.setPrimaryClip(
                                                android.content.ClipData.newPlainText(
                                                    "NPU ABI Log",
                                                    MediaTekNpuProbe.formatAbiLogsForCopy()
                                                )
                                            )
                                            showTopToast(context.getString(R.string.npu_log_copied_snackbar))
                                        },
                                        onClearNpuAbiLogs = vm::clearNpuAbiLogs,
                                        storageBreakdown = storageBreakdown,
                                        isCleaningStorage = isCleaningStorage,
                                        onCleanHeavyStorage = {
                                            vm.cleanHeavyStorageJunk { res ->
                                                showTopToast("Freed ${StorageCleanupManager.formatBytes(res.bytesFreed)} (${res.itemsDeleted} files)")
                                            }
                                        },
                                        arenaLiveStats = arenaLiveStats,
                                        liveMonitorConfig = liveMonitorConfig,
                                        onUpdateLiveMonitorConfig = vm::updateLiveMonitorConfig
                                    )

                                    LabPage.ROOFLINE -> {
                                        if (showPlaybookOverlay) {
                                            PlaybookScreen(
                                                config = tuningConfig,
                                                onShowCopiedMessage = {
                                                    showTopToast(copiedMsg)
                                                }
                                            )
                                        } else {
                                            RooflineScreen(
                                                config = tuningConfig,
                                                report = rooflineReport,
                                                presets = presets,
                                                measuredRuns = allRuns,
                                                onUpdateTuning = vm::updateTuning,
                                                onApplyPreset = vm::applyPreset,
                                                onSavePreset = vm::saveCurrentAsPreset,
                                                onApplyAndGoToArena = {
                                                    activeLabPage = LabPage.ARENA
                                                    showTopToast(presetAppliedMsg)
                                                },
                                                onOpenPlaybook = { showPlaybookOverlay = true }
                                            )
                                        }
                                    }

                                    LabPage.TELEMETRY -> TelemetryScreen(
                                        hardware = hardware,
                                        runs = allRuns,
                                        activeFilter = historyFilter,
                                        onFilterChange = vm::setHistoryFilter,
                                        onRefreshTelemetry = vm::refreshTelemetry,
                                        onDeleteRun = vm::deleteRun,
                                        onClearAllRuns = vm::clearAllRuns,
                                        themeMode = appThemeMode,
                                        colorTheme = appColorTheme,
                                        onThemeModeChange = vm::setAppThemeMode,
                                        onColorThemeChange = vm::setAppColorTheme,
                                        chatFontSizeSp = chatFontSizeSp,
                                        onChatFontSizeChange = { sp ->
                                            vm.setChatFontSizeSp(sp)
                                        },
                                        tuningConfig = tuningConfig,
                                        onSaveGlobalRoleplayBoost = { rpSettings ->
                                            vm.applyRoleplayBoostSettings(rpSettings)
                                            showTopToast(context.getString(R.string.rp_boost_saved_snackbar))
                                        },
                                        searchSmartSettings = searchSmartSettings,
                                        hasLoadedModel = modelState is ModelImportState.Ready,
                                        onSaveSearchSmartSettings = { updated ->
                                            vm.setSearchSmartSettings(updated)
                                            showTopToast(
                                                if (updated.smartCondenseEnabled) {
                                                    "Search set to ${updated.safeTokenBudget} tok • Condense ON"
                                                } else {
                                                    "Search set to ${updated.safeTokenBudget} tok"
                                                }
                                            )
                                        },
                                        liveMonitorConfig = liveMonitorConfig,
                                        onUpdateLiveMonitorConfig = vm::updateLiveMonitorConfig,
                                        isServerRunning = serverState.isRunning,
                                        serverPort = serverState.activePort,
                                        onOpenServer = { showServerOverlay = true },
                                        storageBreakdown = storageBreakdown,
                                        isCleaningStorage = isCleaningStorage,
                                        onRefreshStorage = vm::refreshStorageBreakdown,
                                        onCleanHeavyStorage = {
                                            vm.cleanHeavyStorageJunk { res ->
                                                showTopToast("Freed ${StorageCleanupManager.formatBytes(res.bytesFreed)} (${res.itemsDeleted} files)")
                                            }
                                        },
                                        onClearListeningModels = {
                                            vm.clearListeningModelsStorage { res ->
                                                showTopToast("Cleared ASR model (${StorageCleanupManager.formatBytes(res.bytesFreed)})")
                                            }
                                        },
                                        onClearAttachments = {
                                            vm.clearAttachmentsStorage { res ->
                                                showTopToast("Cleared media (${StorageCleanupManager.formatBytes(res.bytesFreed)})")
                                            }
                                        },
                                        onClearAllModels = {
                                            vm.clearAllModelsStorage { res ->
                                                showTopToast("Removed all models (${StorageCleanupManager.formatBytes(res.bytesFreed)})")
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        Crossfade(targetState = currentTab, label = "tab_transition") { tab ->
                            when (tab) {
                                EdgeTuneDestination.CHAT -> {
                                    if (showAiChatHistory) {
                                        AiChatHistoryScreen(
                                            sessions = aiChatSessions,
                                            activeSessionId = activeAiSessionId,
                                            onBack = { showAiChatHistory = false },
                                            onCreateNewSession = {
                                                vm.startNewChat()
                                                showAiChatHistory = false
                                            },
                                            onSelectSession = { sid ->
                                                vm.selectAiChatSession(sid)
                                                showAiChatHistory = false
                                            },
                                            onRenameSession = vm::renameAiChatSession,
                                            onDeleteSession = vm::deleteAiChatSession,
                                            onExportSession = { summary ->
                                                exportDialogTarget = PendingChatExport.AiSession(
                                                    sessionId = summary.session.id,
                                                    title = summary.session.title
                                                )
                                            }
                                        )
                                    } else {
                                        ChatScreen(
                                            modelState = modelState,
                                            tuningConfig = tuningConfig,
                                            messages = chatMessages,
                                            activeSessionTitle = activeAiSession?.title ?: "New Chat",
                                            sessionCount = aiChatSessions.size,
                                            webSearchEnabled = webSearchEnabled,
                                            frontierModeEnabled = frontierModeEnabled,
                                            searchSmartSettings = searchSmartSettings,
                                            draft = chatDraft,
                                            selectedBackend = chatBackend,
                                            liveTokenStats = chatLiveStats,
                                            isStreaming = isChatStreaming,
                                            isLoadingEngine = chatLoadingEngine,
                                            isEngineWarm = isEngineWarm,
                                            isEnginePreloading = isEnginePreloading,
                                            onDraftChange = vm::setChatDraft,
                                            onBackendChange = vm::setChatBackend,
                                            onToggleWebSearch = { enabled ->
                                                vm.setWebSearchEnabled(enabled)
                                                showTopToast(if (enabled) "Web Search ON" else "Web Search OFF")
                                            },
                                            onToggleFrontierMode = { enabled ->
                                                vm.setFrontierModeEnabled(enabled)
                                                showTopToast(if (enabled) "Smart Mode ON" else "Smart Mode OFF")
                                            },
                                            onOpenSearchSmartSettings = {
                                                showSearchSmartDialog = true
                                            },
                                            onSend = vm::sendChatMessage,
                                            onStop = vm::stopChat,
                                            onNewChat = vm::startNewChat,
                                            onOpenHistory = { showAiChatHistory = true },
                                            onExportConversation = {
                                                val sid = activeAiSessionId
                                                if (sid != null) {
                                                    exportDialogTarget = PendingChatExport.AiSession(
                                                        sessionId = sid,
                                                        title = activeAiSession?.title ?: "New Chat"
                                                    )
                                                } else {
                                                    showTopToast("No saved conversation to export.")
                                                }
                                            },
                                            onRegenerateLast = vm::regenerateLastAssistantReply,
                                            onCycleAlternative = vm::cycleAssistantAlternative,
                                            onPickModel = { modelPicker.launch(arrayOf("*/*")) },
                                            onCopyMessage = {
                                                showTopToast(copiedMsg)
                                            },
                                            onTemperatureChange = { temp ->
                                                vm.updateTuning { it.copy(temperature = temp, presetName = "Custom") }
                                                showTopToast(tempUpdatedMsg)
                                            },
                                            onToggleThinking = { enabled ->
                                                vm.updateTuning { it.copy(enableThinking = enabled) }
                                                showTopToast(if (enabled) "Thinking enabled" else "Thinking disabled")
                                            },
                                            chatFontSizeSp = chatFontSizeSp,
                                            onUpdateContextShift = { enabled, keepGreeting, discardPct ->
                                                vm.updateTuning {
                                                    it.copy(
                                                        smartContextTrim = enabled,
                                                        contextShiftKeepGreeting = keepGreeting,
                                                        contextShiftDiscardPct = discardPct
                                                    )
                                                }
                                                showTopToast(
                                                    if (enabled) "Context Shift ON ($discardPct%)"
                                                    else "Context Shift OFF"
                                                )
                                            },
                                            onOpenArena = { activeLabPage = LabPage.ARENA },
                                            onOpenRoofline = { activeLabPage = LabPage.ROOFLINE },
                                            onOpenTelemetry = { activeLabPage = LabPage.TELEMETRY },
                                            onOpenServer = { showServerOverlay = true },
                                            pendingAttachments = chatPendingAttachments,
                                            imageMaxEdgePx = imageMaxEdgePx,
                                            isProcessingAttachment = isProcessingAttachment,
                                            liveMonitorConfig = liveMonitorConfig,
                                            onUpdateLiveMonitorConfig = vm::updateLiveMonitorConfig,
                                            onImageMaxEdgeChange = vm::setImageMaxEdgePx,
                                            onPickImageUri = { uri ->
                                                vm.attachImageToChat(uri) { err -> showTopToast(err) }
                                            },
                                            onPickAudioUri = { uri ->
                                                vm.attachAudioToChat(uri) { err -> showTopToast(err) }
                                            },
                                            onPickDocumentUri = { uri ->
                                                vm.attachDocumentToChat(uri) { err -> showTopToast(err) }
                                            },
                                            onRemovePendingAttachment = vm::removeChatPendingAttachment,
                                            onStartCall = { launchCallWithMicCheck(card = null) },
                                            onOpenVoiceTuning = {
                                                vm.ensureVoiceTtsReady()
                                                showTempVoiceTuning = true
                                            }
                                        )
                                    }
                                }

                                EdgeTuneDestination.CHARACTERS -> {
                                    if (activeCharacter != null && showCharacterHistory) {
                                        CharacterHistoryScreen(
                                            character = activeCharacter,
                                            sessions = activeCharacterSessions,
                                            activeSessionId = activeSessionId,
                                            onBack = { showCharacterHistory = false },
                                            onCreateNewSession = {
                                                vm.createNewCharacterSession(activeCharacter.id) {
                                                    showCharacterHistory = false
                                                }
                                            },
                                            onSelectSession = { sid ->
                                                vm.selectCharacterSession(activeCharacter.id, sid)
                                                showCharacterHistory = false
                                            },
                                            onRenameSession = vm::renameCharacterSession,
                                            onDeleteSession = { sid ->
                                                vm.deleteCharacterSession(activeCharacter.id, sid)
                                            },
                                            onExportSession = { summary ->
                                                exportDialogTarget = PendingChatExport.CharacterSession(
                                                    characterId = activeCharacter.id,
                                                    characterName = activeCharacter.name,
                                                    sessionId = summary.session.id,
                                                    title = summary.session.title
                                                )
                                            }
                                        )
                                    } else if (activeCharacter != null) {
                                        val isThisCharStreaming = generatingCharacterId == activeCharacter.id
                                        CharacterChatScreen(
                                            character = activeCharacter,
                                            activeSession = activeSession,
                                            sessionCount = activeCharacterSessions.size,
                                            messages = activeCharacterMessages,
                                            draft = characterChatDraft,
                                            modelState = modelState,
                                            tuningConfig = tuningConfig,
                                            selectedBackend = chatBackend,
                                            userPersonaName = userPersonaName,
                                            userPersonaDescription = userPersonaDescription,
                                            liveTokenStats = characterLiveStats,
                                            isStreaming = isThisCharStreaming,
                                            isLoadingEngine = characterChatLoadingEngine && isThisCharStreaming,
                                            isEngineWarm = isEngineWarm,
                                            isEnginePreloading = isEnginePreloading,
                                            onBack = {
                                                showCharacterHistory = false
                                                vm.closeCharacterChat()
                                            },
                                            onOpenHistory = { showCharacterHistory = true },
                                            onExportConversation = {
                                                val sid = activeSessionId
                                                if (sid != null) {
                                                    exportDialogTarget = PendingChatExport.CharacterSession(
                                                        characterId = activeCharacter.id,
                                                        characterName = activeCharacter.name,
                                                        sessionId = sid,
                                                        title = activeSession?.title ?: "Main Chat"
                                                    )
                                                } else {
                                                    showTopToast("No saved conversation to export.")
                                                }
                                            },
                                            onNewChatThread = {
                                                vm.createNewCharacterSession(activeCharacter.id)
                                                showTopToast("New chat thread started")
                                            },
                                            onDraftChange = vm::setCharacterChatDraft,
                                            onBackendChange = vm::setChatBackend,
                                            onUpdateTemperature = { temp ->
                                                vm.updateCharacterTemperature(activeCharacter.id, temp)
                                                showTopToast(tempUpdatedMsg)
                                            },
                                            onSaveMemory = { note ->
                                                vm.updateActiveSessionMemory(note)
                                                showTopToast(memorySavedMsg)
                                            },
                                            onSavePersona = { name, desc ->
                                                vm.setUserPersona(name, desc)
                                                showTopToast(personaSavedMsg)
                                            },
                                            onSend = { vm.sendCharacterMessage() },
                                            onStop = vm::stopCharacterChat,
                                            onRegenerateLast = vm::regenerateLastCharacterReply,
                                            onContinueLast = vm::continueCharacterReply,
                                            onCycleAlternative = vm::cycleCharacterAlternative,
                                            onTogglePin = { msg ->
                                                val wasPinned = msg.isPinned
                                                vm.togglePinCharacterMessage(msg)
                                                showTopToast(if (wasPinned) unpinnedMsg else pinnedMsg)
                                            },
                                            onRewindTo = { msg ->
                                                vm.rewindCharacterChatToMessage(msg) {
                                                    showTopToast(rewoundMsg)
                                                }
                                            },
                                            onBranchFrom = { msg ->
                                                vm.branchCharacterChatFromMessage(msg) {
                                                    showTopToast(branchedMsg)
                                                }
                                            },
                                            onResetChat = { vm.resetCharacterChat(activeCharacter.id) },
                                            onEditCard = {
                                                editingCard = activeCharacter
                                                showCardEditor = true
                                            },
                                            onEditMessage = vm::editCharacterMessage,
                                            onDeleteMessage = vm::deleteCharacterMessage,
                                            onPickModel = { modelPicker.launch(arrayOf("*/*")) },
                                            onCopyMessage = {
                                                showTopToast(copiedMsg)
                                            },
                                            onToggleThinking = { enabled ->
                                                vm.updateTuning { it.copy(enableThinking = enabled) }
                                                showTopToast(if (enabled) "Thinking enabled" else "Thinking disabled")
                                            },
                                            chatFontSizeSp = chatFontSizeSp,
                                            onUpdateContextShift = { enabled, keepGreeting, discardPct ->
                                                vm.updateTuning {
                                                    it.copy(
                                                        smartContextTrim = enabled,
                                                        contextShiftKeepGreeting = keepGreeting,
                                                        contextShiftDiscardPct = discardPct
                                                    )
                                                }
                                                showTopToast(
                                                    if (enabled) "Context Shift ON ($discardPct%)"
                                                    else "Context Shift OFF"
                                                )
                                            },
                                            onUpdateCharacterRoleplayBoost = { rpSettings ->
                                                vm.updateCharacterRoleplayBoost(
                                                    characterId = activeCharacter.id,
                                                    settings = rpSettings
                                                )
                                                showTopToast(
                                                    if (rpSettings.enabled) "Saved for ${activeCharacter.name} (${rpSettings.style.label})"
                                                    else "Roleplay Boost off for ${activeCharacter.name}"
                                                )
                                            },
                                            onResetCharacterRoleplayBoost = {
                                                vm.resetCharacterRoleplayBoost(activeCharacter.id)
                                                showTopToast("${activeCharacter.name} set to Global Default")
                                            },
                                            onSaveGlobalRoleplayBoost = { rpSettings ->
                                                vm.applyRoleplayBoostSettings(rpSettings)
                                                showTopToast("Global default Roleplay Boost saved")
                                            },
                                            liveMonitorConfig = liveMonitorConfig,
                                            onUpdateLiveMonitorConfig = vm::updateLiveMonitorConfig,
                                            onOpenOtherSettings = { activeLabPage = LabPage.TELEMETRY },
                                            pendingAttachments = characterPendingAttachments,
                                            imageMaxEdgePx = imageMaxEdgePx,
                                            isProcessingAttachment = isProcessingAttachment,
                                            onToggleFileSending = { enabled ->
                                                vm.updateCharacterFileSending(activeCharacter.id, enabled)
                                                showTopToast(
                                                    if (enabled) "File sending ON for ${activeCharacter.name}"
                                                    else "File sending OFF for ${activeCharacter.name}"
                                                )
                                            },
                                            onImageMaxEdgeChange = vm::setImageMaxEdgePx,
                                            onPickImageUri = { uri ->
                                                vm.attachImageToCharacter(uri) { err -> showTopToast(err) }
                                            },
                                            onPickAudioUri = { uri ->
                                                vm.attachAudioToCharacter(uri) { err -> showTopToast(err) }
                                            },
                                            onPickDocumentUri = { uri ->
                                                vm.attachDocumentToCharacter(uri) { err -> showTopToast(err) }
                                            },
                                            onRemovePendingAttachment = vm::removeCharacterPendingAttachment,
                                            onStartCall = { launchCallWithMicCheck(card = activeCharacter) },
                                            onOpenVoiceTuning = {
                                                vm.ensureVoiceTtsReady()
                                                voiceTuningCard = activeCharacter
                                            }
                                        )
                                    } else {
                                        CharactersScreen(
                                            characters = characters,
                                            globalTemperature = tuningConfig.temperature,
                                            userPersonaName = userPersonaName,
                                            generatingCharacterId = generatingCharacterId,
                                            onUpdateUserPersonaName = vm::setUserPersonaName,
                                            onOpenCharacterChat = { card ->
                                                showCharacterHistory = false
                                                vm.openCharacterChat(card.id)
                                            },
                                            onCreateCharacter = {
                                                editingCard = null
                                                showCardEditor = true
                                            },
                                            onEditCharacter = { card ->
                                                editingCard = card
                                                showCardEditor = true
                                            },
                                            onShortenCard = { card ->
                                                vm.resetShortenCardState()
                                                shortenTargetCard = card
                                            },
                                            onImportCharacter = {
                                                showImportChoiceDialog = true
                                            },
                                            onExportJson = { card ->
                                                pendingExportCard = card
                                                exportJsonLauncher.launch(CharacterCardCodec.formatSafeFileName(card.name, "json"))
                                            },
                                            onExportPng = { card ->
                                                pendingExportCard = card
                                                exportPngLauncher.launch(CharacterCardCodec.formatSafeFileName(card.name, "png"))
                                            },
                                            onDeleteCharacter = vm::deleteCharacterCard,
                                            onOpenArena = { activeLabPage = LabPage.ARENA },
                                            onOpenRoofline = { activeLabPage = LabPage.ROOFLINE },
                                            onOpenTelemetry = { activeLabPage = LabPage.TELEMETRY },
                                            onOpenServer = { showServerOverlay = true }
                                        )
                                    }
                                }

                                EdgeTuneDestination.TRANSCRIBE -> {
                                    TranscribeScreen(
                                        state = transcribeState,
                                        engineMode = transcribeEngineMode,
                                        recordMode = transcribeRecordMode,
                                        noiseGateEnabled = transcribeNoiseGate,
                                        maxChunkSec = transcribeMaxChunkSec,
                                        listeningModelPath = listeningModelPath,
                                        isImportingListeningModel = isImportingListeningModel,
                                        modelState = modelState,
                                        onEngineModeChange = vm::setTranscribeEngineMode,
                                        onRecordModeChange = vm::setTranscribeRecordMode,
                                        onNoiseGateChange = vm::setTranscribeNoiseGate,
                                        onMaxChunkSecChange = vm::setTranscribeMaxChunkSec,
                                        onStartRecording = vm::startTranscribing,
                                        onStopRecording = vm::stopTranscribing,
                                        onRetryChunk = vm::retryTranscribeChunk,
                                        onClearTranscript = vm::clearTranscript,
                                        onToggleCleanUp = vm::toggleTranscribeCleanUp,
                                        onPolishWithModel = vm::polishTranscriptWithModel,
                                        hasModelForPolish = (modelState is com.example.model.ModelImportState.Ready) || !listeningModelPath.isNullOrBlank(),
                                        onSendToChat = { transcript ->
                                            val sentImmediately = vm.sendTranscriptToChatAndRespond(transcript)
                                            showAiChatHistory = false
                                            currentTab = EdgeTuneDestination.CHAT
                                            showTopToast(
                                                if (sentImmediately) "Sent and replying in AI Chat"
                                                else "Load a model to reply — placed in draft"
                                            )
                                        },
                                        onCopied = { showTopToast(copiedMsg) },
                                        onImportListeningModel = { uri ->
                                            vm.importListeningModel(uri) { res ->
                                                res.onSuccess { fileName ->
                                                    showTopToast("Listening model ready: $fileName")
                                                }.onFailure { err ->
                                                    showTopToast(err.localizedMessage ?: "Failed to import listening model")
                                                }
                                            }
                                        },
                                        onClearListeningModel = {
                                            vm.clearListeningModel()
                                            showTopToast("Using main chat model")
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Compact non-blocking floating notification pill at the top center
        AnimatedVisibility(
            visible = topToastMessage != null,
            enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 62.dp, start = 16.dp, end = 16.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .clickable {
                        topToastJob?.cancel()
                        topToastMessage = null
                    }
                    .testTag("top_toast_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.inversePrimary
                    )
                    Text(
                        text = topToastMessage.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    if (showCardEditor) {
        CharacterCardEditorDialog(
            initialCard = editingCard,
            globalTemperature = tuningConfig.temperature,
            globalTopP = tuningConfig.topP,
            globalTopK = tuningConfig.topK,
            userPersonaName = userPersonaName,
            maxContextTokens = tuningConfig.maxContextTokens,
            onDismiss = {
                showCardEditor = false
                editingCard = null
            },
            onSave = { existingId, name, avatarUri, keepAvatar, existingAvatarPath, desc, pers, scen, firstMes, mesEx, sys, postHist, notes, tags, temp, topP, topK, enableFileSending ->
                vm.saveCharacterCard(
                    existingId = existingId,
                    name = name,
                    avatarUri = avatarUri,
                    keepExistingAvatar = keepAvatar,
                    existingAvatarPath = existingAvatarPath,
                    description = desc,
                    personality = pers,
                    scenario = scen,
                    firstMes = firstMes,
                    mesExample = mesEx,
                    systemPrompt = sys,
                    postHistoryInstructions = postHist,
                    creatorNotes = notes,
                    tagsCsv = tags,
                    temperatureOverride = temp,
                    topPOverride = topP,
                    topKOverride = topK,
                    enableFileSending = enableFileSending
                ) {
                    showCardEditor = false
                    editingCard = null
                }
            }
        )
    }

    shortenTargetCard?.let { cardToShorten ->
        ShortenCardDialog(
            card = cardToShorten,
            userName = userPersonaName,
            maxContextTokens = tuningConfig.maxContextTokens,
            hasLoadedModel = modelState is ModelImportState.Ready,
            isRunning = shortenCardState.isRunning,
            progressLabel = shortenCardState.progressLabel,
            progressFraction = shortenCardState.progressFraction,
            errorMessage = shortenCardState.errorMessage,
            preview = shortenCardState.preview,
            onStartShorten = { level, includeGreeting ->
                vm.startShortenCard(cardToShorten, level, includeGreeting)
            },
            onCancelRunning = vm::cancelShortenCard,
            onSaveCopy = { preview, openInEditor ->
                vm.saveShortenedCardCopy(preview) { saved ->
                    shortenTargetCard = null
                    showTopToast("Saved ${saved.name} (~${preview.beforeTokens}→~${preview.afterTokens} tok)")
                    if (openInEditor) {
                        editingCard = saved
                        showCardEditor = true
                    }
                }
            },
            onDismiss = {
                vm.resetShortenCardState()
                shortenTargetCard = null
            }
        )
    }

    if (showSearchSmartDialog) {
        SearchSmartSettingsDialog(
            initialSettings = searchSmartSettings,
            maxContextTokens = tuningConfig.maxContextTokens,
            hasLoadedModel = modelState is ModelImportState.Ready,
            onSave = { updated ->
                vm.setSearchSmartSettings(updated)
                showSearchSmartDialog = false
                showTopToast(
                    if (updated.smartCondenseEnabled) {
                        "Search set to ${updated.safeTokenBudget} tok • Condense ON"
                    } else {
                        "Search set to ${updated.safeTokenBudget} tok"
                    }
                )
            },
            onDismiss = { showSearchSmartDialog = false }
        )
    }

    val savedFolderName = remember(characterFolderUri) {
        characterFolderUri?.let { raw ->
            runCatching {
                CharacterFolderScanner.resolveFolderDisplayName(context, android.net.Uri.parse(raw))
            }.getOrNull()
        }
    }

    if (showImportChoiceDialog) {
        ImportCharacterChoiceDialog(
            savedFolderName = savedFolderName,
            onPickSingleFile = {
                showImportChoiceDialog = false
                importCardPicker.launch(arrayOf("image/png", "application/json", "*/*"))
            },
            onOpenSavedFolder = {
                showImportChoiceDialog = false
                showFolderBrowserDialog = true
                vm.rescanCharacterFolder()
            },
            onPickNewFolder = {
                showImportChoiceDialog = false
                importFolderPicker.launch(null)
            },
            onDismiss = { showImportChoiceDialog = false }
        )
    }

    if (showFolderBrowserDialog) {
        val existingNames = remember(characters) {
            characters.map { it.name.trim().lowercase() }.toSet()
        }
        CharacterFolderBrowserDialog(
            folderName = savedFolderName ?: "Card Folder",
            maxContextTokens = tuningConfig.maxContextTokens,
            entries = folderCards,
            existingCharacterNames = existingNames,
            isScanning = isScanningFolder,
            scannedFiles = folderScanProgress.first,
            foundCards = folderScanProgress.second,
            errorMessage = folderScanError,
            importingUri = importingFolderUri,
            onChangeFolder = {
                importFolderPicker.launch(null)
            },
            onRefresh = {
                vm.rescanCharacterFolder(forceRefresh = true)
            },
            onImportEntry = { entry ->
                importingFolderUri = entry.documentUri
                vm.importCharacterFromUri(entry.documentUri) { result ->
                    importingFolderUri = null
                    result.onSuccess { card ->
                        showTopToast("$cardImportedMsg: ${card.name}")
                    }.onFailure { err ->
                        showTopToast(err.localizedMessage ?: "Failed to import card.")
                    }
                }
            },
            onDismiss = { showFolderBrowserDialog = false }
        )
    }

    if (callState.isActive) {
        CallModeScreen(
            state = callState,
            showCaptions = callShowCaptions,
            onToggleCaptions = { vm.setCallShowCaptions(!callShowCaptions) },
            onToggleMute = vm::toggleCallMute,
            onInterrupt = vm::interruptVoiceCall,
            onOpenVoiceTuning = {
                vm.ensureVoiceTtsReady()
                val target = callState.target
                if (target is CallTarget.Character) {
                    val card = characters.firstOrNull { it.id == target.cardId }
                    if (card != null) voiceTuningCard = card else showTempVoiceTuning = true
                } else {
                    showTempVoiceTuning = true
                }
            },
            onEndCall = vm::endVoiceCall
        )
    }

    val tuningCard = voiceTuningCard
    if (tuningCard != null) {
        val latestCard = characters.firstOrNull { it.id == tuningCard.id } ?: tuningCard
        VoiceTuningSheet(
            title = "${latestCard.name}'s Voice",
            isCharacterMode = true,
            initialSettings = CallVoiceSettings.forCharacter(latestCard),
            cleanSystemVoices = callState.cleanSystemVoices,
            neuralPackState = neuralPackState,
            previewingVoiceKey = callState.previewingVoiceKey,
            bargeInEnabled = callBargeInEnabled,
            fillerEnabled = callFillerEnabled,
            onBargeInChange = vm::setCallBargeInEnabled,
            onFillerChange = vm::setCallFillerEnabled,
            onDownloadNeuralPack = { variant -> vm.downloadNeuralVoicePack(variant) },
            onImportNeuralPack = {
                neuralPackPicker.launch(arrayOf("*/*"))
            },
            onCancelNeuralTask = vm::cancelNeuralVoicePackTask,
            onDeleteNeuralPack = {
                vm.deleteNeuralVoicePack()
                showTopToast("Neural voice pack removed")
            },
            onPreview = { settings -> vm.previewCallVoice(settings, latestCard.name) },
            onStopPreview = vm::stopVoicePreview,
            onSave = { settings ->
                vm.saveCharacterCallVoice(latestCard.id, settings)
                showTopToast("Saved voice for ${latestCard.name}")
            },
            onDismiss = { voiceTuningCard = null },
            previewErrorMessage = callState.errorMessage,
            onEnsureTtsReady = vm::ensureVoiceTtsInitialized,
            onDismissPreviewError = vm::clearVoicePreviewError
        )
    }

    if (showTempVoiceTuning) {
        VoiceTuningSheet(
            title = "AI Call Voice (Standard TTS)",
            isCharacterMode = false,
            initialSettings = tempCallVoice,
            cleanSystemVoices = callState.cleanSystemVoices,
            neuralPackState = neuralPackState,
            previewingVoiceKey = callState.previewingVoiceKey,
            bargeInEnabled = callBargeInEnabled,
            fillerEnabled = callFillerEnabled,
            onBargeInChange = vm::setCallBargeInEnabled,
            onFillerChange = vm::setCallFillerEnabled,
            onDownloadNeuralPack = { variant -> vm.downloadNeuralVoicePack(variant) },
            onImportNeuralPack = {
                neuralPackPicker.launch(arrayOf("*/*"))
            },
            onCancelNeuralTask = vm::cancelNeuralVoicePackTask,
            onDeleteNeuralPack = vm::deleteNeuralVoicePack,
            onPreview = { settings -> vm.previewCallVoice(settings, null) },
            onStopPreview = vm::stopVoicePreview,
            onSave = { settings ->
                vm.saveTempCallVoice(settings)
                showTopToast("Standard TTS settings saved")
            },
            onDismiss = { showTempVoiceTuning = false },
            previewErrorMessage = callState.errorMessage,
            onEnsureTtsReady = vm::ensureVoiceTtsInitialized,
            onDismissPreviewError = vm::clearVoicePreviewError
        )
    }

    exportDialogTarget?.let { target ->
        val displayTitle = when (target) {
            is PendingChatExport.AiSession -> target.title
            is PendingChatExport.CharacterSession -> "${target.characterName} • ${target.title}"
        }
        ExportConversationDialog(
            conversationTitle = displayTitle,
            onDismiss = { exportDialogTarget = null },
            onSelectFormat = { format ->
                exportDialogTarget = null
                pendingChatExport = target to format
                val suggestedName = when (target) {
                    is PendingChatExport.AiSession -> ChatHistoryExporter.formatExportFileName(
                        primaryName = target.title,
                        sessionTitle = null,
                        format = format
                    )
                    is PendingChatExport.CharacterSession -> ChatHistoryExporter.formatExportFileName(
                        primaryName = target.characterName,
                        sessionTitle = target.title,
                        format = format
                    )
                }
                when (format) {
                    ChatExportFormat.JSONL -> exportChatJsonlLauncher.launch(suggestedName)
                    ChatExportFormat.PLAIN_TEXT -> exportChatTxtLauncher.launch(suggestedName)
                }
            }
        )
    }
}

private sealed interface PendingChatExport {
    data class AiSession(val sessionId: String, val title: String) : PendingChatExport
    data class CharacterSession(
        val characterId: String,
        val characterName: String,
        val sessionId: String,
        val title: String
    ) : PendingChatExport
}
