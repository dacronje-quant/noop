package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Kotlin twin of `EffortSpansTests`: dismissed bouts are excluded while recorded workouts stay.
 */
class EffortSpansTest {

    private fun bout(start: Long, end: Long): ExerciseSession = ExerciseSession(
        start = start, end = end, avgHR = 130.0, peakHR = 150, strain = 10.0,
        durationS = (end - start).toDouble(), zoneTimePct = emptyMap(), avgHRRPct = 55.0,
        hrmax = 190.0, hrmaxSource = "caller", caloriesKcal = 100.0, caloriesKJ = 418.0,
        hrCoveragePct = 100.0,
    )

    @Test
    fun dismissedBoutsAreExcludedWhileRecordedWorkoutsStay() {
        val spans = AnalyticsEngine.effortSpans(
            workouts = listOf(1_000L to 2_000L),
            detected = listOf(bout(3_000L, 4_000L), bout(5_000L, 6_000L), bout(7_000L, 8_000L)),
            dismissed = listOf(3_500L to 3_600L),
        )
        assertEquals(listOf(1_000L to 2_000L, 5_000L to 6_000L, 7_000L to 8_000L), spans)
    }
}
