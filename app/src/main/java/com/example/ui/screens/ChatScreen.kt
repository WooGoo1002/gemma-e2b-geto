package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BackendMode
import com.example.model.ChatMessage
import com.example.model.ChatRole
import com.example.model.ModelImportState
import com.example.model.TuningConfig
import com.example.ui.components.StatusPill
import com.example.ui.components.backendAccent
import com.example.ui.components.formatFileSize
import com.example.ui.theme.MonoMetricSmall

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
    isStreaming: Boolean,
    isLoadingEngine: Boolean,
    onDraftChange: (String) -> Unit,
    onBackendChange: (BackendMode) -> Unit,
    onSend: (String?) -> Unit,
    onStop: () -> Unit,
    onNewChat: () -> Unit,
    onPickModel: () -> Unit,
    onCopyMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val modelReady = modelState is ModelImportState.Ready

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 900.dp)
            .imePadding()
    ) {
        // Top Header Bar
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Gemma 4 E2B",
                            style = MaterialTheme.typography.titleLarge,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when (modelState) {
                                is ModelImportState.Ready -> "${modelState.fileName} • ${formatFileSize(modelState.sizeBytes)}"
                                is ModelImportState.Importing -> "Importing ${modelState.fileName}…"
                                is ModelImportState.Error -> "Model load error"
                                ModelImportState.Unloaded -> "No .litertlm model loaded"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                    }
                }

                // Compact Backend Switcher Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    }
                    StatusPill(
                        text = if (selectedBackend == BackendMode.HYBRID) "SWAP/TURN" else "WARM KV",
                        containerColor = colorScheme.surfaceContainerHighest,
                        contentColor = colorScheme.onSurfaceVariant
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
                    Surface(
                        shape = CircleShape,
                        color = colorScheme.primaryContainer,
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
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
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    ChatBubbleItem(
                        message = msg,
                        isLoadingEngine = isLoadingEngine && msg.isStreaming && msg.text.isEmpty(),
                        onCopy = {
                            clipboard.setText(AnnotatedString(msg.text))
                            onCopyMessage()
                        }
                    )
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
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessage,
    isLoadingEngine: Boolean,
    onCopy: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val isUser = message.role == ChatRole.USER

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
                            text = if (isLoadingEngine) "Loading engine weights…" else "Thinking…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = when {
                            isUser -> colorScheme.onPrimaryContainer
                            message.isError -> colorScheme.onErrorContainer
                            else -> colorScheme.onSurface
                        }
                    )
                }
            }
        }

        // Subtle telemetry + copy row under assistant replies
        if (!isUser && !message.isError && message.text.isNotEmpty() && !message.isStreaming) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
            ) {
                val accent = message.backendMode?.let { backendAccent(it, colorScheme) }
                    ?: colorScheme.onSurfaceVariant
                val metrics = buildList {
                    message.backendMode?.let { add(it.shortLabel) }
                    message.decodeTps?.let { add("${String.format("%.1f", it)} t/s") }
                    message.ttftMs?.let { add("${it}ms TTFT") }
                }.joinToString(" • ")

                if (metrics.isNotEmpty()) {
                    Text(
                        text = metrics,
                        style = MonoMetricSmall,
                        color = accent
                    )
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
