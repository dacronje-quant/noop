package com.noop.ingest

import com.noop.data.AppleDaily
import com.noop.data.DailyMetric
import com.noop.data.ImportSummary
import com.noop.data.MetricSeriesRow
import com.noop.data.WorkoutRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectChangeFilterTest {
    @Test
    fun unchangedAppleDailyAndMissingReadFieldsDoNotTriggerRewriteOrClobber() {
        val stored = mapOf(
            "2026-11-01" to AppleDaily("health-connect", "2026-11-01", steps = 8000, weightKg = 75.0),
        )
        // Re-read with same steps and null weightKg -> nothing changed, weightKg preserved.
        val same = listOf(AppleDaily("health-connect", "2026-11-01", steps = 8000, weightKg = null))
        assertTrue(HealthConnectChangeFilter.changedAppleDaily(same, stored).isEmpty())

        // Updated steps with null weightKg -> returns merged row keeping weightKg.
        val updated = listOf(AppleDaily("health-connect", "2026-11-01", steps = 9500, weightKg = null))
        val changed = HealthConnectChangeFilter.changedAppleDaily(updated, stored)
        assertEquals(1, changed.size)
        assertEquals(9500, changed[0].steps)
        assertEquals(75.0, changed[0].weightKg)
    }

    @Test
    fun changedDailyMetricsPreservesAnalysisOwnedColumns() {
        val stored = mapOf(
            "2026-11-01" to DailyMetric("my-whoop", "2026-11-01", restingHr = 52, recovery = 84.0, strain = 12.3),
        )
        val fresh = listOf(DailyMetric("my-whoop", "2026-11-01", restingHr = 51, avgHrv = 68.0))
        val changed = HealthConnectChangeFilter.changedDailyMetrics(fresh, stored)
        assertEquals(1, changed.size)
        assertEquals(51, changed[0].restingHr)
        assertEquals(68.0, changed[0].avgHrv)
        assertEquals(84.0, changed[0].recovery)
        assertEquals(12.3, changed[0].strain)
    }

    @Test
    fun mergeWorkoutsCollapsesDuplicateKeyKeepingLongerSpanAndFillingNulls() {
        val short = WorkoutRow("health-connect", 1000L, 2000L, "Running", "health-connect", 1000.0, 250.0, 145, null, null, 4000.0)
        val long = WorkoutRow("health-connect", 1000L, 2600L, "Running", "health-connect", 1600.0, null, null, 172, null, null)
        val merged = HealthConnectChangeFilter.mergeWorkouts(listOf(short, long))
        assertEquals(1, merged.size)
        assertEquals(2600L, merged[0].endTs)
        assertEquals(250.0, merged[0].energyKcal)
        assertEquals(145, merged[0].avgHr)
        assertEquals(172, merged[0].maxHr)
        assertEquals(4000.0, merged[0].distanceM)
    }

    @Test
    fun changedWorkoutsPreservesAnalysisStrainAndZonesAndSkipsUnchanged() {
        val stored = mapOf(
            (1000L to "Running") to WorkoutRow(
                "health-connect", 1000L, 2600L, "Running", "health-connect",
                durationS = 1600.0, energyKcal = 300.0, avgHr = 150, strain = 14.2, zonesJSON = "[1,2]",
            ),
        )
        val identical = listOf(
            WorkoutRow("health-connect", 1000L, 2600L, "Running", "health-connect", durationS = 1600.0, energyKcal = 300.0, avgHr = 150),
        )
        assertTrue(HealthConnectChangeFilter.changedWorkouts(identical, stored).isEmpty())

        val updated = listOf(
            WorkoutRow("health-connect", 1000L, 2600L, "Running", "health-connect", durationS = 1600.0, energyKcal = 320.0, avgHr = 150),
        )
        val changed = HealthConnectChangeFilter.changedWorkouts(updated, stored)
        assertEquals(1, changed.size)
        assertEquals(320.0, changed[0].energyKcal)
        assertEquals(14.2, changed[0].strain)
        assertEquals("[1,2]", changed[0].zonesJSON)
    }

    @Test
    fun metricSeriesAndImportSummaryFailureFlag() {
        val stored = mapOf(("2026-11-01" to "weight") to 75.0)
        val rows = listOf(
            MetricSeriesRow("health-connect", "2026-11-01", "weight", 75.0),
            MetricSeriesRow("health-connect", "2026-11-02", "weight", 74.8),
        )
        val changed = HealthConnectChangeFilter.changedMetricSeries(rows, stored)
        assertEquals(listOf("2026-11-02"), changed.map { it.day })

        assertTrue(ImportSummary.failure("Health Connect", "boom").failed)
        assertFalse(ImportSummary("Health Connect", emptyMap(), message = "ok").failed)
    }
}
