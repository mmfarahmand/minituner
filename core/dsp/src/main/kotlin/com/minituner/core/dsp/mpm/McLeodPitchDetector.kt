package com.minituner.core.dsp.mpm

import com.minituner.core.dsp.model.PitchCandidate
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Pure-Kotlin implementation of the McLeod Pitch Method (MPM) using the
 * Normalized Square Difference Function (NSDF) with positive-going zero-crossing
 * key maxima selection and parabolic sub-sample interpolation.
 *
 * Zero Android dependencies. Zero per-frame heap allocations after construction.
 */
class McLeodPitchDetector(
    val sampleRateHz: Double,
    val minFrequencyHz: Double = DEFAULT_MIN_FREQUENCY_HZ,
    val maxFrequencyHz: Double = DEFAULT_MAX_FREQUENCY_HZ,
    val peakSelectionThreshold: Double = DEFAULT_PEAK_THRESHOLD,
    val clarityThreshold: Double = SignalGate.DEFAULT_MIN_CLARITY,
    val maxWindowSize: Int = ceil(PERIODS_PER_WINDOW * sampleRateHz / minFrequencyHz).toInt(),
    val fullSampleRateHz: Double = sampleRateHz
) {
    init {
        require(sampleRateHz > 0.0) { "Sample rate must be positive" }
        require(minFrequencyHz > 0.0 && maxFrequencyHz > minFrequencyHz) {
            "Invalid frequency range"
        }
        require(peakSelectionThreshold in 0.1..1.0) {
            "Peak selection threshold must be in [0.1, 1.0]"
        }
        require(clarityThreshold in 0.0..1.0) {
            "Clarity threshold must be in [0.0, 1.0]"
        }
    }

    private val minLag: Int = (floor(sampleRateHz / maxFrequencyHz).toInt() - 2).coerceAtLeast(2)
    private val maxLag: Int = (ceil(sampleRateHz / minFrequencyHz).toInt() + 4)
        .coerceAtMost((maxWindowSize / 2).coerceAtLeast(minLag + 1))

    // Pre-allocated scratch buffers (zero allocations during detect())
    private val nsdf = DoubleArray(maxLag + 4)
    private val keyMaxLags = IntArray(maxLag / 2 + 2)
    private val keyMaxValues = DoubleArray(maxLag / 2 + 2)
    private val refineNsdf = DoubleArray(REFINE_RADIUS * 2 + 5)

    /**
     * Runs MPM on the first [windowSize] samples of [samples].
     *
     * When [fullRateSamples] is provided with [fullRateLength] > 0 and the coarse
     * decimated estimate exceeds [FULL_RATE_REFINE_THRESHOLD_HZ], performs a narrow
     * full-rate NSDF refinement (same MPM algorithm + parabolic interpolation) so
     * high-frequency accuracy remains well below 1 cent.
     */
    fun detect(
        samples: FloatArray,
        windowSize: Int = samples.size.coerceAtMost(maxWindowSize),
        rmsDbfs: Double = 0.0,
        fullRateSamples: FloatArray? = null,
        fullRateLength: Int = 0
    ): PitchCandidate {
        val effectiveWindow = windowSize.coerceAtMost(samples.size).coerceAtMost(maxWindowSize)
        val effectiveMaxLag = maxLag.coerceAtMost(effectiveWindow - 4)
        if (effectiveMaxLag <= minLag + 1) {
            return PitchCandidate.invalid(rmsDbfs)
        }

        // Compute total energy for incremental m(tau)
        var totalEnergy = 0.0
        for (i in 0 until effectiveWindow) {
            val s = samples[i].toDouble()
            totalEnergy += s * s
        }
        if (totalEnergy <= 1e-12) {
            return PitchCandidate.invalid(rmsDbfs)
        }

        // Compute NSDF(tau) = 2 * r(tau) / m(tau)
        nsdf[0] = 1.0
        var m = 2.0 * totalEnergy
        for (tau in 1..effectiveMaxLag) {
            val limit = effectiveWindow - tau
            // Exact incremental update: drop x[tau - 1]^2 and x[effectiveWindow - tau]^2
            val leftOut = samples[tau - 1].toDouble()
            val rightOut = samples[effectiveWindow - tau].toDouble()
            m -= (leftOut * leftOut + rightOut * rightOut)
            if (m <= 1e-12) {
                nsdf[tau] = 0.0
                continue
            }

            var r = 0.0
            for (n in 0 until limit) {
                r += samples[n].toDouble() * samples[n + tau].toDouble()
            }
            nsdf[tau] = (2.0 * r / m).coerceIn(-1.0, 1.0)
        }

        // Find key maxima between positive-going and negative-going zero crossings
        var keyCount = 0
        var globalMaxValue = 0.0
        var passedInitialZero = false
        var inPositiveLobe = false
        var currentMaxLag = 0
        var currentMaxValue = Double.NEGATIVE_INFINITY

        for (tau in 1..effectiveMaxLag) {
            val value = nsdf[tau]
            if (!passedInitialZero) {
                if (value <= 0.0) {
                    passedInitialZero = true
                }
                continue
            }

            if (value > 0.0) {
                if (tau >= minLag) {
                    if (!inPositiveLobe) {
                        inPositiveLobe = true
                        currentMaxLag = tau
                        currentMaxValue = value
                    } else if (value > currentMaxValue) {
                        currentMaxLag = tau
                        currentMaxValue = value
                    }
                }
            } else if (inPositiveLobe) {
                if (currentMaxValue > 0.0 && keyCount < keyMaxLags.size) {
                    val peakVal = parabolicPeakValue(nsdf, currentMaxLag, effectiveMaxLag)
                    keyMaxLags[keyCount] = currentMaxLag
                    keyMaxValues[keyCount] = peakVal
                    if (peakVal > globalMaxValue) {
                        globalMaxValue = peakVal
                    }
                    keyCount++
                }
                inPositiveLobe = false
                currentMaxValue = Double.NEGATIVE_INFINITY
            }
        }

        // Handle a positive lobe ending at the boundary
        if (inPositiveLobe && currentMaxValue > 0.0 && currentMaxLag < effectiveMaxLag && keyCount < keyMaxLags.size) {
            val peakVal = parabolicPeakValue(nsdf, currentMaxLag, effectiveMaxLag)
            keyMaxLags[keyCount] = currentMaxLag
            keyMaxValues[keyCount] = peakVal
            if (peakVal > globalMaxValue) {
                globalMaxValue = peakVal
            }
            keyCount++
        }

        if (keyCount == 0 || globalMaxValue < clarityThreshold) {
            return PitchCandidate(
                frequencyHz = 0.0,
                clarity = globalMaxValue.coerceIn(0.0, 1.0),
                peakValue = globalMaxValue,
                rmsDbfs = rmsDbfs,
                isValid = false
            )
        }

        // Select the FIRST key maximum >= threshold * globalMaxValue
        val cutoff = peakSelectionThreshold * globalMaxValue
        var selectedLag = keyMaxLags[0]
        var selectedValue = keyMaxValues[0]
        for (i in 0 until keyCount) {
            if (keyMaxValues[i] >= cutoff) {
                selectedLag = keyMaxLags[i]
                selectedValue = keyMaxValues[i]
                break
            }
        }

        val refinedPeriod = parabolicInterpolateLag(nsdf, selectedLag, effectiveMaxLag)
        if (refinedPeriod <= 0.0) {
            return PitchCandidate.invalid(rmsDbfs)
        }

        var frequencyHz = sampleRateHz / refinedPeriod
        var clarity = selectedValue.coerceIn(0.0, 1.0)

        // Optional full-rate NSDF refinement for high frequencies (still pure MPM)
        if (
            fullRateSamples != null &&
            fullRateLength > 0 &&
            fullSampleRateHz > sampleRateHz &&
            frequencyHz >= FULL_RATE_REFINE_THRESHOLD_HZ
        ) {
            val refined = refineAtFullRate(
                samples = fullRateSamples,
                length = fullRateLength,
                coarseFrequencyHz = frequencyHz
            )
            if (refined != null) {
                frequencyHz = refined.first
                clarity = refined.second
            }
        }

        val inRange = frequencyHz in (minFrequencyHz * 0.98)..(maxFrequencyHz * 1.02)
        return PitchCandidate(
            frequencyHz = frequencyHz,
            clarity = clarity,
            peakValue = selectedValue,
            rmsDbfs = rmsDbfs,
            isValid = inRange && clarity >= clarityThreshold
        )
    }

    /**
     * Narrows lag estimation around [coarseFrequencyHz] using full-rate samples
     * with the same MPM NSDF formula and parabolic interpolation.
     */
    private fun refineAtFullRate(
        samples: FloatArray,
        length: Int,
        coarseFrequencyHz: Double
    ): Pair<Double, Double>? {
        val approxLag = (fullSampleRateHz / coarseFrequencyHz).toInt()
        val startLag = (approxLag - REFINE_RADIUS).coerceAtLeast(2)
        val endLag = (approxLag + REFINE_RADIUS).coerceAtMost(length / 2)
        if (endLag - startLag < 4) return null

        val count = endLag - startLag + 1
        var bestIdx = -1
        var bestVal = Double.NEGATIVE_INFINITY

        for (i in 0 until count) {
            val tau = startLag + i
            val limit = length - tau
            var r = 0.0
            var m = 0.0
            for (n in 0 until limit) {
                val a = samples[n].toDouble()
                val b = samples[n + tau].toDouble()
                r += a * b
                m += a * a + b * b
            }
            val valTau = if (m > 1e-12) (2.0 * r / m).coerceIn(-1.0, 1.0) else 0.0
            refineNsdf[i] = valTau
            if (valTau > bestVal) {
                bestVal = valTau
                bestIdx = i
            }
        }

        if (bestIdx <= 0 || bestIdx >= count - 1 || bestVal < clarityThreshold) {
            return null
        }

        val localOffset = parabolicInterpolateLag(refineNsdf, bestIdx, count - 1)
        val refinedLag = startLag + localOffset
        if (refinedLag <= 0.0) return null

        val refinedFreq = fullSampleRateHz / refinedLag
        return refinedFreq to bestVal.coerceIn(0.0, 1.0)
    }

    /**
     * Estimates the continuous peak height at the parabolic vertex around [peakIndex].
     * Prevents short-period high frequencies whose true peak falls between integer lags
     * from scoring artificially lower than integer-aligned subharmonic peaks.
     */
    private fun parabolicPeakValue(values: DoubleArray, peakIndex: Int, maxIndex: Int): Double {
        if (peakIndex <= 0 || peakIndex >= maxIndex) return values[peakIndex]
        val yLeft = values[peakIndex - 1]
        val yCenter = values[peakIndex]
        val yRight = values[peakIndex + 1]
        val denominator = yLeft - 2.0 * yCenter + yRight
        if (kotlin.math.abs(denominator) < 1e-12) return yCenter
        val delta = (0.5 * (yLeft - yRight) / denominator).coerceIn(-1.0, 1.0)
        return (yCenter - 0.25 * (yLeft - yRight) * delta).coerceIn(-1.0, 1.0)
    }

    /**
     * Parabolic interpolation around peak index [peakIndex] in [values].
     * Returns the fractional index offset corresponding to the vertex of the parabola.
     */
    private fun parabolicInterpolateLag(values: DoubleArray, peakIndex: Int, maxIndex: Int): Double {
        if (peakIndex <= 0 || peakIndex >= maxIndex) return peakIndex.toDouble()
        val yLeft = values[peakIndex - 1]
        val yCenter = values[peakIndex]
        val yRight = values[peakIndex + 1]
        val denominator = yLeft - 2.0 * yCenter + yRight
        if (kotlin.math.abs(denominator) < 1e-12) return peakIndex.toDouble()
        val delta = 0.5 * (yLeft - yRight) / denominator
        return peakIndex + delta.coerceIn(-1.0, 1.0)
    }

    companion object {
        const val DEFAULT_MIN_FREQUENCY_HZ = 20.0
        const val DEFAULT_MAX_FREQUENCY_HZ = 2000.0
        const val DEFAULT_PEAK_THRESHOLD = 0.90
        const val PERIODS_PER_WINDOW = 7.0
        const val FULL_RATE_REFINE_THRESHOLD_HZ = 250.0
        private const val REFINE_RADIUS = 8
    }
}
