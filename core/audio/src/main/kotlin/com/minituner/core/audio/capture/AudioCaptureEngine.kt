package com.minituner.core.audio.capture

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Process
import com.minituner.core.audio.output.SelfDetectionGate
import com.minituner.core.dsp.TunerPipeline
import com.minituner.core.dsp.model.MicrophoneSourcePreference
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

/**
 * Foreground-only AudioRecord capture engine running on a dedicated high-priority audio thread.
 *
 * Key guarantees:
 * - Always tries UNPROCESSED first in AUTO mode even if PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED is false.
 * - Fallback order: UNPROCESSED -> VOICE_PERFORMANCE (API 29+) -> MIC -> DEFAULT.
 * - NEVER uses VOICE_RECOGNITION, VOICE_COMMUNICATION, or VOICE_CALL.
 * - Attempts PCM_FLOAT first, falling back to PCM_16BIT on the SAME microphone source.
 * - Pre-allocates read buffers; clears transient buffers on stop/release.
 * - Handles AudioRecord.ERROR_DEAD_OBJECT with controlled recovery.
 */
class AudioCaptureEngine(
    context: Context,
    private val selfDetectionGate: SelfDetectionGate,
    private val onReadingProduced: (TuningReading) -> Unit = {}
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val effectsController = AudioEffectsController()

    private val running = AtomicBoolean(false)
    private var captureThread: Thread? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null

    private val settingsRef = AtomicReference(TunerSettings())
    private val modeRef = AtomicReference<TunerMode>(TunerMode.ChromaticAuto)
    private val activePresetRef = AtomicReference<NotePreset?>(null)

    private val _reading = MutableStateFlow(TuningReading.noSignal())
    val reading: StateFlow<TuningReading> = _reading.asStateFlow()

    private val _diagnostics = MutableStateFlow(MicrophoneDiagnostics())
    val diagnostics: StateFlow<MicrophoneDiagnostics> = _diagnostics.asStateFlow()

    private var activeSourcePreference: MicrophoneSourcePreference = MicrophoneSourcePreference.AUTO

    fun updateSettings(settings: TunerSettings) {
        val prevSource = settingsRef.get().microphoneSourcePreference
        settingsRef.set(settings)
        activeSourcePreference = settings.microphoneSourcePreference
        // Restart capture if user changed microphone source while running
        if (running.get() && prevSource != settings.microphoneSourcePreference) {
            stop()
            start()
        }
    }

    fun updateMode(mode: TunerMode, activePreset: NotePreset?) {
        modeRef.set(mode)
        activePresetRef.set(activePreset)
    }

    fun setPermissionGranted(granted: Boolean) {
        _diagnostics.value = _diagnostics.value.copy(
            permissionGranted = granted,
            statusMessage = if (granted) "Ready to listen" else "Microphone permission required"
        )
    }

    fun start() {
        if (running.getAndSet(true)) return

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            runCaptureLoop()
        }, "Minituner-AudioCapture")
        captureThread = thread
        thread.start()
    }

    fun stop() {
        if (!running.getAndSet(false)) return

        val recorder = activeRecorder
        activeRecorder = null
        try {
            recorder?.stop()
        } catch (_: Throwable) {
        }

        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(500L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        effectsController.release()
        try {
            recorder?.release()
        } catch (_: Throwable) {
        }

        _diagnostics.value = _diagnostics.value.copy(
            isCapturing = false,
            inputLevelNormalized = 0f,
            statusMessage = "Paused in background"
        )
    }

    private fun runCaptureLoop() {
        val advertisedUnprocessed = try {
            audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        } catch (_: Throwable) {
            false
        }

        var recoveryAttempts = 0
        while (running.get()) {
            val session = openBestRecorder(
                preference = activeSourcePreference,
                advertisedUnprocessed = advertisedUnprocessed
            )

            if (session == null) {
                _diagnostics.value = MicrophoneDiagnostics(
                    permissionGranted = true,
                    isInitialized = false,
                    isCapturing = false,
                    advertisedUnprocessedSupport = advertisedUnprocessed,
                    statusMessage = "No compatible microphone source available (prohibited sources were not used)."
                )
                return
            }

            val recorder = session.recorder
            activeRecorder = recorder
            val effectStates = effectsController.attachAndDisable(recorder.audioSessionId)
            val pipeline = TunerPipeline(inputSampleRateHz = session.sampleRateHz.toDouble())

            val floatBuffer = FloatArray(READ_BLOCK_SIZE)
            val pcm16Buffer = ShortArray(READ_BLOCK_SIZE)

            var hasReceivedNonZero = false
            var consecutiveZeroBlocks = 0
            var lastUiPublishMs = 0L
            var needsRestart = false

            try {
                recorder.startRecording()
                _diagnostics.value = MicrophoneDiagnostics(
                    permissionGranted = true,
                    isInitialized = true,
                    isCapturing = true,
                    advertisedUnprocessedSupport = advertisedUnprocessed,
                    activeSource = session.source.displayName,
                    activePcmEncoding = session.encodingLabel,
                    sampleRateHz = session.sampleRateHz,
                    agcState = effectStates.agc,
                    noiseSuppressorState = effectStates.noiseSuppressor,
                    acousticEchoCancelerState = effectStates.acousticEchoCanceler,
                    receivingValidNonZeroSamples = false,
                    inputLevelNormalized = 0f,
                    screenReaderSpeechDetected = selfDetectionGate.isScreenReaderActiveOrTail(),
                    statusMessage = "Listening using ${session.source.displayName} (${session.encodingLabel})"
                )

                while (running.get()) {
                    val samplesRead = readSamples(recorder, session.encoding, floatBuffer, pcm16Buffer)
                    if (samplesRead == AudioRecord.ERROR_DEAD_OBJECT) {
                        needsRestart = true
                        break
                    }
                    if (samplesRead < 0) {
                        continue
                    }
                    if (samplesRead == 0) {
                        continue
                    }

                    // Track non-zero validity & normalized input level for diagnostics (no Hz)
                    var sumSq = 0.0
                    var blockHasNonZero = false
                    for (i in 0 until samplesRead) {
                        val s = floatBuffer[i]
                        if (s != 0f) blockHasNonZero = true
                        sumSq += (s * s).toDouble()
                    }
                    if (blockHasNonZero) {
                        hasReceivedNonZero = true
                        consecutiveZeroBlocks = 0
                    } else {
                        consecutiveZeroBlocks++
                    }

                    val rms = sqrt(sumSq / samplesRead).toFloat()
                    val normalizedLevel = (rms * 4f).coerceIn(0f, 1f)

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastUiPublishMs >= DIAGNOSTICS_UPDATE_INTERVAL_MS) {
                        _diagnostics.value = _diagnostics.value.copy(
                            receivingValidNonZeroSamples = hasReceivedNonZero,
                            inputLevelNormalized = normalizedLevel,
                            screenReaderSpeechDetected = selfDetectionGate.isScreenReaderActiveOrTail()
                        )
                    }

                    // Suppress pitch processing during AudioTrack output or screen-reader speech
                    if (selfDetectionGate.isSuspended()) {
                        // Hold last valid UI state; do NOT classify ignored frames as silence
                        continue
                    }
                    if (selfDetectionGate.consumeStabilizerReset()) {
                        pipeline.resetStabilizer()
                    }

                    val result = pipeline.processSamples(
                        samples = floatBuffer,
                        sampleCount = samplesRead,
                        mode = modeRef.get(),
                        activePreset = activePresetRef.get(),
                        settings = settingsRef.get(),
                        timestampMs = nowMs
                    )

                    if (result != null) {
                        onReadingProduced(result)
                        // Throttle UI emission to ~25 Hz (40 ms)
                        if (nowMs - lastUiPublishMs >= UI_PUBLISH_INTERVAL_MS || !result.isValid) {
                            lastUiPublishMs = nowMs
                            _reading.value = result
                        }
                    }

                    // Detect dead/silent initial configuration after many consecutive all-zero blocks
                    if (!hasReceivedNonZero && consecutiveZeroBlocks >= MAX_INITIAL_ZERO_BLOCKS) {
                        _diagnostics.value = _diagnostics.value.copy(
                            receivingValidNonZeroSamples = false,
                            statusMessage = "Warning: ${session.source.displayName} returned only silent samples."
                        )
                    }
                }
            } catch (_: Throwable) {
                needsRestart = running.get()
            } finally {
                // Clear transient audio buffers so samples never linger in memory
                floatBuffer.fill(0f)
                pcm16Buffer.fill(0)
                pipeline.reset()
                effectsController.release()
                activeRecorder = null
                try {
                    recorder.stop()
                } catch (_: Throwable) {
                }
                try {
                    recorder.release()
                } catch (_: Throwable) {
                }
            }

            if (needsRestart && running.get() && recoveryAttempts < MAX_RECOVERY_ATTEMPTS) {
                recoveryAttempts++
                try {
                    Thread.sleep(200L)
                } catch (_: InterruptedException) {
                    break
                }
            } else {
                break
            }
        }
    }

    private fun readSamples(
        recorder: AudioRecord,
        encoding: Int,
        floatBuffer: FloatArray,
        pcm16Buffer: ShortArray
    ): Int {
        return if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            recorder.read(floatBuffer, 0, floatBuffer.size, AudioRecord.READ_BLOCKING)
        } else {
            val read = recorder.read(pcm16Buffer, 0, pcm16Buffer.size, AudioRecord.READ_BLOCKING)
            if (read > 0) {
                val scale = 1f / 32768f
                for (i in 0 until read) {
                    floatBuffer[i] = pcm16Buffer[i] * scale
                }
            }
            read
        }
    }

    private data class RecorderSession(
        val recorder: AudioRecord,
        val source: PermittedMicrophoneSource,
        val encoding: Int,
        val encodingLabel: String,
        val sampleRateHz: Int
    )

    @SuppressLint("MissingPermission")
    private fun openBestRecorder(
        preference: MicrophoneSourcePreference,
        advertisedUnprocessed: Boolean
    ): RecorderSession? {
        val candidates = PermittedMicrophoneSource.candidatesFor(preference)
        val sampleRates = preferredSampleRates()

        for (source in candidates) {
            // Try PCM_FLOAT first, then PCM_16BIT on the SAME microphone source
            val encodings = listOf(
                AudioFormat.ENCODING_PCM_FLOAT to "PCM_FLOAT",
                AudioFormat.ENCODING_PCM_16BIT to "PCM_16BIT"
            )
            for ((encoding, label) in encodings) {
                for (rate in sampleRates) {
                    val minBuffer = AudioRecord.getMinBufferSize(
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        encoding
                    )
                    if (minBuffer <= 0) continue
                    val bufferSize = (minBuffer * 2).coerceAtLeast(READ_BLOCK_SIZE * 4)

                    val recorder = try {
                        val format = AudioFormat.Builder()
                            .setEncoding(encoding)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()

                        AudioRecord.Builder()
                            .setAudioSource(source.audioSourceId)
                            .setAudioFormat(format)
                            .setBufferSizeInBytes(bufferSize)
                            .build()
                    } catch (_: Throwable) {
                        null
                    }

                    if (recorder != null && recorder.state == AudioRecord.STATE_INITIALIZED) {
                        return RecorderSession(
                            recorder = recorder,
                            source = source,
                            encoding = encoding,
                            encodingLabel = label,
                            sampleRateHz = rate
                        )
                    } else {
                        try {
                            recorder?.release()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
        return null
    }

    private fun preferredSampleRates(): List<Int> {
        val rates = mutableListOf<Int>()
        val nativeRate = try {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        } catch (_: Throwable) {
            null
        }
        if (nativeRate != null && nativeRate > 0) {
            rates.add(nativeRate)
        }
        if (48_000 !in rates) rates.add(48_000)
        if (44_100 !in rates) rates.add(44_100)
        return rates
    }

    companion object {
        private const val READ_BLOCK_SIZE = 1024
        private const val UI_PUBLISH_INTERVAL_MS = 40L // ~25 Hz
        private const val DIAGNOSTICS_UPDATE_INTERVAL_MS = 100L
        private const val MAX_INITIAL_ZERO_BLOCKS = 40
        private const val MAX_RECOVERY_ATTEMPTS = 3
    }
}
