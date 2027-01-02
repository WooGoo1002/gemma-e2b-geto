package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.BenchmarkRun
import com.example.model.AppColorTheme
import com.example.model.AppThemeMode
import com.example.model.BackendMode
import com.example.model.HardwareSnapshot
import com.example.model.LiveMonitorConfig
import com.example.model.RoleplayBoostSettings
import com.example.model.RoleplayBoostStyle
import com.example.model.SearchSmartSettings
import com.example.model.TuningConfig
import com.example.ui.components.LiveMonitorToggleChips
import com.example.ui.components.RoleplayBoostDialog
import com.example.ui.components.SearchSmartSettingsDialog
import com.example.ui.components.StatusPill
import com.example.ui.components.backendAccent
import com.example.ui.components.backendContainer
import com.example.ui.components.backendOnContainer
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import com.example.ui.viewmodel.HistoryFilter
import com.example.util.StorageBreakdown
import com.example.util.StorageCleanupManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SETTINGS_FONT_PRESETS = listOf(13, 15, 16, 18, 20, 22)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TelemetryScreen(
    hardware: HardwareSnapshot,
    runs: List<BenchmarkRun>,
    activeFilter: HistoryFilter,
    onFilterChange: (HistoryFilter) -> Unit,
    onRefreshTelemetry: () -> Unit,
    onDeleteRun: (Long) -> Unit,
    onClearAllRuns: () -> Unit,
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    colorTheme: AppColorTheme = AppColorTheme.DYNAMIC,
    onThemeModeChange: (AppThemeMode) -> Unit = {},
    onColorThemeChange: (AppColorTheme) -> Unit = {},
    chatFontSizeSp: Int = 16,
    onChatFontSizeChange: (Int) -> Unit = {},
    tuningConfig: TuningConfig = TuningConfig(),
    onSaveGlobalRoleplayBoost: (RoleplayBoostSettings) -> Unit = {},
    searchSmartSettings: SearchSmartSettings = SearchSmartSettings(),
    hasLoadedModel: Boolean = false,
    onSaveSearchSmartSettings: (SearchSmartSettings) -> Unit = {},
    liveMonitorConfig: LiveMonitorConfig = LiveMonitorConfig(),
    onUpdateLiveMonitorConfig: ((LiveMonitorConfig) -> LiveMonitorConfig) -> Unit = {},
    isServerRunning: Boolean = false,
    serverPort: Int = 8080,
    onOpenServer: () -> Unit = {},
    storageBreakdown: StorageBreakdown = StorageBreakdown(),
    isCleaningStorage: Boolean = false,
    onRefreshStorage: () -> Unit = {},
    onCleanHeavyStorage: () -> Unit = {},
    onClearListeningModels: () -> Unit = {},
    onClearAttachments: () -> Unit = {},
    onClearAllModels: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    var confirmClearAll by remember { mutableStateOf(false) }
    var confirmDeleteModels by remember { mutableStateOf(false) }
    var showGlobalRpBoostDialog by remember { mutableStateOf(false) }
    var showSearchSmartDialog by remember { mutableStateOf(false) }

    val filteredRuns = remember(runs, activeFilter) {
        when (activeFilter) {
            HistoryFilter.ALL -> runs
            HistoryFilter.CPU -> runs.filter { it.backendMode == "CPU" }
            HistoryFilter.GPU -> runs.filter { it.backendMode == "GPU" }
            HistoryFilter.HYBRID -> runs.filter { it.backendMode == "HYBRID" }
            HistoryFilter.NPU -> runs.filter { it.backendMode == "NPU" }
            HistoryFilter.RECORDS -> runs.filter { it.beatsCpuRecord || it.beatsGpuRecord }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 1000.dp)
            .testTag("settings_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Other Settings & Info",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "${hardware.deviceName} • ${hardware.androidRelease}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefreshTelemetry,
                    modifier = Modifier.testTag("refresh_telemetry_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_telemetry),
                        tint = colorScheme.primary
                    )
                }
            }
        }

        // App Storage & Multi-GB Cache Cleanup Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("storage_cleanup_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
                                imageVector = Icons.Rounded.Storage,
                                contentDescription = null,
                                tint = colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.storage_cleanup_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface
                                )
                                Text(
                                    text = "Total User Data: ${StorageCleanupManager.formatBytes(storageBreakdown.totalBytes)}",
                                    style = MonoMetricSmall,
                                    color = if (storageBreakdown.reclaimableSafeBytes >= 500L * 1024L * 1024L) {
                                        colorScheme.error
                                    } else {
                                        colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                        StatusPill(
                            text = if (storageBreakdown.reclaimableSafeBytes > 0L) {
                                "${StorageCleanupManager.formatBytes(storageBreakdown.reclaimableSafeBytes)} junk"
                            } else {
                                "Clean"
                            },
                            containerColor = if (storageBreakdown.reclaimableSafeBytes >= 256L * 1024L * 1024L) {
                                colorScheme.errorContainer
                            } else {
                                colorScheme.secondaryContainer
                            },
                            contentColor = if (storageBreakdown.reclaimableSafeBytes >= 256L * 1024L * 1024L) {
                                colorScheme.onErrorContainer
                            } else {
                                colorScheme.onSecondaryContainer
                            }
                        )
                        IconButton(
                            onClick = onRefreshStorage,
                            modifier = Modifier.testTag("refresh_storage_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_refresh_storage),
                                tint = colorScheme.primary
                            )
                        }
                    }

                    Text(
                        text = "Android counts compiled LiteRT-LM caches (noBackupFilesDir) and NPU sections inside App User Data instead of System Cache. Cleaning keeps your active chat model, chats, and character cards safe.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )

                    if (isCleaningStorage) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ProbeMetricRow(
                                label = "Compiled Engine Caches (${storageBreakdown.engineCacheFolderCount} folders)",
                                value = StorageCleanupManager.formatBytes(storageBreakdown.engineCacheBytes)
                            )
                            ProbeMetricRow(
                                label = "NPU Sections, Dispatch & Logs",
                                value = StorageCleanupManager.formatBytes(storageBreakdown.npuArtifactsBytes)
                            )
                            ProbeMetricRow(
                                label = "Stale .part, Duplicate Models & Temp",
                                value = StorageCleanupManager.formatBytes(storageBreakdown.orphanAndTempBytes)
                            )
                            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.4f))
                            ProbeMetricRow(
                                label = "Active Main Model (${storageBreakdown.mainModelCount})",
                                value = StorageCleanupManager.formatBytes(storageBreakdown.mainModelBytes)
                            )
                            ProbeMetricRow(
                                label = "Listening ASR Model (${storageBreakdown.listeningModelCount})",
                                value = StorageCleanupManager.formatBytes(storageBreakdown.listeningModelsBytes)
                            )
                            ProbeMetricRow(
                                label = "Voice Packs, Media & Chat DB",
                                value = StorageCleanupManager.formatBytes(
                                    storageBreakdown.neuralTtsBytes +
                                        storageBreakdown.attachmentsAndAvatarsBytes +
                                        storageBreakdown.databaseBytes
                                )
                            )
                        }
                    }

                    Button(
                        onClick = onCleanHeavyStorage,
                        enabled = !isCleaningStorage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clean_heavy_junk_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CleaningServices,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${stringResource(R.string.btn_clean_storage_junk)} (${StorageCleanupManager.formatBytes(storageBreakdown.reclaimableSafeBytes)})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (storageBreakdown.listeningModelsBytes > 0L) {
                            OutlinedButton(
                                onClick = onClearListeningModels,
                                enabled = !isCleaningStorage,
                                modifier = Modifier.testTag("clear_listening_storage_button")
                            ) {
                                Text(
                                    text = "${stringResource(R.string.btn_clear_listening_models)} (${StorageCleanupManager.formatBytes(storageBreakdown.listeningModelsBytes)})"
                                )
                            }
                        }
                        if (storageBreakdown.attachmentsAndAvatarsBytes > 0L) {
                            OutlinedButton(
                                onClick = onClearAttachments,
                                enabled = !isCleaningStorage,
                                modifier = Modifier.testTag("clear_attachments_storage_button")
                            ) {
                                Text(
                                    text = "${stringResource(R.string.btn_clear_attachments)} (${StorageCleanupManager.formatBytes(storageBreakdown.attachmentsAndAvatarsBytes)})"
                                )
                            }
                        }
                        if (storageBreakdown.mainModelBytes > 0L || storageBreakdown.listeningModelsBytes > 0L) {
                            OutlinedButton(
                                onClick = { confirmDeleteModels = true },
                                enabled = !isCleaningStorage,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colorScheme.error),
                                modifier = Modifier.testTag("delete_all_models_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteForever,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.btn_delete_all_models))
                            }
                        }
                    }
                }
            }
        }

        // Appearance & Material 3 Color Theme Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Appearance & Theme",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "${colorTheme.label} • ${themeMode.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppColorTheme.entries.forEach { option ->
                            val selected = colorTheme == option
                            val swatchColor = Color(
                                if (effectiveDark) option.previewDarkHex else option.previewLightHex
                            )
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = if (selected) colorScheme.primaryContainer.copy(alpha = 0.55f) else colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) colorScheme.primary else colorScheme.outlineVariant.copy(alpha = 0.5f)
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { onColorThemeChange(option) }
                                    .testTag("color_theme_${option.name.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(swatchColor)
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Selected theme",
                                                tint = if (effectiveDark) Color.Black else Color.White,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = colorTheme.tagline,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Chat Text Size Card (moved from chat menus)
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FormatSize,
                                contentDescription = null,
                                tint = colorScheme.primary
                            )
                            Text(
                                text = "Chat Text Size",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "${chatFontSizeSp}sp",
                            style = MonoMetricMedium,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.primary,
                            modifier = Modifier.testTag("settings_font_size_label")
                        )
                    }

                    Slider(
                        value = chatFontSizeSp.toFloat(),
                        onValueChange = { onChatFontSizeChange(it.toInt().coerceIn(12, 24)) },
                        valueRange = 12f..24f,
                        steps = 11,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_font_size_slider")
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SETTINGS_FONT_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = chatFontSizeSp == preset,
                                onClick = { onChatFontSizeChange(preset) },
                                label = { Text("${preset}sp") },
                                modifier = Modifier.testTag("settings_font_preset_$preset")
                            )
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Preview: Applies across Agnite Chat and all Character Card conversations.",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = chatFontSizeSp.sp,
                                lineHeight = (chatFontSizeSp * 1.42f).sp
                            ),
                            color = colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        // Global Roleplay Boost Default Entry
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (tuningConfig.rpBoostEnabled) colorScheme.secondaryContainer.copy(alpha = 0.65f) else colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable { showGlobalRpBoostDialog = true }
                    .testTag("settings_global_rp_boost_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (tuningConfig.rpBoostEnabled) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                text = "Roleplay Boost Default",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = if (tuningConfig.rpBoostEnabled) {
                                    "On • ${tuningConfig.rpBoostStyle.label} (cards can override)"
                                } else {
                                    "Off • Cards can enable individually"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = if (tuningConfig.rpBoostEnabled) "ON" else "OFF",
                            containerColor = if (tuningConfig.rpBoostEnabled) colorScheme.primary else colorScheme.surfaceContainerHighest,
                            contentColor = if (tuningConfig.rpBoostEnabled) colorScheme.onPrimary else colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Configure global Roleplay Boost default",
                            tint = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Search & Smart Token Budget / Model-Condensing Entry
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (searchSmartSettings.smartCondenseEnabled) {
                    colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    colorScheme.surfaceContainerHigh
                },
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable { showSearchSmartDialog = true }
                    .testTag("settings_search_smart_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = if (searchSmartSettings.smartCondenseEnabled) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                text = "Search & Smart",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = buildString {
                                    append("${searchSmartSettings.safeTokenBudget} tok")
                                    if (searchSmartSettings.smartCondenseEnabled) append(" • Condense ON")
                                    if (searchSmartSettings.deepPageFetchEnabled) append(" • Deep fetch")
                                    if (searchSmartSettings.readerFallbackEnabled) append(" • Reader")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = if (searchSmartSettings.smartCondenseEnabled) "SMART" else "${searchSmartSettings.safeTokenBudget}t",
                            containerColor = if (searchSmartSettings.smartCondenseEnabled) colorScheme.primary else colorScheme.surfaceContainerHighest,
                            contentColor = if (searchSmartSettings.smartCondenseEnabled) colorScheme.onPrimary else colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Configure Search and Smart settings",
                            tint = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Live Monitor Display customization card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_live_monitor_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = if (liveMonitorConfig.visible) colorScheme.primary else colorScheme.onSurfaceVariant
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.live_monitor_settings_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface
                                )
                                Text(
                                    text = if (liveMonitorConfig.visible) {
                                        "Choose which live stats appear in Chat & Arena"
                                    } else {
                                        "Hidden in Chat & Arena"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = liveMonitorConfig.visible,
                            onCheckedChange = { checked ->
                                onUpdateLiveMonitorConfig { it.copy(visible = checked) }
                            },
                            modifier = Modifier.testTag("settings_live_monitor_visible_switch")
                        )
                    }
                    LiveMonitorToggleChips(
                        config = liveMonitorConfig,
                        onUpdate = onUpdateLiveMonitorConfig
                    )
                }
            }
        }

        // Local API Host utility entry
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (isServerRunning) colorScheme.primaryContainer.copy(alpha = 0.55f) else colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onOpenServer)
                    .testTag("open_server_utility_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = if (isServerRunning) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                text = "Local API Host",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = if (isServerRunning) "Running on port :$serverPort • Tap to manage" else "Optional OpenAI / llama.cpp endpoint server",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = if (isServerRunning) "LIVE :$serverPort" else "OFFLINE",
                            containerColor = if (isServerRunning) colorScheme.primary else colorScheme.surfaceContainerHighest,
                            contentColor = if (isServerRunning) colorScheme.onPrimary else colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Open Local API Host",
                            tint = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Live SoC & Runtime Probe Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Live Silicon Probe",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface
                            )
                        }
                        StatusPill(
                            text = if (hardware.isPocoX6ProMatch) "TARGET SOC" else "HOST DEVICE",
                            containerColor = colorScheme.primaryContainer,
                            contentColor = colorScheme.onPrimaryContainer
                        )
                    }

                    ProbeMetricRow("SoC / Board", "${hardware.socModel} (${hardware.hardwareBoard})")
                    ProbeMetricRow("OpenCL GPU", if (hardware.hasOpenCl) "Available (${hardware.openClSource})" else "Not detected")
                    ProbeMetricRow("Vulkan", hardware.vulkanLabel)
                    ProbeMetricRow("MediaTek APU 780", hardware.npuLabel)

                    val usedRamMb = (hardware.totalRamMb - hardware.availableRamMb).coerceAtLeast(0L)
                    val ramFraction = if (hardware.totalRamMb > 0L) {
                        (usedRamMb.toFloat() / hardware.totalRamMb.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("System RAM Used", style = MaterialTheme.typography.labelLarge, color = colorScheme.onSurface)
                            Text(
                                "${usedRamMb / 1024} / ${hardware.totalRamMb / 1024} GB (${hardware.availableRamMb} MB free)",
                                style = MonoMetricSmall,
                                color = if (hardware.isLowMemory) colorScheme.error else colorScheme.onSurfaceVariant
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ramFraction },
                            modifier = Modifier.fillMaxWidth(),
                            color = if (hardware.isLowMemory) colorScheme.error else colorScheme.primary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Thermostat,
                                contentDescription = null,
                                tint = if (hardware.thermalStatusCode >= 2) colorScheme.error else colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Thermal: ${hardware.thermalStatusLabel}",
                                style = MaterialTheme.typography.labelLarge,
                                color = colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "${String.format(Locale.US, "%.1f", hardware.batteryTempC)} °C",
                            style = MonoMetricMedium,
                            color = colorScheme.onSurface
                        )
                    }

                    if (hardware.cores.isNotEmpty()) {
                        Text(
                            text = "CPU Cluster Clocks (${hardware.totalCores} cores)",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSurface
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            hardware.cores.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { core ->
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = colorScheme.surfaceContainer,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "C${core.coreIndex} ${core.clusterLabel}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = if (core.currentMhz > 0) "${core.currentMhz} MHz" else "n/a",
                                                    style = MonoMetricSmall,
                                                    color = colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Measured Benchmark History Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Measured Runs (${runs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onSurface
                )
                if (runs.isNotEmpty()) {
                    TextButton(
                        onClick = { confirmClearAll = true },
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HistoryFilter.entries) { filter ->
                    FilterChip(
                        selected = activeFilter == filter,
                        onClick = { onFilterChange(filter) },
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                    )
                }
            }
        }

        if (filteredRuns.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Assessment,
                                contentDescription = null,
                                tint = colorScheme.primary,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.empty_history_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.empty_history_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredRuns, key = { it.id }) { run ->
                RunHistoryCard(run = run, onDelete = { onDeleteRun(run.id) })
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }

    if (showGlobalRpBoostDialog) {
        RoleplayBoostDialog(
            tuningConfig = tuningConfig,
            characterName = null,
            isCustomForCard = false,
            onDismiss = { showGlobalRpBoostDialog = false },
            onSave = onSaveGlobalRoleplayBoost
        )
    }

    if (showSearchSmartDialog) {
        SearchSmartSettingsDialog(
            initialSettings = searchSmartSettings,
            maxContextTokens = tuningConfig.maxContextTokens,
            hasLoadedModel = hasLoadedModel,
            onSave = { updated ->
                onSaveSearchSmartSettings(updated)
                showSearchSmartDialog = false
            },
            onDismiss = { showSearchSmartDialog = false }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Clear all benchmark logs?") },
            text = { Text("This deletes all locally stored measured runs from this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAllRuns()
                        confirmClearAll = false
                    }
                ) {
                    Text(stringResource(R.string.btn_delete), color = colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    if (confirmDeleteModels) {
        AlertDialog(
            onDismissRequest = { confirmDeleteModels = false },
            title = { Text("Delete all local models?") },
            text = {
                Text(
                    "This removes all imported .litertlm chat and listening models plus compiled caches from app storage. Your chat transcripts and character cards stay saved, and you can re-import a model anytime."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAllModels()
                        confirmDeleteModels = false
                    }
                ) {
                    Text(stringResource(R.string.btn_delete), color = colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteModels = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@Composable
private fun ProbeMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MonoMetricSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RunHistoryCard(
    run: BenchmarkRun,
    onDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val mode = runCatching { BackendMode.valueOf(run.backendMode) }.getOrDefault(BackendMode.CPU)
    val accent = backendAccent(mode, colorScheme)
    val dateStr = remember(run.timestampMs) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(run.timestampMs))
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold
                    )
                    if (run.beatsCpuRecord || run.beatsGpuRecord) {
                        StatusPill(
                            text = "BEATS REC",
                            containerColor = backendContainer(mode, colorScheme),
                            contentColor = backendOnContainer(mode, colorScheme)
                        )
                    }
                    StatusPill(
                        text = if (run.isNativeBenchmark) "NATIVE" else "WALL",
                        containerColor = colorScheme.surfaceContainerHighest,
                        contentColor = colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.cd_delete_run),
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Dec ${String.format(Locale.US, "%.1f", run.decodeTps)} t/s",
                    style = MonoMetricMedium,
                    color = colorScheme.onSurface
                )
                Text(
                    text = "Pre ${String.format(Locale.US, "%.0f", run.prefillTps)} t/s",
                    style = MonoMetricMedium,
                    color = colorScheme.onSurface
                )
                Text(
                    text = "TTFT ${run.ttftMs}ms",
                    style = MonoMetricSmall,
                    color = colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = "${run.cpuThreads}T • ${run.maxContextTokens} ctx • RAM +${run.ramDeltaMb} MB • ${String.format(Locale.US, "%.1f", run.tempStartC)}→${String.format(Locale.US, "%.1f", run.tempEndC)}°C • $dateStr",
                style = MonoMetricSmall,
                color = colorScheme.onSurfaceVariant
            )
        }
    }
}
