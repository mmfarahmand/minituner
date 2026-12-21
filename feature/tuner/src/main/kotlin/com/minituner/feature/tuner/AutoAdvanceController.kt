package com.minituner.feature.tuner

import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus

/**
 * Pure-logic controller for automatic advancement inside a locked preset note.
 *
 * Advances only when:
 * - Auto Advance is enabled
 * - Tuner is in LockedNote mode within a preset
 * - Reading is valid, settled, and IN_TUNE
 * - Condition holds continuously for [HOLD_DURATION_MS] (500 ms)
 * - Current note is not the last note (never wraps around)
 */
class AutoAdvanceController(
    private val holdDurationMs: Long = HOLD_DURATION_MS,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private var inTuneSinceMs: Long? = null
    private var advancedForCurrentLock: Boolean = false

    fun onReading(
        reading: TuningReading,
        autoAdvanceEnabled: Boolean,
        isLockedPresetNote: Boolean,
        hasNextNote: Boolean
    ): Boolean {
        if (!autoAdvanceEnabled || !isLockedPresetNote || !hasNextNote || advancedForCurrentLock) {
            inTuneSinceMs = null
            return false
        }

        val qualifies = reading.isValid &&
            reading.isSettled &&
            reading.tuningStatus == TuningStatus.IN_TUNE

        if (!qualifies) {
            inTuneSinceMs = null
            return false
        }

        val now = nowMs()
        val start = inTuneSinceMs
        if (start == null) {
            inTuneSinceMs = now
            return false
        }

        if (now - start >= holdDurationMs) {
            advancedForCurrentLock = true
            inTuneSinceMs = null
            return true
        }
        return false
    }

    fun onTargetNoteChanged() {
        inTuneSinceMs = null
        advancedForCurrentLock = false
    }

    fun reset() {
        inTuneSinceMs = null
        advancedForCurrentLock = false
    }

    companion object {
        const val HOLD_DURATION_MS = 500L
    }
}
