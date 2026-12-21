package com.minituner.core.dsp

import com.minituner.core.dsp.mpm.McLeodPitchDetector
import com.minituner.core.dsp.preprocess.DcOffsetRemover
import com.minituner.core.dsp.preprocess.Decimator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.sin
import kotlin.random.Random

class McLeodPitchDetectorTest {

    private fun generateSine(
        frequencyHz: Double,
        sampleRateHz: Double,
        durationSec: Double,
        amplitude: Double = 0.5
    ): FloatArray {
        val count = (sampleRateHz * durationSec).toInt()
        val out = FloatArray(count)
        val omega = 2.0 * PI * frequencyHz / sampleRateHz
        for (i in 0 until count) {
            out[i] = (sin(omega * i) * amplitude).toFloat()
        }
        return out
    }

    private fun measureFrequencyWithPipeline(
        samples: FloatArray,
        sampleRateHz: Double
    ): Pair<Boolean, Double> {
        val dc = DcOffsetRemover(sampleRateHz)
        val clean = FloatArray(samples.size) { dc.process(samples[it]) }
        val decimator = Decimator(sampleRateHz, factor = 4)
        val decimated = FloatArray(samples.size / 4 + 16)
        val decCount = decimator.processBlock(clean, clean.size, decimated)

        val windowSize = decCount
        val detector = McLeodPitchDetector(
            sampleRateHz = decimator.outputSampleRateHz,
            minFrequencyHz = 20.0,
            maxFrequencyHz = 2000.0,
            maxWindowSize = windowSize,
            fullSampleRateHz = sampleRateHz
        )

        val fullRefineSize = (sampleRateHz * 0.05).toInt().coerceAtMost(clean.size)
        val fullTail = clean.copyOfRange(clean.size - fullRefineSize, clean.size)
        val result = detector.detect(
            samples = decimated,
            windowSize = windowSize,
            fullRateSamples = fullTail,
            fullRateLength = fullTail.size
        )
        return result.isValid to result.frequencyHz
    }

    private fun centsError(measuredHz: Double, expectedHz: Double): Double {
        return abs(1200.0 * log2(measuredHz / expectedHz))
    }

    @Test
    fun pureSines_44100Hz_withinOneCentAcrossRange() {
        val freqs = listOf(20.0, 30.87, 41.20, 55.0, 82.41, 110.0, 220.0, 440.0, 880.0, 1000.0, 1760.0, 2000.0)
        for (freq in freqs) {
            val duration = if (freq < 60.0) 0.55 else 0.25
            val signal = generateSine(freq, 44_100.0, duration)
            val (valid, measured) = measureFrequencyWithPipeline(signal, 44_100.0)
            assertTrue("Expected valid detection for $freq Hz at 44100 Hz", valid)
            val err = centsError(measured, freq)
            assertTrue(
                "Error for $freq Hz at 44100 Hz was $err cents (measured $measured Hz)",
                err < 1.0
            )
        }
    }

    @Test
    fun pureSines_48000Hz_withinOneCentAcrossRange() {
        val freqs = listOf(20.0, 30.87, 41.20, 55.0, 82.41, 110.0, 220.0, 440.0, 880.0, 1000.0, 1760.0, 2000.0)
        for (freq in freqs) {
            val duration = if (freq < 60.0) 0.55 else 0.25
            val signal = generateSine(freq, 48_000.0, duration)
            val (valid, measured) = measureFrequencyWithPipeline(signal, 48_000.0)
            assertTrue("Expected valid detection for $freq Hz at 48000 Hz", valid)
            val err = centsError(measured, freq)
            assertTrue(
                "Error for $freq Hz at 48000 Hz was $err cents (measured $measured Hz)",
                err < 1.0
            )
        }
    }

    @Test
    fun randomFrequencies_accurateWithinOneCent() {
        val rng = Random(42)
        repeat(15) {
            val freq = 60.0 + rng.nextDouble() * 1900.0
            val signal = generateSine(freq, 48_000.0, 0.25)
            val (valid, measured) = measureFrequencyWithPipeline(signal, 48_000.0)
            assertTrue("Expected valid detection for random $freq Hz", valid)
            val err = centsError(measured, freq)
            assertTrue("Error for random $freq Hz was $err cents", err < 1.0)
        }
    }

