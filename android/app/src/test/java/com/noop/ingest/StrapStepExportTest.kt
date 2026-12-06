package com.noop.ingest

import com.noop.analytics.StepsCounter
import com.noop.data.StepSample
import com.noop.data.WorkoutRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrapStepExportTest {
    private fun step(ts: Long, counter: Int, cls: Int? = 1) =
        StepSample(deviceId = "dev", ts = ts, counter = counter, activityClass = cls)

    @Test
    fun planDayExcludesNoFootfallSessionsAndHoldsOpenSlot() {
        // On the five-minute grid, as every real local midnight is (all UTC offsets are whole multiples
        // of 5 min). Slots are epoch-aligned (`ts / 300 * 300`), so the `slot N` comments below hold only
        // when the day starts on that grid. The previous 1_700_000_000 sat 200 s off it, which put the
        // `+960` sample in the slot ending exactly at `nowTs`: closed, not open.
        val dayStart = 1_700_000_100L
        assertEquals("dayStart must sit on the slot grid", 0L, dayStart % StrapStepExport.SLOT_SECONDS)
        val samples = listOf(
            step(dayStart, 100),
            step(dayStart + 60, 120),      // +20 in slot 0
            step(dayStart + 360, 150),     // +30 in slot 1 (inside cycling [300, 600))
            step(dayStart + 660, 180),     // +30 in slot 2 (closed)
            step(dayStart + 960, 200),     // +20 in slot 3 (still open at nowTs = dayStart + 1000)
        )
        val workouts = listOf(
            WorkoutRow("dev", dayStart + 300, dayStart + 600, "Cycling", "manual", 300.0, null, null, null, null, null),
        )
        val noFootfall = StrapStepExport.noFootfallSpans(workouts)
        val day = StrapStepExport.planDay(
            day = "2023-11-14",
            startTs = dayStart,
            endTs = dayStart + 86_400L,
            deviceId = "dev",
            samples = samples,
            noFootfallSpans = noFootfall,
            ticksPerStep = 1.0,
            nowTs = dayStart + 1000L,
        )
        val slot0 = (dayStart / StrapStepExport.SLOT_SECONDS) * StrapStepExport.SLOT_SECONDS
        val slot2 = ((dayStart + 660) / StrapStepExport.SLOT_SECONDS) * StrapStepExport.SLOT_SECONDS
        assertEquals(listOf(StepsCounter.Slot(slot0, 20), StepsCounter.Slot(slot2, 30)), day.slots)
        assertTrue("open slot must mark witness open", day.witness.startsWith("open|"))

        // Once nowTs passes the open slot, all 3 non-excluded slots close and witness changes.
        val closed = StrapStepExport.planDay(
            day = "2023-11-14",
            startTs = dayStart,
            endTs = dayStart + 86_400L,
            deviceId = "dev",
            samples = samples,
            noFootfallSpans = noFootfall,
            ticksPerStep = 1.0,
            nowTs = dayStart + 2000L,
        )
        assertEquals(3, closed.slots.size)
        assertNotEquals(day.witness, closed.witness)
    }
}
