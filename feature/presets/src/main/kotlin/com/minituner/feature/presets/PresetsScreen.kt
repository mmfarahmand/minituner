package com.minituner.feature.presets

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minituner.core.dsp.NoteCalculator
import com.minituner.core.dsp.model.NotePreset

private val PureBlack = Color(0xFF000000)
private val CardDark = Color(0xFF141414)
private val HighContrastWhite = Color(0xFFFFFFFF)
private val MutedSilver = Color(0xFFBDBDBD)

@Composable
fun PresetsScreen(
    viewModel: PresetsViewModel,
    onBack: () -> Unit,
    onEditPreset: (String) -> Unit,
    onUsePreset: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<NotePreset?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(viewModel.exportAllJson().toByteArray(Charsets.UTF_8))
                }
                viewModel.reportMessage("Presets exported.")
            } catch (_: Throwable) {
                viewModel.reportMessage("Export failed.")
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes().toString(Charsets.UTF_8)
                }.orEmpty()
                viewModel.importJson(raw)
            } catch (_: Throwable) {
                viewModel.reportMessage("Could not read preset file.")
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.semantics {
                    contentDescription = "Back"
                    role = Role.Button
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = HighContrastWhite)
            }
            Text(
                text = "Custom Presets",
                color = HighContrastWhite,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            IconButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.semantics {
                    contentDescription = "Create new preset"
                    role = Role.Button
                }
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = HighContrastWhite)
            }
        }

        state.statusMessage?.let { msg ->
            Text(
                text = msg,
                color = HighContrastWhite,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardDark, RoundedCornerShape(8.dp))
                    .padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
            Spacer(Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Import JSON", color = HighContrastWhite)
            }
            OutlinedButton(
                onClick = { exportLauncher.launch("minituner-presets.json") },
                enabled = state.presets.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Export JSON", color = HighContrastWhite)
            }
        }

        Spacer(Modifier.height(16.dp))

        if (state.presets.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "No presets yet.",
                    color = HighContrastWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Minituner includes no built-in presets. Create your own custom tuning preset or import a JSON file.",
                    color = MutedSilver
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { showCreateDialog = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HighContrastWhite,
                        contentColor = PureBlack
                    )
                ) {
                    Text("Create Preset", fontWeight = FontWeight.Bold)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(state.presets, key = { _, p -> p.id }) { index, preset ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardDark, RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onUsePreset(preset.id) }
                                    .semantics {
                                        contentDescription = "Select preset ${preset.name}, ${preset.orderedNotes.size} notes"
                                        role = Role.Button
                                    }
                            ) {
                                Text(
                                    text = preset.name,
                                    color = HighContrastWhite,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${preset.orderedNotes.size} note(s)",
                                    color = MutedSilver,
                                    fontSize = 13.sp
                                )
                            }
                            IconButton(
                                onClick = { viewModel.movePresetUp(preset.id) },
                                enabled = index > 0,
                                modifier = Modifier.semantics { contentDescription = "Move ${preset.name} up" }
                            ) {
                                Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = HighContrastWhite)
                            }
                            IconButton(
                                onClick = { viewModel.movePresetDown(preset.id) },
                                enabled = index < state.presets.lastIndex,
                                modifier = Modifier.semantics { contentDescription = "Move ${preset.name} down" }
                            ) {
                                Icon(Icons.Filled.ArrowDownward, contentDescription = null, tint = HighContrastWhite)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { renameTarget = preset }) {
                                Text("Rename", color = HighContrastWhite)
                            }
                            IconButton(
                                onClick = { onEditPreset(preset.id) },
                                modifier = Modifier.semantics { contentDescription = "Edit notes in ${preset.name}" }
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = HighContrastWhite)
                            }
                            IconButton(
                                onClick = { viewModel.duplicatePreset(preset.id) },
                                modifier = Modifier.semantics { contentDescription = "Duplicate ${preset.name}" }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = HighContrastWhite)
                            }
                            IconButton(
                                onClick = { viewModel.deletePreset(preset.id) },
                                modifier = Modifier.semantics { contentDescription = "Delete ${preset.name}" }
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = HighContrastWhite)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        PresetNameDialog(
            title = "Create Preset",
            initialName = "",
            confirmLabel = "Create",
            onConfirm = { name ->
                val created = viewModel.createPreset(name)
                showCreateDialog = false
                if (created != null) {
                    onEditPreset(created.id)
                }
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    renameTarget?.let { target ->
        PresetNameDialog(
            title = "Rename Preset",
            initialName = target.name,
            confirmLabel = "Save",
            onConfirm = { name ->
                viewModel.renamePreset(target.id, name)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        )
    }
}

/**
 * Editor for notes inside a custom preset. Duplicate MIDI notes are blocked.
 */
@Composable
fun PresetEditorScreen(
    presetId: String,
    viewModel: PresetsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val preset = state.presets.firstOrNull { it.id == presetId }
    var showAddNoteDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.semantics {
                    contentDescription = "Back"
                    role = Role.Button
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = HighContrastWhite)
            }
            Text(
                text = preset?.name ?: "Edit Preset",
                color = HighContrastWhite,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            IconButton(
                onClick = { showAddNoteDialog = true },
                enabled = preset != null,
                modifier = Modifier.semantics {
                    contentDescription = "Add note to preset"
                    role = Role.Button
                }
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = HighContrastWhite)
            }
        }

        state.statusMessage?.let { msg ->
            Text(
                text = msg,
                color = HighContrastWhite,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardDark, RoundedCornerShape(8.dp))
                    .padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
            Spacer(Modifier.height(8.dp))
        }

        if (preset == null) {
            Text("Preset not found.", color = MutedSilver)
            return
        }

        val orderedNotes = preset.orderedNotes.sortedBy { it.order }
        if (orderedNotes.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No notes added yet.", color = HighContrastWhite, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { showAddNoteDialog = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HighContrastWhite,
                        contentColor = PureBlack
                    )
                ) {
                    Text("Add Note")
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(orderedNotes, key = { _, n -> n.id }) { index, note ->
                    val noteLabel = NoteCalculator.formatNote(note.midiNote, state.notation)
                    var labelText by remember(note.id, note.customLabel) { mutableStateOf(note.customLabel) }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardDark, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = noteLabel,
                                color = HighContrastWhite,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.moveNoteUp(presetId, note.id) },
                                enabled = index > 0,
                                modifier = Modifier.semantics { contentDescription = "Move $noteLabel up" }
                            ) {
                                Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = HighContrastWhite)
                            }
                            IconButton(
                                onClick = { viewModel.moveNoteDown(presetId, note.id) },
                                enabled = index < orderedNotes.lastIndex,
                                modifier = Modifier.semantics { contentDescription = "Move $noteLabel down" }
                            ) {
                                Icon(Icons.Filled.ArrowDownward, contentDescription = null, tint = HighContrastWhite)
                            }
                            IconButton(
                                onClick = { viewModel.deleteNote(presetId, note.id) },
                                modifier = Modifier.semantics { contentDescription = "Delete $noteLabel" }
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = HighContrastWhite)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = labelText,
                            onValueChange = {
                                labelText = it
                                viewModel.updateNoteLabel(presetId, note.id, it)
                            },
                            label = { Text("Custom label (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    if (showAddNoteDialog && preset != null) {
        AddNoteDialog(
            notation = state.notation,
            existingMidiNotes = preset.orderedNotes.map { it.midiNote }.toSet(),
            onAdd = { midi, label ->
                if (viewModel.addNote(presetId, midi, label)) {
                    showAddNoteDialog = false
                }
            },
            onDismiss = { showAddNoteDialog = false }
        )
    }
}

