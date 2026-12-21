package com.minituner.core.dsp.mpm

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Basic signal-validity gate preventing random notes during silence or steady noise.
 * Does not perform advanced background-noise suppression.
 */
class SignalGate(
    val minRmsDbfs: Double = DEFAULT_MIN_RMS_DBFS,
    val minSnrMarginDb: Double = DEFAULT_MIN_SNR_MARGIN_DB,
    val minClarity: Double = DEFAULT_MIN_CLARITY
) {
    var noiseFloorDbfs: Double = -75.0
        private set

    var recentLevelDbfs: Double = -90.0
        private set

    /**
     * Computes RMS amplitude in dBFS for the first [length] samples of [buffer].
     */
    fun computeRmsDbfs(buffer: FloatArray, length: Int = buffer.size): Double {
        if (length <= 0) return SILENCE_DBFS
        var sumSq = 0.0
        for (i in 0 until length) {
            val s = buffer[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / length)
        if (rms <= 1e-10) return SILENCE_DBFS
        return (20.0 * log10(rms)).coerceAtLeast(SILENCE_DBFS)
    }

    /**
     * Updates the adaptive noise floor and returns true if [rmsDbfs] clears both
     * the absolute threshold and the required margin above the noise floor.
     */
    fun checkLevel(rmsDbfs: Double): Boolean {
        val marginRequired = noiseFloorDbfs + minSnrMarginDb
        val passesAbsolute = rmsDbfs >= minRmsDbfs
        val passesMargin = rmsDbfs >= marginRequired

        // Slowly adapt noise floor when signal is quiet or below current floor
        if (rmsDbfs < noiseFloorDbfs) {
            noiseFloorDbfs = noiseFloorDbfs * 0.90 + rmsDbfs * 0.10
        } else if (!passesAbsolute || rmsDbfs < noiseFloorDbfs + minSnrMarginDb * 0.5) {
            noiseFloorDbfs = noiseFloorDbfs * 0.98 + rmsDbfs * 0.02
        }
        noiseFloorDbfs = noiseFloorDbfs.coerceIn(SILENCE_DBFS, -35.0)

        // Track slowly decaying signal level for onset detection in PitchStabilizer
        recentLevelDbfs = if (rmsDbfs > recentLevelDbfs) {
            rmsDbfs
        } else {
            recentLevelDbfs * 0.92 + rmsDbfs * 0.08
        }

        return passesAbsolute && passesMargin
    }

    /**
     * Returns true if [rmsDbfs] represents a strong new onset compared to the recent level.
     */
    fun isOnset(rmsDbfs: Double, thresholdDb: Double = DEFAULT_ONSET_THRESHOLD_DB): Boolean {
        return rmsDbfs >= minRmsDbfs && (rmsDbfs - recentLevelDbfs) >= thresholdDb
    }

    fun reset() {
        noiseFloorDbfs = -75.0
        recentLevelDbfs = -90.0
    }

    companion object {
        const val SILENCE_DBFS = -120.0
        const val DEFAULT_MIN_RMS_DBFS = -60.0
        const val DEFAULT_MIN_SNR_MARGIN_DB = 8.0
        const val DEFAULT_MIN_CLARITY = 0.80
        const val DEFAULT_ONSET_THRESHOLD_DB = 7.0
    }
}
