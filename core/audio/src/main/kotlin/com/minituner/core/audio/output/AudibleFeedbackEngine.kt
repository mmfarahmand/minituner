package com.minituner.core.audio.output

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.minituner.core.dsp.FrequencyNormalizer
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Pure-logic scheduler state for Minituner's audible feedback engine.
 * Extracted for deterministic JVM unit testing without Android AudioTrack.
 */
class FeedbackScheduler(
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private var lastStatus: TuningStatus? = null
    private var lastSequenceEndMs: Long = 0L
    private var hasFreshReadingSinceLastSequence: Boolean = true
    private var isPlaying: Boolean = false

    fun onSequenceStarted() {
        isPlaying = true
        hasFreshReadingSinceLastSequence = false
    }

    fun onSequenceFinished() {
        isPlaying = false
        lastSequenceEndMs = nowMs()
    }

    fun onFreshReading() {
        hasFreshReadingSinceLastSequence = true
    }

    /**
     * Evaluates whether a new feedback sequence should begin immediately.
     * Returns true for:
     * 1. First valid settled tuning status.
     * 2. Tuning status changed (cancels outdated sequence).
     * 3. Repeat interval elapsed AND a fresh valid reading arrived since last playback.
     */
    fun shouldPlay(
        reading: TuningReading,
        enabled: Boolean,
        repeatIntervalMs: Int
    ): Boolean {
        if (!enabled || !reading.isValid || !reading.isSettled) {
            lastStatus = null
            return false
        }
        val status = reading.tuningStatus
        if (status != TuningStatus.FLAT && status != TuningStatus.SHARP && status != TuningStatus.IN_TUNE) {
            lastStatus = null
            return false
        }

        val statusChanged = lastStatus != status
        if (statusChanged) {
            lastStatus = status
            return true
        }

        if (isPlaying) return false
        val elapsed = nowMs() - lastSequenceEndMs
        return hasFreshReadingSinceLastSequence && elapsed >= repeatIntervalMs
    }

    fun shouldCancelActive(reading: TuningReading, enabled: Boolean): Boolean {
        if (!enabled || !reading.isValid || !reading.isSettled) return true
        val status = reading.tuningStatus
        if (status != TuningStatus.FLAT && status != TuningStatus.SHARP && status != TuningStatus.IN_TUNE) {
            return true
        }
        return lastStatus != null && lastStatus != status
    }

    fun reset() {
        lastStatus = null
        lastSequenceEndMs = 0L
        hasFreshReadingSinceLastSequence = true
        isPlaying = false
    }
}

/**
 * Plays Minituner's programmatic two-beep audible feedback using Android AudioTrack.
 *
 * Uses USAGE_ASSISTANCE_SONIFICATION and CONTENT_TYPE_SONIFICATION.
 * Never requests exclusive audio focus and never uses MODE_IN_COMMUNICATION.
 */
class AudibleFeedbackEngine(
    private val selfDetectionGate: SelfDetectionGate,
    private val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val scheduler = FeedbackScheduler()
    private val lock = Any()
    private var activeJob: Job? = null
    private var activeTrack: AudioTrack? = null

    fun onReading(reading: TuningReading, settings: TunerSettings) {
        if (reading.isValid && reading.isSettled) {
            scheduler.onFreshReading()
        }

        if (!settings.audibleFeedbackEnabled || !reading.isValid || !reading.isSettled) {
            if (scheduler.shouldCancelActive(reading, settings.audibleFeedbackEnabled)) {
                stopCurrentPlayback()
                scheduler.shouldPlay(reading, false, settings.feedbackRepeatIntervalMs)
            }
            return
        }

        val tonePair = FrequencyNormalizer.buildFeedbackTonePair(
            measuredFrequencyHz = reading.detectedFrequencyHz,
            status = reading.tuningStatus
        ) ?: return

        val shouldCancel = scheduler.shouldCancelActive(reading, settings.audibleFeedbackEnabled)
        val shouldStart = scheduler.shouldPlay(
            reading = reading,
            enabled = settings.audibleFeedbackEnabled,
            repeatIntervalMs = settings.feedbackRepeatIntervalMs
        )

        if (!shouldStart) return
        if (shouldCancel) {
            stopCurrentPlayback()
        }

        val pcm = SineToneGenerator.generateTwoBeepSequencePcm16(
            firstFrequencyHz = tonePair.firstFrequencyHz,
            secondFrequencyHz = tonePair.secondFrequencyHz,
            beepDurationMs = settings.feedbackDurationMs,
            interBeepSilenceMs = INTER_BEEP_SILENCE_MS,
            sampleRateHz = sampleRateHz
        )
        startPlayback(pcm)
    }

    private fun startPlayback(pcm: ShortArray) {
        synchronized(lock) {
            activeJob?.cancel()
            releaseActiveTrack()

            val job = scope.launch {
                scheduler.onSequenceStarted()
                selfDetectionGate.setOutputPlaying(true)
                var track: AudioTrack? = null
                try {
                    val attributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()

                    val format = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()

                    track = AudioTrack.Builder()
                        .setAudioAttributes(attributes)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(pcm.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()

                    synchronized(lock) {
                        activeTrack = track
                    }

                    track.write(pcm, 0, pcm.size)
                    track.play()

                    val totalDurationMs = (pcm.size * 1000L) / sampleRateHz
                    val deadline = System.currentTimeMillis() + totalDurationMs + 25L
                    while (isActive && System.currentTimeMillis() < deadline) {
                        Thread.sleep(15L)
                    }
                } catch (_: CancellationException) {
                    // Expected when superseded by a newer tuning status or backgrounded
                } catch (_: Throwable) {
                    // Do not crash audio feedback on transient AudioTrack errors
                } finally {
                    try {
                        track?.stop()
                    } catch (_: Throwable) {
                    }
                    try {
                        track?.release()
                    } catch (_: Throwable) {
                    }
                    synchronized(lock) {
                        if (activeTrack === track) activeTrack = null
                    }
                    selfDetectionGate.setOutputPlaying(false)
                    scheduler.onSequenceFinished()
                }
            }
            activeJob = job
        }
    }

    fun stopCurrentPlayback() {
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = null
            releaseActiveTrack()
            selfDetectionGate.setOutputPlaying(false)
            scheduler.reset()
        }
    }

    fun release() {
        stopCurrentPlayback()
        scope.cancel()
    }

    private fun releaseActiveTrack() {
        val track = activeTrack ?: return
        activeTrack = null
        try {
            track.stop()
        } catch (_: Throwable) {
        }
        try {
            track.release()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 48_000
        const val INTER_BEEP_SILENCE_MS = 100
    }
}
