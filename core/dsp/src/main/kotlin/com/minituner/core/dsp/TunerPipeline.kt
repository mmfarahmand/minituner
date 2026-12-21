package com.minituner.core.dsp

import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.PitchCandidate
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.mpm.McLeodPitchDetector
import com.minituner.core.dsp.mpm.SignalGate
import com.minituner.core.dsp.preprocess.DcOffsetRemover
import com.minituner.core.dsp.preprocess.Decimator
import com.minituner.core.dsp.preprocess.FloatRingBuffer
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Pure-Kotlin dual-band MPM pipeline covering 20 Hz..5,000 Hz:
 * - Full-rate MPM (120..5,000 Hz) avoids anti-alias roll-off for high pitched instruments.
 * - 4x-decimated MPM (20..1,000 Hz) keeps low-frequency 7-period analysis lightweight.
 *
 * Pre-allocates all buffers at construction time to avoid audio-thread allocations.
 */
class TunerPipeline(
    val inputSampleRateHz: Double,
    val decimationFactor: Int = 4,
    minFrequencyHz: Double = McLeodPitchDetector.DEFAULT_MIN_FREQUENCY_HZ,
    maxFrequencyHz: Double = McLeodPitchDetector.DEFAULT_MAX_FREQUENCY_HZ,
    private val minConsecutiveValid: Int = 2,
    private val peakSelectionThreshold: Double = McLeodPitchDetector.DEFAULT_PEAK_THRESHOLD,
    private val smallCutoff: Double = McLeodPitchDetector.DEFAULT_SMALL_CUTOFF,
    private val fullRateWindowSize: Int = DEFAULT_FULL_RATE_WINDOW,
    private val hopSizeSamples: Int = DEFAULT_HOP_SIZE
) {
    private val dcRemover = DcOffsetRemover(inputSampleRateHz)
    private val decimator = Decimator(inputSampleRateHz, decimationFactor)
    private val signalGate = SignalGate()

    private val decimatedWindowSize: Int = ceil(
        McLeodPitchDetector.PERIODS_PER_WINDOW * decimator.outputSampleRateHz / minFrequencyHz
    ).toInt()

    private val lowBandMaxHz = LOW_BAND_MAX_FREQUENCY_HZ.coerceAtMost(maxFrequencyHz)
    private val highBandMinHz = HIGH_BAND_MIN_FREQUENCY_HZ.coerceAtLeast(minFrequencyHz)

    private val lowBandDetector = McLeodPitchDetector(
        sampleRateHz = decimator.outputSampleRateHz,
        minFrequencyHz = minFrequencyHz,
        maxFrequencyHz = lowBandMaxHz,
        peakSelectionThreshold = peakSelectionThreshold,
        smallCutoff = smallCutoff,
        maxWindowSize = decimatedWindowSize,
        fullSampleRateHz = inputSampleRateHz
    )

    private val highBandDetector = McLeodPitchDetector(
        sampleRateHz = inputSampleRateHz,
        minFrequencyHz = highBandMinHz,
        maxFrequencyHz = maxFrequencyHz,
        peakSelectionThreshold = peakSelectionThreshold,
        smallCutoff = smallCutoff,
        maxWindowSize = fullRateWindowSize,
        fullSampleRateHz = inputSampleRateHz
    )

    private val stabilizer = PitchStabilizer(
        minFrequencyHz = minFrequencyHz,
        maxFrequencyHz = maxFrequencyHz
    )

    private val decimatedRing = FloatRingBuffer(decimatedWindowSize)
    private val fullRateRing = FloatRingBuffer(fullRateWindowSize)

    // Pre-allocated scratch arrays
    private val dcBuffer = FloatArray(MAX_BLOCK_SIZE)
    private val decimatedScratch = FloatArray(MAX_BLOCK_SIZE / decimationFactor + 4)
    private val decimatedWindow = FloatArray(decimatedWindowSize)
    private val fullRateWindow = FloatArray(fullRateWindowSize)

    private val onsetRmsWindowSize: Int = (inputSampleRateHz * 0.05).toInt().coerceIn(256, fullRateWindowSize)

    private var consecutiveValidCount = 0
    private var consecutiveInvalidCount = 0
    private var samplesSinceLastHop = 0

    /**
     * Feeds a block of mono normalized float samples into the pipeline.
     * Returns a new [TuningReading] when an analysis hop executes, or null while
     * accumulating samples between hops.
     */
    fun processSamples(
        samples: FloatArray,
        sampleCount: Int,
        mode: TunerMode,
        activePreset: NotePreset?,
        settings: TunerSettings,
        timestampMs: Long
    ): TuningReading? {
        val count = sampleCount.coerceAtMost(samples.size)
        if (count <= 0) return null

        var latestReading: TuningReading? = null
        var offset = 0
        while (offset < count) {
            val chunk = (count - offset).coerceAtMost(MAX_BLOCK_SIZE)
            for (i in 0 until chunk) {
                dcBuffer[i] = dcRemover.process(samples[offset + i])
            }
            fullRateRing.pushAll(dcBuffer, chunk)

            val decCount = decimator.processBlock(dcBuffer, chunk, decimatedScratch)
            decimatedRing.pushAll(decimatedScratch, decCount)
            samplesSinceLastHop += chunk

            if (samplesSinceLastHop >= hopSizeSamples && fullRateRing.size >= MIN_FULL_RATE_READY) {
                samplesSinceLastHop = 0
                latestReading = analyzeCurrentWindow(mode, activePreset, settings, timestampMs)
            }
            offset += chunk
        }

        return latestReading
    }

    /**
     * Detects the raw MPM candidate across both frequency bands without stabilization.
     */
    private fun detectRawCandidate(rmsDbfs: Double, fullAvailable: Int): PitchCandidate {
        val highCandidate = if (fullAvailable >= MIN_FULL_RATE_READY) {
            fullRateRing.copyLatestInto(fullRateWindow, fullAvailable)
            highBandDetector.detect(
                samples = fullRateWindow,
                windowSize = fullAvailable,
                rmsDbfs = rmsDbfs
            )
        } else {
            PitchCandidate.invalid(rmsDbfs)
        }

        val decAvailable = decimatedRing.size.coerceAtMost(decimatedWindowSize)
        val lowCandidate = if (decAvailable >= MIN_DECIMATED_READY) {
            decimatedRing.copyLatestInto(decimatedWindow, decAvailable)
            lowBandDetector.detect(
                samples = decimatedWindow,
                windowSize = decAvailable,
                rmsDbfs = rmsDbfs,
                fullRateSamples = if (fullAvailable >= MIN_FULL_RATE_READY) fullRateWindow else null,
                fullRateLength = if (fullAvailable >= MIN_FULL_RATE_READY) fullAvailable else 0
            )
        } else {
            PitchCandidate.invalid(rmsDbfs)
        }

        return selectBestCandidate(lowCandidate, highCandidate, rmsDbfs, fullAvailable)
    }

    private fun selectBestCandidate(
        lowCandidate: PitchCandidate,
        highCandidate: PitchCandidate,
        rmsDbfs: Double,
        fullAvailable: Int
    ): PitchCandidate {
        val lowOk = lowCandidate.isValid && lowCandidate.clarity >= signalGate.minClarity
        val highOk = highCandidate.isValid && highCandidate.clarity >= signalGate.minClarity

        if (!lowOk && !highOk) return PitchCandidate.invalid(rmsDbfs)
        if (lowOk && !highOk) return lowCandidate
        if (highOk && !lowOk) return highCandidate

        // Both bands returned valid candidates:
        // If they agree on the same frequency, prefer the full-rate estimate for better precision.
        val ratio = highCandidate.frequencyHz / lowCandidate.frequencyHz
        if (abs(ratio - 1.0) < 0.04) {
            return highCandidate
        }

        // If high band looks like a harmonic multiple of lowCandidate, verify that lowCandidate
        // is still actually present in the recent full-rate window (not a stale ghost from an
        // earlier note sitting in the longer decimated ring buffer).
        val nearestHarmonic = Math.round(ratio).toDouble().coerceAtLeast(2.0)
        if (abs(ratio - nearestHarmonic) < 0.06 && lowCandidate.clarity >= highCandidate.clarity - 0.02) {
            val subPeriodCorr = recentCorrelationAtLag(
                fullAvailable = fullAvailable,
                targetFrequencyHz = lowCandidate.frequencyHz * nearestHarmonic
            )
            // If the recent audio is strongly periodic at the higher frequency (missing fundamental
            // asymmetry of lowCandidate), the low-band peak is stale history.
            if (subPeriodCorr < STALE_HARMONIC_CORR_THRESHOLD) {
                return lowCandidate
            }
            return highCandidate
        }

        return if (highCandidate.clarity >= lowCandidate.clarity) highCandidate else lowCandidate
    }

    private fun recentCorrelationAtLag(fullAvailable: Int, targetFrequencyHz: Double): Double {
        if (fullAvailable < 128 || targetFrequencyHz <= 0.0) return 0.0
        val lag = Math.round(inputSampleRateHz / targetFrequencyHz).toInt()
        if (lag < 2 || lag * 4 >= fullAvailable) return 0.0
        val recentLen = (lag * 6).coerceAtMost(fullAvailable)
        val start = fullAvailable - recentLen
        val limit = recentLen - lag
        var r = 0.0
        var m = 0.0
        for (i in 0 until limit) {
            val a = fullRateWindow[start + i].toDouble()
            val b = fullRateWindow[start + i + lag].toDouble()
            r += a * b
            m += a * a + b * b
        }
        return if (m > 1e-12) (2.0 * r / m).coerceIn(-1.0, 1.0) else 0.0
    }

    private fun analyzeCurrentWindow(
        mode: TunerMode,
        activePreset: NotePreset?,
        settings: TunerSettings,
        timestampMs: Long
    ): TuningReading {
        val rmsLength = fullRateRing.size.coerceAtMost(onsetRmsWindowSize)
        fullRateRing.copyLatestInto(fullRateWindow, rmsLength)
        val rmsDbfs = signalGate.computeRmsDbfs(fullRateWindow, rmsLength)
        val isOnset = signalGate.isOnset(rmsDbfs)

        if (!signalGate.checkLevel(rmsDbfs)) {
            consecutiveValidCount = 0
            consecutiveInvalidCount++
            if (consecutiveInvalidCount >= INVALID_RESET_THRESHOLD) {
                stabilizer.reset()
            }
            return TuningReading.noSignal(timestampMs)
        }

        val candidate = detectRawCandidate(rmsDbfs, fullAvailable = fullRateRing.size.coerceAtMost(fullRateWindowSize))
        if (!candidate.isValid || candidate.clarity < signalGate.minClarity) {
            consecutiveValidCount = 0
            consecutiveInvalidCount++
            if (consecutiveInvalidCount >= INVALID_RESET_THRESHOLD) {
                stabilizer.reset()
            }
            return TuningReading.noSignal(timestampMs)
        }

        consecutiveInvalidCount = 0
        consecutiveValidCount++
        if (consecutiveValidCount < minConsecutiveValid) {
            return TuningReading.noSignal(timestampMs)
        }

        val stabilized = stabilizer.process(
            rawFrequencyHz = candidate.frequencyHz,
            isOnset = isOnset
        )
        if (!stabilized.isValid) {
            return TuningReading.noSignal(timestampMs)
        }

        return NoteCalculator.resolveReading(
            detectedFrequencyHz = stabilized.frequencyHz,
            clarity = candidate.clarity,
            isSettled = stabilized.isSettled,
            mode = mode,
            activePreset = activePreset,
            settings = settings,
            timestampMs = timestampMs
        )
    }

    fun resetStabilizer() {
        consecutiveValidCount = 0
        consecutiveInvalidCount = 0
        stabilizer.reset()
    }

    fun reset() {
        dcRemover.reset()
        decimator.reset()
        signalGate.reset()
        decimatedRing.clear()
        fullRateRing.clear()
        dcBuffer.fill(0f)
        decimatedScratch.fill(0f)
        decimatedWindow.fill(0f)
        fullRateWindow.fill(0f)
        consecutiveValidCount = 0
        consecutiveInvalidCount = 0
        samplesSinceLastHop = 0
        stabilizer.reset()
    }

    companion object {
        const val DEFAULT_FULL_RATE_WINDOW = 2048
        const val DEFAULT_HOP_SIZE = 1024
        private const val LOW_BAND_MAX_FREQUENCY_HZ = 1000.0
        private const val HIGH_BAND_MIN_FREQUENCY_HZ = 120.0
        private const val MAX_BLOCK_SIZE = 4096
        private const val MIN_FULL_RATE_READY = 512
        private const val MIN_DECIMATED_READY = 512
        private const val INVALID_RESET_THRESHOLD = 2
        private const val STALE_HARMONIC_CORR_THRESHOLD = 0.92
    }
}
