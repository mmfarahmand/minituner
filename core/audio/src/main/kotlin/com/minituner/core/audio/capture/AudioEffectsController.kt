package com.minituner.core.audio.capture

import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor

/**
 * Inspects and disables platform AGC, NoiseSuppressor, and AcousticEchoCanceler
 * for a given AudioRecord audioSessionId. Records actual observed state.
 */
class AudioEffectsController {

    private var agc: AutomaticGainControl? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var aec: AcousticEchoCanceler? = null

    data class EffectStates(
        val agc: AudioEffectState,
        val noiseSuppressor: AudioEffectState,
        val acousticEchoCanceler: AudioEffectState
    )

    fun attachAndDisable(audioSessionId: Int): EffectStates {
        release()

        val agcState = if (AutomaticGainControl.isAvailable()) {
            try {
                val effect = AutomaticGainControl.create(audioSessionId)
                agc = effect
                if (effect == null) {
                    AudioEffectState.UNAVAILABLE
                } else {
                    effect.enabled = false
                    if (!effect.enabled) AudioEffectState.DISABLED else AudioEffectState.ENABLED
                }
            } catch (_: Throwable) {
                AudioEffectState.FAILED
            }
        } else {
            AudioEffectState.UNAVAILABLE
        }

        val nsState = if (NoiseSuppressor.isAvailable()) {
            try {
                val effect = NoiseSuppressor.create(audioSessionId)
                noiseSuppressor = effect
                if (effect == null) {
                    AudioEffectState.UNAVAILABLE
                } else {
                    effect.enabled = false
                    if (!effect.enabled) AudioEffectState.DISABLED else AudioEffectState.ENABLED
                }
            } catch (_: Throwable) {
                AudioEffectState.FAILED
            }
        } else {
            AudioEffectState.UNAVAILABLE
        }

        val aecState = if (AcousticEchoCanceler.isAvailable()) {
            try {
                val effect = AcousticEchoCanceler.create(audioSessionId)
                aec = effect
                if (effect == null) {
                    AudioEffectState.UNAVAILABLE
                } else {
                    effect.enabled = false
                    if (!effect.enabled) AudioEffectState.DISABLED else AudioEffectState.ENABLED
                }
            } catch (_: Throwable) {
                AudioEffectState.FAILED
            }
        } else {
            AudioEffectState.UNAVAILABLE
        }

        return EffectStates(
            agc = agcState,
            noiseSuppressor = nsState,
            acousticEchoCanceler = aecState
        )
    }

    fun release() {
        try {
            agc?.release()
        } catch (_: Throwable) {
        } finally {
            agc = null
        }

        try {
            noiseSuppressor?.release()
        } catch (_: Throwable) {
        } finally {
            noiseSuppressor = null
        }

        try {
            aec?.release()
        } catch (_: Throwable) {
        } finally {
            aec = null
        }
    }
}
