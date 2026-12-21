package com.minituner.feature.tuner

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minituner.core.dsp.NoteCalculator
import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TuningStatus
import kotlin.math.cos
import kotlin.math.sin

private val PureBlack = Color(0xFF000000)
private val HighContrastWhite = Color(0xFFFFFFFF)
private val MutedSilver = Color(0xFFBDBDBD)
private val SubtleLine = Color(0xFF424242)
private val SurfaceDark = Color(0xFF141414)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TunerScreen(
    viewModel: TunerViewModel,
    onRequestPermission: () -> Unit,
    onOpenPresets: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val announcement by viewModel.announcementText.collectAsStateWithLifecycle()

    var showNotePicker by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Bar: Minituner title + Settings
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Minituner",
                color = HighContrastWhite,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.semantics {
                    contentDescription = "Open settings"
                    role = Role.Button
                }
            ) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = null,
                    tint = HighContrastWhite
                )
            }
        }

        // Hidden polite live region for automatic rate-limited announcements
        if (state.settings.screenReaderAnnouncementsEnabled && announcement.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .height(1.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = announcement
                    }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Active Preset / Mode Label
        val modeHeader = when (state.mode) {
            TunerMode.ChromaticAuto -> "Chromatic Auto"
            is TunerMode.PresetAuto -> state.activePreset?.name ?: "Preset Auto"
            is TunerMode.LockedNote -> {
                val presetName = state.activePreset?.name
                if (presetName != null) "$presetName (Locked)" else "Locked Note"
            }
        }
        Text(
            text = modeHeader,
            color = MutedSilver,
            fontSize = 16.sp,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Top section: Large accessible note & octave display (single meaningful node)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = state.accessibleSummary
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = state.displayNoteText,
                    color = HighContrastWhite,
                    fontSize = 88.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 92.sp
                )
                if (state.displayOctaveText.isNotEmpty()) {
                    Text(
                        text = state.displayOctaveText,
                        color = MutedSilver,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 12.dp, start = 4.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Central section: High-contrast semicircular tuning needle (-50 .. 0 .. +50 cents)
        val clampedCents = if (state.reading.isValid) {
            state.reading.centsDeviation.toFloat().coerceIn(-50f, 50f)
        } else {
            0f
        }
        TuningNeedleGauge(
            centsDeviation = clampedCents,
            hasSignal = state.reading.isValid && state.reading.isSettled,
            isInTune = state.reading.isValid &&
                state.reading.isSettled &&
                state.reading.tuningStatus == TuningStatus.IN_TUNE,
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clearAndSetSemantics { }
        )

        // Signed cents & FLAT / IN TUNE / SHARP status label (never color-only)
        Text(
            text = if (state.displayCentsText.isNotEmpty()) state.displayCentsText else "—",
            color = HighContrastWhite,
            fontSize = 28.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = state.displayStatusText,
            color = HighContrastWhite,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Permission prompt (shown only when RECORD_AUDIO is not granted; NO start/stop button)
        if (!state.permissionGranted) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceDark, RoundedCornerShape(12.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Minituner needs microphone access to detect musical pitch offline. Audio never leaves your device.",
                    color = HighContrastWhite,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HighContrastWhite,
                        contentColor = PureBlack
                    )
                ) {
                    Text("Grant Microphone Permission", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Previous / Next controls when in a locked preset note
        if (state.mode is TunerMode.LockedNote && state.activePreset != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { viewModel.goToPreviousPresetNote() },
                    enabled = state.canGoPrevious,
                    modifier = Modifier.semantics {
                        contentDescription = "Previous preset note"
                        role = Role.Button
                    }
                ) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Previous")
                }
                OutlinedButton(
                    onClick = { viewModel.goToNextPresetNote() },
                    enabled = state.canGoNext,
                    modifier = Modifier.semantics {
                        contentDescription = "Next preset note"
                        role = Role.Button
                    }
                ) {
                    Text("Next")
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Play Target Tone (exact equal-tempered target at original octave)
        val hasTargetNote = state.mode is TunerMode.LockedNote || state.reading.midiNote != null
        Button(
            onClick = { viewModel.playTargetTone() },
            enabled = hasTargetNote,
            colors = ButtonDefaults.buttonColors(
                containerColor = HighContrastWhite,
                contentColor = PureBlack,
                disabledContainerColor = SubtleLine,
                disabledContentColor = MutedSilver
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Icon(Icons.Filled.VolumeUp, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Play Target Tone", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Mode & Preset action controls
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = { showPresetPicker = true }) {
                Text("Select Preset", color = HighContrastWhite)
            }

            if (state.mode is TunerMode.LockedNote) {
                OutlinedButton(onClick = { viewModel.unlockNote() }) {
                    Icon(Icons.Filled.LockOpen, contentDescription = null, tint = HighContrastWhite)
                    Spacer(Modifier.width(6.dp))
                    Text("Unlock Note", color = HighContrastWhite)
                }
            } else {
                OutlinedButton(onClick = { showNotePicker = true }) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = HighContrastWhite)
                    Spacer(Modifier.width(6.dp))
                    Text("Lock Note", color = HighContrastWhite)
                }
            }

            if (state.mode != TunerMode.ChromaticAuto) {
                OutlinedButton(onClick = { viewModel.selectChromaticMode() }) {
                    Text("Chromatic Mode", color = HighContrastWhite)
                }
            }

            OutlinedButton(onClick = onOpenPresets) {
                Text("Manage Presets", color = HighContrastWhite)
            }
        }
    }

    if (showNotePicker) {
        NotePickerDialog(
            activePresetNotes = state.activePreset?.orderedNotes?.sortedBy { it.order }?.map { it.midiNote to it.customLabel },
            notation = state.settings.noteNotation,
            currentlyLockedMidi = (state.mode as? TunerMode.LockedNote)?.midiNote,
            onSelectNote = { midi ->
                viewModel.lockNote(midi, state.activePreset?.id)
                showNotePicker = false
            },
            onDismiss = { showNotePicker = false }
        )
    }

    if (showPresetPicker) {
        PresetPickerDialog(
            presets = state.presets,
            activePresetId = state.activePreset?.id,
            onSelectChromatic = {
                viewModel.selectChromaticMode()
                showPresetPicker = false
            },
            onSelectPreset = { id ->
                viewModel.selectPreset(id)
                showPresetPicker = false
            },
            onManagePresets = {
                showPresetPicker = false
                onOpenPresets()
            },
            onDismiss = { showPresetPicker = false }
        )
    }
}

@Composable
private fun TuningNeedleGauge(
    centsDeviation: Float,
    hasSignal: Boolean,
    isInTune: Boolean,
    modifier: Modifier = Modifier
) {
    // Visual animation decoupled from DSP update frequency
    val targetAngle = (centsDeviation / 50f) * 60f
    val animatedAngle by animateFloatAsState(
        targetValue = if (hasSignal) targetAngle else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "needleAngle"
    )

    Canvas(modifier = modifier) {
        val pivot = Offset(x = size.width / 2f, y = size.height * 0.90f)
        val radius = minOf(size.width * 0.45f, size.height * 0.80f)

        // Draw scale ticks from -50 to +50 cents in steps of 5
        for (tick in -50..50 step 5) {
            val deg = (tick / 50f) * 60f
            val rad = Math.toRadians((deg - 90f).toDouble())
            val isMajor = tick == -50 || tick == 0 || tick == 50
            val isCenter = tick == 0
            val innerRadius = when {
                isCenter -> radius - 34f
                isMajor -> radius - 26f
                tick % 10 == 0 -> radius - 18f
                else -> radius - 10f
            }
            val stroke = when {
                isCenter -> 8f
                isMajor -> 5f
                else -> 2.5f
            }
            val start = Offset(
                x = pivot.x + (cos(rad) * innerRadius).toFloat(),
                y = pivot.y + (sin(rad) * innerRadius).toFloat()
            )
            val end = Offset(
                x = pivot.x + (cos(rad) * radius).toFloat(),
                y = pivot.y + (sin(rad) * radius).toFloat()
            )
            drawLine(
                color = if (isMajor) HighContrastWhite else SubtleLine,
                start = start,
                end = end,
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }

        // Draw thick high-contrast needle (no green in-tune requirement)
        val needleColor = if (hasSignal) HighContrastWhite else SubtleLine
        val needleStroke = if (isInTune) 12f else 9f
        rotate(degrees = animatedAngle, pivot = pivot) {
            drawLine(
                color = needleColor,
                start = pivot,
                end = Offset(x = pivot.x, y = pivot.y - radius + 12f),
                strokeWidth = needleStroke,
                cap = StrokeCap.Round
            )
        }

        // Pivot hub
        drawCircle(
            color = HighContrastWhite,
            radius = 12f,
            center = pivot
        )
    }
}

@Composable
private fun NotePickerDialog(
    activePresetNotes: List<Pair<Int, String>>?,
    notation: NoteNotation,
    currentlyLockedMidi: Int?,
    onSelectNote: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val entries = activePresetNotes?.takeIf { it.isNotEmpty() }
        ?: (NoteCalculator.MIN_SUPPORTED_MIDI..NoteCalculator.MAX_SUPPORTED_MIDI).map { it to "" }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (activePresetNotes != null) "Lock Preset Note" else "Lock Chromatic Note")
        },
        text = {
            LazyColumn(modifier = Modifier.height(340.dp)) {
                items(entries) { (midi, customLabel) ->
                    val label = NoteCalculator.formatNote(midi, notation)
                    val fullText = if (customLabel.isNotBlank()) "$label — $customLabel" else label
                    val isSelected = currentlyLockedMidi == midi
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectNote(midi) }
                            .semantics {
                                selected = isSelected
                                role = Role.Button
                            }
                            .padding(vertical = 14.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = fullText,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                        if (isSelected) {
                            Text("Locked", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun PresetPickerDialog(
    presets: List<com.minituner.core.dsp.model.NotePreset>,
    activePresetId: String?,
    onSelectChromatic: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onManagePresets: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Tuning Mode") },
        text = {
            LazyColumn(modifier = Modifier.height(300.dp)) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectChromatic() }
                            .semantics {
                                selected = activePresetId == null
                                role = Role.Button
                            }
                            .padding(vertical = 14.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Chromatic Auto Mode", fontWeight = FontWeight.Bold)
                        if (activePresetId == null) Text("Active")
                    }
                }
                if (presets.isEmpty()) {
                    item {
                        Text(
                            text = "No custom presets yet. Create one in Manage Presets.",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    items(presets, key = { it.id }) { preset ->
                        val isSelected = activePresetId == preset.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectPreset(preset.id) }
                                .semantics {
                                    selected = isSelected
                                    role = Role.Button
                                }
                                .padding(vertical = 14.dp, horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${preset.name} (${preset.orderedNotes.size} notes)")
                            if (isSelected) Text("Active", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onManagePresets) { Text("Manage Presets") }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
