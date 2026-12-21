package com.minituner.core.audio

import android.media.MediaRecorder
import com.minituner.core.audio.capture.PermittedMicrophoneSource
import com.minituner.core.audio.output.FeedbackScheduler
import com.minituner.core.audio.output.SelfDetectionGate
import com.minituner.core.dsp.model.MicrophoneSourcePreference
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLogicTest {

    @Test
    fun permittedSources_neverIncludeProhibitedSources() {
        val prohibited = setOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_CALL
        )
        for (pref in MicrophoneSourcePreference.entries) {
            val candidates = PermittedMicrophoneSource.candidatesFor(pref, apiLevel = 35)
            for (candidate in candidates) {
                assertFalse(
                    "Prohibited source ${candidate.displayName} found for $pref",
                    candidate.audioSourceId in prohibited
                )
            }
        }
    }

    @Test
    fun selfDetectionGate_enforcesOutputAndSpeechTailsAndReset() {
        var now = 1000L
        val gate = SelfDetectionGate(nowMs = { now }, outputTailMs = 250L, speechTailMs = 400L)

        assertFalse(gate.isSuspended())
        gate.setOutputPlaying(true)
        assertTrue(gate.isSuspended())

        gate.setOutputPlaying(false)
        now = 1200L
        assertTrue("Should still be muted within 250ms tail", gate.isSuspended())

        now = 1250L
        assertFalse("Should reopen after 250ms tail", gate.isSuspended())
        assertTrue("Should request stabilizer reset after reopening", gate.consumeStabilizerReset())
        assertFalse(gate.consumeStabilizerReset())

        gate.setScreenReaderSpeaking(true)
        assertTrue(gate.isSuspended())
        gate.setScreenReaderSpeaking(false)
        now = 1600L
        assertTrue("Should still be muted within 400ms speech tail", gate.isSuspended())
        now = 1650L
        assertFalse(gate.isSuspended())
        assertTrue(gate.consumeStabilizerReset())
    }

    @Test
    fun feedbackScheduler_handlesImmediateStatusChangeAndRepeatTiming() {
        var now = 0L
        val scheduler = FeedbackScheduler(nowMs = { now })

        val flat = TuningReading(
            detectedFrequencyHz = 270.0,
            midiNote = 61,
            centsDeviation = -10.0,
            tuningStatus = TuningStatus.FLAT,
            isValid = true,
            isSettled = true
        )
        val sharp = flat.copy(detectedFrequencyHz = 285.0, centsDeviation = 10.0, tuningStatus = TuningStatus.SHARP)

        assertTrue(scheduler.shouldPlay(flat, enabled = true, repeatIntervalMs = 1000))
        scheduler.onSequenceStarted()
        scheduler.onSequenceFinished()

        // Same status before repeat interval elapses -> do not repeat
        now = 500L
        scheduler.onFreshReading()
        assertFalse(scheduler.shouldPlay(flat, enabled = true, repeatIntervalMs = 1000))

        // After interval with fresh reading -> repeat
        now = 1100L
        assertTrue(scheduler.shouldPlay(flat, enabled = true, repeatIntervalMs = 1000))

        // Status change triggers immediate cancellation and new playback
        scheduler.onSequenceStarted()
        assertTrue(scheduler.shouldCancelActive(sharp, enabled = true))
        assertTrue(scheduler.shouldPlay(sharp, enabled = true, repeatIntervalMs = 1000))
    }
}
