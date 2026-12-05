package com.noop.analytics

import com.noop.data.StepSample
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Wrap-aware step derivation from the strap's cumulative `step_motion_counter@57`, shared by the daily
 * total ([AnalyticsEngine.analyzeDay]) and any windowed total (a manual workout's `[start, end]`, #398).
 *
 * `step_motion_counter@57` is a CUMULATIVE u16 motion counter: it climbs for both locomotion and some
 * non-step wrist motion, and wraps at 65536. On classed WHOOP 5/MG records, the increment ending at each
 * sample is counted only when the strap labels that sample walk (1) or run (2); still (0) and unknown are
 * rejected. A wholly unclassed legacy window retains the old counter-only estimate so pre-migration history
 * remains readable. The caller applies its per-user `stepTicksPerStep` calibration afterwards. The result is
 * still an estimate, not cloud/clinical parity.
 *
 * Byte-for-byte twin of the Swift `StepsCounter.stepsInWindow`.
 */
object StepsCounter {
    private val LOCOMOTION_ACTIVITY_CLASSES = setOf(1, 2)

    internal fun hasActivityClasses(samples: List<StepSample>): Boolean =
        samples.any { it.activityClass != null }

    internal fun shouldCountDelta(activityClass: Int?, hasActivityClasses: Boolean): Boolean =
        !hasActivityClasses || activityClass in LOCOMOTION_ACTIVITY_CLASSES

    /** Absolute reboot/wrap guard retained independently from the rate plausibility gate below. */
    const val MAX_STEP_DELTA = 512

    /** Four ticks/second is already 240 steps/minute. A larger one-second increment is wrist motion,
     * corruption or delayed counter publication, not plausible gait. The allowance scales with the real
     * timestamp gap so seven ticks across two seconds survive a missing 1 Hz record. */
    const val MAX_TICKS_PER_SECOND = 4

    internal fun isPlausibleDelta(previousTs: Long, currentTs: Long, delta: Int): Boolean {
        if (delta !in 1 until MAX_STEP_DELTA) return false
        val elapsed = currentTs - previousTs
        if (elapsed <= 0L) return false
        val rateAllowance = if (elapsed >= MAX_STEP_DELTA / MAX_TICKS_PER_SECOND) {
            MAX_STEP_DELTA - 1L
        } else {
            elapsed * MAX_TICKS_PER_SECOND
        }
        return delta.toLong() <= rateAllowance
    }

    /**
     * Whether [ts] lies in one of [windows]: the half-open `[start, end)` of sessions without footfalls
     * (a swim, a ride), whose arm strokes and pedalling the counter takes for steps.
     * Byte-for-byte twin of Swift `StepsCounter.isExcluded`.
     */
    fun isExcluded(ts: Long, windows: List<Pair<Long, Long>>): Boolean =
        windows.any { (start, end) -> ts >= start && ts < end }

    /** The steps counted inside one fixed slot of a day, for an export that carries when a wearer walked. */
    data class Slot(val startTs: Long, val steps: Int)

    /**
     * One day's steps cut into slots of [slotSeconds], slots without steps left out. Ticks land in the
     * slot of the sample they were read at, and each slot takes the rise of the rounded running total, so
     * the slots always add up to the day's own figure whatever [ticksPerStep] is.
     * Byte-for-byte twin of Swift `StepsCounter.slots`.
     */
    fun slots(
        samples: List<StepSample>,
        ticksPerStep: Double,
        slotSeconds: Long,
        excluding: List<Pair<Long, Long>> = emptyList(),
    ): List<Slot> {
        if (slotSeconds <= 0L) return emptyList()
        val scale = max(ticksPerStep, 0.5)
        val out = ArrayList<Slot>()
        var current = 0L
        var inCurrent = 0
        var ticks = 0
        var counted = 0
        forEachCountedDelta(samples.sortedBy { it.ts }, excluding) { ts, delta ->
            val slot = (ts / slotSeconds) * slotSeconds
            if (slot != current) {
                if (inCurrent > 0) out.add(Slot(current, inCurrent))
                current = slot
                inCurrent = 0
            }
            ticks += delta
            val total = (ticks.toDouble() / scale).roundToInt()
            inCurrent += total - counted
            counted = total
        }
        if (inCurrent > 0) out.add(Slot(current, inCurrent))
        return out
    }

    /**
     * Raw wrap-aware locomotion-tick total across [samples]. When any sample carries [StepSample.activityClass],
     * each positive increment is attributed to the later sample and retained only for walk/run. When the
     * whole window is legacy-unclassed, all valid increments retain the historical counter-only fallback.
     * Sorts by `ts` internally and returns `null` for fewer than two samples or no retained movement.
     */
    fun stepsInWindow(samples: List<StepSample>): Int? = stepsInWindowExcluding(samples, emptyList())

    /** Windowed total excluding increments inside sessions without footfalls (`[start, end)`). Mirrors Swift. */
    fun stepsInWindowExcluding(
        samples: List<StepSample>,
        excluding: List<Pair<Long, Long>>,
    ): Int? {
        val sorted = samples.sortedBy { it.ts }
        if (sorted.size < 2) return null
        var total = 0
        forEachCountedDelta(sorted, excluding) { _, delta -> total += delta }
        return if (total > 0) total else null
    }

    /** Byte-for-byte twin of Swift `StepsCounter.forEachCountedDelta`. */
    private inline fun forEachCountedDelta(
        sorted: List<StepSample>,
        excluding: List<Pair<Long, Long>>,
        body: (ts: Long, delta: Int) -> Unit,
    ) {
        if (sorted.size < 2) return
        val hasActivityClasses = hasActivityClasses(sorted)
        for (i in 1 until sorted.size) {
            val delta = (sorted[i].counter - sorted[i - 1].counter) and 0xFFFF // wrap-aware u16 increment
            if (shouldCountDelta(sorted[i].activityClass, hasActivityClasses) &&
                !isExcluded(sorted[i].ts, excluding) &&
                isPlausibleDelta(sorted[i - 1].ts, sorted[i].ts, delta)
            ) {
                body(sorted[i].ts, delta)
            }
        }
    }
}
