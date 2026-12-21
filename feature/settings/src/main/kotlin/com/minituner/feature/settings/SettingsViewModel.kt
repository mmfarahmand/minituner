package com.minituner.feature.settings

import com.minituner.core.audio.AudioSessionController
import com.minituner.core.audio.capture.MicrophoneDiagnostics
import com.minituner.core.data.SettingsRepository
import com.minituner.core.dsp.model.AnnouncementRate
import com.minituner.core.dsp.model.MicrophoneSourcePreference
import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.TunerSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val audioSession: AudioSessionController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings: StateFlow<TunerSettings> = settingsRepository.settings.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TunerSettings()
    )

    val diagnostics: StateFlow<MicrophoneDiagnostics> = audioSession.diagnostics

    private val _referenceError = MutableStateFlow<String?>(null)
    val referenceError: StateFlow<String?> = _referenceError.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun setTuningTolerance(cents: Int) {
        scope.launch { settingsRepository.setTuningToleranceCents(cents) }
    }

    /**
     * Parses and validates a custom positive finite decimal A4 reference frequency.
     * No arbitrary 400..480 Hz slider restriction or forced 0.1 Hz increment.
     */
    fun applyReferenceFrequency(rawInput: String): Boolean {
        val parsed = rawInput.trim().replace(',', '.').toDoubleOrNull()
        if (parsed == null || !parsed.isFinite() || parsed <= 0.0) {
            _referenceError.value = "Enter a positive finite number for A4 reference frequency."
            return false
        }
        _referenceError.value = null
        scope.launch {
            settingsRepository.setReferenceFrequencyHz(parsed)
            _statusMessage.value = "Reference frequency updated."
        }
        return true
    }

    fun setNoteNotation(notation: NoteNotation) {
        scope.launch { settingsRepository.setNoteNotation(notation) }
    }

    fun setScreenReaderAnnouncementsEnabled(enabled: Boolean) {
        scope.launch { settingsRepository.setScreenReaderAnnouncementsEnabled(enabled) }
    }

    fun setAnnouncementRate(rate: AnnouncementRate) {
        scope.launch { settingsRepository.setAnnouncementRate(rate) }
    }

    fun setAudibleFeedbackEnabled(enabled: Boolean) {
        scope.launch { settingsRepository.setAudibleFeedbackEnabled(enabled) }
    }

    fun setFeedbackDurationMs(durationMs: Int) {
        scope.launch { settingsRepository.setFeedbackDurationMs(durationMs) }
    }

    fun setFeedbackRepeatIntervalMs(intervalMs: Int) {
        scope.launch { settingsRepository.setFeedbackRepeatIntervalMs(intervalMs) }
    }

    fun setAutoAdvanceEnabled(enabled: Boolean) {
        scope.launch { settingsRepository.setAutoAdvanceEnabled(enabled) }
    }

    fun setMicrophoneSourcePreference(preference: MicrophoneSourcePreference) {
        scope.launch { settingsRepository.setMicrophoneSourcePreference(preference) }
    }

    /**
     * Restores all settings to v1.0 defaults without deleting user-created presets.
     */
    fun restoreDefaults() {
        _referenceError.value = null
        scope.launch {
            settingsRepository.restoreDefaults()
            _statusMessage.value = "Settings restored to defaults. Your presets were kept."
        }
    }

    fun clear() {
        scope.cancel()
    }
}
