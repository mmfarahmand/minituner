# Minituner DSP Engine (`:core:dsp`)

Minituner uses a pure-Kotlin **McLeod Pitch Method (MPM)** pipeline with zero Android dependencies so DSP tests run directly on the JVM.

## Supported Range

- Minimum fundamental frequency: **20 Hz**
- Maximum fundamental frequency: **2,000 Hz**

## Pipeline Stages

1. **DC Offset Removal (`DcOffsetRemover`)**: single-pole high-pass (~5 Hz cutoff) preserving 20 Hz fundamentals.
2. **Anti-Alias Filtering & 4x Decimation (`Decimator`)**: cascaded 4th-order Butterworth low-pass filter followed by 4x decimation (`44,100 Hz → 11,025 Hz`, `48,000 Hz → 12,000 Hz`).
3. **Adaptive Analysis Window**: ~7 periods of the lowest frequency being searched, processed with overlapping hops via a pre-allocated `FloatRingBuffer`.
4. **Signal Gate (`SignalGate`)**:
   - Absolute RMS threshold: **-60 dBFS**
   - Adaptive noise-floor margin: **8 dB**
   - Minimum MPM clarity: **0.80**
   - Consecutive valid measurements before publishing.
5. **McLeod Pitch Method (`McLeodPitchDetector`)**:
   - Computes `NSDF(t) = 2r(t) / m(t)` with exact incremental denominator update.
   - Detects positive-going zero crossings and local key maxima.
   - Selects the first key maximum ≥ **0.90 × global key maximum**.
   - Applies parabolic sub-sample interpolation around the selected lag.
   - For high frequencies (`>= 250 Hz`), refines the lag on the full-rate buffer using the same MPM NSDF + parabolic interpolation formula to keep error well under 1 cent up to 2,000 Hz.
6. **Pitch Stabilization (`PitchStabilizer`)**:
   - Rolling median filter of 5 valid measurements.
   - Temporal octave anchoring (`{1, 1/2, 2, 1/3, 3}`) with onset reset (~7 dB above recent decaying level).
   - Adaptive smoothing in logarithmic frequency space (`log2 Hz`).
   - Settling requirement: 4 consecutive valid measurements agreeing within 12 cents.
   - Genuine note-change detection.
7. **Note & Cents Math (`NoteCalculator`)**:
   - `MIDI = 69 + 12 × log2(f / refA4)` (default `refA4 = 440.0 Hz`, user-configurable).
   - `targetFreq = refA4 × 2^((midi - 69) / 12)`.
   - `cents = 1200 × log2(f / targetFreq)`.
   - Default tolerance: `±3 cents` (configurable `1–50` integer cents).
8. **Audible Feedback Normalization (`FrequencyNormalizer`)**:
   - Normalizes the stabilized measured frequency into `[220 Hz, 440 Hz]` (`A3..A4`) by octave transposition.
   - `FLAT`: `[norm / 2^(2/12), norm]`
   - `SHARP`: `[norm × 2^(2/12), norm]`
   - `IN_TUNE`: `[norm, norm]`
   - The major-second first beep is left unwrapped to preserve interval direction.
