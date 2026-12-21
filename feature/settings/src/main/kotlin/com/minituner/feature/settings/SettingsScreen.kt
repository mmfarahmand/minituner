package com.minituner.feature.settings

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.minituner.core.dsp.model.AnnouncementRate
import com.minituner.core.dsp.model.MicrophoneSourcePreference
import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.TunerSettings

private val PureBlack = Color(0xFF000000)
private val CardDark = Color(0xFF141414)
private val HighContrastWhite = Color(0xFFFFFFFF)
private val MutedSilver = Color(0xFFBDBDBD)

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val refError by viewModel.referenceError.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    var refInput by remember { mutableStateOf(settings.referenceFrequencyHz.toString()) }
    LaunchedEffect(settings.referenceFrequencyHz) {
        refInput = settings.referenceFrequencyHz.toString()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .verticalScroll(rememberScrollState())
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
                text = "Minituner Settings",
                color = HighContrastWhite,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
        }

        statusMessage?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = msg,
                color = HighContrastWhite,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardDark, RoundedCornerShape(8.dp))
                    .padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }

        Spacer(Modifier.height(16.dp))

        // 1. Tuning Precision (±1..50 cents, step 1, default ±3)
        SectionHeader("Tuning Precision")
        StepperRow(
            label = "Tolerance",
            valueText = "±${settings.tuningToleranceCents} cents",
            canDecrease = settings.tuningToleranceCents > TunerSettings.MIN_TUNING_TOLERANCE_CENTS,
            canIncrease = settings.tuningToleranceCents < TunerSettings.MAX_TUNING_TOLERANCE_CENTS,
            onDecrease = { viewModel.setTuningTolerance(settings.tuningToleranceCents - 1) },
            onIncrease = { viewModel.setTuningTolerance(settings.tuningToleranceCents + 1) }
        )

        SectionDivider()

        // 2. Reference Frequency (custom positive decimal, default A4 = 440 Hz)
        SectionHeader("Reference Frequency (A4)")
        OutlinedTextField(
            value = refInput,
            onValueChange = { refInput = it },
            label = { Text("A4 reference frequency (Hz)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            isError = refError != null,
            supportingText = refError?.let { err -> { Text(err) } },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { viewModel.applyReferenceFrequency(refInput) },
            colors = ButtonDefaults.buttonColors(
                containerColor = HighContrastWhite,
                contentColor = PureBlack
            )
        ) {
            Text("Apply Reference Frequency", fontWeight = FontWeight.Bold)
        }

        SectionDivider()

        // 3. Note Notation (Sharps / Flats)
        SectionHeader("Note Notation")
        NoteNotation.entries.forEach { notation ->
            val label = if (notation == NoteNotation.SHARPS) "Sharps (C#, D#, F#)" else "Flats (Db, Eb, Gb)"
            RadioOptionRow(
                label = label,
                selected = settings.noteNotation == notation,
                onClick = { viewModel.setNoteNotation(notation) }
            )
        }

        SectionDivider()

        // 4. Screen Reader Announcements
        SectionHeader("Screen Reader Announcements")
        SwitchRow(
            label = "Automatic announcements",
            checked = settings.screenReaderAnnouncementsEnabled,
            onCheckedChange = { viewModel.setScreenReaderAnnouncementsEnabled(it) }
        )
        if (settings.screenReaderAnnouncementsEnabled) {
            Spacer(Modifier.height(6.dp))
            Text("Announcement rate", color = MutedSilver, fontSize = 14.sp)
            AnnouncementRate.entries.forEach { rate ->
                RadioOptionRow(
                    label = "${rate.label} (${rate.minIntervalMs} ms minimum interval)",
                    selected = settings.announcementRate == rate,
                    onClick = { viewModel.setAnnouncementRate(rate) }
                )
            }
        }

        SectionDivider()

        // 5. Audible Feedback (NO volume setting per spec)
        SectionHeader("Audible Feedback")
        SwitchRow(
            label = "Two-beep audible feedback",
            checked = settings.audibleFeedbackEnabled,
            onCheckedChange = { viewModel.setAudibleFeedbackEnabled(it) }
        )
        Text(
            text = "Uses Android media (music) volume regardless of ringer mode.",
            color = MutedSilver,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 4.dp)
        )
        StepperRow(
            label = "Beep duration",
            valueText = "${settings.feedbackDurationMs} ms",
            canDecrease = settings.feedbackDurationMs > TunerSettings.MIN_FEEDBACK_DURATION_MS,
            canIncrease = settings.feedbackDurationMs < TunerSettings.MAX_FEEDBACK_DURATION_MS,
            onDecrease = {
                viewModel.setFeedbackDurationMs(
                    settings.feedbackDurationMs - TunerSettings.FEEDBACK_DURATION_STEP_MS
                )
            },
            onIncrease = {
                viewModel.setFeedbackDurationMs(
                    settings.feedbackDurationMs + TunerSettings.FEEDBACK_DURATION_STEP_MS
                )
            }
        )
        StepperRow(
            label = "Repeat interval",
            valueText = "${settings.feedbackRepeatIntervalMs} ms",
            canDecrease = settings.feedbackRepeatIntervalMs > TunerSettings.MIN_FEEDBACK_REPEAT_INTERVAL_MS,
            canIncrease = settings.feedbackRepeatIntervalMs < TunerSettings.MAX_FEEDBACK_REPEAT_INTERVAL_MS,
            onDecrease = {
                viewModel.setFeedbackRepeatIntervalMs(
                    settings.feedbackRepeatIntervalMs - TunerSettings.FEEDBACK_REPEAT_INTERVAL_STEP_MS
                )
            },
            onIncrease = {
                viewModel.setFeedbackRepeatIntervalMs(
                    settings.feedbackRepeatIntervalMs + TunerSettings.FEEDBACK_REPEAT_INTERVAL_STEP_MS
                )
            }
        )

        SectionDivider()

        // 6. Preset Auto Advance
        SectionHeader("Presets")
        SwitchRow(
            label = "Auto advance when locked preset note is in tune for 500 ms",
            checked = settings.autoAdvanceEnabled,
            onCheckedChange = { viewModel.setAutoAdvanceEnabled(it) }
        )

        SectionDivider()

        // 7. Advanced Microphone Settings
        SectionHeader("Advanced Microphone Settings")
        MicrophoneSourcePreference.entries.forEach { pref ->
            RadioOptionRow(
                label = pref.displayName,
                selected = settings.microphoneSourcePreference == pref,
                onClick = { viewModel.setMicrophoneSourcePreference(pref) }
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Active source: ${diagnostics.activeSource} | Format: ${diagnostics.activePcmEncoding} | Rate: ${diagnostics.sampleRateHz} Hz",
            color = MutedSilver,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onOpenDiagnostics,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Open Microphone Diagnostics", color = HighContrastWhite)
        }

        SectionDivider()

        // 8. Restore Defaults (preserves user presets)
        OutlinedButton(
            onClick = { viewModel.restoreDefaults() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Restore Defaults (Keep Presets)", color = HighContrastWhite)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = HighContrastWhite,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .padding(vertical = 8.dp)
            .semantics { heading() }
    )
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 12.dp),
        color = Color(0xFF2B2B2B)
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = HighContrastWhite,
            fontSize = 16.sp,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun RadioOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { role = Role.RadioButton }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(
            text = label,
            color = HighContrastWhite,
            fontSize = 15.sp,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

@Composable
private fun StepperRow(
    label: String,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = HighContrastWhite, fontSize = 16.sp, modifier = Modifier.weight(1f))
        IconButton(
            onClick = onDecrease,
            enabled = canDecrease,
            modifier = Modifier.semantics {
                contentDescription = "Decrease $label"
                role = Role.Button
            }
        ) {
            Icon(Icons.Filled.Remove, contentDescription = null, tint = HighContrastWhite)
        }
        Text(
            text = valueText,
            color = HighContrastWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        IconButton(
            onClick = onIncrease,
            enabled = canIncrease,
            modifier = Modifier.semantics {
                contentDescription = "Increase $label"
                role = Role.Button
            }
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = HighContrastWhite)
        }
    }
}
