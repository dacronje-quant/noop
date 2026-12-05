package com.noop.analytics

import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin twin of `EffortDayRuleTests`: day Effort rule (#2438) and 5-minute workout session gate (#80, ed4a6bb8).
 */
class EffortDayRuleTest {

    private val dev = "test"
    private val resting = 60.0
    private val maximum = 160.0
    private val t0 = 1_790_000_000L

    private fun series(blocks: List<Pair<Int, Int>>): List<HrSample> {
        val out = ArrayList<HrSample>()
        var ts = t0
        for ((minutes, pctHRR) in blocks) {
            repeat(minutes * 60) {
                out.add(HrSample(dev, ts, 60 + pctHRR))
                ts += 1L
            }
        }
        return out
    }

    private fun effort(hr: List<HrSample>, low: StrainScorer.LowIntensity): Double =
        StrainScorer.strain(hr, maxHR = maximum, restingHR = resting, lowIntensity = low)!!

    private fun minutes(from: Int, to: Int): Pair<Long, Long> = (t0 + from * 60L) to (t0 + to * 60L)

    @Test
    fun twoWalksMakeADayAsStrongAsOneOfThem() {
        val day = series(listOf(30 to 35, 60 to 5, 30 to 35))
        val walks = listOf(minutes(0, 30), minutes(90, 120))
        val oneWalk = effort(series(listOf(30 to 35)), StrainScorer.LowIntensity.Counted)
        val bothWalks = effort(series(listOf(60 to 35)), StrainScorer.LowIntensity.Counted)
        assertEquals(oneWalk, effort(day, StrainScorer.LowIntensity.Day(walks)), 1e-9)
        assertTrue(oneWalk < bothWalks)
    }

    @Test
    fun lowIntensityInsideAWorkoutDoesNotAddToTheDay() {
        val day = series(listOf(600 to 25))
        assertEquals(0.0, effort(day, StrainScorer.LowIntensity.Day()), 0.0)
        val firstHour = effort(series(listOf(60 to 25)), StrainScorer.LowIntensity.Counted)
        assertEquals(firstHour, effort(day, StrainScorer.LowIntensity.Day(listOf(minutes(0, 60)))), 1e-9)
    }

    @Test
    fun timeAboveZoneOneCountsOutsideWorkouts() {
        val tempo = series(listOf(60 to 75))
        assertEquals(
            effort(tempo, StrainScorer.LowIntensity.Counted),
            effort(tempo, StrainScorer.LowIntensity.Day()),
            1e-9,
        )
    }

    @Test
    fun theFloorNeverLowersADay() {
        val day = series(listOf(20 to 40, 120 to 70))
        val walk = listOf(minutes(0, 20))
        val dayAlone = effort(day, StrainScorer.LowIntensity.Day())
        assertTrue(dayAlone > effort(series(listOf(20 to 40)), StrainScorer.LowIntensity.Counted))
        assertEquals(dayAlone, effort(day, StrainScorer.LowIntensity.Day(walk)), 1e-9)
    }

    @Test
    fun aWorkoutOutsideTheSeriesFloorsNothing() {
        val day = series(listOf(60 to 25))
        assertEquals(0.0, effort(day, StrainScorer.LowIntensity.Day(listOf(minutes(600, 660)))), 0.0)
    }

    @Test
    fun workoutScoresFromFiveMinutesWhileDayStillAsksForTen() {
        val five = series(listOf(5 to 60))
        val four = series(listOf(4 to 60))
        assertNull(StrainScorer.strain(four, maxHR = maximum, restingHR = resting, lowIntensity = StrainScorer.LowIntensity.Counted))
        assertNotNull(StrainScorer.strain(five, maxHR = maximum, restingHR = resting, lowIntensity = StrainScorer.LowIntensity.Counted))
        assertNull(StrainScorer.strain(five, maxHR = maximum, restingHR = resting))
    }

    @Test
    fun tenStraysAcrossAnHourScoreNothing() {
        val strays = (0 until 10).map { HrSample(dev, t0 + it * 360L, 140) }
        assertNull(StrainScorer.strain(strays, maxHR = 190.0, restingHR = 60.0, lowIntensity = StrainScorer.LowIntensity.Counted))
    }
}
