package com.minituner.core.audio.output

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Plays the exact equal-tempered target frequency at its original octave (untransposed).
 * Completely separate from the audible feedback engine.
 * Coordinates with [SelfDetectionGate] so the microphone ignores playback and its 250 ms tail.
 */
class ReferenceTonePlayer(
    private val selfDetectionGate: SelfDetectionGate,
    private val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var activeJob: Job? = null
    private var activeTrack: AudioTrack? = null

    fun playTargetTone(frequencyHz: Double, durationMs: Int = DEFAULT_DURATION_MS) {
        if (!frequencyHz.isFinite() || frequencyHz <= 0.0) return
        stop()

        val pcm = SineToneGenerator.generatePcm16(
            frequencyHz = frequencyHz,
            durationMs = durationMs,
            sampleRateHz = sampleRateHz,
            amplitude = 0.45f
        )

        synchronized(lock) {
            activeJob = scope.launch {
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

                    val deadline = System.currentTimeMillis() + durationMs + 25L
                    while (isActive && System.currentTimeMillis() < deadline) {
                        Thread.sleep(15L)
                    }
                } catch (_: CancellationException) {
                } catch (_: Throwable) {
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
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = null
            val track = activeTrack
            activeTrack = null
            if (track != null) {
                try {
                    track.stop()
                } catch (_: Throwable) {
                }
                try {
                    track.release()
                } catch (_: Throwable) {
                }
            }
            selfDetectionGate.setOutputPlaying(false)
        }
    }

    fun release() {
        stop()
        scope.cancel()
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 48_000
        const val DEFAULT_DURATION_MS = 1000
    }
}
