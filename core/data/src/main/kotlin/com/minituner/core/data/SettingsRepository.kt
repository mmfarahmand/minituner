package com.minituner.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.minituner.core.dsp.model.AnnouncementRate
import com.minituner.core.dsp.model.MicrophoneSourcePreference
import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.TunerSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.minitunerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "minituner_settings"
)

/**
 * Persists Minituner settings and the last selected preset ID using Jetpack DataStore.
 * Individual locked notes are not persisted across restarts.
 * [restoreDefaults] resets settings without touching user presets.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val REFERENCE_FREQUENCY_HZ = doublePreferencesKey("reference_frequency_hz")
        val TUNING_TOLERANCE_CENTS = intPreferencesKey("tuning_tolerance_cents")
        val NOTE_NOTATION = stringPreferencesKey("note_notation")
        val SCREEN_READER_ANNOUNCEMENTS = booleanPreferencesKey("screen_reader_announcements_enabled")
        val ANNOUNCEMENT_RATE = stringPreferencesKey("announcement_rate")
        val AUDIBLE_FEEDBACK_ENABLED = booleanPreferencesKey("audible_feedback_enabled")
        val FEEDBACK_DURATION_MS = intPreferencesKey("feedback_duration_ms")
        val FEEDBACK_REPEAT_INTERVAL_MS = intPreferencesKey("feedback_repeat_interval_ms")
        val AUTO_ADVANCE_ENABLED = booleanPreferencesKey("auto_advance_enabled")
        val MIC_SOURCE_PREFERENCE = stringPreferencesKey("microphone_source_preference")
        val LAST_SELECTED_PRESET_ID = stringPreferencesKey("last_selected_preset_id")
    }

    val settings: Flow<TunerSettings> = context.minitunerDataStore.data.map { prefs ->
        val rawRef = prefs[Keys.REFERENCE_FREQUENCY_HZ] ?: TunerSettings.DEFAULT_REFERENCE_FREQUENCY_HZ
        val safeRef = if (rawRef.isFinite() && rawRef > 0.0) rawRef else TunerSettings.DEFAULT_REFERENCE_FREQUENCY_HZ

        val tolerance = (prefs[Keys.TUNING_TOLERANCE_CENTS] ?: TunerSettings.DEFAULT_TUNING_TOLERANCE_CENTS)
            .coerceIn(TunerSettings.MIN_TUNING_TOLERANCE_CENTS, TunerSettings.MAX_TUNING_TOLERANCE_CENTS)

        val notation = prefs[Keys.NOTE_NOTATION]?.let { name ->
            NoteNotation.entries.firstOrNull { it.name == name }
        } ?: NoteNotation.SHARPS

        val announcementRate = prefs[Keys.ANNOUNCEMENT_RATE]?.let { name ->
            AnnouncementRate.entries.firstOrNull { it.name == name }
        } ?: AnnouncementRate.NORMAL

        val durationMs = (prefs[Keys.FEEDBACK_DURATION_MS] ?: TunerSettings.DEFAULT_FEEDBACK_DURATION_MS)
            .coerceIn(TunerSettings.MIN_FEEDBACK_DURATION_MS, TunerSettings.MAX_FEEDBACK_DURATION_MS)

        val repeatMs = (prefs[Keys.FEEDBACK_REPEAT_INTERVAL_MS] ?: TunerSettings.DEFAULT_FEEDBACK_REPEAT_INTERVAL_MS)
            .coerceIn(TunerSettings.MIN_FEEDBACK_REPEAT_INTERVAL_MS, TunerSettings.MAX_FEEDBACK_REPEAT_INTERVAL_MS)

        val micPref = prefs[Keys.MIC_SOURCE_PREFERENCE]?.let { name ->
            MicrophoneSourcePreference.entries.firstOrNull { it.name == name }
        } ?: MicrophoneSourcePreference.AUTO

        TunerSettings(
            referenceFrequencyHz = safeRef,
            tuningToleranceCents = tolerance,
            noteNotation = notation,
            screenReaderAnnouncementsEnabled = prefs[Keys.SCREEN_READER_ANNOUNCEMENTS] ?: true,
            announcementRate = announcementRate,
            audibleFeedbackEnabled = prefs[Keys.AUDIBLE_FEEDBACK_ENABLED] ?: true,
            feedbackDurationMs = durationMs,
            feedbackRepeatIntervalMs = repeatMs,
            autoAdvanceEnabled = prefs[Keys.AUTO_ADVANCE_ENABLED] ?: false,
            microphoneSourcePreference = micPref
        )
    }

    val lastSelectedPresetId: Flow<String?> = context.minitunerDataStore.data.map { prefs ->
        prefs[Keys.LAST_SELECTED_PRESET_ID]?.takeIf { it.isNotBlank() }
    }

    suspend fun setReferenceFrequencyHz(value: Double) {
        if (!value.isFinite() || value <= 0.0) return
        context.minitunerDataStore.edit { it[Keys.REFERENCE_FREQUENCY_HZ] = value }
    }

    suspend fun setTuningToleranceCents(cents: Int) {
        val clamped = cents.coerceIn(
            TunerSettings.MIN_TUNING_TOLERANCE_CENTS,
            TunerSettings.MAX_TUNING_TOLERANCE_CENTS
        )
        context.minitunerDataStore.edit { it[Keys.TUNING_TOLERANCE_CENTS] = clamped }
    }

    suspend fun setNoteNotation(notation: NoteNotation) {
        context.minitunerDataStore.edit { it[Keys.NOTE_NOTATION] = notation.name }
    }

    suspend fun setScreenReaderAnnouncementsEnabled(enabled: Boolean) {
        context.minitunerDataStore.edit { it[Keys.SCREEN_READER_ANNOUNCEMENTS] = enabled }
    }

    suspend fun setAnnouncementRate(rate: AnnouncementRate) {
        context.minitunerDataStore.edit { it[Keys.ANNOUNCEMENT_RATE] = rate.name }
    }

    suspend fun setAudibleFeedbackEnabled(enabled: Boolean) {
        context.minitunerDataStore.edit { it[Keys.AUDIBLE_FEEDBACK_ENABLED] = enabled }
    }

    suspend fun setFeedbackDurationMs(durationMs: Int) {
        val clamped = durationMs
            .coerceIn(TunerSettings.MIN_FEEDBACK_DURATION_MS, TunerSettings.MAX_FEEDBACK_DURATION_MS)
        context.minitunerDataStore.edit { it[Keys.FEEDBACK_DURATION_MS] = clamped }
    }

    suspend fun setFeedbackRepeatIntervalMs(intervalMs: Int) {
        val clamped = intervalMs
            .coerceIn(TunerSettings.MIN_FEEDBACK_REPEAT_INTERVAL_MS, TunerSettings.MAX_FEEDBACK_REPEAT_INTERVAL_MS)
        context.minitunerDataStore.edit { it[Keys.FEEDBACK_REPEAT_INTERVAL_MS] = clamped }
    }

    suspend fun setAutoAdvanceEnabled(enabled: Boolean) {
        context.minitunerDataStore.edit { it[Keys.AUTO_ADVANCE_ENABLED] = enabled }
    }

    suspend fun setMicrophoneSourcePreference(preference: MicrophoneSourcePreference) {
        context.minitunerDataStore.edit { it[Keys.MIC_SOURCE_PREFERENCE] = preference.name }
    }

    suspend fun setLastSelectedPresetId(presetId: String?) {
        context.minitunerDataStore.edit { prefs ->
            if (presetId.isNullOrBlank()) {
                prefs.remove(Keys.LAST_SELECTED_PRESET_ID)
            } else {
                prefs[Keys.LAST_SELECTED_PRESET_ID] = presetId
            }
        }
    }

    /**
     * Restores all settings to v1.0 defaults without deleting any user-created presets.
     */
    suspend fun restoreDefaults() {
        val defaults = TunerSettings()
        context.minitunerDataStore.edit { prefs ->
            prefs[Keys.REFERENCE_FREQUENCY_HZ] = defaults.referenceFrequencyHz
            prefs[Keys.TUNING_TOLERANCE_CENTS] = defaults.tuningToleranceCents
            prefs[Keys.NOTE_NOTATION] = defaults.noteNotation.name
            prefs[Keys.SCREEN_READER_ANNOUNCEMENTS] = defaults.screenReaderAnnouncementsEnabled
            prefs[Keys.ANNOUNCEMENT_RATE] = defaults.announcementRate.name
            prefs[Keys.AUDIBLE_FEEDBACK_ENABLED] = defaults.audibleFeedbackEnabled
            prefs[Keys.FEEDBACK_DURATION_MS] = defaults.feedbackDurationMs
            prefs[Keys.FEEDBACK_REPEAT_INTERVAL_MS] = defaults.feedbackRepeatIntervalMs
            prefs[Keys.AUTO_ADVANCE_ENABLED] = defaults.autoAdvanceEnabled
            prefs[Keys.MIC_SOURCE_PREFERENCE] = defaults.microphoneSourcePreference.name
        }
    }
}
