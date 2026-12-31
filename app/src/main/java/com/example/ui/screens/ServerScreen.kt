package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BackendMode
import com.example.model.LocalServerConfig
import com.example.model.LocalServerState
import com.example.model.ModelImportState
import com.example.model.ServerBindMode
import com.example.model.ServerLogEntry
import com.example.model.TuningConfig
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoMetricMedium
import com.example.ui.theme.MonoMetricSmall
import java.util.Locale

private val QUICK_PORTS = listOf(8080, 8000, 11434, 5001)
private val MODEL_ALIAS_PRESETS = listOf(
    "gemma-4-e2b-it-Q4_K_M.gguf",
    "gemma-4-e2b-it",
    "llama-3-8b-instruct"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerScreen(
    modelState: ModelImportState,
    tuningConfig: TuningConfig,
    serverConfig: LocalServerConfig,
    serverState: LocalServerState,
    onUpdateConfig: ((LocalServerConfig) -> LocalServerConfig) -> Unit,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onClearLogs: () -> Unit,
    onPickModel: () -> Unit,
    onUrlCopied: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val modelReady = modelState is ModelImportState.Ready
    var portDraft by remember(serverConfig.port) { mutableStateOf(serverConfig.port.toString()) }

    val openAiBaseUrl = "${serverState.loopbackBaseUrl}/v1"
    val llamaCppBaseUrl = serverState.loopbackBaseUrl
    val advertisedModel = serverConfig.spoofedModelId.trim()
        .ifEmpty { (modelState as? ModelImportState.Ready)?.fileName ?: "gemma-4-e2b-it-Q4_K_M.gguf" }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 1000.dp)
            .testTag("server_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Screen Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("server_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Local API Host",
                            style = MaterialTheme.typography.headlineSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Optional LAN/loopback OpenAI-style endpoint (experimental llama.cpp spoof)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = if (serverState.isEngineWarm) "WARM ENGINE" else "COLD",
                    containerColor = if (serverState.isEngineWarm) colorScheme.primaryContainer else colorScheme.surfaceContainerHighest,
                    contentColor = if (serverState.isEngineWarm) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant
                )
            }
        }

        // Model Required Warning
        if (!modelReady) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "Import a .litertlm model first",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onErrorContainer
                            )
                            Text(
                                text = "ChatterUI requests will return HTTP 503 until Gemma 4 E2B is loaded.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onErrorContainer
                            )
                        }
                        OutlinedButton(
                            onClick = onPickModel,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("server_pick_model_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Select")
                        }
                    }
                }
            }
        }

        // Hero Status + Start/Stop Card
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (serverState.isRunning) colorScheme.primaryContainer.copy(alpha = 0.42f)
                else colorScheme.surfaceContainerHigh,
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Hub,
                                contentDescription = null,
                                tint = if (serverState.isRunning) colorScheme.primary else colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (serverState.isRunning) {
                                    "HOSTING ON :${serverState.activePort}"
                                } else if (serverState.isStarting) {
                                    "STARTING…"
                                } else {
                                    "SERVER OFFLINE"
                                },
                                style = MonoMetricMedium,
                                color = if (serverState.isRunning) colorScheme.primary else colorScheme.onSurface
                            )
                        }
                        StatusPill(
                            text = if (serverConfig.spoofLlamaCpp) "SPOOF: LLAMA.CPP" else "NATIVE",
                            containerColor = colorScheme.secondaryContainer,
                            contentColor = colorScheme.onSecondaryContainer
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricTile(label = "ACTIVE", value = "${serverState.activeRequests}", modifier = Modifier.weight(1f))
                        MetricTile(label = "TOTAL REQ", value = "${serverState.totalRequests}", modifier = Modifier.weight(1f))
                        MetricTile(
                            label = "DECODE",
                            value = serverState.lastDecodeTps?.let { "${String.format(Locale.US, "%.1f", it)} t/s" } ?: "—",
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            label = "PREFILL",
                            value = serverState.lastPrefillTps?.let { "${String.format(Locale.US, "%.0f", it)} t/s" } ?: "—",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    serverState.lastError?.let { err ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Button(
                        onClick = { if (serverState.isRunning) onStopServer() else onStartServer() },
                        colors = if (serverState.isRunning) {
                            ButtonDefaults.buttonColors(
                                containerColor = colorScheme.error,
                                contentColor = colorScheme.onError
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("server_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (serverState.isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(
                                if (serverState.isRunning) R.string.cd_stop_server else R.string.cd_start_server
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (serverState.isRunning) "Stop Local API Host" else "Start Local API Host"
                        )
                    }
                }
            }
        }

        // ChatterUI Ready URLs & Instructions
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
                    Text(
                        text = "ChatterUI & OpenAI Endpoints",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )

                    CopyableEndpointRow(
                        label = "OpenAI / Chat Completions Base URL",
                        value = openAiBaseUrl,
                        onCopy = {
                            clipboard.setText(AnnotatedString(openAiBaseUrl))
                            onUrlCopied()
                        },
                        testTag = "copy_openai_url"
                    )

                    CopyableEndpointRow(
                        label = "Native llama.cpp (llama-server) Base URL",
                        value = llamaCppBaseUrl,
                        onCopy = {
                            clipboard.setText(AnnotatedString(llamaCppBaseUrl))
                            onUrlCopied()
                        },
                        testTag = "copy_llamacpp_url"
                    )

                    serverState.lanBaseUrl?.takeIf { serverConfig.bindMode == ServerBindMode.ALL_INTERFACES }?.let { lan ->
                        val lanV1 = "$lan/v1"
                        CopyableEndpointRow(
                            label = "Wi-Fi LAN URL (Other Devices)",
                            value = lanV1,
                            onCopy = {
                                clipboard.setText(AnnotatedString(lanV1))
                                onUrlCopied()
                            },
                            testTag = "copy_lan_url"
                        )
                    }

                    CopyableEndpointRow(
                        label = "Model ID / Alias",
                        value = advertisedModel,
                        onCopy = {
                            clipboard.setText(AnnotatedString(advertisedModel))
                            onUrlCopied()
                        },
                        testTag = "copy_model_id"
                    )

                    HorizontalDivider(color = colorScheme.outlineVariant)

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "ChatterUI Connection Recipe",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.primary
                            )
                            Text(
                                text = "1. In ChatterUI -> API -> Remote Mode, pick Chat Completions (OpenAI) and paste $openAiBaseUrl.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "2. Or pick Text Completions / llama.cpp and paste $llamaCppBaseUrl (routes /health, /props, /slots, /tokenize, and /completion are spoofed).",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "3. API Key: enter llamacpp (or anything when blank below). Enable Streaming — SSE sends : ping heartbeats during model warmup so React Native won't time out.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "4. Tap Fetch Models or set Model = $advertisedModel (Accept Any Model ID is ON by default).",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Server & Spoof Config Card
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
                    Text(
                        text = "Host & Spoof Settings",
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.onSurface
                    )

                    // Backend Selection
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Inference Backend",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BackendMode.entries.forEach { mode ->
                                val label = when (mode) {
                                    BackendMode.CPU -> "CPU ${tuningConfig.cpuThreads}T"
                                    BackendMode.GPU -> "GPU Mali OpenCL"
                                    BackendMode.HYBRID -> "Hybrid (GPU Pre -> CPU)"
                                    BackendMode.NPU -> "NPU 780 (MT6897)"
                                }
                                FilterChip(
                                    selected = serverConfig.backendMode == mode,
                                    onClick = { onUpdateConfig { it.copy(backendMode = mode) } },
                                    leadingIcon = if (serverConfig.backendMode == mode) {
                                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("server_backend_${mode.name.lowercase()}")
                                )
                            }
                        }
                        if (serverConfig.backendMode == BackendMode.HYBRID) {
                            Text(
                                text = "Hybrid keeps the tuned ${tuningConfig.cpuThreads}T big-core CPU engine warm for instant back-to-back replies (LiteRT-LM 0.21.0 cannot share a live GPU->CPU KV cache). Arena still benchmarks the full split.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.primary
                            )
                        } else if (serverConfig.backendMode == BackendMode.NPU) {
                            Text(
                                text = "NPU 780 dispatches through libLiteRtDispatch_MediaTek.so. Requires an MT6897 NeuroPilot AOT .litertlm bundle (or CompilerPlugin compatibility).",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.primary
                            )
                        }
                    }

                    // Bind Scope
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Bind Interface" + if (serverState.isRunning) " (restart host to change)" else "",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ServerBindMode.entries.forEach { bind ->
                                FilterChip(
                                    selected = serverConfig.bindMode == bind,
                                    enabled = !serverState.isRunning,
                                    onClick = { onUpdateConfig { it.copy(bindMode = bind) } },
                                    label = { Text(bind.label) },
                                    modifier = Modifier.testTag("server_bind_${bind.name.lowercase()}")
                                )
                            }
                        }
                    }

                    // Port Selection
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Listen Port" + if (serverState.isRunning) " (restart host to change)" else "",
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QUICK_PORTS.forEach { p ->
                                FilterChip(
                                    selected = serverConfig.port == p,
                                    enabled = !serverState.isRunning,
                                    onClick = {
                                        portDraft = p.toString()
                                        onUpdateConfig { it.copy(port = p) }
                                    },
                                    label = { Text(":$p") },
                                    modifier = Modifier.testTag("server_port_$p")
                                )
                            }
                        }
                        OutlinedTextField(
                            value = portDraft,
                            onValueChange = { txt ->
                                val digits = txt.filter { it.isDigit() }.take(5)
                                portDraft = digits
                                val parsed = digits.toIntOrNull()
                                if (parsed != null && parsed in 1024..65535) {
                                    onUpdateConfig { it.copy(port = parsed) }
                                }
                            },
                            enabled = !serverState.isRunning,
                            label = { Text("Custom Port (1024–65535)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("server_port_input")
                        )
                    }

                    // llama.cpp Spoof Switch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Spoof as llama.cpp (llama-server)",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "Emits Server: llama.cpp, /props, /slots, /completion, owned_by: llamacpp & timings JSON",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = serverConfig.spoofLlamaCpp,
                            onCheckedChange = { checked ->
                                onUpdateConfig { it.copy(spoofLlamaCpp = checked) }
                            },
                            modifier = Modifier.testTag("switch_spoof_llamacpp")
                        )
                    }

                    // Accept Any Model Alias Switch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Accept Any Requested Model ID",
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "Routes requests cleanly even if ChatterUI passes an old cached model name",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = serverConfig.acceptAnyModelAlias,
                            onCheckedChange = { checked ->
                                onUpdateConfig { it.copy(acceptAnyModelAlias = checked) }
                            },
                            modifier = Modifier.testTag("switch_accept_any_model")
                        )
                    }

                    // Spoofed Model Name
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = serverConfig.spoofedModelId,
                            onValueChange = { txt -> onUpdateConfig { it.copy(spoofedModelId = txt) } },
                            label = { Text("Advertised Model ID (/v1/models)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("server_model_id_input")
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MODEL_ALIAS_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = serverConfig.spoofedModelId == preset,
                                    onClick = { onUpdateConfig { it.copy(spoofedModelId = preset) } },
                                    label = { Text(preset, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                    }

                    // Optional API Key
                    OutlinedTextField(
                        value = serverConfig.apiKey,
                        onValueChange = { txt -> onUpdateConfig { it.copy(apiKey = txt) } },
                        label = { Text("Optional API Key (blank = accept any)") },
                        placeholder = { Text("Leave blank for zero-friction ChatterUI") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_api_key_input")
                    )
                }
            }
        }

        // Request Log Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Live Endpoint Requests (${serverState.logs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = colorScheme.onSurface
                )
                IconButton(
                    onClick = onClearLogs,
                    enabled = serverState.logs.isNotEmpty(),
                    modifier = Modifier.testTag("clear_server_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ClearAll,
                        contentDescription = "Clear server request logs",
                        tint = colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (serverState.logs.isEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No HTTP traffic recorded yet. Start the host and point ChatterUI at $openAiBaseUrl.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(serverState.logs, key = { it.id }) { log ->
                ServerLogRow(entry = log)
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoMetricMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun CopyableEndpointRow(
    label: String,
    value: String,
    onCopy: () -> Unit,
    testTag: String
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = colorScheme.onSurfaceVariant
                )
                Text(
                    text = value,
                    style = MonoCodeStyle,
                    color = colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onCopy,
                modifier = Modifier.testTag(testTag)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy $label",
                    tint = colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ServerLogRow(entry: ServerLogEntry) {
    val colorScheme = MaterialTheme.colorScheme
    val isOk = entry.statusCode in 200..299
    Surface(
        shape = MaterialTheme.shapes.small,
        color = colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "${entry.timestampLabel}  ${entry.method} ${entry.path}",
                    style = MonoCodeStyle,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(
                text = "${entry.statusCode}",
                containerColor = if (isOk) colorScheme.primaryContainer else colorScheme.errorContainer,
                contentColor = if (isOk) colorScheme.onPrimaryContainer else colorScheme.onErrorContainer
            )
        }
    }
}
