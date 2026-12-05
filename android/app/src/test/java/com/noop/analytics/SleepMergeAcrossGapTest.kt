package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin twin of `SleepMergeAcrossGapTests`: `mergePeriods` must not absorb short runs across a
 * data gap longer than `maxGapMin`.
 */
class SleepMergeAcrossGapTest {

    private val dev = "test"
    private fun key(p: SleepStager.Period): String = "${p.stage} ${p.start}-${p.end}"

    @Test
    fun aShortRunIsNotAbsorbedAcrossAGap() {
        val night = SleepStager.Period("sleep", 8L * 3600L, 13L * 3600L)
        val out = SleepStager.mergePeriods(listOf(
            SleepStager.Period("active", 0L, 1800L),
            SleepStager.Period("sleep", 1801L, 1801L + 8L * 60L),
            night,
        ))
        assertEquals(2, out.size)
        assertEquals("active", out[0].stage)
        assertEquals(1801L + 8L * 60L, out[0].end)
        assertEquals(key(night), key(out[1]))
    }

    @Test
    fun aShortRunIsolatedByGapsIsKept() {
        val short = SleepStager.Period("sleep", 3L * 3600L, 3L * 3600L + 8L * 60L)
        val out = SleepStager.mergePeriods(listOf(
            SleepStager.Period("active", 0L, 1800L),
            short,
            SleepStager.Period("sleep", 8L * 3600L, 13L * 3600L),
        ))
        assertEquals(3, out.size)
        assertEquals(key(short), key(out[1]))
    }

    @Test
    fun aGapOfExactlyMaxGapStillMerges() {
        val gap = (SleepStager.maxGapMin * 60).toLong()
        val out = SleepStager.mergePeriods(listOf(
            SleepStager.Period("sleep", 0L, 600L),
            SleepStager.Period("sleep", 600L + gap, 600L + gap + 3600L),
        ))
        assertEquals(1, out.size)
        assertEquals(0L, out[0].start)
    }

    @Test
    fun contiguousRunsMergeAsBefore() {
        val out = SleepStager.mergePeriods(listOf(
            SleepStager.Period("sleep", 0L, 3600L),
            SleepStager.Period("active", 3601L, 3601L + 300L),
            SleepStager.Period("sleep", 3902L, 7200L),
        ))
        assertEquals(1, out.size)
        assertEquals("sleep", out[0].stage)
        assertEquals(0L, out[0].start)
        assertEquals(7200L, out[0].end)
    }

    @Test
    fun aShortRunJoinsTheReachableNeighbour() {
        val out = SleepStager.mergePeriods(listOf(
            SleepStager.Period("sleep", 0L, 3600L),
            SleepStager.Period("active", 3601L, 3601L + 300L),
            SleepStager.Period("sleep", 3901L + 3L * 3600L, 3901L + 6L * 3600L),
        ))
        assertEquals(2, out.size)
        assertEquals(3901L, out[0].end)
        assertEquals(3901L + 3L * 3600L, out[1].start)
    }

    @Test
    fun aLoneShortRunIsStillDropped() {
        assertTrue(SleepStager.mergePeriods(listOf(SleepStager.Period("sleep", 0L, 300L))).isEmpty())
    }

    private val refMidnight = 1_749_513_600L
    private fun at(min: Int): Long = refMidnight + min * 60L

    private fun stillG(fromMin: Int, toMin: Int): List<GravitySample> =
        (at(fromMin) until at(toMin) step 60L).map { GravitySample(dev, it, 0.0, 0.0, 1.0) }

    private fun movingG(fromMin: Int, toMin: Int): List<GravitySample> =
        (at(fromMin) until at(toMin) step 60L).mapIndexed { i, t ->
            if (i % 2 == 0) GravitySample(dev, t, 1.0, 0.0, 0.0)
            else GravitySample(dev, t, 0.0, 1.0, 0.0)
        }

    private fun hr1Hz(fromMin: Int, toMin: Int, bpm: Int): List<HrSample> =
        (at(fromMin) until at(toMin)).map { HrSample(dev, it, bpm) }

    @Test
    fun aNightAfterAChargingGapIsKept() {
        val evening = -7 * 60
        val grav = movingG(evening, evening + 30) + stillG(evening + 30, evening + 38) +
            stillG(60, 360) + movingG(360, 390)
        val hr = hr1Hz(evening, evening + 30, 90) + hr1Hz(evening + 30, evening + 38, 60) +
            hr1Hz(60, 360, 52) + hr1Hz(360, 390, 90)

        val lines = ArrayList<String>()
        val sessions = SleepStager.detectSleep(hr = hr, gravity = grav, traceSink = { lines.add(it) })

        assertEquals("the worn night must be kept.\n" + lines.joinToString("\n"), 1, sessions.size)
        assertEquals("the night starts after the gap, not before it", at(60), sessions.first().start)
        assertFalse("the off-wrist backstop must not see a run that spans the gap",
            lines.any { it.contains("gate=offWrist") })
    }
}
