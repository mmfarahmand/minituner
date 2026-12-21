package com.minituner.core.dsp

import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.mpm.McLeodPitchDetector
import com.minituner.core.dsp.preprocess.DcOffsetRemover
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.sin
import kotlin.random.Random

/**
 * Deterministic universal benchmark suite for MPM parameter, window-size,
 * preprocessing, and dual-band pipeline evaluation.
 *
 * Skipped during regular unit tests unless -Dminituner.runBenchmark=true is set.
 * Writes Markdown and CSV summaries under build/reports/benchmark/.
 */
class MpmBenchmarkSuite {

    private data class Band(val name: String, val frequencies: List<Double>)

    private data class CaseResult(
        val errorHz: Double,
        val errorCents: Double,
        val isOctaveError: Boolean,
        val isSubharmonicError: Boolean,
        val failed: Boolean,
        val latencyMs: Double
    )

    private data class AggregateMetrics(
        val label: String,
        val count: Int,
        val meanHz: Double,
        val medianHz: Double,
        val p95Hz: Double,
        val meanCents: Double,
        val medianCents: Double,
        val p95Cents: Double,
        val octaveErrPct: Double,
        val subharmonicErrPct: Double,
        val failurePct: Double,
        val falseDetectPct: Double,
        val avgLatencyMs: Double,
        val cpuPctOfHop: Double
    )

    private val bands = listOf(
        Band("20-50 Hz", listOf(22.0, 30.87, 41.20)),
        Band("50-100 Hz", listOf(55.0, 73.42, 92.50)),
        Band("100-250 Hz", listOf(110.0, 164.81, 220.0)),
        Band("250-500 Hz", listOf(261.63, 349.23, 440.0)),
        Band("500-1000 Hz", listOf(523.25, 698.46, 880.0)),
        Band("1000-2500 Hz", listOf(1174.66, 1760.0, 2349.32)),
        Band("2500-5000 Hz", listOf(2637.02, 3520.0, 4698.64))
    )

    private val sampleRateHz = 44_100.0
    private val defaultHopSamples = 1024

