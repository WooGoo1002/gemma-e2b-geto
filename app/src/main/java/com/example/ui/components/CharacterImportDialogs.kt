package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.MonoMetricSmall
import com.example.util.CharacterFolderScanner
import com.example.util.FolderCardEntry
import com.example.util.FolderCardSort
import com.example.util.TokenBudgetStatus
import java.text.NumberFormat
import java.util.Locale

@Composable
fun ImportCharacterChoiceDialog(
    savedFolderName: String?,
    onPickSingleFile: () -> Unit,
    onOpenSavedFolder: () -> Unit,
    onPickNewFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Import Character Card",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Import a single file or browse a folder of cards with token counts against your context limit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )

                Surface(
                    onClick = onPickSingleFile,
                    shape = MaterialTheme.shapes.medium,
                    color = colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_choice_single_file")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.primaryContainer,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = null,
                                    tint = colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Pick PNG / JSON File",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "Open system file explorer for a single Tavern or ChatterUI card.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Surface(
                    onClick = {
                        if (savedFolderName != null) onOpenSavedFolder() else onPickNewFolder()
                    },
                    shape = MaterialTheme.shapes.medium,
                    color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_choice_folder")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.secondaryContainer,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (savedFolderName != null) {
                                    "Browse Card Folder"
                                } else {
                                    "Pick Card Folder"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = if (savedFolderName != null) {
                                    "Reopen \"$savedFolderName\" with live token counts."
                                } else {
                                    "Choose a folder of cards to view token counts vs. context cap."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (savedFolderName != null) {
                    TextButton(
                        onClick = onPickNewFolder,
                        modifier = Modifier
                            .align(Alignment.End)
                            .height(48.dp)
                            .testTag("import_choice_pick_new_folder")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Choose a different folder")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CharacterFolderBrowserDialog(
    folderName: String,
    maxContextTokens: Int,
    entries: List<FolderCardEntry>,
    existingCharacterNames: Set<String>,
    isScanning: Boolean,
    scannedFiles: Int,
    foundCards: Int,
    errorMessage: String?,
    importingUri: Uri?,
    onChangeFolder: () -> Unit,
    onRefresh: () -> Unit,
    onImportEntry: (FolderCardEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(FolderCardSort.TOKENS_ASC) }
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }

    val displayed = remember(entries, searchQuery, sortMode) {
        CharacterFolderScanner.filterAndSort(entries, searchQuery, sortMode)
    }
    val okCount = remember(entries) { entries.count { it.status == TokenBudgetStatus.OK } }
    val nearCount = remember(entries) { entries.count { it.status == TokenBudgetStatus.NEAR_CAP } }
    val overCount = remember(entries) { entries.count { it.status == TokenBudgetStatus.OVER_CAP } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colorScheme.surfaceContainerLow,
            tonalElevation = 3.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 680.dp)
                .fillMaxHeight(0.86f)
                .testTag("folder_browser_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = folderName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Context cap: ${numFmt.format(maxContextTokens)} tok • ${entries.size} cards",
                            style = MonoMetricSmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !isScanning,
                        modifier = Modifier.testTag("folder_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Rescan folder"
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("folder_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close folder browser"
                        )
                    }
                }

                // Controls: Search + Change folder
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search cards…") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("folder_search_input")
                    )
                    OutlinedButton(
                        onClick = onChangeFolder,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("folder_change_button")
                    ) {
                        Text("Change")
                    }
                }

                // Sort chips & token budget legend
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FolderCardSort.entries.forEach { mode ->
                        FilterChip(
                            selected = sortMode == mode,
                            onClick = { sortMode = mode },
                            label = { Text(mode.label, maxLines = 1) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("folder_sort_${mode.name.lowercase()}")
                        )
                    }
                    if (entries.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        StatusPill(
                            text = "OK $okCount",
                            containerColor = colorScheme.primaryContainer.copy(alpha = 0.7f),
                            contentColor = colorScheme.onPrimaryContainer
                        )
                        StatusPill(
                            text = "Near $nearCount",
                            containerColor = colorScheme.secondaryContainer,
                            contentColor = colorScheme.onSecondaryContainer
                        )
                        StatusPill(
                            text = "High $overCount",
                            containerColor = colorScheme.errorContainer,
                            contentColor = colorScheme.onErrorContainer
                        )
                    }
                }

                if (isScanning) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "Scanning cards… $scannedFiles files checked, $foundCards valid cards found",
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(top = 4.dp))

                when {
                    errorMessage != null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = colorScheme.error,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                OutlinedButton(
                                    onClick = onChangeFolder,
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Select Folder Again")
                                }
                            }
                        }
                    }

                    !isScanning && displayed.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (entries.isEmpty()) {
                                    "No Tavern / ChatterUI .png or .json cards found in this folder."
                                } else {
                                    "No cards match \"$searchQuery\"."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("folder_cards_list"),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(displayed, key = { it.documentUri.toString() }) { entry ->
                                val alreadyOnShelf = existingCharacterNames.contains(entry.name.trim().lowercase())
                                FolderCardRow(
                                    entry = entry,
                                    alreadyImported = alreadyOnShelf,
                                    isImporting = importingUri == entry.documentUri,
                                    numFmt = numFmt,
                                    onImport = { onImportEntry(entry) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderCardRow(
    entry: FolderCardEntry,
    alreadyImported: Boolean,
    isImporting: Boolean,
    numFmt: NumberFormat,
    onImport: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var thumbnail by remember(entry.documentUri, entry.hasAvatar) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(entry.documentUri, entry.hasAvatar) {
        if (entry.hasAvatar) {
            thumbnail = CharacterFolderScanner.loadThumbnail(context, entry.documentUri)
        }
    }

    val (badgeBg, badgeFg, borderColor) = when (entry.status) {
        TokenBudgetStatus.OK -> Triple(
            colorScheme.primaryContainer.copy(alpha = 0.72f),
            colorScheme.onPrimaryContainer,
            colorScheme.outlineVariant
        )
        TokenBudgetStatus.NEAR_CAP -> Triple(
            colorScheme.secondaryContainer,
            colorScheme.onSecondaryContainer,
            colorScheme.secondary.copy(alpha = 0.45f)
        )
        TokenBudgetStatus.OVER_CAP -> Triple(
            colorScheme.errorContainer,
            colorScheme.onErrorContainer,
            colorScheme.error.copy(alpha = 0.5f)
        )
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isImporting) { onImport() }
            .testTag("folder_card_item_${entry.fileName}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Avatar thumbnail or initials
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "${entry.name} preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val initials = entry.name.trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotEmpty() }
                        .take(2)
                        .joinToString("") { it.first().uppercaseChar().toString() }
                        .ifEmpty { "C" }
                    Text(
                        text = initials,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    StatusPill(
                        text = entry.formatLabel,
                        containerColor = colorScheme.surfaceContainerHighest,
                        contentColor = colorScheme.onSurfaceVariant
                    )
                    if (alreadyImported) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Already in shelf",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                if (entry.descriptionSnippet.isNotBlank()) {
                    Text(
                        text = entry.descriptionSnippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = badgeBg
                    ) {
                        Text(
                            text = "${numFmt.format(entry.totalTokens)} tok • ${entry.percentOfContext}%",
                            style = MonoMetricSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            maxLines = 1
                        )
                    }
                    Text(
                        text = "Def ${numFmt.format(entry.definitionTokens)} + Greet ${numFmt.format(entry.greetingTokens)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isImporting) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp
                    )
                }
            } else {
                IconButton(
                    onClick = onImport,
                    modifier = Modifier.testTag("folder_import_btn_${entry.fileName}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = "Import ${entry.name}",
                        tint = colorScheme.primary
                    )
                }
            }
        }
    }
}
