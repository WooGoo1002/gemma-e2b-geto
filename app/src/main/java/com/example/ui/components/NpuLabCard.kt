package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.Gemma4SectionRole
import com.example.engine.MediaTekNpuProbe
import com.example.engine.NpuAbiLogEntry
import com.example.engine.NpuModelCompat
import com.example.engine.NpuProbeReport
import com.example.engine.NpuSectionArtifactStatus
import com.example.model.BackendMode
import com.example.model.ModelDiagnostics
import com.example.model.NpuDispatchSource
import com.example.model.TuningConfig
import com.example.ui.theme.MonoMetricSmall

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NpuLabCard(
    modelReady: Boolean,
    diagnostics: ModelDiagnostics?,
    tuningConfig: TuningConfig,
    npuProbe: NpuProbeReport,
    npuCacheSizeMb: Double,
    isRunning: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onProbeLinker: () -> Unit,
    onRefreshProbe: () -> Unit,
    onDismissCrashBanner: () -> Unit,
    onApplyNpuBackend: () -> Unit,
    onRunNpuTest: () -> Unit,
    onClearNpuCache: () -> Unit,
    npuSections: List<NpuSectionArtifactStatus> = emptyList(),
    abiLogs: List<NpuAbiLogEntry> = emptyList(),
    isTestingSections: Boolean = false,
    onSelectDispatchSource: (NpuDispatchSource) -> Unit = {},
    onToggleOffloadVisionAudio: () -> Unit = {},
    onCopyLibsToPrivate: () -> Unit = {},
    onImportSection: () -> Unit = {},
    onTestSection: (Gemma4SectionRole) -> Unit = {},
    onTestAllSections: () -> Unit = {},
    onCopyAbiLogs: () -> Unit = {},
    onClearAbiLogs: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val accent = backendAccent(BackendMode.NPU, colorScheme)
    val badgeBg = backendContainer(BackendMode.NPU, colorScheme)
    val badgeFg = backendOnContainer(BackendMode.NPU, colorScheme)
    val compatReport = MediaTekNpuProbe.classifyModelCompatibility(diagnostics, npuProbe.deviceSoc)
    val isNpuSelected = tuningConfig.preferredBackend == BackendMode.NPU

    val headerSubtitle = when {
        npuProbe.previousCrashStep != null -> "Crash trapped in last NPU call • Tap to inspect"
        npuProbe.linkerProbeRan -> if (npuProbe.linkerProbePassed) "Linker OK • Dispatch & Adapter ready" else "Linker incomplete • Inspect runtime"
        npuProbe.readyForDispatch -> "Dispatch + NeuroPilot detected (${npuProbe.deviceSoc})"
        npuProbe.bundledDispatchFound -> "Dispatch bundled • System Neuron lib missing"
        else -> "MediaTek NPU 780 diagnostics • Tap to expand"
    }

    val statusPillText = when {
        npuProbe.previousCrashStep != null -> "CRASH LOG"
        compatReport.compat == NpuModelCompat.MEDIATEK_MATCH -> "AOT READY"
        npuProbe.linkerProbeRan && npuProbe.linkerProbePassed -> "LINKER OK"
        npuProbe.readyForDispatch -> "RUNTIME OK"
        else -> "PROBE"
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Collapsible Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("npu_lab_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Hub,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "MediaTek NPU 780 Lab (MT6897)",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = headerSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (npuProbe.previousCrashStep != null) colorScheme.error else colorScheme.onSurfaceVariant,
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
                        text = statusPillText,
                        containerColor = if (npuProbe.previousCrashStep != null) colorScheme.errorContainer else badgeBg,
                        contentColor = if (npuProbe.previousCrashStep != null) colorScheme.onErrorContainer else badgeFg
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse NPU lab" else "Expand NPU lab",
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Crash breadcrumb banner if previous NPU attempt died in native SIGABRT
                    val crashStep = npuProbe.previousCrashStep
                    if (crashStep != null) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("npu_crash_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "Previous NPU call aborted in native code",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = colorScheme.onErrorContainer
                                    )
                                    Text(
                                        text = crashStep,
                                        style = MonoMetricSmall,
                                        color = colorScheme.onErrorContainer
                                    )
                                    Text(
                                        text = "If caused by an uncompiled generic .litertlm or Android 16 SPHAL namespace block, try 'Probe Linker' first or import an MT6897 AOT .litertlm bundle.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onErrorContainer
                                    )
                                }
                                IconButton(onClick = onDismissCrashBanner) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss crash notice",
                                        tint = colorScheme.onErrorContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Model NPU Metadata Compatibility Card
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = when (compatReport.compat) {
                            NpuModelCompat.MEDIATEK_MATCH -> badgeBg.copy(alpha = 0.45f)
                            NpuModelCompat.MEDIATEK_SOC_MISMATCH, NpuModelCompat.OTHER_NPU_VENDOR -> colorScheme.errorContainer.copy(alpha = 0.55f)
                            else -> colorScheme.surfaceContainer
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Loaded Model Bytecode Check",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colorScheme.onSurface
                                )
                                StatusPill(
                                    text = compatReport.compat.label,
                                    containerColor = colorScheme.surfaceContainerHighest,
                                    contentColor = colorScheme.onSurface
                                )
                            }
                            Text(
                                text = compatReport.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = compatReport.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                            if (diagnostics != null) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    StatusPill(
                                        text = "Brand: ${diagnostics.npuBrand}",
                                        containerColor = colorScheme.surfaceContainerHighest,
                                        contentColor = colorScheme.onSurfaceVariant
                                    )
                                    if (diagnostics.socName.isNotBlank()) {
                                        StatusPill(
                                            text = "SoC: ${diagnostics.socName}",
                                            containerColor = colorScheme.surfaceContainerHighest,
                                            contentColor = colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (diagnostics.supportedTextBackends.isNotEmpty()) {
                                        StatusPill(
                                            text = diagnostics.supportedTextBackends.joinToString("/"),
                                            containerColor = colorScheme.surfaceContainerHighest,
                                            contentColor = colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bundled & System NeuroPilot Runtime Matrix
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Runtime Libraries (Cache ${String.format("%.1f", npuCacheSizeMb)} MB)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colorScheme.onSurface
                                )
                                Text(
                                    text = "SoC ${npuProbe.deviceSoc}",
                                    style = MonoMetricSmall,
                                    color = accent
                                )
                            }

                            npuProbe.bundledLibraries.forEach { lib ->
                                NpuLibRow(
                                    label = lib.name,
                                    statusText = if (npuProbe.linkerProbeRan) lib.loadStatus else if (lib.present) {
                                        "Bundled (${MediaTekNpuProbe.formatCompactByteSize(lib.sizeBytes)})"
                                    } else {
                                        "Missing in APK"
                                    },
                                    ok = lib.present && (!npuProbe.linkerProbeRan || lib.loadStatus.startsWith("Loaded"))
                                )
                            }

                            val presentSystemLibs = npuProbe.systemLibraries.filter { it.present }
                            if (presentSystemLibs.isEmpty()) {
                                NpuLibRow(
                                    label = "System NeuroPilot (/system_ext & /vendor)",
                                    statusText = "No adapter .so found",
                                    ok = false
                                )
                            } else {
                                presentSystemLibs.take(5).forEach { lib ->
                                    val status = if (npuProbe.linkerProbeRan && lib.loadStatus != "Not probed") {
                                        lib.loadStatus
                                    } else {
                                        "Found (${MediaTekNpuProbe.formatCompactByteSize(lib.sizeBytes)})"
                                    }
                                    NpuLibRow(
                                        label = lib.name,
                                        statusText = status,
                                        ok = lib.loadStatus.startsWith("Loaded") || !npuProbe.linkerProbeRan
                                    )
                                }
                            }
                        }
                    }

                    if (npuProbe.linkerProbeRan) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("npu_probe_output")
                        ) {
                            Text(
                                text = npuProbe.linkerProbeDetail,
                                style = MonoMetricSmall,
                                color = if (npuProbe.linkerProbePassed) accent else colorScheme.error,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    // Probe & Cache Actions
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = onProbeLinker,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("npu_probe_linker_button")
                        ) {
                            Icon(Icons.Rounded.Science, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Probe Linker")
                        }
                        OutlinedButton(
                            onClick = onRefreshProbe,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("npu_refresh_probe_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Rescan")
                        }
                        OutlinedButton(
                            onClick = onClearNpuCache,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("npu_clear_cache_button")
                        ) {
                            Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear Cache")
                        }
                    }

                    // Select NPU Backend + Direct Execution Test
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onApplyNpuBackend,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("npu_apply_backend_button")
                        ) {
                            Icon(
                                imageVector = if (isNpuSelected) Icons.Rounded.Check else Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isNpuSelected) "NPU Active" else "Use NPU Mode")
                        }
                        Button(
                            onClick = onRunNpuTest,
                            enabled = modelReady && !isRunning,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("npu_run_test_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Run NPU Test")
                        }
                    }

                    NpuSectionsPanel(
                        tuningConfig = tuningConfig,
                        npuProbe = npuProbe,
                        sections = npuSections,
                        abiLogs = abiLogs,
                        isTestingSections = isTestingSections,
                        onSelectDispatchSource = onSelectDispatchSource,
                        onToggleOffloadVisionAudio = onToggleOffloadVisionAudio,
                        onCopyLibsToPrivate = onCopyLibsToPrivate,
                        onImportSection = onImportSection,
                        onTestSection = onTestSection,
                        onTestAllSections = onTestAllSections,
                        onCopyAbiLogs = onCopyAbiLogs,
                        onClearAbiLogs = onClearAbiLogs
                    )
                }
            }
        }
    }
}

@Composable
private fun NpuLibRow(
    label: String,
    statusText: String,
    ok: Boolean
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MonoMetricSmall,
            color = colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = statusText,
            style = MonoMetricSmall,
            color = if (ok) colorScheme.primary else colorScheme.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
