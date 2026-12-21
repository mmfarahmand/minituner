package com.minituner.core.dsp

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow

/**
 * Stabilizes raw MPM pitch candidates before they reach UI, audible feedback,
 * or accessibility announcements.
 *
 * Implements:
 * - Rolling median filter (configurable size 3..5, default 5)
 * - Temporal harmonic/octave anchoring with automatic breakaway for sustained intervals
 * - Adaptive smoothing in logarithmic frequency space (log2 Hz)
 * - Settling detection (4 consecutive valid measurements agreeing within 12 cents)
 * - Genuine note-change detection
 */
class PitchStabilizer(
    private val medianWindowSize: Int = DEFAULT_MEDIAN_WINDOW_SIZE,
    private val settlingRequiredCount: Int = DEFAULT_SETTLING_COUNT,
    private val settlingToleranceCents: Double = DEFAULT_SETTLING_TOLERANCE_CENTS,
    private val noteChangeThresholdCents: Double = DEFAULT_NOTE_CHANGE_THRESHOLD_CENTS,
    private val minFrequencyHz: Double = 20.0,
    private val maxFrequencyHz: Double = 5000.0
) {
    init {
        require(medianWindowSize in 1..9) { "Median window size must be in 1..9" }
    }

    data class Result(
        val frequencyHz: Double,
        val isValid: Boolean,
        val isSettled: Boolean,
        val noteChanged: Boolean
    )

    private val medianBuffer = DoubleArray(medianWindowSize)
    private val sortBuffer = DoubleArray(medianWindowSize)
    private var medianWriteIndex = 0
    private var medianCount = 0

    private var anchorFrequencyHz: Double? = null
    private var smoothedLogFreq: Double? = null
    private var lastSettledFrequencyHz: Double? = null
    private var settlingCount = 0
    private var lastSettlingRefLogFreq: Double? = null

    // Tracks consecutive unanchored readings agreeing with a new harmonic/octave pitch
    private var pendingBreakawayLogFreq: Double? = null
    private var pendingBreakawayCount = 0

    /**
     * Pushes a valid raw frequency candidate and returns the stabilized result.
     * Set [isOnset] to true when the signal exhibits a strong new attack (e.g., >= 7 dB).
     */
    fun process(rawFrequencyHz: Double, isOnset: Boolean = false): Result {
        if (!rawFrequencyHz.isFinite() || rawFrequencyHz <= 0.0) {
            return Result(0.0, isValid = false, isSettled = false, noteChanged = false)
        }

        // On a strong new note onset, allow breaking free of the previous anchor
        if (isOnset && anchorFrequencyHz != null) {
            val onsetDiffCents = abs(centsBetween(rawFrequencyHz, anchorFrequencyHz!!))
            if (onsetDiffCents > noteChangeThresholdCents) {
                reset()
            }
        }

        // Temporal octave/harmonic anchoring with sustained-interval breakaway
        val anchoredFreq = applyOctaveAnchor(rawFrequencyHz)

        // Rolling median filter to eliminate isolated outliers
        medianBuffer[medianWriteIndex] = anchoredFreq
        medianWriteIndex = (medianWriteIndex + 1) % medianWindowSize
        if (medianCount < medianWindowSize) medianCount++
        val medianFreq = computeMedian()

        val medianLog = log2(medianFreq)
        val prevSmoothed = smoothedLogFreq

        // Detect genuine note change
        var noteChanged = false
        val newSmoothedLog = if (prevSmoothed == null) {
            medianLog
        } else {
            val diffCents = abs((medianLog - prevSmoothed) * 1200.0)
            if (diffCents >= NOTE_CHANGE_RESET_CENTS) {
                settlingCount = 0
                lastSettlingRefLogFreq = medianLog
                noteChanged = true
                medianLog
            } else {
                // Adaptive smoothing in log2 space: stronger for tiny jitter, faster for real shifts
                val alpha = when {
                    diffCents < 2.0 -> 0.20
                    diffCents < 6.0 -> 0.35
                    diffCents < 15.0 -> 0.55
                    else -> 0.80
                }
                prevSmoothed + alpha * (medianLog - prevSmoothed)
            }
        }

        smoothedLogFreq = newSmoothedLog
        val stabilizedFreq = 2.0.pow(newSmoothedLog)

        // Update settling counter: N consecutive valid measurements within tolerance
        val refLog = lastSettlingRefLogFreq
        if (refLog == null) {
            lastSettlingRefLogFreq = newSmoothedLog
            settlingCount = 1
        } else {
            val diffFromRefCents = abs((newSmoothedLog - refLog) * 1200.0)
            if (diffFromRefCents <= settlingToleranceCents) {
                settlingCount++
            } else {
                lastSettlingRefLogFreq = newSmoothedLog
                settlingCount = 1
            }
        }

        val isSettled = settlingCount >= settlingRequiredCount
        if (isSettled) {
            anchorFrequencyHz = stabilizedFreq
            val prevSettled = lastSettledFrequencyHz
            if (prevSettled == null || abs(centsBetween(stabilizedFreq, prevSettled)) >= noteChangeThresholdCents) {
                noteChanged = true
            }
            lastSettledFrequencyHz = stabilizedFreq
        }

        return Result(
            frequencyHz = stabilizedFreq,
            isValid = true,
            isSettled = isSettled,
            noteChanged = noteChanged
        )
    }

    /**
     * Evaluates equivalent octave/harmonic candidates {1, 1/2, 2, 1/3, 3} against
     * the previous stable anchor to correct isolated flips. If the new raw pitch
     * stays consistent for [BREAKAWAY_CONFIRMATION_COUNT] consecutive readings,
     * releases the anchor so genuine octave/twelfth jumps are never trapped.
     */
    private fun applyOctaveAnchor(rawFrequencyHz: Double): Double {
        val anchor = anchorFrequencyHz ?: return rawFrequencyHz
        val directDiff = abs(centsBetween(rawFrequencyHz, anchor))
        if (directDiff <= OCTAVE_ANCHOR_BYPASS_CENTS) {
            pendingBreakawayLogFreq = null
            pendingBreakawayCount = 0
            return rawFrequencyHz
        }

        var bestCandidate = rawFrequencyHz
        var bestDiff = directDiff
        for (ratio in OCTAVE_RATIOS) {
            val candidate = rawFrequencyHz * ratio
            if (candidate < minFrequencyHz || candidate > maxFrequencyHz) continue
            val diff = abs(centsBetween(candidate, anchor))
            if (diff < bestDiff && diff <= OCTAVE_CORRECT_TOLERANCE_CENTS) {
                bestDiff = diff
                bestCandidate = candidate
            }
        }

        if (bestCandidate != rawFrequencyHz) {
            val rawLog = log2(rawFrequencyHz)
            val prevPending = pendingBreakawayLogFreq
            if (prevPending != null && abs((rawLog - prevPending) * 1200.0) <= settlingToleranceCents) {
                pendingBreakawayCount++
            } else {
                pendingBreakawayLogFreq = rawLog
                pendingBreakawayCount = 1
            }

            if (pendingBreakawayCount >= BREAKAWAY_CONFIRMATION_COUNT) {
                anchorFrequencyHz = null
                pendingBreakawayLogFreq = null
                pendingBreakawayCount = 0
                return rawFrequencyHz
            }
        } else {
            pendingBreakawayLogFreq = null
            pendingBreakawayCount = 0
        }

        return bestCandidate
    }

    private fun computeMedian(): Double {
        for (i in 0 until medianCount) {
            sortBuffer[i] = medianBuffer[i]
        }
        for (i in 1 until medianCount) {
            val key = sortBuffer[i]
            var j = i - 1
            while (j >= 0 && sortBuffer[j] > key) {
                sortBuffer[j + 1] = sortBuffer[j]
                j--
            }
            sortBuffer[j + 1] = key
        }
        val mid = medianCount / 2
        return if (medianCount % 2 == 1) {
            sortBuffer[mid]
        } else {
            0.5 * (sortBuffer[mid - 1] + sortBuffer[mid])
        }
    }

    fun reset() {
        medianBuffer.fill(0.0)
        medianWriteIndex = 0
        medianCount = 0
        anchorFrequencyHz = null
        smoothedLogFreq = null
        lastSettledFrequencyHz = null
        settlingCount = 0
        lastSettlingRefLogFreq = null
        pendingBreakawayLogFreq = null
        pendingBreakawayCount = 0
    }

    private fun centsBetween(freqA: Double, freqB: Double): Double {
        return 1200.0 * log2(freqA / freqB)
    }

    companion object {
        const val DEFAULT_MEDIAN_WINDOW_SIZE = 5
        const val DEFAULT_SETTLING_COUNT = 4
        const val DEFAULT_SETTLING_TOLERANCE_CENTS = 12.0
        const val DEFAULT_NOTE_CHANGE_THRESHOLD_CENTS = 35.0
        private const val NOTE_CHANGE_RESET_CENTS = 35.0
        private const val OCTAVE_ANCHOR_BYPASS_CENTS = 450.0
        private const val OCTAVE_CORRECT_TOLERANCE_CENTS = 80.0
        private const val BREAKAWAY_CONFIRMATION_COUNT = 3
        private val OCTAVE_RATIOS = doubleArrayOf(1.0, 0.5, 2.0, 1.0 / 3.0, 3.0)
    }
}
