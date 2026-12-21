package com.minituner.core.dsp.mpm

import com.minituner.core.dsp.model.PitchCandidate
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

/**
 * Pure-Kotlin implementation of the McLeod Pitch Method (MPM) using the
 * Normalized Square Difference Function (NSDF) with positive-going zero-crossing
 * key maxima selection, canonical small-cutoff filtering, and parabolic
 * sub-sample interpolation.
 *
 * Zero Android dependencies. Zero per-frame heap allocations after construction.
 */
class McLeodPitchDetector(
    val sampleRateHz: Double,
    val minFrequencyHz: Double = DEFAULT_MIN_FREQUENCY_HZ,
    val maxFrequencyHz: Double = DEFAULT_MAX_FREQUENCY_HZ,
    val peakSelectionThreshold: Double = DEFAULT_PEAK_THRESHOLD,
    val smallCutoff: Double = DEFAULT_SMALL_CUTOFF,
    val clarityThreshold: Double = SignalGate.DEFAULT_MIN_CLARITY,
    val maxWindowSize: Int = ceil(PERIODS_PER_WINDOW * sampleRateHz / minFrequencyHz).toInt(),
    val fullSampleRateHz: Double = sampleRateHz,
    val applyHannWindow: Boolean = false
) {
    init {
        require(sampleRateHz > 0.0 && sampleRateHz.isFinite()) { "Sample rate must be finite and positive" }
        require(minFrequencyHz > 0.0 && maxFrequencyHz > minFrequencyHz) {
            "Invalid frequency range"
        }
        require(peakSelectionThreshold in 0.1..1.0) {
            "Peak selection threshold must be in [0.1, 1.0]"
        }
        require(smallCutoff in 0.0..1.0) {
            "Small cutoff must be in [0.0, 1.0]"
        }
        require(clarityThreshold in 0.0..1.0) {
            "Clarity threshold must be in [0.0, 1.0]"
        }
        require(maxWindowSize >= 16) { "Window size must be >= 16" }
    }

    private val minLag: Int = (floor(sampleRateHz / maxFrequencyHz).toInt() - 2).coerceAtLeast(2)
    private val maxLag: Int = (ceil(sampleRateHz / minFrequencyHz).toInt() + 4)
        .coerceAtMost((maxWindowSize / 2).coerceAtLeast(minLag + 1))

    // Pre-allocated scratch buffers (zero allocations during detect())
    private val workingSamples = FloatArray(maxWindowSize)
    private val prefixSq = DoubleArray(maxWindowSize + 1)
    private val nsdf = DoubleArray(maxLag + 4)
    private val keyMaxLags = IntArray(maxLag / 2 + 2)
    private val keyMaxValues = DoubleArray(maxLag / 2 + 2)
    private val refineNsdf = DoubleArray(REFINE_RADIUS * 2 + 5)

    private var cachedHannLength = 0
    private val hannBuffer = FloatArray(maxWindowSize)

    /**
     * Runs MPM on the first [windowSize] samples of [samples].
     *
     * When [fullRateSamples] is provided with [fullRateLength] > 0 and the coarse
     * decimated estimate exceeds [FULL_RATE_REFINE_THRESHOLD_HZ], performs a narrow
     * full-rate NSDF refinement using the same MPM math and parabolic interpolation.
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

        val input: FloatArray = if (applyHannWindow) {
            applyHannInto(samples, effectiveWindow)
            workingSamples
        } else {
            samples
        }

        // Exact cumulative squared energy so m(tau) stays drift-free for every lag
        prefixSq[0] = 0.0
        for (i in 0 until effectiveWindow) {
            val s = input[i].toDouble()
            val sq = if (s.isFinite()) s * s else 0.0
            prefixSq[i + 1] = prefixSq[i] + sq
        }
        val totalEnergy = prefixSq[effectiveWindow]
        if (!totalEnergy.isFinite() || totalEnergy <= MIN_ENERGY) {
            return PitchCandidate.invalid(rmsDbfs)
        }

        // Compute NSDF(tau) = 2 * r(tau) / m(tau)
        nsdf[0] = 1.0
        for (tau in 1..effectiveMaxLag) {
            val limit = effectiveWindow - tau
            val leftEnergy = prefixSq[limit]
            val rightEnergy = totalEnergy - prefixSq[tau]
            val m = leftEnergy + rightEnergy
            if (!m.isFinite() || m <= MIN_ENERGY) {
                nsdf[tau] = 0.0
                continue
            }

            var r = 0.0
            for (n in 0 until limit) {
                val a = input[n].toDouble()
                val b = input[n + tau].toDouble()
                if (a.isFinite() && b.isFinite()) {
                    r += a * b
                }
            }
            val value = 2.0 * r / m
            nsdf[tau] = if (value.isFinite()) value.coerceIn(-1.0, 1.0) else 0.0
        }

        // Collect key maxima between zero crossings, discarding lobes below smallCutoff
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
                    if (peakVal >= smallCutoff) {
                        keyMaxLags[keyCount] = currentMaxLag
                        keyMaxValues[keyCount] = peakVal
                        if (peakVal > globalMaxValue) {
                            globalMaxValue = peakVal
                        }
                        keyCount++
                    }
                }
                inPositiveLobe = false
                currentMaxValue = Double.NEGATIVE_INFINITY
            }
        }

        // Handle a positive lobe ending before the boundary
        if (inPositiveLobe && currentMaxValue > 0.0 && currentMaxLag < effectiveMaxLag && keyCount < keyMaxLags.size) {
            val peakVal = parabolicPeakValue(nsdf, currentMaxLag, effectiveMaxLag)
            if (peakVal >= smallCutoff) {
                keyMaxLags[keyCount] = currentMaxLag
                keyMaxValues[keyCount] = peakVal
                if (peakVal > globalMaxValue) {
                    globalMaxValue = peakVal
                }
                keyCount++
            }
        }

        if (keyCount == 0 || !globalMaxValue.isFinite() || globalMaxValue < clarityThreshold) {
            return PitchCandidate(
                frequencyHz = 0.0,
                clarity = globalMaxValue.coerceIn(0.0, 1.0),
                peakValue = globalMaxValue.coerceIn(0.0, 1.0),
                rmsDbfs = rmsDbfs,
                isValid = false
            )
        }

        // Select the FIRST key maximum >= peakSelectionThreshold * globalMaxValue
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
        if (!refinedPeriod.isFinite() || refinedPeriod <= 0.0) {
            return PitchCandidate.invalid(rmsDbfs)
        }

        var frequencyHz = sampleRateHz / refinedPeriod
        var clarity = selectedValue.coerceIn(0.0, 1.0)

        // Optional narrow full-rate NSDF refinement for callers using decimated coarse estimates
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

        val inRange = frequencyHz.isFinite() &&
            frequencyHz in (minFrequencyHz * 0.98)..(maxFrequencyHz * 1.02)
        return PitchCandidate(
            frequencyHz = if (frequencyHz.isFinite()) frequencyHz else 0.0,
            clarity = clarity,
            peakValue = selectedValue.coerceIn(0.0, 1.0),
            rmsDbfs = rmsDbfs,
            isValid = inRange && clarity >= clarityThreshold
        )
    }

    private fun applyHannInto(samples: FloatArray, length: Int) {
        if (cachedHannLength != length) {
            val denom = (length - 1).coerceAtLeast(1).toDouble()
            for (i in 0 until length) {
                hannBuffer[i] = (0.5 * (1.0 - cos(2.0 * PI * i / denom))).toFloat()
            }
            cachedHannLength = length
        }
        for (i in 0 until length) {
            workingSamples[i] = samples[i] * hannBuffer[i]
        }
    }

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
            val valTau = if (m > MIN_ENERGY) (2.0 * r / m).coerceIn(-1.0, 1.0) else 0.0
            refineNsdf[i] = valTau
            if (valTau > bestVal) {
                bestVal = valTau
                bestIdx = i
            }
        }

        if (bestIdx <= 0 || bestIdx >= count - 1) {
            return null
        }

        val peakVal = parabolicPeakValue(refineNsdf, bestIdx, count - 1)
        if (peakVal < clarityThreshold) {
            return null
        }

        val localOffset = parabolicInterpolateLag(refineNsdf, bestIdx, count - 1)
        val refinedLag = startLag + localOffset
        if (!refinedLag.isFinite() || refinedLag <= 0.0) return null

        val refinedFreq = fullSampleRateHz / refinedLag
        return if (refinedFreq.isFinite()) refinedFreq to peakVal.coerceIn(0.0, 1.0) else null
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
        // Only interpolate concave-down local maxima
        if (!denominator.isFinite() || denominator >= -1e-12) return yCenter
        val delta = (0.5 * (yLeft - yRight) / denominator).coerceIn(-0.5, 0.5)
        val peak = yCenter - 0.25 * (yLeft - yRight) * delta
        return if (peak.isFinite()) peak.coerceIn(-1.0, 1.0) else yCenter
    }

    /**
     * Sub-sample peak lag interpolation around [peakIndex] in [values].
     * Uses 3-point cosine interpolation for short periods (lag <= 20) to eliminate
     * parabolic bias on discrete high-frequency lobes, falling back to parabolic
     * interpolation for all other peaks.
     */
    private fun parabolicInterpolateLag(values: DoubleArray, peakIndex: Int, maxIndex: Int): Double {
        if (peakIndex <= 0 || peakIndex >= maxIndex) return peakIndex.toDouble()
        val yLeft = values[peakIndex - 1]
        val yCenter = values[peakIndex]
        val yRight = values[peakIndex + 1]
        if (peakIndex <= SHORT_PERIOD_COSINE_MAX_LAG && yCenter > 1e-6) {
            val cosArg = (yLeft + yRight) / (2.0 * yCenter)
            if (cosArg.isFinite() && cosArg in -0.999999..0.999999) {
                val theta = kotlin.math.acos(cosArg)
                val sinTheta = kotlin.math.sin(theta)
                if (theta > 1e-6 && sinTheta > 1e-6) {
                    val delta = kotlin.math.atan((yRight - yLeft) / (2.0 * yCenter * sinTheta)) / theta
                    if (delta.isFinite()) {
                        return peakIndex + delta.coerceIn(-0.5, 0.5)
                    }
                }
            }
        }
        val denominator = yLeft - 2.0 * yCenter + yRight
        // Only interpolate concave-down local maxima
        if (!denominator.isFinite() || denominator >= -1e-12) return peakIndex.toDouble()
        val delta = (0.5 * (yLeft - yRight) / denominator).coerceIn(-0.5, 0.5)
        return peakIndex + delta
    }

    companion object {
        const val DEFAULT_MIN_FREQUENCY_HZ = 20.0
        const val DEFAULT_MAX_FREQUENCY_HZ = 5000.0
        const val DEFAULT_PEAK_THRESHOLD = 0.88
        const val DEFAULT_SMALL_CUTOFF = 0.50
        const val PERIODS_PER_WINDOW = 7.0
        const val FULL_RATE_REFINE_THRESHOLD_HZ = 250.0
        private const val REFINE_RADIUS = 8
        private const val MIN_ENERGY = 1e-12
        private const val SHORT_PERIOD_COSINE_MAX_LAG = 20
    }
}
