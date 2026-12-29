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
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CheckCircle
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
import com.example.data.local.CharacterCardEntity
import com.example.model.CharacterCardCodec
import com.example.ui.screens.ArenaScreen
import com.example.ui.screens.CharacterCardEditorDialog
import com.example.ui.screens.CharacterChatScreen
import com.example.ui.screens.CharacterHistoryScreen
import com.example.ui.screens.CharactersScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.PlaybookScreen
import com.example.ui.screens.RooflineScreen
import com.example.ui.screens.ServerScreen
import com.example.ui.screens.TelemetryScreen
import com.example.ui.theme.EdgeTuneTheme
import com.example.ui.viewmodel.EdgeTuneViewModel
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
    CHARACTERS(R.string.nav_characters, Icons.Rounded.Style, Icons.Outlined.Style, "nav_characters")
}

enum class LabPage(val title: String) {
    ARENA("Engine Arena"),
    ROOFLINE("Roofline & Tuning"),
    TELEMETRY("Telemetry")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EdgeTuneTheme(dynamicColor = true) {
                EdgeTuneRoot()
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
    var showCharacterHistory by rememberSaveable { mutableStateOf(false) }
    var showCardEditor by remember { mutableStateOf(false) }
    var editingCard by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var pendingExportCard by remember { mutableStateOf<CharacterCardEntity?>(null) }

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
    val chatFontSizeSp by vm.chatFontSizeSp.collectAsStateWithLifecycle()

    val serverConfig by vm.serverConfig.collectAsStateWithLifecycle()
    val serverState by vm.serverState.collectAsStateWithLifecycle()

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
        isChatStreaming || isCharacterChatStreaming || serverState.activeRequests > 0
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

    val inFullScreenCharacterChat = currentTab == EdgeTuneDestination.CHARACTERS &&
        activeCharacter != null &&
        !showServerOverlay &&
        activeLabPage == null
    val hideNavChrome = inFullScreenCharacterChat || showServerOverlay || activeLabPage != null

    // Back handler closes sub-screens/overlays cleanly before returning secondary tabs to Chat
    BackHandler(
        enabled = showServerOverlay || showPlaybookOverlay || activeLabPage != null || showCharacterHistory || inFullScreenCharacterChat || currentTab != EdgeTuneDestination.CHAT
    ) {
        when {
            showServerOverlay -> showServerOverlay = false
            showPlaybookOverlay -> showPlaybookOverlay = false
            activeLabPage != null -> activeLabPage = null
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
                                        onToggleKvClone = {
                                            vm.updateTuning { it.copy(enableKvCloneCheckpoint = !it.enableKvCloneCheckpoint) }
                                        },
                                        onToggleL3TopKGuard = {
                                            vm.updateTuning { it.copy(enableL3TopKGuard = !it.enableL3TopKGuard) }
                                        },
                                        onApplyBandwidthMax = {
                                            vm.applyBandwidthMaxPreset()
                                            showTopToast(context.getString(R.string.bw_max_applied_snackbar))
                                        }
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
                                        isServerRunning = serverState.isRunning,
                                        serverPort = serverState.activePort,
                                        onOpenServer = { showServerOverlay = true }
                                    )
                                }
                            }
                        }
                    } else {
                        Crossfade(targetState = currentTab, label = "tab_transition") { tab ->
                            when (tab) {
                                EdgeTuneDestination.CHAT -> ChatScreen(
                                    modelState = modelState,
                                    tuningConfig = tuningConfig,
                                    messages = chatMessages,
                                    draft = chatDraft,
                                    selectedBackend = chatBackend,
                                    liveTokenStats = chatLiveStats,
                                    isStreaming = isChatStreaming,
                                    isLoadingEngine = chatLoadingEngine,
                                    isEngineWarm = isEngineWarm,
                                    isEnginePreloading = isEnginePreloading,
                                    onDraftChange = vm::setChatDraft,
                                    onBackendChange = vm::setChatBackend,
                                    onSend = vm::sendChatMessage,
                                    onStop = vm::stopChat,
                                    onNewChat = vm::startNewChat,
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
                                    onFontSizeChange = { sp ->
                                        vm.setChatFontSizeSp(sp)
                                        showTopToast("Text size set to ${sp}sp")
                                    },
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
                                    onOpenServer = { showServerOverlay = true }
                                )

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
                                            onFontSizeChange = { sp ->
                                                vm.setChatFontSizeSp(sp)
                                                showTopToast("Text size set to ${sp}sp")
                                            },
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
                                            onImportCharacter = {
                                                importCardPicker.launch(arrayOf("image/png", "application/json", "*/*"))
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
                .padding(top = 8.dp, start = 16.dp, end = 16.dp)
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
            onDismiss = {
                showCardEditor = false
                editingCard = null
            },
            onSave = { existingId, name, avatarUri, keepAvatar, existingAvatarPath, desc, pers, scen, firstMes, mesEx, sys, postHist, notes, tags, temp, topP, topK ->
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
                    topKOverride = topK
                ) {
                    showCardEditor = false
                    editingCard = null
                }
            }
        )
    }
}
