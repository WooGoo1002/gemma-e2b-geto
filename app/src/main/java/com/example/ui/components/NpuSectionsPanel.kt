package com.example.ui.components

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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.example.engine.NpuProbeReport
import com.example.engine.NpuSectionArtifactStatus
import com.example.model.NpuDispatchSource
import com.example.model.TuningConfig
import com.example.ui.theme.MonoMetricSmall

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NpuSectionsPanel(
    tuningConfig: TuningConfig,
    npuProbe: NpuProbeReport,
    sections: List<NpuSectionArtifactStatus>,
    abiLogs: List<NpuAbiLogEntry>,
    isTestingSections: Boolean,
    onSelectDispatchSource: (NpuDispatchSource) -> Unit,
    onToggleOffloadVisionAudio: () -> Unit,
    onCopyLibsToPrivate: () -> Unit,
    onImportSection: () -> Unit,
    onTestSection: (Gemma4SectionRole) -> Unit,
    onTestAllSections: () -> Unit,
    onCopyAbiLogs: () -> Unit,
    onClearAbiLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Dispatch Library Directory Selector (Bundled APK 2.5.0 vs /data/local/tmp vs App Private)
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Dispatch Library Source (dispatchDir)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    NpuDispatchSource.entries.forEach { source ->
                        FilterChip(
                            selected = tuningConfig.npuDispatchSource == source,
                            onClick = { onSelectDispatchSource(source) },
                            label = { Text(source.label) },
                            modifier = Modifier.testTag("npu_dispatch_source_${source.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = "Active dir: ${npuProbe.activeDispatchDir.ifBlank { "(none)" }}",
                    style = MonoMetricSmall,
                    color = if (npuProbe.activeDispatchHasSo) colorScheme.primary else colorScheme.error
                )
                Text(
                    text = tuningConfig.npuDispatchSource.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onCopyLibsToPrivate,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("npu_copy_private_libs_button")
                    ) {
                        Icon(Icons.Rounded.FolderCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy SOs to Private")
                    }
                    StatusPill(
                        text = if (npuProbe.stagedTmpDispatchFound) "/tmp readable" else if (npuProbe.stagedTmpDirExists) "/tmp SELinux locked" else "no /tmp staged",
                        containerColor = colorScheme.surfaceContainerHighest,
                        contentColor = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 2. Hybrid Multimodal NPU Routing Switch (Vision & Audio -> NPU; Section0/3 -> CPU/GPU)
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Hybrid Vision & Audio NPU Offload",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "Sets visionBackend & audioBackend = Backend.NPU on the loaded .litertlm model (does not inject standalone .tflite files). Section 0/3 stay on CPU/GPU.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = tuningConfig.offloadVisionAudioToNpu,
                    onCheckedChange = { onToggleOffloadVisionAudio() },
                    modifier = Modifier.testTag("npu_offload_multimodal_switch")
                )
            }
        }

        // 3. Gemma 4 mt6897 Standalone Section Scorecard & Test Runner
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Gemma 4 mt6897 Section Pipeline",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Smoke-tests standalone .tflite files (zeroed input) from files/npu_sections & /data/local/tmp/gemma4_mt6897.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onImportSection,
                        enabled = !isTestingSections,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("import_npu_section_button")
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import .tflite")
                    }
                    Button(
                        onClick = onTestAllSections,
                        enabled = !isTestingSections && sections.any { it.role.isNpuTarget && it.readable },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("test_npu_sections_button")
                    ) {
                        if (isTestingSections) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isTestingSections) "Running Sections…" else "Test Staged Sections")
                    }
                }

                HorizontalDivider(color = colorScheme.outlineVariant)

                sections.forEach { sec ->
                    NpuSectionRow(
                        section = sec,
                        isBusy = isTestingSections,
                        onTestSingle = { onTestSection(sec.role) }
                    )
                }
            }
        }

        // 4. Delegate & ABI Compatibility Log
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("npu_abi_log_box")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ABI & Delegate Compatibility Log (${abiLogs.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onCopyAbiLogs,
                            modifier = Modifier.testTag("npu_copy_log_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy NPU ABI log",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = onClearAbiLogs,
                            modifier = Modifier.testTag("npu_clear_log_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Clear NPU ABI log",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (abiLogs.isEmpty()) {
                    Text(
                        text = "No delegate events yet. Probe Linker or test a section to inspect ABI compatibility (2.4.1 vs 2.5.0), Neuron SDK checks, or SELinux access.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                } else {
                    abiLogs.takeLast(8).reversed().forEach { entry ->
                        val logColor = when (entry.severity) {
                            "ERROR" -> colorScheme.error
                            "WARN" -> colorScheme.tertiary
                            "OK" -> colorScheme.primary
                            else -> colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = "[${entry.timestampLabel}] ${entry.tag}: ${entry.message}",
                            style = MonoMetricSmall,
                            color = logColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NpuSectionRow(
    section: NpuSectionArtifactStatus,
    isBusy: Boolean,
    onTestSingle: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.small,
        color = colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("npu_section_row_${section.role.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${section.role.sectionLabel} • ${section.role.componentName}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = "${section.role.targetBackendLabel} • ${section.role.expectedFileName}",
                        style = MonoMetricSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (section.role.isNpuTarget) {
                    FilledTonalButton(
                        onClick = onTestSingle,
                        enabled = section.readable && !isBusy && !section.isTesting,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("test_npu_section_${section.role.name.lowercase()}")
                    ) {
                        Text(if (section.isTesting) "Testing…" else "Test")
                    }
                } else {
                    StatusPill(
                        text = "CPU/GPU",
                        containerColor = colorScheme.surfaceContainerHighest,
                        contentColor = colorScheme.onSurfaceVariant
                    )
                }
            }

            val statusLine = when {
                !section.role.isNpuTarget -> section.role.note
                section.testPassed == true -> {
                    val infStr = section.inferenceMs?.let { "${String.format("%.2f", it)} ms" } ?: "OK"
                    val compStr = section.compileMs?.let { "compile ${it} ms" } ?: ""
                    val accStr = if (section.fullyAccelerated == true) "Full NPU" else "NPU+CPU fallback"
                    "PASS • $infStr • $compStr • $accStr"
                }
                section.readable -> "${section.sourceLabel} • ${MediaTekNpuProbe.formatCompactByteSize(section.sizeBytes)}"
                else -> "${section.sourceLabel} • ${section.role.note}"
            }
            Text(
                text = statusLine,
                style = MonoMetricSmall,
                color = when {
                    section.testPassed == true -> colorScheme.primary
                    section.testPassed == false || section.errorNote != null -> colorScheme.error
                    else -> colorScheme.onSurfaceVariant
                }
            )
            if (section.errorNote != null) {
                Text(
                    text = section.errorNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.error
                )
            }
        }
    }
}
