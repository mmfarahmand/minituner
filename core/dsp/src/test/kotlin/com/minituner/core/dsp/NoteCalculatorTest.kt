package com.minituner.core.dsp

import com.minituner.core.dsp.model.NoteNotation
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.PresetNote
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteCalculatorTest {

    @Test
    fun midiAndFrequencyConversion_defaultA4() {
        assertEquals(69, NoteCalculator.nearestMidiNote(440.0, 440.0))
        assertEquals(440.0, NoteCalculator.midiToFrequency(69, 440.0), 1e-6)
        assertEquals(261.625565, NoteCalculator.midiToFrequency(60, 440.0), 1e-4)
        assertEquals(60, NoteCalculator.nearestMidiNote(261.625565, 440.0))
    }

    @Test
    fun customReferenceFrequency_recalculatesTargets() {
        assertEquals(432.0, NoteCalculator.midiToFrequency(69, 432.0), 1e-6)
        assertEquals(69, NoteCalculator.nearestMidiNote(432.0, 432.0))
    }

    @Test
    fun sharpAndFlatNotation_matchesMidiPitchClass() {
        assertEquals("C#4", NoteCalculator.formatNote(61, NoteNotation.SHARPS))
        assertEquals("Db4", NoteCalculator.formatNote(61, NoteNotation.FLATS))
        assertEquals("D#4", NoteCalculator.formatNote(63, NoteNotation.SHARPS))
        assertEquals("Eb4", NoteCalculator.formatNote(63, NoteNotation.FLATS))
    }

    @Test
    fun statusClassification_respectsToleranceAndSettledFlag() {
        assertEquals(TuningStatus.IN_TUNE, NoteCalculator.classifyStatus(0.0, 3, true))
        assertEquals(TuningStatus.IN_TUNE, NoteCalculator.classifyStatus(-3.0, 3, true))
        assertEquals(TuningStatus.IN_TUNE, NoteCalculator.classifyStatus(3.0, 3, true))
        assertEquals(TuningStatus.FLAT, NoteCalculator.classifyStatus(-3.1, 3, true))
        assertEquals(TuningStatus.SHARP, NoteCalculator.classifyStatus(3.1, 3, true))
        assertEquals(TuningStatus.UNSTABLE, NoteCalculator.classifyStatus(0.0, 3, false))
    }

    @Test
    fun presetAutoMode_matchesOnlyPresetNotes() {
        val preset = NotePreset(
            id = "p1",
            name = "Custom",
            orderedNotes = listOf(
                PresetNote("n1", 40, "Low E", 0),
                PresetNote("n2", 45, "A", 1)
            )
        )
        // Frequency of C3 (MIDI 48, ~130.81 Hz) must snap to preset note A2 (MIDI 45)
        val c3Freq = NoteCalculator.midiToFrequency(48, 440.0)
        val matched = NoteCalculator.nearestPresetMidiNote(c3Freq, preset, 440.0)
        assertEquals(45, matched)
    }

    @Test
    fun lockedNoteMode_preservesUnclampedCents() {
        val targetFreq = NoteCalculator.midiToFrequency(69, 440.0) // A4
        val detectedFreq = NoteCalculator.midiToFrequency(71, 440.0) // B4 (+200 cents)
        val reading = NoteCalculator.resolveReading(
            detectedFrequencyHz = detectedFreq,
            clarity = 0.95,
            isSettled = true,
            mode = TunerMode.LockedNote(midiNote = 69),
            activePreset = null,
            settings = TunerSettings(),
            timestampMs = 1L
        )
        assertEquals(69, reading.midiNote)
        assertEquals(targetFreq, reading.targetFrequencyHz, 1e-6)
        assertEquals(200.0, reading.centsDeviation, 0.01)
        assertEquals(TuningStatus.SHARP, reading.tuningStatus)
    }

    @Test
    fun formatAnnouncement_matchesExpectedStyle() {
        val flatReading = NoteCalculator.resolveReading(
            detectedFrequencyHz = NoteCalculator.midiToFrequency(45) * Math.pow(2.0, -7.0 / 1200.0),
            clarity = 0.95,
            isSettled = true,
            mode = TunerMode.ChromaticAuto,
            activePreset = null,
            settings = TunerSettings(),
            timestampMs = 1L
        )
        assertEquals("A2, 7 cents flat.", NoteCalculator.formatAnnouncement(flatReading))

        val inTuneSharp = NoteCalculator.resolveReading(
            detectedFrequencyHz = NoteCalculator.midiToFrequency(52) * Math.pow(2.0, 2.0 / 1200.0),
            clarity = 0.95,
            isSettled = true,
            mode = TunerMode.ChromaticAuto,
            activePreset = null,
            settings = TunerSettings(tuningToleranceCents = 3),
            timestampMs = 2L
        )
        assertEquals("E3, 2 cents sharp, in tune.", NoteCalculator.formatAnnouncement(inTuneSharp))
        assertTrue(NoteCalculator.formatSignedCents(7.0) == "+7 cents")
        assertTrue(NoteCalculator.formatSignedCents(-12.0) == "-12 cents")
        assertTrue(NoteCalculator.formatSignedCents(0.0) == "0 cents")
    }
}
