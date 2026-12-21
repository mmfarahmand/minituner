package com.minituner.core.audio

import android.content.Context
import com.minituner.core.audio.a11y.ScreenReaderSpeechMonitor
import com.minituner.core.audio.capture.AudioCaptureEngine
import com.minituner.core.audio.capture.MicrophoneDiagnostics
import com.minituner.core.audio.output.AudibleFeedbackEngine
import com.minituner.core.audio.output.ReferenceTonePlayer
import com.minituner.core.audio.output.SelfDetectionGate
import com.minituner.core.dsp.model.NotePreset
import com.minituner.core.dsp.model.TunerMode
import com.minituner.core.dsp.model.TunerSettings
import com.minituner.core.dsp.model.TuningReading
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates foreground-only audio lifecycle across capture, audible feedback,
 * reference-tone playback, and screen-reader speech suppression.
 */
class AudioSessionController(context: Context) {

    private val settingsRef = AtomicReference(TunerSettings())
    private val selfDetectionGate = SelfDetectionGate()

    private val audibleFeedbackEngine = AudibleFeedbackEngine(selfDetectionGate)
    private val referenceTonePlayer = ReferenceTonePlayer(selfDetectionGate)

    private val captureEngine = AudioCaptureEngine(
        context = context,
        selfDetectionGate = selfDetectionGate,
        onReadingProduced = { reading ->
            audibleFeedbackEngine.onReading(reading, settingsRef.get())
        }
    )

    private val speechMonitor = ScreenReaderSpeechMonitor(
        context = context,
        selfDetectionGate = selfDetectionGate
    )

    val reading: StateFlow<TuningReading> = captureEngine.reading
    val diagnostics: StateFlow<MicrophoneDiagnostics> = captureEngine.diagnostics

    fun updateSettings(settings: TunerSettings) {
        settingsRef.set(settings)
        captureEngine.updateSettings(settings)
        if (!settings.audibleFeedbackEnabled) {
            audibleFeedbackEngine.stopCurrentPlayback()
        }
    }

    fun updateMode(mode: TunerMode, activePreset: NotePreset?) {
        captureEngine.updateMode(mode, activePreset)
    }

    fun setPermissionGranted(granted: Boolean) {
        captureEngine.setPermissionGranted(granted)
    }

    /**
     * Starts screen-reader monitoring and microphone capture.
     * Must only be called while the app is in the foreground with permission granted.
     */
    fun startForegroundSession() {
        selfDetectionGate.reset()
        speechMonitor.start()
        captureEngine.start()
    }

    /**
     * Deterministically stops capture, audible feedback, reference tone,
     * audio effects, and playback monitoring callbacks.
     */
    fun stopForegroundSession() {
        audibleFeedbackEngine.stopCurrentPlayback()
        referenceTonePlayer.stop()
        speechMonitor.stop()
        captureEngine.stop()
        selfDetectionGate.reset()
    }

    fun playReferenceTone(frequencyHz: Double) {
        audibleFeedbackEngine.stopCurrentPlayback()
        referenceTonePlayer.playTargetTone(frequencyHz)
    }

    fun release() {
        stopForegroundSession()
        audibleFeedbackEngine.release()
        referenceTonePlayer.release()
    }
}
