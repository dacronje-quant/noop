package com.noop.analytics

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The wearer's maximum heart rate, decided in one place (#2438 step 0).
 *
 * Byte-identical Kotlin twin of `MaxHeartRate.swift`:
 *   1. A manual setting wins, as entered.
 *   2. Otherwise the measured level, when it lies above the age formula: the highest heart rate held for
 *      five consecutive samples ([StrainScorer.sustainedPeak]) in a workout on at least two different days
 *      of the 90 before the day. A day's peak more than 25 bpm above the formula is treated as an artefact.
 *      After a quiet stretch the last confirmed level stays and falls only with the formula's age slope.
 *   3. Otherwise Gellish et al. (2007), 192 − 0.007 × age², the formula WHOOP starts from.
 * Every value is a whole bpm, so a day and the workouts inside it read the same number.
 */
object MaxHeartRate {

    enum class Source(val rawValue: String) {
        /** The wearer's own setting, used as the exact bpm entered. */
        OVERRIDE("override"),
        /** The level held in workouts on two days, above the formula. */
        MEASURED("measured"),
        /** The age formula (Gellish 2007). */
        GELLISH("gellish"),
        /** Neither a setting, a measured level nor an age. Scored against [StrainScorer.defaultMaxHR]. */
        DEFAULT("default"),
    }

    data class Resolved(
        /** The maximum heart rate in whole bpm. null only for [Source.DEFAULT]. */
        val bpm: Double?,
        val source: Source,
    ) {
        /** The value as an integer, with [Source.DEFAULT] read as [StrainScorer.defaultMaxHR]. */
        val wholeBpm: Int get() = bpm?.roundToInt() ?: StrainScorer.defaultMaxHR()
    }

    /** A measured level and the last day a window of peaks confirmed it. */
    data class Level(val bpm: Double, val confirmedOn: String) {
        /** "191|2026-10-20": the form the daily pass hands to the profile readers. */
        val stored: String get() = "${bpm.roundToInt()}|$confirmedOn"

        companion object {
            fun fromStored(stored: String?): Level? {
                val parts = stored?.split("|") ?: return null
                if (parts.size != 2) return null
                val bpm = parts[0].toDoubleOrNull() ?: return null
                if (bpm <= 0.0) return null
                return Level(bpm = bpm, confirmedOn = parts[1])
            }
        }
    }

    /** Preference key where the daily pass stores today's measured level ([Level.stored]). */
    const val measuredLevelKey: String = "noopai:maxHeartRateMeasured"
    /** Metric-series key for each day's highest sustained workout peak (5 consecutive samples). */
    const val workoutPeakKey: String = "hr_peak_workout_5s"

    /** Days before a day whose peaks can confirm a level. */
    const val windowDays: Int = 90
    /** Different days a level must be reached on. */
    const val confirmingDays: Int = 2
    /** A day's peak further above the formula than this counts as an artefact, not a level. */
    const val plausibleAboveFormulaBpm: Double = 25.0

    /** Gellish et al. (2007): 192 − 0.007 × age², rounded to a whole bpm. null without an age. */
    fun gellish(age: Double): Double? {
        if (age <= 0.0) return null
        return (192.0 - 0.007 * age * age).roundToInt().toDouble()
    }

    /** Resolve from a manual setting in bpm (null when unset), the age in years (0 or less when unknown)
     *  and the measured level in force (null when none is confirmed). */
    fun resolve(override: Double?, age: Double, measured: Double? = null): Resolved {
        if (override != null) return Resolved(bpm = override.roundToInt().toDouble(), source = Source.OVERRIDE)
        val formula = gellish(age)
        if (measured != null && measured >= (formula ?: 0.0)) {
            return Resolved(bpm = measured.roundToInt().toDouble(), source = Source.MEASURED)
        }
        if (formula != null) return Resolved(bpm = formula, source = Source.GELLISH)
        return Resolved(bpm = null, source = Source.DEFAULT)
    }

    /** The stored-setting form: the profile keeps "no setting" as 0, never as null. */
    fun resolve(overrideBpm: Int, age: Double, measured: Double? = null): Resolved =
        resolve(override = if (overrideBpm > 0) overrideBpm.toDouble() else null, age = age, measured = measured)

    /** Shift a `"yyyy-MM-dd"` calendar day key by [offset] whole days in UTC. Mirrors Swift `dayKey`. */
    fun dayKey(day: String, plus: Int): String {
        val parts = day.split("-")
        if (parts.size != 3) return day
        val y = parts[0].toIntOrNull() ?: return day
        val m = parts[1].toIntOrNull() ?: return day
        val d = parts[2].toIntOrNull() ?: return day
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(y, m - 1, d)
        cal.add(Calendar.DAY_OF_MONTH, plus)
        return String.format(
            Locale.US, "%04d-%02d-%02d",
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
        )
    }

    /** The measured level in force on each of [days] ("yyyy-MM-dd"), from each day's workout peak.
     *  Mirrors Swift `measuredLevels`. */
    fun measuredLevels(days: List<String>, peaks: Map<String, Double>, age: Double): Map<String, Level> {
        val lastDay = days.maxOrNull() ?: return emptyMap()
        val formula = gellish(age)
        val plausible = peaks.filter { (_, v) ->
            v > 0.0 && (formula == null || v <= formula + plausibleAboveFormulaBpm)
        }
        val firstPeakDay = plausible.keys.minOrNull() ?: return emptyMap()
        if (firstPeakDay >= lastDay) return emptyMap()
        val wanted = days.toHashSet()
        // Gellish falls by 0.014 × age bpm per year at this age; a carried level falls by it from the day it
        // was last reached.
        val slopePerDay = 0.014 * max(age, 0.0) / 365.25
        val index = HashMap<String, Int>()
        var carriedLevel: Double? = null
        var carriedOn: String? = null
        fun decayed(level: Double, on: String, at: Int): Double =
            level - slopePerDay * (at - (index[on] ?: at)).toDouble()
        val out = HashMap<String, Level>()
        var day = firstPeakDay
        var i = 0
        while (day <= lastDay) {
            index[day] = i
            val from = dayKey(day, plus = -windowDays)
            val inWindow = plausible.filter { (k, _) -> k >= from && k < day }
            val values = inWindow.values.sortedDescending()
            if (values.size >= confirmingDays) {
                val level = values[confirmingDays - 1]
                val on = inWindow.filter { (_, v) -> v >= level }.keys.maxOrNull() ?: day
                val currentDecayed = if (carriedLevel != null && carriedOn != null) {
                    decayed(carriedLevel, carriedOn, i)
                } else 0.0
                if (level >= currentDecayed) {
                    carriedLevel = level
                    carriedOn = on
                }
            }
            if (carriedLevel != null && carriedOn != null && day in wanted) {
                out[day] = Level(bpm = decayed(carriedLevel, carriedOn, i), confirmedOn = carriedOn)
            }
            day = dayKey(day, plus = 1)
            i += 1
        }
        return out
    }
}
