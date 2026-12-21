package com.minituner.feature.tuner

import com.minituner.core.dsp.NoteCalculator
import com.minituner.core.dsp.model.AnnouncementRate
import com.minituner.core.dsp.model.TuningReading
import com.minituner.core.dsp.model.TuningStatus
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Rate-limited, coalescing screen-reader announcement controller.
 *
 * Rules:
 * - Only announces valid, settled readings.
 * - Announces immediately on new stable note, tuning status change, or locked target change.
 * - Announces cents deviation updates only when changed by at least [SIGNIFICANCE_THRESHOLD_CENTS] (3).
 * - Respects [AnnouncementRate.minIntervalMs] (400 / 750 / 1500 ms).
 * - Coalesces intermediate updates so only the latest meaningful state is spoken.
 * - Never interrupts ongoing speech (exposed through a polite live region).
 */
class ScreenReaderAnnouncer(
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private var lastAnnouncedMidi: Int? = null
    private var lastAnnouncedStatus: TuningStatus? = null
    private var lastAnnouncedCents: Int? = null
    private var lastAnnouncementTimeMs: Long = Long.MIN_VALUE / 2

    private var pendingText: String? = null
    private var pendingReading: TuningReading? = null

    /**
     * Evaluates [reading] and returns a new announcement string if one should be
     * emitted now, or null if throttled / insignificant / disabled.
     */
    fun onReading(
        reading: TuningReading,
        enabled: Boolean,
        rate: AnnouncementRate,
        forceTargetChanged: Boolean = false
    ): String? {
        if (!enabled || !reading.isValid || !reading.isSettled || reading.midiNote == null) {
            pendingText = null
            pendingReading = null
            return null
        }

        val text = NoteCalculator.formatAnnouncement(reading)
        if (text.isEmpty()) return null

        val centsInt = reading.centsDeviation.roundToInt()
        val noteChanged = forceTargetChanged || lastAnnouncedMidi != reading.midiNote
        val statusChanged = lastAnnouncedStatus != reading.tuningStatus
        val centsChangedSignificantly =
            lastAnnouncedCents == null || abs(centsInt - lastAnnouncedCents!!) >= SIGNIFICANCE_THRESHOLD_CENTS

        val isMeaningful = noteChanged || statusChanged || centsChangedSignificantly
        if (!isMeaningful) {
            return null
        }

        val now = nowMs()
        val elapsed = now - lastAnnouncementTimeMs
        if (elapsed >= rate.minIntervalMs) {
            return emit(reading, centsInt, text, now)
        } else {
            // Coalesce: keep only the latest meaningful reading until interval expires
            pendingText = text
            pendingReading = reading
            return null
        }
    }

    /**
     * Emits the latest coalesced announcement if the minimum interval has elapsed.
     */
    fun flushIfReady(enabled: Boolean, rate: AnnouncementRate): String? {
        if (!enabled) {
            pendingText = null
            pendingReading = null
            return null
        }
        val reading = pendingReading ?: return null
        val text = pendingText ?: return null
        val now = nowMs()
        if (now - lastAnnouncementTimeMs < rate.minIntervalMs) return null
        return emit(reading, reading.centsDeviation.roundToInt(), text, now)
    }

    fun reset() {
        lastAnnouncedMidi = null
        lastAnnouncedStatus = null
        lastAnnouncedCents = null
        pendingText = null
        pendingReading = null
    }

    private fun emit(reading: TuningReading, centsInt: Int, text: String, now: Long): String {
        lastAnnouncedMidi = reading.midiNote
        lastAnnouncedStatus = reading.tuningStatus
        lastAnnouncedCents = centsInt
        lastAnnouncementTimeMs = now
        pendingText = null
        pendingReading = null
        return text
    }

    companion object {
        const val SIGNIFICANCE_THRESHOLD_CENTS = 3
    }
}
