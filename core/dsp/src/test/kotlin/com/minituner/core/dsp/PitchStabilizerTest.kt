package com.minituner.core.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2

class PitchStabilizerTest {

    private fun centsDiff(a: Double, b: Double): Double = abs(1200.0 * log2(a / b))

    @Test
    fun settling_requiresFourConsecutiveMeasurementsWithinTwelveCents() {
        val stabilizer = PitchStabilizer()
        assertFalse(stabilizer.process(440.0).isSettled)
        assertFalse(stabilizer.process(440.3).isSettled)
        assertFalse(stabilizer.process(439.8).isSettled)
        assertTrue(stabilizer.process(440.1).isSettled)
    }

    @Test
    fun medianFilter_rejectsSingleOutlier() {
        val stabilizer = PitchStabilizer()
        repeat(4) { stabilizer.process(440.0) }
        val outlierResult = stabilizer.process(600.0)
        assertTrue(
            "Single outlier should not pull stabilized pitch far from 440 Hz (got ${outlierResult.frequencyHz})",
            centsDiff(outlierResult.frequencyHz, 440.0) < 20.0
        )
    }

    @Test
    fun octaveAnchoring_correctsIsolatedOctaveFlip() {
        val stabilizer = PitchStabilizer()
        repeat(4) { stabilizer.process(220.0) }
        val flipResult = stabilizer.process(440.0, isOnset = false)
        assertTrue(
            "Octave flip should anchor back near 220 Hz (got ${flipResult.frequencyHz})",
            centsDiff(flipResult.frequencyHz, 220.0) < 15.0
        )
    }

    @Test
    fun onsetReset_allowsGenuineNoteChangeAcrossOctave() {
        val stabilizer = PitchStabilizer()
        repeat(4) { stabilizer.process(220.0) }
        val r1 = stabilizer.process(440.0, isOnset = true)
        assertTrue("Strong onset should allow switching to 440 Hz (got ${r1.frequencyHz})", centsDiff(r1.frequencyHz, 440.0) < 5.0)
        assertTrue(r1.isValid)
    }

    @Test
    fun noteChange_resetsSettlingAndFollowsNewPitch() {
        val stabilizer = PitchStabilizer()
        repeat(4) { stabilizer.process(440.0) }
        // Feed genuine note change to 330 Hz (E4):
        // median-of-5 flips on the 3rd sample (settlingCount = 1) and settles on the 6th (settlingCount = 4).
        repeat(3) { stabilizer.process(330.0) }
        val mid = stabilizer.process(330.0)
        assertEquals(330.0, mid.frequencyHz, 2.0)
        assertFalse(mid.isSettled)

        stabilizer.process(330.0)
        val settled = stabilizer.process(330.0)
        assertEquals(330.0, settled.frequencyHz, 2.0)
        assertTrue(settled.isSettled)
    }

    @Test
    fun harmonicAnchor_releasesForSustainedTwelfthJump() {
        val stabilizer = PitchStabilizer()
        repeat(4) { stabilizer.process(220.0) }
        // First two 660 Hz readings remain anchored, third sustained reading breaks free
        stabilizer.process(660.0, isOnset = false)
        stabilizer.process(660.0, isOnset = false)
        repeat(6) { stabilizer.process(660.0, isOnset = false) }
        val result = stabilizer.process(660.0, isOnset = false)
        assertTrue(
            "Sustained twelfth jump should settle near 660 Hz (got ${result.frequencyHz})",
            centsDiff(result.frequencyHz, 660.0) < 15.0
        )
        assertTrue(result.isSettled)
    }
}
