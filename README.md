# Minituner

**Minituner** is a minimal, accessible, offline chromatic instrument tuner for Android, built with Kotlin, Jetpack Compose, and a pure-Kotlin McLeod Pitch Method (MPM) DSP engine.

## Features

- **Pure-Kotlin MPM DSP engine (`:core:dsp`)**: 20 Hz–2,000 Hz detection range with DC offset removal, 4th-order Butterworth anti-aliasing + 4x decimation, full-rate NSDF lag refinement for high notes, parabolic sub-sample interpolation, and pitch stabilization.
- **TalkBack-safe audio capture (`:core:audio`)**: foreground-only `AudioRecord` using `UNPROCESSED` → `VOICE_PERFORMANCE` (API 29+) → `MIC` → `DEFAULT`. Disables AGC, NoiseSuppressor, and AcousticEchoCanceler where available.
- **Audible two-beep feedback**: programmatic `AudioTrack` sine waves (`USAGE_ASSISTANCE_SONIFICATION`) with the measured pitch normalized to A3–A4 and an unwrapped major-second indicator for `FLAT` / `SHARP`, plus double beep for `IN_TUNE`. Includes self-detection suppression.
- **Target reference tone**: **Play Target Tone** button plays the exact equal-tempered target frequency at its original octave.
- **Screen reader accessibility**: native Compose semantics, polite live region (`ScreenReaderAnnouncer`) with ON/OFF toggle, rate selection (`Fast` 400 ms, `Normal` 750 ms, `Slow` 1,500 ms), 3-cent significance threshold, and `ScreenReaderSpeechMonitor`.
- **Custom presets (`:core:data`, `:feature:presets`)**: starts empty on fresh install. Supports create, edit, rename, duplicate, reorder, custom labels, unique MIDI validation, and local SAF JSON import/export (schema v1).
- **Offline & private**: requests only `android.permission.RECORD_AUDIO`. No `INTERNET` permission, no analytics, no ads, no accounts, and no audio saved to storage.

## Building & Testing

GitHub Actions workflows are provided under `.github/workflows/`:

- `ci.yml`: runs `:core:dsp:test`, `testDebugUnitTest`, `assembleDebug`, and `lintDebug`, uploading `Minituner-debug.apk` along with test and lint reports.
- `release.yml`: runs on `v*` tags (or manual dispatch), runs tests and lint, signs `Minituner-release.apk` (using repository secrets if configured, or a generated temporary keystore with random credentials otherwise), and publishes a GitHub Release.

### Local Build

```bash
gradle :core:dsp:test
gradle testDebugUnitTest
gradle assembleDebug
gradle lintDebug
```

Output APK: `app/build/outputs/apk/debug/Minituner-debug.apk`

## Documentation

- [Architecture](docs/architecture.md)
- [DSP Engine](docs/dsp.md)
- [Microphone Compatibility](docs/microphone-compatibility.md)
- [Accessibility](docs/accessibility.md)
- [Preset JSON Format](docs/preset-format.md)
