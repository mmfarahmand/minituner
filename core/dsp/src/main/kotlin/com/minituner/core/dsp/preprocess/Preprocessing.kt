package com.minituner.core.dsp.preprocess

import kotlin.math.PI
import kotlin.math.tan

/**
 * Lightweight single-pole DC offset blocker.
 * Removes DC bias without attenuating fundamentals down to 20 Hz.
 */
class DcOffsetRemover(
    sampleRateHz: Double,
    cutoffHz: Double = 5.0
) {
    private val r: Double = 1.0 - (2.0 * PI * cutoffHz / sampleRateHz).coerceIn(0.0, 0.5)
    private var prevInput = 0.0
    private var prevOutput = 0.0

    fun process(sample: Float): Float {
        val x = sample.toDouble()
        val y = x - prevInput + r * prevOutput
        prevInput = x
        prevOutput = y
        return y.toFloat()
    }

    fun reset() {
        prevInput = 0.0
        prevOutput = 0.0
    }
}

/**
 * Second-order Butterworth low-pass biquad section for anti-aliasing.
 */
class BiquadLowPassSection(
    sampleRateHz: Double,
    cutoffHz: Double,
    q: Double
) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double

    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    init {
        val k = tan(PI * cutoffHz / sampleRateHz)
        val k2 = k * k
        val norm = 1.0 / (1.0 + k / q + k2)
        b0 = k2 * norm
        b1 = 2.0 * b0
        b2 = b0
        a1 = 2.0 * (k2 - 1.0) * norm
        a2 = (1.0 - k / q + k2) * norm
    }

    fun process(sample: Float): Float {
        val x = sample.toDouble()
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y.toFloat()
    }

    fun reset() {
        x1 = 0.0
        x2 = 0.0
        y1 = 0.0
        y2 = 0.0
    }
}

/**
 * Cascaded 4th-order Butterworth anti-aliasing low-pass filter followed by integer decimation.
 * Default factor is 4 (e.g., 44,100 Hz -> 11,025 Hz, 48,000 Hz -> 12,000 Hz).
 */
class Decimator(
    val inputSampleRateHz: Double,
    val factor: Int = 4,
    cutoffHz: Double = (inputSampleRateHz / (factor * 2.0)) * 0.72
) {
    init {
        require(factor >= 1) { "Decimation factor must be >= 1" }
        require(cutoffHz > 0.0 && cutoffHz < inputSampleRateHz / 2.0) {
            "Cutoff must be between 0 and Nyquist"
        }
    }

    val outputSampleRateHz: Double = inputSampleRateHz / factor

    // 4th-order Butterworth Q values: 0.5411961 and 1.3065630
    private val stage1 = BiquadLowPassSection(inputSampleRateHz, cutoffHz, 0.5411961)
    private val stage2 = BiquadLowPassSection(inputSampleRateHz, cutoffHz, 1.3065630)
    private var sampleCounter = 0

    /**
     * Filters [input] in-place-style into [output], returning the number of decimated samples written.
     * Callers must provide an [output] buffer with capacity at least (count / factor + 1).
     */
    fun processBlock(input: FloatArray, count: Int, output: FloatArray): Int {
        var outIndex = 0
        for (i in 0 until count) {
            val filtered = stage2.process(stage1.process(input[i]))
            if (sampleCounter == 0 && outIndex < output.size) {
                output[outIndex++] = filtered
            }
            sampleCounter++
            if (sampleCounter >= factor) {
                sampleCounter = 0
            }
        }
        return outIndex
    }

    fun reset() {
        stage1.reset()
        stage2.reset()
        sampleCounter = 0
    }
}

/**
 * Bounded, pre-allocated circular buffer for float audio samples.
 * Zero allocations after construction.
 */
class FloatRingBuffer(val capacity: Int) {
    private val buffer = FloatArray(capacity)
    private var writeIndex = 0
    private var filled = 0

    val size: Int
        get() = filled

    fun push(sample: Float) {
        buffer[writeIndex] = sample
        writeIndex = (writeIndex + 1) % capacity
        if (filled < capacity) filled++
    }

    fun pushAll(samples: FloatArray, count: Int) {
        val n = count.coerceAtMost(samples.size)
        for (i in 0 until n) {
            push(samples[i])
        }
    }

    /**
     * Copies the most recent [length] samples into [destination] in chronological order.
     * Returns true if the buffer had at least [length] samples available.
     */
    fun copyLatestInto(destination: FloatArray, length: Int = destination.size): Boolean {
        if (length > filled || length > destination.size) return false
        var readIndex = (writeIndex - length + capacity) % capacity
        for (i in 0 until length) {
            destination[i] = buffer[readIndex]
            readIndex++
            if (readIndex >= capacity) readIndex = 0
        }
        return true
    }

    fun clear() {
        buffer.fill(0f)
        writeIndex = 0
        filled = 0
    }
}

/**
 * Lightweight signal quality helpers that do not modify harmonic content.
 */
object SignalMetrics {
    /**
     * Returns the fraction of samples in [0, length) whose magnitude meets or exceeds [threshold].
     */
    fun computeClippedFraction(
        samples: FloatArray,
        length: Int = samples.size,
        threshold: Float = 0.999f
    ): Double {
        val count = length.coerceAtMost(samples.size)
        if (count <= 0) return 0.0
        var clipped = 0
        for (i in 0 until count) {
            val v = samples[i]
            if (v >= threshold || v <= -threshold) {
                clipped++
            }
        }
        return clipped.toDouble() / count
    }
}
