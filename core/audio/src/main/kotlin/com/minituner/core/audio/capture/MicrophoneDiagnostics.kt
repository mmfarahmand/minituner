package com.minituner.core.audio.capture

/**
 * Observed state of a platform audio preprocessing effect attached to AudioRecord.
 */
enum class AudioEffectState(val label: String) {
    UNAVAILABLE("Not available on device"),
    DISABLED("Disabled"),
    ENABLED("Active (could not disable)"),
    FAILED("Error inspecting or disabling")
}

/**
 * Snapshot of microphone capture health and compatibility diagnostics.
 */
data class MicrophoneDiagnostics(
    val permissionGranted: Boolean = false,
    val isInitialized: Boolean = false,
    val isCapturing: Boolean = false,
    val advertisedUnprocessedSupport: Boolean = false,
    val activeSource: String = "None",
    val activePcmEncoding: String = "None",
    val sampleRateHz: Int = 0,
    val agcState: AudioEffectState = AudioEffectState.UNAVAILABLE,
    val noiseSuppressorState: AudioEffectState = AudioEffectState.UNAVAILABLE,
    val acousticEchoCancelerState: AudioEffectState = AudioEffectState.UNAVAILABLE,
    val receivingValidNonZeroSamples: Boolean = false,
    val inputLevelNormalized: Float = 0f,
    val screenReaderSpeechDetected: Boolean = false,
    val statusMessage: String = "Waiting for microphone permission"
)
