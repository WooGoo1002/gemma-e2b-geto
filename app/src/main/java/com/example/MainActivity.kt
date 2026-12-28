package com.example

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.ArenaScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.PlaybookScreen
import com.example.ui.screens.RooflineScreen
import com.example.ui.screens.TelemetryScreen
import com.example.ui.theme.EdgeTuneTheme
import com.example.ui.viewmodel.EdgeTuneViewModel
import kotlinx.coroutines.launch

enum class EdgeTuneDestination(
    val labelRes: Int,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val testTag: String
) {
    CHAT(R.string.nav_chat, Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline, "nav_chat"),
    ARENA(R.string.nav_arena, Icons.Rounded.Speed, Icons.Outlined.Speed, "nav_arena"),
    ROOFLINE(R.string.nav_roofline, Icons.Rounded.ShowChart, Icons.Outlined.ShowChart, "nav_roofline"),
    PLAYBOOK(R.string.nav_scripts, Icons.Rounded.Code, Icons.Outlined.Code, "nav_playbook"),
    TELEMETRY(R.string.nav_telemetry, Icons.Rounded.Assessment, Icons.Outlined.Assessment, "nav_telemetry")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EdgeTuneTheme(dynamicColor = true) {
                EdgeTuneApp()
            }
        }
    }
}

@Composable
private fun EdgeTuneApp(
    vm: EdgeTuneViewModel = viewModel()
) {
    var currentTab by rememberSaveable { mutableStateOf(EdgeTuneDestination.CHAT) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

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
    val modelDiagnostics by vm.modelDiagnostics.collectAsStateWithLifecycle()
    val gpuAutoTuneState by vm.gpuAutoTuneState.collectAsStateWithLifecycle()

    val copiedMsg = stringResource(R.string.copied_snackbar)
    val presetAppliedMsg = stringResource(R.string.preset_applied_snackbar)
    val gpuAppliedMsg = stringResource(R.string.gpu_applied_snackbar)
    val gpuCacheClearedMsg = stringResource(R.string.gpu_cache_cleared_snackbar)

    val view = LocalView.current
    val keepAwake = isRunning || gpuAutoTuneState.isRunning || isChatStreaming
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

    // Zero-permission Android Storage Access Framework document picker
    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importModel(uri)
        }
    }

    // Back handler returns secondary tabs to Chat
    BackHandler(enabled = currentTab != EdgeTuneDestination.CHAT) {
        currentTab = EdgeTuneDestination.CHAT
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        EdgeTuneDestination.entries.forEach { dest ->
                            val selected = currentTab == dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = dest },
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
                if (useNavRail) {
                    NavigationRail {
                        EdgeTuneDestination.entries.forEach { dest ->
                            val selected = currentTab == dest
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = dest },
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
                    Crossfade(targetState = currentTab, label = "tab_transition") { tab ->
                        when (tab) {
                            EdgeTuneDestination.CHAT -> ChatScreen(
                                modelState = modelState,
                                tuningConfig = tuningConfig,
                                messages = chatMessages,
                                draft = chatDraft,
                                selectedBackend = chatBackend,
                                isStreaming = isChatStreaming,
                                isLoadingEngine = chatLoadingEngine,
                                onDraftChange = vm::setChatDraft,
                                onBackendChange = vm::setChatBackend,
                                onSend = vm::sendChatMessage,
                                onStop = vm::stopChat,
                                onNewChat = vm::startNewChat,
                                onPickModel = {
                                    documentPicker.launch(arrayOf("*/*"))
                                },
                                onCopyMessage = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(copiedMsg)
                                    }
                                }
                            )

                            EdgeTuneDestination.ARENA -> ArenaScreen(
                                modelState = modelState,
                                hardware = hardware,
                                bestRecords = bestRecords,
                                tuningConfig = tuningConfig,
                                arenaRunMode = arenaRunMode,
                                promptText = promptText,
                                raceSlots = raceSlots,
                                isRunning = isRunning,
                                onPickModel = {
                                    documentPicker.launch(arrayOf("*/*"))
                                },
                                onRunModeChange = vm::setArenaRunMode,
                                onBackendSelect = { mode ->
                                    vm.updateTuning { it.copy(preferredBackend = mode, presetName = "Custom") }
                                },
                                onPromptChange = vm::setPromptText,
                                onStartRun = vm::startBenchmark,
                                onStopRun = vm::cancelInference,
                                onOpenRoofline = { currentTab = EdgeTuneDestination.ROOFLINE },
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
                                    scope.launch {
                                        snackbarHostState.showSnackbar(gpuAppliedMsg)
                                    }
                                },
                                onClearGpuCache = {
                                    vm.clearGpuShaderCache()
                                    scope.launch {
                                        snackbarHostState.showSnackbar(gpuCacheClearedMsg)
                                    }
                                }
                            )

                            EdgeTuneDestination.ROOFLINE -> RooflineScreen(
                                config = tuningConfig,
                                report = rooflineReport,
                                presets = presets,
                                measuredRuns = allRuns,
                                onUpdateTuning = vm::updateTuning,
                                onApplyPreset = vm::applyPreset,
                                onSavePreset = vm::saveCurrentAsPreset,
                                onApplyAndGoToArena = {
                                    currentTab = EdgeTuneDestination.ARENA
                                    scope.launch {
                                        snackbarHostState.showSnackbar(presetAppliedMsg)
                                    }
                                }
                            )

                            EdgeTuneDestination.PLAYBOOK -> PlaybookScreen(
                                config = tuningConfig,
                                onShowCopiedMessage = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(copiedMsg)
                                    }
                                }
                            )

                            EdgeTuneDestination.TELEMETRY -> TelemetryScreen(
                                hardware = hardware,
                                runs = allRuns,
                                activeFilter = historyFilter,
                                onFilterChange = vm::setHistoryFilter,
                                onRefreshTelemetry = vm::refreshTelemetry,
                                onDeleteRun = vm::deleteRun,
                                onClearAllRuns = vm::clearAllRuns
                            )
                        }
                    }
                }
            }
        }
    }
}
