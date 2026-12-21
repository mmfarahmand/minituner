package com.minituner.core.audio.capture

import android.media.MediaRecorder
import android.os.Build
import com.minituner.core.dsp.model.MicrophoneSourcePreference

/**
 * Permitted Android microphone sources in fallback order.
 *
 * VOICE_RECOGNITION, VOICE_COMMUNICATION, and VOICE_CALL are avoided because
 * recording with them can interfere with TalkBack on Android devices.
 */
enum class PermittedMicrophoneSource(
    val audioSourceId: Int,
    val displayName: String,
    val minApiLevel: Int
) {
    UNPROCESSED(
        audioSourceId = MediaRecorder.AudioSource.UNPROCESSED,
        displayName = "UNPROCESSED",
        minApiLevel = Build.VERSION_CODES.N
    ),
    VOICE_PERFORMANCE(
        audioSourceId = 10, // MediaRecorder.AudioSource.VOICE_PERFORMANCE (API 29)
        displayName = "VOICE_PERFORMANCE",
        minApiLevel = Build.VERSION_CODES.Q
    ),
    MIC(
        audioSourceId = MediaRecorder.AudioSource.MIC,
        displayName = "MIC",
        minApiLevel = Build.VERSION_CODES.BASE
    ),
    DEFAULT(
        audioSourceId = MediaRecorder.AudioSource.DEFAULT,
        displayName = "DEFAULT",
        minApiLevel = Build.VERSION_CODES.BASE
    );

    fun isSupportedOnApi(apiLevel: Int = Build.VERSION.SDK_INT): Boolean = apiLevel >= minApiLevel

    companion object {
        /**
         * Returns the ordered candidate list for [preference].
         * In AUTO mode, always attempts UNPROCESSED first even if the device reports
         * PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED = false.
         */
        fun candidatesFor(
            preference: MicrophoneSourcePreference,
            apiLevel: Int = Build.VERSION.SDK_INT
        ): List<PermittedMicrophoneSource> {
            val all = entries.filter { it.isSupportedOnApi(apiLevel) }
            return when (preference) {
                MicrophoneSourcePreference.AUTO -> all
                MicrophoneSourcePreference.UNPROCESSED -> listOf(UNPROCESSED)
                MicrophoneSourcePreference.VOICE_PERFORMANCE ->
                    if (VOICE_PERFORMANCE.isSupportedOnApi(apiLevel)) listOf(VOICE_PERFORMANCE) else emptyList()
                MicrophoneSourcePreference.MIC -> listOf(MIC)
                MicrophoneSourcePreference.DEFAULT -> listOf(DEFAULT)
            }
        }
    }
}