    @Test
    fun detunedSignals_accuratelyPreserveCentsOffset() {
        val base = 440.0
        val offsets = listOf(0.0, -1.0, 1.0, -3.0, 3.0, -5.0, 5.0, -10.0, 10.0, -25.0, 25.0)
        for (offset in offsets) {
            val freq = base * Math.pow(2.0, offset / 1200.0)
            val signal = generateSine(freq, 48_000.0, 0.25)
            val (valid, measured) = measureFrequencyWithPipeline(signal, 48_000.0)
            assertTrue("Expected valid detection for detune $offset cents", valid)
            val err = centsError(measured, freq)
            assertTrue("Detune $offset cents error was $err cents", err < 1.0)
        }
    }

    @Test
    fun harmonicRichSignals_detectsFundamental() {
        val sampleRate = 48_000.0
        val f0 = 110.0
        val count = (sampleRate * 0.30).toInt()
        val signal = FloatArray(count) { i ->
            val t = i / sampleRate
            (0.45 * sin(2 * PI * f0 * t) +
                0.70 * sin(2 * PI * 2 * f0 * t) +
                0.35 * sin(2 * PI * 3 * f0 * t)).toFloat() * 0.4f
        }
        val (valid, measured) = measureFrequencyWithPipeline(signal, sampleRate)
        assertTrue("Expected valid detection for harmonic signal", valid)
        val err = centsError(measured, f0)
        assertTrue("Harmonic signal detected $measured Hz (expected $f0 Hz, err=$err cents)", err < 1.5)
    }

    @Test
    fun digitalSilence_returnsInvalid() {
        val silence = FloatArray(16_000)
        val detector = McLeodPitchDetector(sampleRateHz = 12_000.0)
        val result = detector.detect(silence)
        assertFalse("Digital silence must not produce a valid pitch", result.isValid)
    }

    @Test
    fun whiteNoise_returnsInvalid() {
        val rng = Random(123)
        val noise = FloatArray(12_000) { (rng.nextFloat() * 2f - 1f) * 0.2f }
        val detector = McLeodPitchDetector(sampleRateHz = 12_000.0)
        val result = detector.detect(noise)
        assertFalse("White noise must not produce a valid pitch", result.isValid)
    }

    @Test
    fun toneWithModerateNoise_stillDetectsPitch() {
        val rng = Random(7)
        val sampleRate = 48_000.0
        val freq = 220.0
        val signal = generateSine(freq, sampleRate, 0.25, amplitude = 0.5)
        for (i in signal.indices) {
            signal[i] += (rng.nextFloat() * 2f - 1f) * 0.03f
        }
        val (valid, measured) = measureFrequencyWithPipeline(signal, sampleRate)
        assertTrue("Tone with moderate noise should remain detectable", valid)
        assertTrue("Error with noise was ${centsError(measured, freq)} cents", centsError(measured, freq) < 2.0)
    }

    @Test
    fun highFrequencies_upTo5000Hz_fullRateMpmWithinOneCent() {
        val highFreqs = listOf(1000.0, 1760.0, 2349.32, 3520.0, 4698.64, 5000.0)
        for (sr in listOf(44_100.0, 48_000.0)) {
            val detector = McLeodPitchDetector(
                sampleRateHz = sr,
                minFrequencyHz = 120.0,
                maxFrequencyHz = 5000.0,
                peakSelectionThreshold = 0.93,
                smallCutoff = 0.50,
                maxWindowSize = 2048
            )
            for (freq in highFreqs) {
                val signal = generateSine(freq, sr, 0.15)
                val slice = signal.copyOfRange(signal.size - 2048, signal.size)
                val result = detector.detect(slice, 2048)
                assertTrue("Expected valid detection for $freq Hz at $sr Hz", result.isValid)
                val err = centsError(result.frequencyHz, freq)
                assertTrue("Error for $freq Hz at $sr Hz was $err cents", err < 1.0)
            }
        }
    }

    @Test
    fun clippingFraction_countsSaturatedSamples() {
        val samples = floatArrayOf(0.1f, -0.5f, 0.999f, -1.0f, 0.2f)
        val frac = com.minituner.core.dsp.preprocess.SignalMetrics.computeClippedFraction(samples)
        assertTrue("Expected 0.4 clipped fraction, got $frac", abs(frac - 0.4) < 1e-6)
    }
}