@Composable
private fun PresetNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Preset name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty()
            ) {
                Text(confirmLabel)
            }
        }
    )
}

@Composable
private fun AddNoteDialog(
    notation: com.minituner.core.dsp.model.NoteNotation,
    existingMidiNotes: Set<Int>,
    onAdd: (Int, String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedMidi by remember { mutableIntStateOf(69) } // A4 default choice
    var customLabel by remember { mutableStateOf("") }
    val isDuplicate = selectedMidi in existingMidiNotes

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Note") },
        text = {
            Column {
                OutlinedTextField(
                    value = customLabel,
                    onValueChange = { customLabel = it },
                    label = { Text("Custom label (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Selected: ${NoteCalculator.formatNote(selectedMidi, notation)}" +
                        if (isDuplicate) " (already in preset)" else "",
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.height(220.dp)) {
                    val midiRange = (NoteCalculator.MIN_SUPPORTED_MIDI..NoteCalculator.MAX_SUPPORTED_MIDI).toList()
                    itemsIndexed(midiRange) { _, midi ->
                        val label = NoteCalculator.formatNote(midi, notation)
                        val alreadyPresent = midi in existingMidiNotes
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !alreadyPresent) { selectedMidi = midi }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = label,
                                fontWeight = if (selectedMidi == midi) FontWeight.Bold else FontWeight.Normal,
                                color = if (alreadyPresent) MutedSilver else Color.Unspecified
                            )
                            if (alreadyPresent) {
                                Text("Added", color = MutedSilver)
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(selectedMidi, customLabel) },
                enabled = !isDuplicate
            ) {
                Text("Add")
            }
        }
    )
}