    @Test
    fun runFullBenchmark() {
        assumeTrue(
            "Benchmark suite skipped unless -Dminituner.runBenchmark=true",
            System.getProperty("minituner.runBenchmark") == "true"
        )

        val reportDir = File("build/reports/benchmark")
        reportDir.mkdirs()

        val md = StringBuilder()
        val csv = StringBuilder()
        csv.appendLine(
            "group,label,count,mean_hz,median_hz,p95_hz,mean_cents,median_cents,p95_cents,octave_err_pct,subharm_err_pct,failure_pct,false_detect_pct,avg_latency_ms,cpu_pct_of_hop"
        )

        md.appendLine("# Universal MPM Benchmark Report")
        md.appendLine()
        md.appendLine("Sample rate: `44100 Hz`, mono float PCM, synthetic signals across `20–5000 Hz`.")
        md.appendLine()

        // 1. Cutoff x Small-Cutoff sweep (dual-band reference configuration)
        val cutoffs = listOf(0.85, 0.88, 0.90, 0.93, 0.95, 0.97)
        val smallCutoffs = listOf(0.30, 0.40, 0.50, 0.60)
        val sweepMetrics = mutableListOf<AggregateMetrics>()
        for (cutoff in cutoffs) {
            for (small in smallCutoffs) {
                val m = evaluateRawDualBand(
                    label = String.format(Locale.US, "cutoff=%.2f small=%.2f", cutoff, small),
                    cutoff = cutoff,
                    smallCutoff = small,
                    fullWindowSize = 4096,
                    applyDc = true,
                    applyHann = false
                )
                sweepMetrics.add(m)
                appendCsv(csv, "cutoff_sweep", m)
            }
        }
        appendMarkdownTable(md, "MPM_CUTOFF x MPM_SMALL_CUTOFF Sweep (Raw MPM)", sweepMetrics)

        // 2. Window size comparison (raw full-rate detector for latency & accuracy trade-offs)
        val windowSizes = listOf(1024, 2048, 4096, 8192, 16384)
        val windowMetrics = windowSizes.map { win ->
            val m = evaluateRawSingleWindow(
                label = "window=$win",
                windowSize = win,
                cutoff = 0.93,
                smallCutoff = 0.50,
                applyDc = true,
                applyHann = false
            )
            appendCsv(csv, "window_sweep", m)
            m
        }
        appendMarkdownTable(md, "Window Size Sweep (Raw Single-Rate MPM, 44.1 kHz)", windowMetrics)

        // 3. Preprocessing comparison (unwindowed vs Hann, DC offset on vs off)
        val preprocMetrics = listOf(
            evaluateRawDualBand("dc=on hann=off", 0.93, 0.50, 4096, applyDc = true, applyHann = false),
            evaluateRawDualBand("dc=off hann=off", 0.93, 0.50, 4096, applyDc = false, applyHann = false),
            evaluateRawDualBand("dc=on hann=on", 0.93, 0.50, 4096, applyDc = true, applyHann = true)
        )
        preprocMetrics.forEach { appendCsv(csv, "preprocessing", it) }
        appendMarkdownTable(md, "Preprocessing Comparison (Raw MPM)", preprocMetrics)

        // 4. Per-band accuracy breakdown (raw MPM, reference params)
        val bandMetrics = bands.map { band ->
            val m = evaluateBand(band, cutoff = 0.93, smallCutoff = 0.50)
            appendCsv(csv, "per_band", m)
            m
        }
        appendMarkdownTable(md, "Per-Band Accuracy (Raw MPM, cutoff=0.93, small=0.50)", bandMetrics)

        // 5. Stabilized pipeline tracking across consecutive note transitions
        val tracking = evaluateStabilizedTransitions()
        md.appendLine("## Stabilized Pipeline Tracking (Consecutive Notes)")
        md.appendLine()
        md.appendLine(tracking)
        md.appendLine()

        // 6. Optional real WAV directory check
        val wavDirPath = System.getProperty("minituner.benchmark.wavDir").orEmpty().trim()
        if (wavDirPath.isNotEmpty()) {
            val wavDir = File(wavDirPath)
            if (wavDir.isDirectory) {
                val wavFiles = wavDir.listFiles { f -> f.extension.equals("wav", ignoreCase = true) }.orEmpty()
                md.appendLine("## External WAV Files (${wavFiles.size} found)")
                md.appendLine()
                wavFiles.forEach { file ->
                    md.appendLine("- `${file.name}` (${file.length()} bytes)")
                }
                md.appendLine()
            }
        }

        val mdFile = File(reportDir, "mpm-benchmark.md")
        val csvFile = File(reportDir, "mpm-benchmark.csv")
        mdFile.writeText(md.toString())
        csvFile.writeText(csv.toString())
        println(md.toString())
    }

    private fun evaluateRawDualBand(
        label: String,
        cutoff: Double,
        smallCutoff: Double,
        fullWindowSize: Int,
        applyDc: Boolean,
        applyHann: Boolean
    ): AggregateMetrics {
        val lowDetector = McLeodPitchDetector(
            sampleRateHz = sampleRateHz / 4.0,
            minFrequencyHz = 20.0,
            maxFrequencyHz = 1000.0,
            peakSelectionThreshold = cutoff,
            smallCutoff = smallCutoff,
            applyHannWindow = applyHann
        )
        val highDetector = McLeodPitchDetector(
            sampleRateHz = sampleRateHz,
            minFrequencyHz = 120.0,
            maxFrequencyHz = 5000.0,
            peakSelectionThreshold = cutoff,
            smallCutoff = smallCutoff,
            maxWindowSize = fullWindowSize,
            applyHannWindow = applyHann
        )

        val cases = mutableListOf<CaseResult>()
        val rng = Random(101)
        for (band in bands) {
            for (freq in band.frequencies) {
                val signalTypes = listOf(
                    "sine" to generateSine(freq, 0.50),
                    "harmonics" to generateHarmonic(freq, doubleArrayOf(1.0, 0.55, 0.35, 0.22, 0.14)),
                    "weak_f0" to generateHarmonic(freq, doubleArrayOf(0.25, 0.65, 0.45, 0.25)),
                    "dom_h2" to generateHarmonic(freq, doubleArrayOf(0.40, 1.00, 0.30)),
                    "dom_h3" to generateHarmonic(freq, doubleArrayOf(0.40, 0.30, 1.00)),
                    "noisy" to addNoise(generateSine(freq, 0.50), 0.04, rng),
                    "quiet" to generateSine(freq, 0.01),
                    "clipped" to clipSignal(generateHarmonic(freq, doubleArrayOf(1.0, 0.5, 0.25)), 0.45f),
                    "vibrato" to generateVibrato(freq, 15.0, 5.5)
                )
                for ((_, raw) in signalTypes) {
                    val prepared = if (applyDc) applyDcRemoval(raw) else raw
                    val startNs = System.nanoTime()
                    val candidate = if (freq >= 500.0) {
                        val len = fullWindowSize.coerceAtMost(prepared.size)
                        val slice = prepared.copyOfRange(prepared.size - len, prepared.size)
                        highDetector.detect(slice, len)
                    } else {
                        val dec = decimate4x(prepared)
                        lowDetector.detect(dec, dec.size, fullRateSamples = prepared, fullRateLength = prepared.size.coerceAtMost(2048))
                    }
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                    cases.add(classify(freq, candidate.isValid, candidate.frequencyHz, elapsedMs))
                }
            }
        }

        val falseDetectPct = measureFalseDetectionRate(highDetector, rng)
        return aggregate(label, cases, falseDetectPct, hopMs = (defaultHopSamples / sampleRateHz) * 1000.0)
    }

