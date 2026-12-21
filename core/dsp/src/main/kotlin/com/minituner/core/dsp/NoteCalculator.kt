package com.minituner.core.dsp

import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure musical pitch/note conversion using MIDI note numbers internally.
 * Never relies on hardcoded per-note frequency tables.
 */
object NoteCalculator {

    private val SHARP_NAMES = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )
    private val FLAT_NAMES = arrayOf(
        "C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B"
    )

    // MIDI range covering approximately 20 Hz (E0 ≈ 20.6 Hz, MIDI 16) to 5,000 Hz (E8 ≈ 5,274 Hz, MIDI 112)
    const val MIN_SUPPORTED_MIDI = 16
    const val MAX_SUPPORTED_MIDI = 112

    /**
     * Converts frequency in Hz to continuous MIDI note number using [referenceFrequencyHz] for A4.
     * MIDI = 69 + 12 * log2(detectedFrequency / referenceFrequency)
     */
    fun frequencyToMidi(frequencyHz: Double, referenceFrequencyHz: Double = 440.0): Double {
        require(frequencyHz > 0.0) { "Frequency must be positive" }
        require(referenceFrequencyHz > 0.0 && referenceFrequencyHz.isFinite()) {
            "Reference frequency must be finite and positive"
        }
        return 69.0 + 12.0 * log2(frequencyHz / referenceFrequencyHz)
    }

    /**
     * Converts MIDI note number to equal-tempered frequency in Hz using [referenceFrequencyHz] for A4.
     */
    fun midiToFrequency(midiNote: Int, referenceFrequencyHz: Double = 440.0): Double {
        require(referenceFrequencyHz > 0.0 && referenceFrequencyHz.isFinite()) {
            "Reference frequency must be finite and positive"
        }
        return referenceFrequencyHz * 2.0.pow((midiNote - 69) / 12.0)
    }

    /**
     * Returns the nearest equal-tempered MIDI note integer.
     */
    fun nearestMidiNote(frequencyHz: Double, referenceFrequencyHz: Double = 440.0): Int {
        return frequencyToMidi(frequencyHz, referenceFrequencyHz).roundToInt()
    }

    /**
     * Calculates signed cents deviation: 1200 * log2(detectedFrequency / targetFrequency).
     */
    fun centsDeviation(detectedFrequencyHz: Double, targetFrequencyHz: Double): Double {
        require(detectedFrequencyHz > 0.0 && targetFrequencyHz > 0.0) {
            "Frequencies must be positive"
        }
        return 1200.0 * log2(detectedFrequencyHz / targetFrequencyHz)
    }

    /**
     * Returns the pitch class name (e.g., "C#", "Eb") for [midiNote].
     */
    fun noteName(midiNote: Int, notation: NoteNotation = NoteNotation.SHARPS): String {
        val pitchClass = ((midiNote % 12) + 12) % 12
        return if (notation == NoteNotation.SHARPS) SHARP_NAMES[pitchClass] else FLAT_NAMES[pitchClass]
    }

    /**
     * Returns the scientific pitch octave for [midiNote] (C4 = MIDI 60 -> octave 4).
     */
    fun octave(midiNote: Int): Int = (midiNote / 12) - 1

    /**
     * Returns the formatted note label including octave (e.g., "C#4", "Eb4").
     */
    fun formatNote(midiNote: Int, notation: NoteNotation = NoteNotation.SHARPS): String {
        return "${noteName(midiNote, notation)}${octave(midiNote)}"
    }

    /**
     * Classifies [centsDeviation] against integer [toleranceCents].
     * Unstable readings are never classified as IN_TUNE.
     */
    fun classifyStatus(
        centsDeviation: Double,
        toleranceCents: Int,
        isSettled: Boolean = true
    ): TuningStatus {
        if (!isSettled) return TuningStatus.UNSTABLE
        val roundedCents = centsDeviation.roundToInt()
        return when {
            abs(centsDeviation) <= toleranceCents -> TuningStatus.IN_TUNE
            roundedCents < -toleranceCents || centsDeviation < -toleranceCents -> TuningStatus.FLAT
            else -> TuningStatus.SHARP
        }
    }

    /**
     * Selects the nearest MIDI note from [preset] relative to [detectedFrequencyHz].
     * Returns null if the preset has no notes.
     */
    fun nearestPresetMidiNote(
        detectedFrequencyHz: Double,
        preset: NotePreset,
        referenceFrequencyHz: Double = 440.0
    ): Int? {
        if (preset.orderedNotes.isEmpty()) return null
        val continuousMidi = frequencyToMidi(detectedFrequencyHz, referenceFrequencyHz)
        return preset.orderedNotes.minByOrNull { abs(continuousMidi - it.midiNote) }?.midiNote
    }

    /**
     * Resolves a stabilized detected frequency into an immutable [TuningReading]
     * according to [mode], [activePreset], and [settings].
     */
    fun resolveReading(
        detectedFrequencyHz: Double,
        clarity: Double,
        isSettled: Boolean,
        mode: TunerMode,
        activePreset: NotePreset?,
        settings: TunerSettings,
        timestampMs: Long
    ): TuningReading {
        val refA4 = settings.referenceFrequencyHz
        val targetMidi = when (mode) {
            is TunerMode.LockedNote -> mode.midiNote
            is TunerMode.PresetAuto -> {
                if (activePreset != null && activePreset.orderedNotes.isNotEmpty()) {
                    nearestPresetMidiNote(detectedFrequencyHz, activePreset, refA4)
                        ?: nearestMidiNote(detectedFrequencyHz, refA4)
                } else {
                    nearestMidiNote(detectedFrequencyHz, refA4)
                }
            }
            TunerMode.ChromaticAuto -> nearestMidiNote(detectedFrequencyHz, refA4)
        }

        val targetFreq = midiToFrequency(targetMidi, refA4)
        val rawCents = centsDeviation(detectedFrequencyHz, targetFreq)
        val cents = when (mode) {
            is TunerMode.LockedNote -> rawCents
            else -> rawCents
        }

        val status = classifyStatus(
            centsDeviation = cents,
            toleranceCents = settings.tuningToleranceCents,
            isSettled = isSettled
        )

        return TuningReading(
            detectedFrequencyHz = detectedFrequencyHz,
            targetFrequencyHz = targetFreq,
            midiNote = targetMidi,
            noteName = noteName(targetMidi, settings.noteNotation),
            octave = octave(targetMidi),
            centsDeviation = cents,
            tuningStatus = status,
            clarity = clarity,
            isValid = true,
            isSettled = isSettled,
            timestampMs = timestampMs
        )
    }

    /**
     * Formats signed cents deviation for UI display, e.g., "-12 cents", "+7 cents", "0 cents".
     */
    fun formatSignedCents(cents: Double): String {
        val rounded = cents.roundToInt()
        return when {
            rounded > 0 -> "+$rounded cents"
            rounded < 0 -> "$rounded cents"
            else -> "0 cents"
        }
    }

    /**
     * Formats the spoken status announcement, e.g.,
     * "A2, 7 cents flat." or "E3, 2 cents sharp, in tune."
     */
    fun formatAnnouncement(reading: TuningReading): String {
        if (!reading.isValid || !reading.isSettled || reading.midiNote == null || reading.octave == null) {
            return ""
        }
        val noteLabel = "${reading.noteName}${reading.octave}"
        val roundedCents = reading.centsDeviation.roundToInt()
        val absCents = abs(roundedCents)
        val centsWord = if (absCents == 1) "cent" else "cents"

        return when (reading.tuningStatus) {
            TuningStatus.IN_TUNE -> when {
                roundedCents == 0 -> "$noteLabel, in tune."
                roundedCents < 0 -> "$noteLabel, $absCents $centsWord flat, in tune."
                else -> "$noteLabel, $absCents $centsWord sharp, in tune."
            }
            TuningStatus.FLAT -> "$noteLabel, $absCents $centsWord flat."
            TuningStatus.SHARP -> "$noteLabel, $absCents $centsWord sharp."
            TuningStatus.NO_SIGNAL, TuningStatus.UNSTABLE -> ""
        }
    }
}
