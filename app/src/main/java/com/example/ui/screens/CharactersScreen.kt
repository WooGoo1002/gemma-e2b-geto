package com.example.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.CharacterCardEntity
import com.example.ui.components.CharacterAvatar
import com.example.ui.components.StatusPill
import com.example.ui.theme.MonoMetricSmall
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CharactersScreen(
    characters: List<CharacterCardEntity>,
    globalTemperature: Float,
    userPersonaName: String,
    generatingCharacterId: String? = null,
    onUpdateUserPersonaName: (String) -> Unit,
    onOpenCharacterChat: (CharacterCardEntity) -> Unit,
    onCreateCharacter: () -> Unit,
    onEditCharacter: (CharacterCardEntity) -> Unit,
    onShortenCard: (CharacterCardEntity) -> Unit = {},
    onImportCharacter: () -> Unit,
    onExportJson: (CharacterCardEntity) -> Unit,
    onExportPng: (CharacterCardEntity) -> Unit,
    onDeleteCharacter: (CharacterCardEntity) -> Unit,
    onOpenArena: () -> Unit = {},
    onOpenRoofline: () -> Unit = {},
    onOpenTelemetry: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    var searchQuery by remember { mutableStateOf("") }
    var cardToDelete by remember { mutableStateOf<CharacterCardEntity?>(null) }
    var showPersonaDialog by remember { mutableStateOf(false) }
    var toolsMenuExpanded by remember { mutableStateOf(false) }

    val filtered = remember(characters, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) characters
        else characters.filter {
            it.name.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                it.tagsCsv.lowercase().contains(q)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        floatingActionButton = {
            FloatingActionButton(
                onClick = onImportCharacter,
                modifier = Modifier.testTag("import_character_fab")
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileUpload,
                    contentDescription = stringResource(R.string.cd_import_card)
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 960.dp)
                    .testTag("characters_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Character Shelf",
                                style = MaterialTheme.typography.headlineSmall,
                                color = colorScheme.onSurface
                            )
                            Text(
                                text = "ChatterUI / Tavern V2 & V3 cards • Saved locally",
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
                                color = colorScheme.surfaceContainerHighest,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable { showPersonaDialog = true }
                                    .testTag("edit_user_persona_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Person,
                                        contentDescription = "Edit your persona name",
                                        tint = colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = userPersonaName,
                                        style = MonoMetricSmall,
                                        color = colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { toolsMenuExpanded = true },
                                    modifier = Modifier.testTag("characters_tools_menu")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Character and engine tools"
                                    )
                                }
                                DropdownMenu(
                                    expanded = toolsMenuExpanded,
                                    onDismissRequest = { toolsMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Create Card") },
                                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onCreateCharacter()
                                        },
                                        modifier = Modifier.testTag("menu_create_character")
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("Engine Arena") },
                                        leadingIcon = { Icon(Icons.Rounded.Speed, contentDescription = null) },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onOpenArena()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Roofline & Tuning") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ShowChart, contentDescription = null) },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onOpenRoofline()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Other Settings & Info") },
                                        leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onOpenTelemetry()
                                        }
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("Local API Host") },
                                        leadingIcon = { Icon(Icons.Rounded.Lan, contentDescription = null) },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onOpenServer()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (characters.size >= 3) {
                    item {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search cards or tags…") },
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
                                .fillMaxWidth()
                                .testTag("characters_search_input")
                        )
                    }
                }

                if (characters.isEmpty()) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = colorScheme.surfaceContainerHigh,
                            tonalElevation = 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 24.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = colorScheme.primaryContainer,
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Style,
                                            contentDescription = null,
                                            tint = colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "No character cards yet",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Import any ChatterUI / SillyTavern .png or .json card, or build your own character with custom greeting, persona, and temperature.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = onImportCharacter,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("empty_import_character_button")
                                    ) {
                                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Import PNG / JSON")
                                    }
                                    OutlinedButton(
                                        onClick = onCreateCharacter,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("empty_create_character_button")
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Create Card")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { card ->
                        CharacterShelfCard(
                            card = card,
                            globalTemperature = globalTemperature,
                            isGenerating = card.id == generatingCharacterId,
                            onClick = { onOpenCharacterChat(card) },
                            onEdit = { onEditCharacter(card) },
                            onShortenCopy = { onShortenCard(card) },
                            onExportJson = { onExportJson(card) },
                            onExportPng = { onExportPng(card) },
                            onDelete = { cardToDelete = card }
                        )
                    }
                }
            }
        }
    }

    cardToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { cardToDelete = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("This removes the character card and its saved local chat history.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteCharacter(target)
                        cardToDelete = null
                    }
                ) {
                    Text(stringResource(R.string.btn_delete), color = colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { cardToDelete = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    if (showPersonaDialog) {
        var nameDraft by remember(userPersonaName) { mutableStateOf(userPersonaName) }
        AlertDialog(
            onDismissRequest = { showPersonaDialog = false },
            title = { Text("Your Persona Name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Replaces {{user}} inside character cards and greetings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Display name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("user_persona_input")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateUserPersonaName(nameDraft)
                        showPersonaDialog = false
                    },
                    modifier = Modifier.testTag("user_persona_save")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPersonaDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CharacterShelfCard(
    card: CharacterCardEntity,
    globalTemperature: Float,
    isGenerating: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onShortenCopy: () -> Unit,
    onExportJson: () -> Unit,
    onExportPng: () -> Unit,
    onDelete: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    val effectiveTemp = card.temperatureOverride ?: globalTemperature

    Surface(
        shape = MaterialTheme.shapes.large,
        color = colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("character_card_${card.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            CharacterAvatar(
                name = card.name,
                avatarPath = card.avatarPath,
                size = 64.dp
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = card.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (card.isShortened) {
                            StatusPill(
                                text = "Shorten",
                                containerColor = colorScheme.primaryContainer,
                                contentColor = colorScheme.onPrimaryContainer,
                                modifier = Modifier.testTag("character_shorten_tag_${card.id}")
                            )
                        }
                    }
                    StatusPill(
                        text = "T ${String.format(Locale.US, "%.2f", effectiveTemp)}",
                        containerColor = if (card.temperatureOverride != null) {
                            colorScheme.secondaryContainer
                        } else {
                            colorScheme.surfaceContainerHighest
                        },
                        contentColor = if (card.temperatureOverride != null) {
                            colorScheme.onSecondaryContainer
                        } else {
                            colorScheme.onSurfaceVariant
                        }
                    )
                }

                val snippet = card.description.ifBlank { card.firstMes }.ifBlank { card.scenario }
                if (snippet.isNotBlank()) {
                    Text(
                        text = snippet.replace("\n", " "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val visibleTags = remember(card.tagsCsv) {
                    card.tagsList.filterNot {
                        it.equals("shorten", ignoreCase = true) || it.equals("shortened", ignoreCase = true)
                    }
                }
                if (isGenerating || visibleTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        if (isGenerating) {
                            Surface(
                                shape = CircleShape,
                                color = colorScheme.primaryContainer,
                                modifier = Modifier.testTag("character_generating_${card.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(10.dp),
                                        strokeWidth = 1.6.dp,
                                        color = colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = "GENERATING…",
                                        style = MonoMetricSmall,
                                        color = colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        visibleTags.take(3).forEach { tag ->
                            StatusPill(
                                text = tag,
                                containerColor = colorScheme.surfaceContainer,
                                contentColor = colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("character_menu_${card.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Character card options",
                        tint = colorScheme.onSurfaceVariant
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Edit Card") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Shorten Copy") },
                        leadingIcon = { Icon(Icons.Rounded.Compress, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onShortenCopy()
                        },
                        modifier = Modifier.testTag("character_menu_shorten_${card.id}")
                    )
                    DropdownMenuItem(
                        text = { Text("Export JSON (V2)") },
                        leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onExportJson()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Export PNG Card") },
                        leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onExportPng()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = colorScheme.error) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}
