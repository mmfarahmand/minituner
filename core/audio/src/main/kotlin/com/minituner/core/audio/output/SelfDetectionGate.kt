package com.minituner.core.audio.output

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Prevents Minituner from interpreting its own AudioTrack output (audible feedback
 * or reference tones) or screen-reader speech announcements as instrument input.
 *
 * - During AudioTrack playback + [OUTPUT_TAIL_MS] (250 ms): suspend DSP, hold last UI state.
 * - During screen-reader speech + [SPEECH_TAIL_MS] (400 ms): suspend DSP, ignore frames.
 * - When reopening after any suppression window: requests a PitchStabilizer reset.
 */
class SelfDetectionGate(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val outputTailMs: Long = OUTPUT_TAIL_MS,
    private val speechTailMs: Long = SPEECH_TAIL_MS
) {
    private val outputPlaying = AtomicBoolean(false)
    private val outputMuteUntilMs = AtomicLong(0L)

    private val speechPlaying = AtomicBoolean(false)
    private val speechMuteUntilMs = AtomicLong(0L)

    private val wasSuspended = AtomicBoolean(false)
    private val needsStabilizerReset = AtomicBoolean(false)

    fun setOutputPlaying(isPlaying: Boolean) {
        val prev = outputPlaying.getAndSet(isPlaying)
        if (!isPlaying && prev) {
            outputMuteUntilMs.set(nowMs() + outputTailMs)
        }
        if (isPlaying) {
            needsStabilizerReset.set(true)
        }
    }

    fun setScreenReaderSpeaking(isSpeaking: Boolean) {
        val prev = speechPlaying.getAndSet(isSpeaking)
        if (!isSpeaking && prev) {
            speechMuteUntilMs.set(nowMs() + speechTailMs)
        }
        if (isSpeaking) {
            needsStabilizerReset.set(true)
        }
    }

    /**
     * Returns true if microphone frames should currently be ignored.
     * Tracks transition from suspended -> active so the DSP stabilizer is reset.
     */
    fun isSuspended(): Boolean {
        val now = nowMs()
        val suspended =
            outputPlaying.get() ||
                now < outputMuteUntilMs.get() ||
                speechPlaying.get() ||
                now < speechMuteUntilMs.get()

        if (suspended) {
            wasSuspended.set(true)
            return true
        }

        if (wasSuspended.compareAndSet(true, false)) {
            needsStabilizerReset.set(true)
        }
        return false
    }

    /**
     * Returns true once after a suppression period ends, indicating the caller
     * should reset the pitch stabilizer before accepting new measurements.
     */
    fun consumeStabilizerReset(): Boolean = needsStabilizerReset.getAndSet(false)

    fun isScreenReaderActiveOrTail(): Boolean {
        return speechPlaying.get() || nowMs() < speechMuteUntilMs.get()
    }

    fun reset() {
        outputPlaying.set(false)
        outputMuteUntilMs.set(0L)
        speechPlaying.set(false)
        speechMuteUntilMs.set(0L)
        wasSuspended.set(false)
        needsStabilizerReset.set(false)
    }

    companion object {
        const val OUTPUT_TAIL_MS = 250L
        const val SPEECH_TAIL_MS = 400L
    }
}
