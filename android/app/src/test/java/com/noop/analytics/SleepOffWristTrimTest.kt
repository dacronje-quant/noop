package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin twin of `SleepOffWristTrimTests`: a strap taken off at the end of a worn, still stretch must
 * not leave a sleep session that runs through the off-wrist time. From aansun/PHMNoop (a3dd71e44).
 */
class SleepOffWristTrimTest {
    private val dev = "test"
    private val ref = 1_749_513_600L
    private fun at(h: Double): Long = ref + (h * 3600.0).toLong()
    private fun still(a: Double, b: Double): List<GravitySample> =
        (at(a) until at(b)).map { GravitySample(dev, it, 0.0, 0.0, 1.0) }
    private fun moving(a: Double, b: Double): List<GravitySample> =
        (at(a) until at(b)).mapIndexed { i, ts -> GravitySample(dev, ts, (i % 2) * 0.5, 0.0, 1.0) }
    private fun hr(a: Double, b: Double, bpm: Int): List<HrSample> =
        (at(a) until at(b)).map { HrSample(dev, it, bpm) }

    @Test
    fun offWristHourIsNotInsideTheSession() {
        val g = moving(12.0, 20.0) + still(20.0, 23.0) + moving(23.0, 24.5) + still(24.5, 31.0)
        val h = hr(12.0, 20.0, 72) + hr(20.0, 22.0, 60) + hr(23.0, 24.5, 70) + hr(24.5, 31.0, 52)
        val sessions = SleepStager.detectSleep(hr = h, gravity = g)
        for (s in sessions) {
            if (s.start < at(24.0)) {
                assertTrue("an evening session must stop where the HR stopped", s.end <= at(22.0) + 120L)
            }
        }
        assertTrue("the real night after it is still found", sessions.any { it.start >= at(24.0) })
    }

    @Test
    fun nightWithShortOffWristTailIsOneSessionEndingAtLastHR() {
        val start = at(1.0)
        val worn = 210 * 60L
        val tail = 30 * 60L
        val g = (0L until (worn + tail)).map { GravitySample(dev, start + it, 0.0, 0.0, 1.0) }
        val h = (0L until worn).map { HrSample(dev, start + it, 50) }
        val sessions = SleepStager.detectSleep(hr = h, gravity = g)
        assertEquals(1, sessions.size)
        assertTrue(sessions[0].end <= start + worn + 120L)
    }

    @Test
    fun aRunWithNoOffWristTimeIsNotCut() {
        val p = SleepStager.Period("sleep", at(1.0), at(8.0))
        val h = hr(1.0, 8.0, 50)
        val out = SleepStager.trimOffWrist(listOf(p), h, emptyList()) { true }
        assertEquals(1, out.size)
        assertEquals(p.start, out[0].start)
        assertEquals(p.end, out[0].end)
    }
}
