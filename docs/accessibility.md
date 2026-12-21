# Accessibility

Minituner is built for blind users relying on TalkBack or other Android screen readers, users with low vision, and sighted users who prefer a minimal high-contrast interface.

## Screen Reader Announcements (`ScreenReaderAnnouncer`)

- Toggleable ON/OFF in Settings (default: **ON**).
- Uses a **polite** live region (`LiveRegionMode.Polite`).
- Announces only valid, settled readings on:
  - New stable note detected
  - Tuning status change (`FLAT`, `IN_TUNE`, `SHARP`)
  - Locked target change
  - Cents change of at least **3 cents**
- Rate limits:
  - **Fast**: 400 ms minimum interval
  - **Normal**: 750 ms minimum interval (default)
  - **Slow**: 1,500 ms minimum interval
- Coalesces pending updates so only the latest meaningful state is spoken.
- Turning automatic announcements OFF keeps all accessibility semantics intact.

## Screen Reader Speech Suppression (`ScreenReaderSpeechMonitor`)

- Uses `AudioManager.registerAudioPlaybackCallback()` and `getActivePlaybackConfigurations()`.
- Checks `AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY` without hardcoding the TalkBack package name.
- Suspends pitch detection during active accessibility speech and for **400 ms** afterward, then resets the `PitchStabilizer`.

## Visual Accessibility

- Pure black AMOLED background (`#000000`) with high-contrast white/silver foreground.
- Large note/octave text and thick needle on a clearly marked `-50 / 0 / +50` scale.
- Tuning state is communicated via text and needle position, not color alone.
- Standard Android font scaling is respected.
