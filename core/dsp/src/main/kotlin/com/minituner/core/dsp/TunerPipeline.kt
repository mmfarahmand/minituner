package com.minituner.core.dsp

import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.mpm.McLeodPitchDetector
import com.minituner.core.dsp.mpm.SignalGate
import com.minituner.core.dsp.preprocess.DcOffsetRemover
import com.minituner.core.dsp.preprocess.Decimator
import com.minituner.core.dsp.preprocess.FloatRingBuffer
import kotlin.math.ceil

/**
 * End-to-end pure-Kotlin DSP pipeline:
 * input samples -> DC removal -> anti-alias + 4x decimation -> signal gate ->
 * MPM detector (with full-rate refinement for high notes) -> pitch stabilizer ->
 * chromatic/preset/locked note resolver.
 *
 * Pre-allocates all working buffers at construction time to avoid audio-thread GC churn.
 */
class TunerPipeline(
    val inputSampleRateHz: Double,
    val decimationFactor: Int = 4,
    minFrequencyHz: Double = McLeodPitchDetector.DEFAULT_MIN_FREQUENCY_HZ,
    maxFrequencyHz: Double = McLeodPitchDetector.DEFAULT_MAX_FREQUENCY_HZ,
    private val minConsecutiveValid: Int = 2
) {
    private val dcRemover = DcOffsetRemover(inputSampleRateHz)
    private val decimator = Decimator(inputSampleRateHz, decimationFactor)
    private val signalGate = SignalGate()

    private val decimatedWindowSize: Int = ceil(
        McLeodPitchDetector.PERIODS_PER_WINDOW * decimator.outputSampleRateHz / minFrequencyHz
    ).toInt()

    // Full-rate window kept for high-frequency lag refinement (~1024..2048 samples)
    private val fullRateRefineWindowSize: Int = (inputSampleRateHz * 0.04).toInt().coerceIn(512, 2048)

    private val detector = McLeodPitchDetector(
        sampleRateHz = decimator.outputSampleRateHz,
        minFrequencyHz = minFrequencyHz,
        maxFrequencyHz = maxFrequencyHz,
        maxWindowSize = decimatedWindowSize,
        fullSampleRateHz = inputSampleRateHz
    )
    private val stabilizer = PitchStabilizer(
        minFrequencyHz = minFrequencyHz,
        maxFrequencyHz = maxFrequencyHz
    )

    private val decimatedRing = FloatRingBuffer(decimatedWindowSize)
    private val fullRateRing = FloatRingBuffer(fullRateRefineWindowSize)

    // Pre-allocated scratch arrays
    private val dcBuffer = FloatArray(MAX_BLOCK_SIZE)
    private val decimatedScratch = FloatArray(MAX_BLOCK_SIZE / decimationFactor + 4)
    private val analysisWindow = FloatArray(decimatedWindowSize)
    private val fullRateWindow = FloatArray(fullRateRefineWindowSize)

    private var consecutiveValidCount = 0
    private var samplesSinceLastHop = 0
    private val hopSizeDecimated: Int = (decimator.outputSampleRateHz * 0.035).toInt().coerceAtLeast(128)

    /**
     * Feeds a block of mono normalized float samples into the pipeline.
     * Returns a new [TuningReading] when an analysis hop executes, or null when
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
            samplesSinceLastHop += decCount

            if (samplesSinceLastHop >= hopSizeDecimated && decimatedRing.size >= MIN_READY_SAMPLES) {
                samplesSinceLastHop = 0
                latestReading = analyzeCurrentWindow(mode, activePreset, settings, timestampMs)
            }
            offset += chunk
        }

        return latestReading
    }

    private fun analyzeCurrentWindow(
        mode: TunerMode,
        activePreset: NotePreset?,
        settings: TunerSettings,
        timestampMs: Long
    ): TuningReading {
        val available = decimatedRing.size.coerceAtMost(decimatedWindowSize)
        decimatedRing.copyLatestInto(analysisWindow, available)

        val rmsDbfs = signalGate.computeRmsDbfs(analysisWindow, available)
        val isOnset = signalGate.isOnset(rmsDbfs)
        if (!signalGate.checkLevel(rmsDbfs)) {
            consecutiveValidCount = 0
            stabilizer.reset()
            return TuningReading.noSignal(timestampMs)
        }

        val fullAvailable = fullRateRing.size.coerceAtMost(fullRateRefineWindowSize)
        val hasFullRate = fullAvailable >= 256 && fullRateRing.copyLatestInto(fullRateWindow, fullAvailable)

        val candidate = detector.detect(
            samples = analysisWindow,
            windowSize = available,
            rmsDbfs = rmsDbfs,
            fullRateSamples = if (hasFullRate) fullRateWindow else null,
            fullRateLength = if (hasFullRate) fullAvailable else 0
        )

        if (!candidate.isValid || candidate.clarity < signalGate.minClarity) {
            consecutiveValidCount = 0
            stabilizer.reset()
            return TuningReading.noSignal(timestampMs)
        }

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

    /**
     * Resets stabilizer only (used after feedback playback or screen-reader speech tails).
     */
    fun resetStabilizer() {
        consecutiveValidCount = 0
        stabilizer.reset()
    }

    /**
     * Clears all internal buffers, filters, and stabilization state.
     */
    fun reset() {
        dcRemover.reset()
        decimator.reset()
        signalGate.reset()
        decimatedRing.clear()
        fullRateRing.clear()
        dcBuffer.fill(0f)
        decimatedScratch.fill(0f)
        analysisWindow.fill(0f)
        fullRateWindow.fill(0f)
        consecutiveValidCount = 0
        samplesSinceLastHop = 0
        stabilizer.reset()
    }

    companion object {
        private const val MAX_BLOCK_SIZE = 4096
        private const val MIN_READY_SAMPLES = 512
    }
}