    private fun evaluateRawSingleWindow(
        label: String,
        windowSize: Int,
        cutoff: Double,
        smallCutoff: Double,
        applyDc: Boolean,
        applyHann: Boolean
    ): AggregateMetrics {
        val detector = McLeodPitchDetector(
            sampleRateHz = sampleRateHz,
            minFrequencyHz = 20.0,
            maxFrequencyHz = 5000.0,
            peakSelectionThreshold = cutoff,
            smallCutoff = smallCutoff,
            maxWindowSize = windowSize,
            applyHannWindow = applyHann
        )
        val cases = mutableListOf<CaseResult>()
        val rng = Random(202)
        for (band in bands) {
            for (freq in band.frequencies) {
                val duration = maxOf(0.40, (windowSize + 1024) / sampleRateHz)
                val raw = generateSine(freq, 0.50, duration)
                val prepared = if (applyDc) applyDcRemoval(raw) else raw
                val slice = prepared.copyOfRange(prepared.size - windowSize, prepared.size)
                val startNs = System.nanoTime()
                val candidate = detector.detect(slice, windowSize)
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                cases.add(classify(freq, candidate.isValid, candidate.frequencyHz, elapsedMs))
            }
        }
        val falseDetectPct = measureFalseDetectionRate(detector, rng)
        return aggregate(label, cases, falseDetectPct, hopMs = (defaultHopSamples / sampleRateHz) * 1000.0)
    }

