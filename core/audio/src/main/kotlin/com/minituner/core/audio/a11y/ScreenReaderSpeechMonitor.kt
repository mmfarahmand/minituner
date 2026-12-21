package com.minituner.core.audio.a11y

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import com.minituner.core.audio.output.SelfDetectionGate

/**
 * Monitors public Android audio playback configurations for accessibility-related
 * speech output (AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).
 *
 * Works across screen readers without relying exclusively on the TalkBack package name.
 * Does not record other applications' audio or request privileged permissions.
 *
 * Limitation: Some OEM Android builds may not expose playback attributes for all
 * screen readers via AudioPlaybackConfiguration.
 */
class ScreenReaderSpeechMonitor(
    context: Context,
    private val selfDetectionGate: SelfDetectionGate,
    private val onStateChanged: (Boolean) -> Unit = {}
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private val callback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            evaluate(configs)
        }
    }

    fun start() {
        if (registered) return
        try {
            audioManager.registerAudioPlaybackCallback(callback, mainHandler)
            registered = true
            evaluate(audioManager.activePlaybackConfigurations)
        } catch (_: Throwable) {
            registered = false
        }
    }

    fun stop() {
        if (registered) {
            try {
                audioManager.unregisterAudioPlaybackCallback(callback)
            } catch (_: Throwable) {
            } finally {
                registered = false
            }
        }
        selfDetectionGate.setScreenReaderSpeaking(false)
        onStateChanged(false)
    }

    private fun evaluate(configs: List<AudioPlaybackConfiguration>) {
        val isAccessibilitySpeechPlaying = configs.any { config ->
            try {
                config.audioAttributes?.usage == AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
            } catch (_: Throwable) {
                false
            }
        }
        selfDetectionGate.setScreenReaderSpeaking(isAccessibilitySpeechPlaying)
        onStateChanged(isAccessibilitySpeechPlaying)
    }
}
