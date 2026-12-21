package com.minituner.core.audio.output

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates clean, click-free sine-wave PCM buffers with raised-cosine fade-in/fade-out envelopes.
 */
object SineToneGenerator {

    private const val DEFAULT_AMPLITUDE = 0.45f
    private const val FADE_DURATION_MS = 8.0

    /**
     * Generates a mono 16-bit PCM sine wave at [frequencyHz] for [durationMs].
     */
    fun generatePcm16(
        frequencyHz: Double,
        durationMs: Int,
        sampleRateHz: Int,
        amplitude: Float = DEFAULT_AMPLITUDE
    ): ShortArray {
        val sampleCount = ((sampleRateHz * durationMs) / 1000.0).toInt().coerceAtLeast(1)
        val fadeSamples = ((sampleRateHz * FADE_DURATION_MS) / 1000.0).toInt()
            .coerceAtMost(sampleCount / 2)
        val output = ShortArray(sampleCount)
        val twoPiFreqOverRate = 2.0 * PI * frequencyHz / sampleRateHz

        for (i in 0 until sampleCount) {
            val env = envelope(i, sampleCount, fadeSamples)
            val sample = sin(twoPiFreqOverRate * i) * amplitude * env
            output[i] = (sample * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return output
    }

    /**
     * Generates silence of [durationMs] as mono 16-bit PCM samples.
     */
    fun generateSilencePcm16(durationMs: Int, sampleRateHz: Int): ShortArray {
        val sampleCount = ((sampleRateHz * durationMs) / 1000.0).toInt().coerceAtLeast(0)
        return ShortArray(sampleCount)
    }

    /**
     * Generates a two-beep sequence with [interBeepSilenceMs] gap as one contiguous buffer.
     */
    fun generateTwoBeepSequencePcm16(
        firstFrequencyHz: Double,
        secondFrequencyHz: Double,
        beepDurationMs: Int,
        interBeepSilenceMs: Int,
        sampleRateHz: Int,
        amplitude: Float = DEFAULT_AMPLITUDE
    ): ShortArray {
        val beep1 = generatePcm16(firstFrequencyHz, beepDurationMs, sampleRateHz, amplitude)
        val gap = generateSilencePcm16(interBeepSilenceMs, sampleRateHz)
        val beep2 = generatePcm16(secondFrequencyHz, beepDurationMs, sampleRateHz, amplitude)
        val combined = ShortArray(beep1.size + gap.size + beep2.size)
        beep1.copyInto(combined, destinationOffset = 0)
        gap.copyInto(combined, destinationOffset = beep1.size)
        beep2.copyInto(combined, destinationOffset = beep1.size + gap.size)
        return combined
    }

    private fun envelope(index: Int, totalSamples: Int, fadeSamples: Int): Double {
        if (fadeSamples <= 0) return 1.0
        return when {
            index < fadeSamples -> {
                0.5 * (1.0 - cos(PI * index / fadeSamples))
            }
            index >= totalSamples - fadeSamples -> {
                val tailIndex = totalSamples - 1 - index
                0.5 * (1.0 - cos(PI * tailIndex / fadeSamples))
            }
            else -> 1.0
        }
    }
}
