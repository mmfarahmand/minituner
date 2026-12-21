package com.minituner.core.dsp

import com.minituner.core.dsp.model.TuningStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class FrequencyNormalizerTest {

    @Test
    fun normalizeToA3A4_wrapsOctavesCorrectly() {
        val cSharp4 = NoteCalculator.midiToFrequency(61, 440.0) // ~277.18 Hz
        val cSharp3 = NoteCalculator.midiToFrequency(49, 440.0)
        val cSharp5 = NoteCalculator.midiToFrequency(73, 440.0)

        assertEquals(cSharp4, FrequencyNormalizer.normalizeToA3A4(cSharp3), 1e-6)
        assertEquals(cSharp4, FrequencyNormalizer.normalizeToA3A4(cSharp4), 1e-6)
        assertEquals(cSharp4, FrequencyNormalizer.normalizeToA3A4(cSharp5), 1e-6)
        assertEquals(220.0, FrequencyNormalizer.normalizeToA3A4(220.0), 1e-6)
        assertEquals(440.0, FrequencyNormalizer.normalizeToA3A4(440.0), 1e-6)
    }

    @Test
    fun cSharp4FeedbackPairs_useExpectedIntervals() {
        val b3 = NoteCalculator.midiToFrequency(59, 440.0)
        val cSharp4 = NoteCalculator.midiToFrequency(61, 440.0)
        val dSharp4 = NoteCalculator.midiToFrequency(63, 440.0)

        val flat = FrequencyNormalizer.buildFeedbackTonePair(cSharp4, TuningStatus.FLAT)!!
        assertEquals(b3, flat.firstFrequencyHz, 1e-4)
        assertEquals(cSharp4, flat.secondFrequencyHz, 1e-4)

        val sharp = FrequencyNormalizer.buildFeedbackTonePair(cSharp4, TuningStatus.SHARP)!!
        assertEquals(dSharp4, sharp.firstFrequencyHz, 1e-4)
        assertEquals(cSharp4, sharp.secondFrequencyHz, 1e-4)

        val inTune = FrequencyNormalizer.buildFeedbackTonePair(cSharp4, TuningStatus.IN_TUNE)!!
        assertEquals(cSharp4, inTune.firstFrequencyHz, 1e-4)
        assertEquals(cSharp4, inTune.secondFrequencyHz, 1e-4)
    }

    @Test
    fun feedbackPair_preservesMeasuredCentsDeviation() {
        val cSharp4 = NoteCalculator.midiToFrequency(61, 440.0)
        val detunedCSharp3 = (cSharp4 / 2.0) * 2.0.pow(-10.0 / 1200.0) // 10 cents flat
        val expectedNormalized = cSharp4 * 2.0.pow(-10.0 / 1200.0)

        val pair = FrequencyNormalizer.buildFeedbackTonePair(detunedCSharp3, TuningStatus.FLAT)
        assertNotNull(pair)
        assertEquals(expectedNormalized, pair!!.secondFrequencyHz, 1e-6)
        assertEquals(expectedNormalized / FrequencyNormalizer.MAJOR_SECOND_RATIO, pair.firstFrequencyHz, 1e-6)
    }

    @Test
    fun majorSecondFirstBeep_isNotOctaveWrapped() {
        val a3Flat = FrequencyNormalizer.buildFeedbackTonePair(220.0, TuningStatus.FLAT)!!
        assertTrue("G3 should remain below 220 Hz", a3Flat.firstFrequencyHz < 220.0)
        assertEquals(220.0, a3Flat.secondFrequencyHz, 1e-6)

        val a4Sharp = FrequencyNormalizer.buildFeedbackTonePair(440.0, TuningStatus.SHARP)!!
        assertTrue("B4 should remain above 440 Hz", a4Sharp.firstFrequencyHz > 440.0)
        assertEquals(440.0, a4Sharp.secondFrequencyHz, 1e-6)
    }

    @Test
    fun invalidOrUnstableStatus_returnsNull() {
        assertNull(FrequencyNormalizer.buildFeedbackTonePair(440.0, TuningStatus.NO_SIGNAL))
        assertNull(FrequencyNormalizer.buildFeedbackTonePair(440.0, TuningStatus.UNSTABLE))
    }
}
