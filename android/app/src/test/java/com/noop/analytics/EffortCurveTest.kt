package com.noop.analytics

import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

/**
 * Kotlin twin of `EffortCurveTests`: #2438 step 1 WHOOP-fitted Effort curve.
 */
class EffortCurveTest {

    private val dev = "test"
    private val resting = 60.0
    private val maximum = 160.0

    private fun series(blocks: List<Pair<Int, Int>>): List<HrSample> {
        val out = ArrayList<HrSample>()
        var ts = 1_790_000_000L
        for ((minutes, pctHRR) in blocks) {
            repeat(minutes * 60) {
                out.add(HrSample(dev, ts, 60 + pctHRR))
                ts += 1L
            }
        }
        return out
    }

    private fun zones(minutes: List<Int>): List<HrSample> {
        val mids = listOf(55, 65, 75, 85, 95)
        return series(minutes.zip(mids).filter { it.first > 0 })
    }

    private fun score21(hr: List<HrSample>, low: StrainScorer.LowIntensity = StrainScorer.LowIntensity.Counted): Double {
        val effort = StrainScorer.strain(hr, maxHR = maximum, restingHR = resting, lowIntensity = low)!!
        return effort / StrainScorer.maxStrain * StrainScorer.whoopMaxStrain
    }

    @Test
    fun theExampleDaysOfTheFit() {
        val days = listOf(
            Triple("30-minute brisk walk", listOf(30, 0, 0, 0, 0), 6.8),
            Triple("45-minute walk", listOf(20, 25, 0, 0, 0), 10.0),
            Triple("1 h zone 3", listOf(0, 0, 60, 0, 0), 15.1),
            Triple("1 h zone 4", listOf(0, 0, 0, 60, 0), 17.5),
            Triple("90 min intervals", listOf(0, 20, 30, 30, 10), 18.2),
            Triple("Marathon 3:30", listOf(0, 0, 30, 150, 30), 20.4),
            Triple("10 h ultra", listOf(0, 300, 300, 0, 0), 20.6),
        )
        for ((name, minutes, expected) in days) {
            assertEquals(name, expected, score21(zones(minutes)), 0.1)
        }
    }

    @Test
    fun timeBelowZoneOneInAWorkout() {
        assertEquals("60 min stroll at 15 % HRR", 0.4, score21(series(listOf(60 to 15))), 0.1)
        assertEquals("60 min easy walk at 35 % HRR", 5.2, score21(series(listOf(60 to 35))), 0.1)
    }

    @Test
    fun lowIntensityReachesTheDayOnlyThroughAWorkout() {
        val day = series(listOf(600 to 25))
        assertEquals(0.0, score21(day, StrainScorer.LowIntensity.Day()), 0.0)
        assertTrue(score21(day, StrainScorer.LowIntensity.Counted) > 5.0)
        val first = day[0].ts
        val oneHourInAWorkout = score21(day, StrainScorer.LowIntensity.Day(listOf(first to (first + 3_600L))))
        assertEquals(score21(series(listOf(60 to 25))), oneHourInAWorkout, 0.01)
        val tempo = series(listOf(60 to 75))
        assertEquals(score21(tempo, StrainScorer.LowIntensity.Counted), score21(tempo, StrainScorer.LowIntensity.Day()), 1e-9)
    }

    @Test
    fun theEndsOfTheScale() {
        assertEquals(0.0, score21(series(listOf(600 to 0)), StrainScorer.LowIntensity.Day()), 0.0)
        val allDay = score21(zones(listOf(0, 0, 0, 0, 1_440)))
        assertEquals(20.97, allDay, 0.02)
        assertTrue(allDay < 21.0)
        assertTrue(StrainScorer.effortValue(1e12) < StrainScorer.maxStrain)
    }

    @Test
    fun theScoreRisesStrictlyWithLoad() {
        var last = -1.0
        var load = 0.0
        while (load <= 5_000.0) {
            val s = StrainScorer.effortScore21(load)
            assertTrue("load $load", s > last)
            last = s
            load += 0.5
        }
    }

    @Test
    fun theWeightOfAMinute() {
        assertEquals(1.0, StrainScorer.effortWeight(55.0), 1e-4)
        assertEquals(exp(0.5646), StrainScorer.effortWeight(65.0) / StrainScorer.effortWeight(55.0), 1e-4)
        assertEquals(0.5 * exp(0.5646 * (20.0 - 55.0) / 10.0), StrainScorer.effortWeight(20.0), 1e-12)
        assertTrue(StrainScorer.effortWeight(5.0) < 0.001)
    }
}