    private fun evaluateBand(band: Band, cutoff: Double, smallCutoff: Double): AggregateMetrics {
        val lowDetector = McLeodPitchDetector(
            sampleRateHz = sampleRateHz / 4.0,
            minFrequencyHz = 20.0,
            maxFrequencyHz = 1000.0,
            peakSelectionThreshold = cutoff,
            smallCutoff = smallCutoff
        )
        val highDetector = McLeodPitchDetector(
            sampleRateHz = sampleRateHz,
            minFrequencyHz = 120.0,
            maxFrequencyHz = 5000.0,
            peakSelectionThreshold = cutoff,
            smallCutoff = smallCutoff,
            maxWindowSize = 4096
        )
        val cases = mutableListOf<CaseResult>()
        for (freq in band.frequencies) {
            val signals = listOf(
                generateSine(freq, 0.50),
                generateHarmonic(freq, doubleArrayOf(1.0, 0.55, 0.35, 0.22)),
                generateHarmonic(freq, doubleArrayOf(0.40, 1.00, 0.30))
            )
            for (raw in signals) {
                val prepared = applyDcRemoval(raw)
                val startNs = System.nanoTime()
                val candidate = if (freq >= 500.0) {
                    val len = 4096.coerceAtMost(prepared.size)
                    val slice = prepared.copyOfRange(prepared.size - len, prepared.size)
                    highDetector.detect(slice, len)
                } else {
                    val dec = decimate4x(prepared)
                    lowDetector.detect(dec, dec.size, fullRateSamples = prepared, fullRateLength = prepared.size.coerceAtMost(2048))
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                cases.add(classify(freq, candidate.isValid, candidate.frequencyHz, elapsedMs))
            }
        }
        return aggregate(band.name, cases, 0.0, hopMs = (defaultHopSamples / sampleRateHz) * 1000.0)
    }

    private fun evaluateStabilizedTransitions(): String {
        val pipeline = TunerPipeline(inputSampleRateHz = sampleRateHz)
        val sequence = listOf(82.41, 110.0, 220.0, 660.0, 440.0, 1760.0, 3520.0)
        val settings = TunerSettings()
        val lines = mutableListOf<String>()
        var timeMs = 0L

        for (freq in sequence) {
            val signal = generateSine(freq, 0.45, durationSec = 0.60)
            var hopsToSettle = -1
            var finalCentsErr = Double.NaN
            var hopIndex = 0
            var offset = 0
            while (offset < signal.size) {
                val chunk = (signal.size - offset).coerceAtMost(1024)
                val slice = signal.copyOfRange(offset, offset + chunk)
                val reading = pipeline.processSamples(
                    samples = slice,
                    sampleCount = chunk,
                    mode = TunerMode.ChromaticAuto,
                    activePreset = null,
                    settings = settings,
                    timestampMs = timeMs
                )
                if (reading != null) {
                    hopIndex++
                    if (reading.isValid && reading.isSettled && hopsToSettle < 0) {
                        val err = abs(1200.0 * log2(reading.detectedFrequencyHz / freq))
                        if (err < 25.0) {
                            hopsToSettle = hopIndex
                            finalCentsErr = err
                        }
                    }
                }
                offset += chunk
                timeMs += 23L
            }
            lines.add(
                String.format(
                    Locale.US,
                    "- Target `%.2f Hz`: settled in `%d` hops, error `%.3f cents`",
                    freq,
                    hopsToSettle,
                    finalCentsErr
                )
            )
        }
        return lines.joinToString("\n")
    }

    private fun measureFalseDetectionRate(detector: McLeodPitchDetector, rng: Random): Double {
        var falsePositives = 0
        val trials = 10
        val silence = FloatArray(4096)
        if (detector.detect(silence).isValid) falsePositives++
        repeat(trials - 1) {
            val noise = FloatArray(4096) { (rng.nextFloat() * 2f - 1f) * 0.25f }
            if (detector.detect(noise).isValid) falsePositives++
        }
        return (falsePositives * 100.0) / trials
    }

    private fun classify(expectedHz: Double, valid: Boolean, detectedHz: Double, latencyMs: Double): CaseResult {
        if (!valid || detectedHz <= 0.0 || !detectedHz.isFinite()) {
            return CaseResult(0.0, 0.0, false, false, failed = true, latencyMs = latencyMs)
        }
        val errHz = abs(detectedHz - expectedHz)
        val errCents = abs(1200.0 * log2(detectedHz / expectedHz))
        val ratio = detectedHz / expectedHz
        val isOctave = abs(ratio - 2.0) < 0.08 || abs(ratio - 0.5) < 0.04
        val isSubharmonic = ratio < 0.72 && !isOctave
        return CaseResult(errHz, errCents, isOctave, isSubharmonic, failed = false, latencyMs = latencyMs)
    }

    private fun aggregate(
        label: String,
        cases: List<CaseResult>,
        falseDetectPct: Double,
        hopMs: Double
    ): AggregateMetrics {
        val ok = cases.filterNot { it.failed }
        val hzList = ok.map { it.errorHz }.sorted()
        val centsList = ok.map { it.errorCents }.sorted()
        val avgLat = if (cases.isNotEmpty()) cases.map { it.latencyMs }.average() else 0.0
        return AggregateMetrics(
            label = label,
            count = cases.size,
            meanHz = hzList.averageOrZero(),
            medianHz = hzList.percentile(0.50),
            p95Hz = hzList.percentile(0.95),
            meanCents = centsList.averageOrZero(),
            medianCents = centsList.percentile(0.50),
            p95Cents = centsList.percentile(0.95),
            octaveErrPct = pct(cases.count { it.isOctaveError }, cases.size),
            subharmonicErrPct = pct(cases.count { it.isSubharmonicError }, cases.size),
            failurePct = pct(cases.count { it.failed }, cases.size),
            falseDetectPct = falseDetectPct,
            avgLatencyMs = avgLat,
            cpuPctOfHop = if (hopMs > 0.0) (avgLat / hopMs) * 100.0 else 0.0
        )
    }

    private fun appendMarkdownTable(md: StringBuilder, title: String, rows: List<AggregateMetrics>) {
        md.appendLine("## $title")
        md.appendLine()
        md.appendLine("| Config | N | Mean Hz | Med Hz | P95 Hz | Mean ¢ | Med ¢ | P95 ¢ | Oct % | Sub % | Fail % | False % | Avg ms | CPU % |")
        md.appendLine("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
        for (r in rows) {
            md.appendLine(
                String.format(
                    Locale.US,
                    "| %s | %d | %.3f | %.3f | %.3f | %.3f | %.3f | %.3f | %.1f | %.1f | %.1f | %.1f | %.2f | %.1f |",
                    r.label, r.count, r.meanHz, r.medianHz, r.p95Hz,
                    r.meanCents, r.medianCents, r.p95Cents,
                    r.octaveErrPct, r.subharmonicErrPct, r.failurePct, r.falseDetectPct,
                    r.avgLatencyMs, r.cpuPctOfHop
                )
            )
        }
        md.appendLine()
    }

    private fun appendCsv(csv: StringBuilder, group: String, r: AggregateMetrics) {
        csv.appendLine(
            String.format(
                Locale.US,
                "%s,%s,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.2f,%.2f,%.2f,%.2f,%.3f,%.2f",
                group, r.label.replace(",", ";"), r.count,
                r.meanHz, r.medianHz, r.p95Hz,
                r.meanCents, r.medianCents, r.p95Cents,
                r.octaveErrPct, r.subharmonicErrPct, r.failurePct, r.falseDetectPct,
                r.avgLatencyMs, r.cpuPctOfHop
            )
        )
    }

    private fun generateSine(freqHz: Double, amp: Double, durationSec: Double = 0.50): FloatArray {
        val count = (sampleRateHz * durationSec).toInt()
        val omega = 2.0 * PI * freqHz / sampleRateHz
        return FloatArray(count) { i -> (sin(omega * i) * amp).toFloat() }
    }

    private fun generateHarmonic(freqHz: Double, amps: DoubleArray, durationSec: Double = 0.50): FloatArray {
        val count = (sampleRateHz * durationSec).toInt()
        val sumAmp = amps.sum().coerceAtLeast(1.0)
        return FloatArray(count) { i ->
            val t = i / sampleRateHz
            var sum = 0.0
            for (h in amps.indices) {
                val hFreq = freqHz * (h + 1)
                if (hFreq >= sampleRateHz * 0.48) break
                sum += amps[h] * sin(2.0 * PI * hFreq * t)
            }
            ((sum / sumAmp) * 0.65).toFloat()
        }
    }

    private fun generateVibrato(freqHz: Double, depthCents: Double, rateHz: Double, durationSec: Double = 0.50): FloatArray {
        val count = (sampleRateHz * durationSec).toInt()
        var phase = 0.0
        return FloatArray(count) { i ->
            val t = i / sampleRateHz
            val modCents = depthCents * sin(2.0 * PI * rateHz * t)
            val instFreq = freqHz * Math.pow(2.0, modCents / 1200.0)
            phase += 2.0 * PI * instFreq / sampleRateHz
            (sin(phase) * 0.5).toFloat()
        }
    }

    private fun addNoise(signal: FloatArray, noiseAmp: Double, rng: Random): FloatArray {
        return FloatArray(signal.size) { i ->
            signal[i] + ((rng.nextFloat() * 2f - 1f) * noiseAmp.toFloat())
        }
    }

    private fun clipSignal(signal: FloatArray, limit: Float): FloatArray {
        return FloatArray(signal.size) { i -> signal[i].coerceIn(-limit, limit) }
    }

    private fun applyDcRemoval(signal: FloatArray): FloatArray {
        val dc = DcOffsetRemover(sampleRateHz)
        return FloatArray(signal.size) { dc.process(signal[it]) }
    }

    private fun decimate4x(signal: FloatArray): FloatArray {
        val decimator = com.minituner.core.dsp.preprocess.Decimator(sampleRateHz, 4)
        val out = FloatArray(signal.size / 4 + 4)
        val written = decimator.processBlock(signal, signal.size, out)
        return out.copyOf(written)
    }

    private fun List<Double>.averageOrZero(): Double = if (isEmpty()) 0.0 else average()

    private fun List<Double>.percentile(p: Double): Double {
        if (isEmpty()) return 0.0
        val idx = ((size - 1) * p).toInt().coerceIn(0, lastIndex)
        return this[idx]
    }

    private fun pct(part: Int, total: Int): Double = if (total <= 0) 0.0 else (part * 100.0) / total
}
