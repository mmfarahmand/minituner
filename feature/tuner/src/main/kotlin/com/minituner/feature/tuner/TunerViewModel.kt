package com.minituner.feature.tuner

import com.minituner.core.audio.AudioSessionController
import com.minituner.core.data.PresetRepository
import com.minituner.core.data.SettingsRepository
import com.minituner.core.dsp.NoteCalculator
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.PresetNote
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AnnouncementEvent(
    val id: Long,
    val text: String
)

data class TunerUiState(
    val reading: TuningReading = TuningReading.noSignal(),
    val settings: TunerSettings = TunerSettings(),
    val presets: List<NotePreset> = emptyList(),
    val activePreset: NotePreset? = null,
    val mode: TunerMode = TunerMode.ChromaticAuto,
    val announcementText: String = "",
    val permissionGranted: Boolean = false,
    val canGoPrevious: Boolean = false,
    val canGoNext: Boolean = false,
    val displayNoteText: String = "--",
    val displayOctaveText: String = "",
    val displayCentsText: String = "",
    val displayStatusText: String = "Listening",
    val accessibleSummary: String = "Waiting for note"
)

class TunerViewModel(
    private val audioSession: AudioSessionController,
    private val settingsRepository: SettingsRepository,
    private val presetRepository: PresetRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _mode = MutableStateFlow<TunerMode>(TunerMode.ChromaticAuto)
    private val _announcementText = MutableStateFlow("")
    private val _announcementEvent = MutableStateFlow<AnnouncementEvent?>(null)
    private val _permissionGranted = MutableStateFlow(false)
    private var nextAnnouncementId = 0L

    private val announcer = ScreenReaderAnnouncer()
    private val autoAdvanceController = AutoAdvanceController()
    private var lastForcedTargetAnnouncement = false

    val uiState: StateFlow<TunerUiState> = combine(
        audioSession.reading,
        settingsRepository.settings,
        presetRepository.presets,
        _mode,
        _permissionGranted
    ) { reading, settings, presets, rawMode, permissionGranted ->
        audioSession.updateSettings(settings)

        // Resolve mode validity if a preset was deleted
        val activePreset = when (rawMode) {
            is TunerMode.PresetAuto -> presets.firstOrNull { it.id == rawMode.presetId }
            is TunerMode.LockedNote -> rawMode.presetId?.let { id -> presets.firstOrNull { it.id == id } }
            TunerMode.ChromaticAuto -> null
        }

        val effectiveMode = when {
            rawMode is TunerMode.PresetAuto && activePreset == null -> TunerMode.ChromaticAuto
            rawMode is TunerMode.LockedNote && rawMode.presetId != null && activePreset == null ->
                TunerMode.ChromaticAuto
            else -> rawMode
        }
        if (effectiveMode != rawMode) {
            _mode.value = effectiveMode
        }
        audioSession.updateMode(effectiveMode, activePreset)

        // Handle auto-advance inside locked preset note
        val orderedNotes = activePreset?.orderedNotes?.sortedBy { it.order }.orEmpty()
        val lockedIndex = if (effectiveMode is TunerMode.LockedNote && activePreset != null) {
            orderedNotes.indexOfFirst { it.midiNote == effectiveMode.midiNote }
        } else {
            -1
        }
        val canGoPrev = lockedIndex > 0
        val canGoNext = lockedIndex in 0 until (orderedNotes.size - 1)

        if (autoAdvanceController.onReading(
                reading = reading,
                autoAdvanceEnabled = settings.autoAdvanceEnabled,
                isLockedPresetNote = lockedIndex >= 0,
                hasNextNote = canGoNext
            )
        ) {
            val nextNote = orderedNotes[lockedIndex + 1]
            lockNote(nextNote.midiNote, activePreset?.id)
        }

        // Rate-limited polite announcement
        val announced = announcer.onReading(
            reading = reading,
            enabled = settings.screenReaderAnnouncementsEnabled,
            rate = settings.announcementRate,
            forceTargetChanged = lastForcedTargetAnnouncement
        ) ?: announcer.flushIfReady(
            enabled = settings.screenReaderAnnouncementsEnabled,
            rate = settings.announcementRate
        )
        if (announced != null) {
            lastForcedTargetAnnouncement = false
            _announcementText.value = announced
            nextAnnouncementId++
            _announcementEvent.value = AnnouncementEvent(nextAnnouncementId, announced)
        }

        // Resolve display text (never display frequency in Hz)
        val displayMidi = when (effectiveMode) {
            is TunerMode.LockedNote -> effectiveMode.midiNote
            else -> reading.midiNote
        }
        val displayNote = displayMidi?.let { NoteCalculator.noteName(it, settings.noteNotation) } ?: "--"
        val displayOctave = displayMidi?.let { NoteCalculator.octave(it).toString() } ?: ""
        val displayCents = if (reading.isValid && reading.isSettled) {
            NoteCalculator.formatSignedCents(reading.centsDeviation)
        } else {
            ""
        }
        val displayStatus = when {
            !permissionGranted -> "Permission Required"
            !reading.isValid -> "Listening"
            !reading.isSettled -> "Stabilizing"
            reading.tuningStatus == TuningStatus.FLAT -> "FLAT"
            reading.tuningStatus == TuningStatus.IN_TUNE -> "IN TUNE"
            reading.tuningStatus == TuningStatus.SHARP -> "SHARP"
            else -> "Listening"
        }

        val summary = buildAccessibleSummary(
            permissionGranted = permissionGranted,
            reading = reading,
            effectiveMode = effectiveMode,
            activePreset = activePreset,
            orderedNotes = orderedNotes,
            displayNote = displayNote,
            displayOctave = displayOctave,
            displayStatus = displayStatus
        )

        TunerUiState(
            reading = reading,
            settings = settings,
            presets = presets,
            activePreset = activePreset,
            mode = effectiveMode,
            announcementText = _announcementText.value,
            permissionGranted = permissionGranted,
            canGoPrevious = canGoPrev,
            canGoNext = canGoNext,
            displayNoteText = displayNote,
            displayOctaveText = displayOctave,
            displayCentsText = displayCents,
            displayStatusText = displayStatus,
            accessibleSummary = summary
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TunerUiState()
    )

    val announcementText: StateFlow<String> = _announcementText.asStateFlow()
    val announcementEvent: StateFlow<AnnouncementEvent?> = _announcementEvent.asStateFlow()

    init {
        // Restore last selected preset ONLY (never restore an individually locked note)
        scope.launch {
            val savedPresetId = settingsRepository.lastSelectedPresetId.first()
            if (savedPresetId != null && presetRepository.getById(savedPresetId) != null) {
                _mode.value = TunerMode.PresetAuto(savedPresetId)
            } else {
                _mode.value = TunerMode.ChromaticAuto
            }
        }
    }

    fun onPermissionResult(granted: Boolean) {
        _permissionGranted.value = granted
        audioSession.setPermissionGranted(granted)
    }

    fun selectChromaticMode() {
        _mode.value = TunerMode.ChromaticAuto
        autoAdvanceController.reset()
        announcer.reset()
        scope.launch { settingsRepository.setLastSelectedPresetId(null) }
    }

    fun selectPreset(presetId: String) {
        if (presetRepository.getById(presetId) == null) return
        _mode.value = TunerMode.PresetAuto(presetId)
        autoAdvanceController.reset()
        announcer.reset()
        scope.launch { settingsRepository.setLastSelectedPresetId(presetId) }
    }

    fun lockNote(midiNote: Int, presetId: String? = null) {
        _mode.value = TunerMode.LockedNote(midiNote = midiNote, presetId = presetId)
        autoAdvanceController.onTargetNoteChanged()
        lastForcedTargetAnnouncement = true
        announcer.reset()
    }

    fun unlockNote() {
        val current = _mode.value
        val presetId = (current as? TunerMode.LockedNote)?.presetId
        if (presetId != null) {
            _mode.value = TunerMode.PresetAuto(presetId)
        } else {
            _mode.value = TunerMode.ChromaticAuto
        }
        autoAdvanceController.reset()
        announcer.reset()
    }

    fun goToPreviousPresetNote() {
        val current = _mode.value as? TunerMode.LockedNote ?: return
        val presetId = current.presetId ?: return
        val preset = presetRepository.getById(presetId) ?: return
        val ordered = preset.orderedNotes.sortedBy { it.order }
        val idx = ordered.indexOfFirst { it.midiNote == current.midiNote }
        if (idx > 0) {
            lockNote(ordered[idx - 1].midiNote, presetId)
        }
    }

    fun goToNextPresetNote() {
        val current = _mode.value as? TunerMode.LockedNote ?: return
        val presetId = current.presetId ?: return
        val preset = presetRepository.getById(presetId) ?: return
        val ordered = preset.orderedNotes.sortedBy { it.order }
        val idx = ordered.indexOfFirst { it.midiNote == current.midiNote }
        if (idx in 0 until ordered.lastIndex) {
            lockNote(ordered[idx + 1].midiNote, presetId)
        }
    }

    /**
     * Plays the exact equal-tempered target frequency at its original octave.
     * Uses the current A4 reference frequency.
     */
    fun playTargetTone() {
        val state = uiState.value
        val targetMidi = when (val m = state.mode) {
            is TunerMode.LockedNote -> m.midiNote
            else -> state.reading.midiNote
        } ?: return
        val targetFreq = NoteCalculator.midiToFrequency(
            midiNote = targetMidi,
            referenceFrequencyHz = state.settings.referenceFrequencyHz
        )
        audioSession.playReferenceTone(targetFreq)
    }

    private fun buildAccessibleSummary(
        permissionGranted: Boolean,
        reading: TuningReading,
        effectiveMode: TunerMode,
        activePreset: NotePreset?,
        orderedNotes: List<PresetNote>,
        displayNote: String,
        displayOctave: String,
        displayStatus: String
    ): String {
        if (!permissionGranted) return "Microphone permission required to tune."
        if (reading.isValid && reading.isSettled) {
            return NoteCalculator.formatAnnouncement(reading)
        }
        val modeDesc = when (effectiveMode) {
            TunerMode.ChromaticAuto -> "Chromatic auto mode"
            is TunerMode.PresetAuto -> "Preset ${activePreset?.name.orEmpty()}, auto mode"
            is TunerMode.LockedNote -> {
                val label = orderedNotes.firstOrNull { it.midiNote == effectiveMode.midiNote }?.customLabel
                if (!label.isNullOrBlank()) "Locked on $displayNote$displayOctave, $label"
                else "Locked on $displayNote$displayOctave"
            }
        }
        return "$modeDesc. $displayStatus."
    }

    fun clear() {
        scope.cancel()
    }
}
