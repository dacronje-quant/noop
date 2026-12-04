package com.noop.analytics

import com.noop.data.GravitySample
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Kotlin twin of `NightMotionRowsTests`: the gate that decides whether a day's night can be staged
 * from motion at all (#2890).
 */
class NightMotionRowsTest {

    private val dev = "test"
    private val dayStart = 1_763_337_600L

    private fun grav(offsets: List<Long>): List<GravitySample> =
        offsets.map { GravitySample(dev, dayStart + it, 0.0, 0.0, 1.0) }

    @Test
    fun motionFromBeforeTheNightDoesNotCount() {
        val staleLookback = grav(listOf(-30L * 3_600L, -26L * 3_600L, -20L * 3_600L, -13L * 3_600L))
        assertEquals(0, SleepStager.nightMotionRows(staleLookback, dayStart))
    }

    @Test
    fun motionInTheNightCounts() {
        val night = grav(listOf(-2L * 3_600L, -3_600L, 0L, 3_600L, 3L * 3_600L, 6L * 3_600L))
        assertEquals(6, SleepStager.nightMotionRows(night, dayStart))
    }

    @Test
    fun theSpanIsNoonToNoon() {
        assertEquals(2, SleepStager.nightMotionRows(grav(listOf(-12L * 3_600L, 12L * 3_600L)), dayStart))
        assertEquals(0, SleepStager.nightMotionRows(grav(listOf(-12L * 3_600L - 1L, 12L * 3_600L + 1L)), dayStart))
    }

    @Test
    fun noMotionAtAllIsZero() {
        assertEquals(0, SleepStager.nightMotionRows(emptyList(), dayStart))
    }

    @Test
    fun theRowsNeedNotBeSorted() {
        val shuffled = grav(listOf(6L * 3_600L, -30L * 3_600L, 0L, -2L * 3_600L, 20L * 3_600L))
        assertEquals(3, SleepStager.nightMotionRows(shuffled, dayStart))
    }
}
