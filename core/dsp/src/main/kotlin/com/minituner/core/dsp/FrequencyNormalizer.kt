package com.minituner.core.dsp

import com.minituner.core.dsp.model.FeedbackTonePair
import com.minituner.core.dsp.model.TuningStatus
import kotlin.math.pow

/**
 * Normalizes stabilized measured fundamental frequencies into A3..A4 (220..440 Hz)
 * for Minituner's audible feedback engine and builds exact two-beep tone pairs.
 */
object FrequencyNormalizer {

    const val MIN_FEEDBACK_FREQUENCY_HZ = 220.0 // A3
    const val MAX_FEEDBACK_FREQUENCY_HZ = 440.0 // A4

    /** Exact equal-tempered major-second frequency ratio: 2^(2/12). */
    val MAJOR_SECOND_RATIO: Double = 2.0.pow(2.0 / 12.0)

    /**
     * Transposes [frequencyHz] by octaves into the closed interval [220.0, 440.0] Hz,
     * preserving pitch class and cents deviation.
     */
    fun normalizeToA3A4(frequencyHz: Double): Double {
        require(frequencyHz > 0.0 && frequencyHz.isFinite()) {
            "Frequency must be finite and positive"
        }
        var normalized = frequencyHz
        while (normalized < MIN_FEEDBACK_FREQUENCY_HZ) {
            normalized *= 2.0
        }
        while (normalized > MAX_FEEDBACK_FREQUENCY_HZ) {
            normalized /= 2.0
        }
        return normalized
    }

    /**
     * Computes the exact two-beep feedback frequencies from the ACTUAL stabilized
     * measured frequency (never replaced by the equal-tempered target frequency).
     *
     * - FLAT: first = normalized / 2^(2/12), second = normalized
     * - SHARP: first = normalized * 2^(2/12), second = normalized
     * - IN_TUNE: first = normalized, second = normalized
     *
     * The major-second first beep is left unwrapped to preserve interval direction.
     */
    fun buildFeedbackTonePair(
        measuredFrequencyHz: Double,
        status: TuningStatus
    ): FeedbackTonePair? {
        if (measuredFrequencyHz <= 0.0 || !measuredFrequencyHz.isFinite()) return null
        val second = normalizeToA3A4(measuredFrequencyHz)
        val first = when (status) {
            TuningStatus.FLAT -> second / MAJOR_SECOND_RATIO
            TuningStatus.SHARP -> second * MAJOR_SECOND_RATIO
            TuningStatus.IN_TUNE -> second
            TuningStatus.NO_SIGNAL, TuningStatus.UNSTABLE -> return null
        }
        return FeedbackTonePair(
            firstFrequencyHz = first,
            secondFrequencyHz = second,
            status = status
        )
    }
}
