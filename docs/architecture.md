# Minituner Architecture

Minituner uses a minimal 7-module Gradle Kotlin DSL layout with manual dependency wiring (`AppContainer`) and no third-party DI or DSP frameworks.

```
:app
 ├── :feature:tuner
 ├── :feature:presets
 ├── :feature:settings
 ├── :core:audio
 ├── :core:data
 └── :core:dsp  (pure Kotlin JVM — zero Android dependencies)
```

## Module Responsibilities

| Module | Responsibility |
| --- | --- |
| `:core:dsp` | Pure-Kotlin MPM detector, preprocessing, decimation, signal gate, `PitchStabilizer`, `NoteCalculator`, `FrequencyNormalizer`, `TunerPipeline`, domain models. |
| `:core:audio` | `AudioCaptureEngine` (`AudioRecord`), `PermittedMicrophoneSource`, `AudioEffectsController`, `AudibleFeedbackEngine` (`AudioTrack`), `ReferenceTonePlayer`, `SelfDetectionGate`, `ScreenReaderSpeechMonitor`, `AudioSessionController`. |
| `:core:data` | `SettingsRepository` (Jetpack DataStore Preferences), `PresetRepository` (atomic local JSON file, starts empty), `PresetJsonSerializer` (schema v1 validator). |
| `:feature:tuner` | `TunerScreen`, `TunerViewModel`, high-contrast Compose Canvas needle, `ScreenReaderAnnouncer`, `AutoAdvanceController`. |
| `:feature:presets` | `PresetsScreen`, `PresetEditorScreen`, `PresetsViewModel`, Android SAF import/export launchers. |
| `:feature:settings` | `SettingsScreen`, `DiagnosticsScreen`, `SettingsViewModel`. |
| `:app` | `MinitunerApplication`, `AppContainer`, `MainActivity`, Navigation Compose host, foreground-only lifecycle control, APK naming, offline `AndroidManifest.xml`. |

## Lifecycle & Threading

- Audio capture and DSP run on a dedicated thread (`Process.THREAD_PRIORITY_URGENT_AUDIO`) inside `AudioCaptureEngine`.
- UI updates are throttled to ~25 Hz via `StateFlow`.
- Needle animation runs independently using Compose `animateFloatAsState`.
- `MainActivity` ties `AudioSessionController.startForegroundSession()` / `stopForegroundSession()` strictly to `onResume`, `onPause`, `onWindowFocusChanged`, and runtime `RECORD_AUDIO` permission state. No foreground microphone service is used.
