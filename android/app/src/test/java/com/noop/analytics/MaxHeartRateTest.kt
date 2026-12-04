package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kotlin twin of `MaxHeartRateTests`: #2438 step 0 maximum heart rate resolver.
 */
class MaxHeartRateTest {

    @Test
    fun gellishFormulaRoundsToWholeBpm() {
        assertEquals(186.0, MaxHeartRate.gellish(30.0)!!, 0.0)
        assertEquals(181.0, MaxHeartRate.gellish(40.0)!!, 0.0)
        assertEquals(180.0, MaxHeartRate.gellish(41.0)!!, 0.0)
        assertNull(MaxHeartRate.gellish(0.0))
        assertNull(MaxHeartRate.gellish(-5.0))
    }

    @Test
    fun resolvePrecedenceOrder() {
        val ov = MaxHeartRate.resolve(override = 175.4, age = 30.0, measured = 195.0)
        assertEquals(MaxHeartRate.Resolved(bpm = 175.0, source = MaxHeartRate.Source.OVERRIDE), ov)
        assertEquals(175, ov.wholeBpm)

        val m = MaxHeartRate.resolve(override = null, age = 30.0, measured = 193.0)
        assertEquals(MaxHeartRate.Resolved(bpm = 193.0, source = MaxHeartRate.Source.MEASURED), m)

        val below = MaxHeartRate.resolve(override = null, age = 30.0, measured = 170.0)
        assertEquals(MaxHeartRate.Resolved(bpm = 186.0, source = MaxHeartRate.Source.GELLISH), below)

        val def = MaxHeartRate.resolve(override = null, age = 0.0)
        assertEquals(MaxHeartRate.Resolved(bpm = null, source = MaxHeartRate.Source.DEFAULT), def)
        assertEquals(StrainScorer.defaultMaxHR(), def.wholeBpm)
    }

    @Test
    fun levelStoredRoundTrip() {
        val level = MaxHeartRate.Level(bpm = 191.4, confirmedOn = "2026-10-20")
        assertEquals("191|2026-10-20", level.stored)
        assertEquals(MaxHeartRate.Level(bpm = 191.0, confirmedOn = "2026-10-20"),
            MaxHeartRate.Level.fromStored(level.stored))
        assertNull(MaxHeartRate.Level.fromStored(null))
        assertNull(MaxHeartRate.Level.fromStored("bad"))
        assertNull(MaxHeartRate.Level.fromStored("0|2026-10-20"))
    }

    @Test
    fun measuredLevelsRequiresTwoConfirmingDaysAndCapsArtefacts() {
        val peaks = mapOf(
            "2026-09-01" to 195.0,
            "2026-09-05" to 230.0, // artefact (> 186 + 25 = 211), ignored
            "2026-09-10" to 192.0,
        )
        val levels = MaxHeartRate.measuredLevels(
            days = listOf("2026-09-01", "2026-09-06", "2026-09-10", "2026-09-11"),
            peaks = peaks, age = 30.0,
        )
        assertNull(levels["2026-09-01"])
        assertNull(levels["2026-09-06"])
        assertNull(levels["2026-09-10"])
        val confirmed = levels["2026-09-11"]
        assertNotNull(confirmed)
        assertEquals("2026-09-10", confirmed!!.confirmedOn)
        assertEquals(192.0, confirmed.bpm, 0.01)
    }
}
