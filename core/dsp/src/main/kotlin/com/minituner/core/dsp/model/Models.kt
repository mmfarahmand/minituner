package com.minituner.core.dsp.model

/**
 * Tuning classification relative to the active target note and tolerance.
 */
enum class TuningStatus {
    FLAT,
    IN_TUNE,
    SHARP,
    NO_SIGNAL,
    UNSTABLE
}

/**
 * Active operating mode of the tuner.
 */
sealed interface TunerMode {
    /** Automatically detects any chromatic note across the supported range. */
    data object ChromaticAuto : TunerMode

    /** Automatically matches only notes inside the currently selected custom preset. */
    data class PresetAuto(val presetId: String) : TunerMode

    /** Locks tuning target to a single MIDI note (optionally belonging to a preset). */
    data class LockedNote(
        val midiNote: Int,
        val presetId: String? = null
    ) : TunerMode
}

/**
 * Preferred accidental spelling for displayed note names.
 */
enum class NoteNotation {
    SHARPS,
    FLATS
}

/**
 * Minimum interval between automatic screen-reader announcements.
 */
enum class AnnouncementRate(val minIntervalMs: Long, val label: String) {
    FAST(400L, "Fast"),
    NORMAL(750L, "Normal"),
    SLOW(1500L, "Slow")
}

/**
 * User preference for microphone input source selection.
 * Never includes VOICE_RECOGNITION, VOICE_COMMUNICATION, or VOICE_CALL.
 */
enum class MicrophoneSourcePreference(val displayName: String) {
    AUTO("Automatic"),
    UNPROCESSED("Unprocessed"),
    VOICE_PERFORMANCE("Voice Performance (API 29+)"),
    MIC("Microphone"),
    DEFAULT("Default")
}

/**
 * A single note within a user-created preset. Stored as a MIDI note number;
 * target frequencies are always recalculated from the active A4 reference.
 */
data class PresetNote(
    val id: String,
    val midiNote: Int,
    val customLabel: String = "",
    val order: Int = 0
)

/**
 * A user-created tuning preset. Minituner ships with zero default presets.
 */
data class NotePreset(
    val id: String,
    val name: String,
    val orderedNotes: List<PresetNote>
)

/**
 * Persisted application settings with default values.
 */
data class TunerSettings(
    val referenceFrequencyHz: Double = DEFAULT_REFERENCE_FREQUENCY_HZ,
    val tuningToleranceCents: Int = DEFAULT_TUNING_TOLERANCE_CENTS,
    val noteNotation: NoteNotation = NoteNotation.SHARPS,
    val screenReaderAnnouncementsEnabled: Boolean = true,
    val announcementRate: AnnouncementRate = AnnouncementRate.NORMAL,
    val audibleFeedbackEnabled: Boolean = true,
    val feedbackDurationMs: Int = DEFAULT_FEEDBACK_DURATION_MS,
    val feedbackRepeatIntervalMs: Int = DEFAULT_FEEDBACK_REPEAT_INTERVAL_MS,
    val autoAdvanceEnabled: Boolean = false,
    val microphoneSourcePreference: MicrophoneSourcePreference = MicrophoneSourcePreference.AUTO
) {
    companion object {
        const val DEFAULT_REFERENCE_FREQUENCY_HZ = 440.0
        const val DEFAULT_TUNING_TOLERANCE_CENTS = 3
        const val MIN_TUNING_TOLERANCE_CENTS = 1
        const val MAX_TUNING_TOLERANCE_CENTS = 50

        const val DEFAULT_FEEDBACK_DURATION_MS = 100
        const val MIN_FEEDBACK_DURATION_MS = 60
        const val MAX_FEEDBACK_DURATION_MS = 300
        const val FEEDBACK_DURATION_STEP_MS = 10

        const val DEFAULT_FEEDBACK_REPEAT_INTERVAL_MS = 1000
        const val MIN_FEEDBACK_REPEAT_INTERVAL_MS = 500
        const val MAX_FEEDBACK_REPEAT_INTERVAL_MS = 3000
        const val FEEDBACK_REPEAT_INTERVAL_STEP_MS = 100
    }
}

/**
 * Raw result produced by the McLeod Pitch Method detector before stabilization.
 */
data class PitchCandidate(
    val frequencyHz: Double,
    val clarity: Double,
    val peakValue: Double,
    val rmsDbfs: Double,
    val isValid: Boolean
) {
    companion object {
        fun invalid(rmsDbfs: Double = -120.0): PitchCandidate = PitchCandidate(
            frequencyHz = 0.0,
            clarity = 0.0,
            peakValue = 0.0,
            rmsDbfs = rmsDbfs,
            isValid = false
        )
    }
}

/**
 * Immutable tuner reading published to UI, audible feedback, and accessibility layers.
 * Note: UI must never display [detectedFrequencyHz] in the main tuner screen or diagnostics.
 */
data class TuningReading(
    val detectedFrequencyHz: Double = 0.0,
    val targetFrequencyHz: Double = 0.0,
    val midiNote: Int? = null,
    val noteName: String = "",
    val octave: Int? = null,
    val centsDeviation: Double = 0.0,
    val tuningStatus: TuningStatus = TuningStatus.NO_SIGNAL,
    val clarity: Double = 0.0,
    val isValid: Boolean = false,
    val isSettled: Boolean = false,
    val timestampMs: Long = 0L
) {
    companion object {
        fun noSignal(timestampMs: Long = 0L): TuningReading = TuningReading(
            tuningStatus = TuningStatus.NO_SIGNAL,
            timestampMs = timestampMs
        )
    }
}

/**
 * Pair of sine-wave frequencies (in Hz) for the two-beep audible feedback sequence.
 * [firstFrequencyHz] carries the directional major-second interval (unwrapped) or matches
 * [secondFrequencyHz] when in tune. [secondFrequencyHz] is always normalized to A3..A4.
 */
data class FeedbackTonePair(
    val firstFrequencyHz: Double,
    val secondFrequencyHz: Double,
    val status: TuningStatus
)
