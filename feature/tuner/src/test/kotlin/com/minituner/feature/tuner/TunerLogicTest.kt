package com.minituner.feature.tuner

import com.minituner.core.dsp.model.AnnouncementRate
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TunerLogicTest {

    private fun reading(
        midi: Int = 69,
        note: String = "A",
        octave: Int = 4,
        cents: Double = -5.0,
        status: TuningStatus = TuningStatus.FLAT,
        settled: Boolean = true
    ): TuningReading = TuningReading(
        detectedFrequencyHz = 440.0,
        targetFrequencyHz = 440.0,
        midiNote = midi,
        noteName = note,
        octave = octave,
        centsDeviation = cents,
        tuningStatus = status,
        clarity = 0.95,
        isValid = true,
        isSettled = settled
    )

    @Test
    fun announcer_throttlesAndCoalescesAndRespectsThreshold() {
        var now = 1000L
        val announcer = ScreenReaderAnnouncer(nowMs = { now })

        // First stable reading announces immediately
        val first = announcer.onReading(reading(cents = -7.0), enabled = true, rate = AnnouncementRate.NORMAL)
        assertEquals("A4, 7 cents flat.", first)

        // Small 1-cent shift ignored
        now = 2000L
        assertNull(announcer.onReading(reading(cents = -6.0), enabled = true, rate = AnnouncementRate.NORMAL))

        // Significant 4-cent shift announces
        assertEquals(
            "A4, 11 cents flat.",
            announcer.onReading(reading(cents = -11.0), enabled = true, rate = AnnouncementRate.NORMAL)
        )

        // Within 750ms throttle window -> coalesced, then flushed with latest reading
        now = 2200L
        assertNull(announcer.onReading(reading(cents = -15.0), enabled = true, rate = AnnouncementRate.NORMAL))
        now = 2400L
        assertNull(announcer.onReading(reading(cents = -20.0), enabled = true, rate = AnnouncementRate.NORMAL))
        now = 2800L
        assertEquals("A4, 20 cents flat.", announcer.flushIfReady(enabled = true, rate = AnnouncementRate.NORMAL))
    }

    @Test
    fun announcer_disabledReturnsNull() {
        val announcer = ScreenReaderAnnouncer()
        assertNull(announcer.onReading(reading(), enabled = false, rate = AnnouncementRate.FAST))
    }

    @Test
    fun autoAdvance_requires500msInTuneAndStopsAtEnd() {
        var now = 0L
        val controller = AutoAdvanceController(holdDurationMs = 500L, nowMs = { now })
        val inTune = reading(cents = 0.0, status = TuningStatus.IN_TUNE, settled = true)
        val flat = reading(cents = -10.0, status = TuningStatus.FLAT, settled = true)

        assertFalse(controller.onReading(inTune, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = true))
        now = 300L
        assertFalse(controller.onReading(inTune, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = true))
        // Interruption resets hold timer
        assertFalse(controller.onReading(flat, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = true))
        now = 400L
        assertFalse(controller.onReading(inTune, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = true))
        now = 900L
        assertTrue(controller.onReading(inTune, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = true))

        // At last note (hasNextNote = false), never advances
        controller.onTargetNoteChanged()
        now = 1000L
        assertFalse(controller.onReading(inTune, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = false))
        now = 2000L
        assertFalse(controller.onReading(inTune, autoAdvanceEnabled = true, isLockedPresetNote = true, hasNextNote = false))
        assertNotNull(inTune)
    }
}
