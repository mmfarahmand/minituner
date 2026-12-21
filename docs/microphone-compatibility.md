# Microphone Compatibility & Diagnostics

## Source Fallback Order

Minituner attempts microphone sources in strict order:

1. `MediaRecorder.AudioSource.UNPROCESSED` (always attempted even if `PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` reports `false`)
2. `MediaRecorder.AudioSource.VOICE_PERFORMANCE` (Android 10 / API 29 and newer)
3. `MediaRecorder.AudioSource.MIC`
4. `MediaRecorder.AudioSource.DEFAULT`

`VOICE_RECOGNITION`, `VOICE_COMMUNICATION`, and `VOICE_CALL` are never used because recording with them can disrupt TalkBack on Android devices.

## PCM Encoding Fallback

1. Attempts `ENCODING_PCM_FLOAT` first.
2. If initialization fails, falls back to `ENCODING_PCM_16BIT` on the same microphone source and converts samples to normalized floats in memory.

## Audio Effects

Minituner uses the `AudioRecord` audio session ID to inspect and attempt to disable:

- `AutomaticGainControl`
- `NoiseSuppressor`
- `AcousticEchoCanceler`

Availability and actual observed state are reported in the **Microphone Diagnostics** screen.

## Audio Output & TalkBack Coexistence

- Uses `AudioTrack` with `USAGE_ASSISTANCE_SONIFICATION` and `CONTENT_TYPE_SONIFICATION`.
- Does not request `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` or set `AudioManager.MODE_IN_COMMUNICATION`.
- Suppresses pitch processing during playback + 250 ms tail (`SelfDetectionGate`) to prevent self-detection.

## Hardware Notes

Some OEM devices advertise `UNPROCESSED` support or succeed in opening `AudioRecord` while still applying hardware/HAL processing.
