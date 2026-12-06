package com.noop.ingest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the offline file-import of a user's OWN Fitbit / Garmin data export onto NOOP's daily
 * metrics + sleep sessions. Kotlin twin of the macOS WearableExportImporterTests — same arithmetic,
 * same brand detection, same honesty rules (a brand's own score is reference-only, never Charge).
 *
 * Tests the pure parse functions directly (no Room) with tiny inline fixtures.
 */
class WearableExportImporterTest {

    private fun bytes(s: String) = s.trimIndent().toByteArray()

    @Test
    fun semicolonDelimiterDetection() {
        // The CSV reader sniffs the delimiter per file: `;` splits into real columns, `,` stays comma so
        // the WHOOP path is unchanged. A quoted value with the other separator must not flip detection.
        assertEquals(';', CsvTable.detectDelimiter("a;b;c\n1;2;3"))
        assertEquals(',', CsvTable.detectDelimiter("a,b,c\n1,2,3"))
        assertEquals(';', CsvTable.detectDelimiter("\"x,y\";b;c\n1;2;3"))
        val t = CsvTable.fromText("day;score\n2026-06-01;81")
        assertEquals(listOf("day", "score"), t.normalizedHeaders)
        assertEquals("81", t.rows.first()["score"])
    }

    // ---------------- Fitbit ----------------

    @Test
    fun fitbitSleepRestingHrSteps() {
        val sleep = """
            [ { "dateOfSleep": "2026-06-01", "startTime": "2026-05-31T23:00:00.000",
                "endTime": "2026-06-01T06:00:00.000", "minutesAsleep": 400, "minutesAwake": 20,
                "efficiency": 94,
                "levels": { "summary": {
                  "deep": { "minutes": 80 }, "light": { "minutes": 220 },
                  "rem": { "minutes": 100 }, "wake": { "minutes": 20 } } } } ]
        """
        val rhr = """
            [ { "dateTime": "2026-06-01T00:00:00.000", "value": { "date": "2026-06-01", "value": 51.5 } } ]
        """
        val steps = """
            [ { "dateTime": "2026-06-01 08:00:00", "value": "1200" },
              { "dateTime": "2026-06-01 09:00:00", "value": "800" } ]
        """
        val files = mapOf(
            "sleep-2026-06-01.json" to bytes(sleep),
            "resting_heart_rate-2026-06-01.json" to bytes(rhr),
            "steps-2026-06-01.json" to bytes(steps),
        )
        assertEquals(WearableExportImporter.Brand.FITBIT, WearableExportImporter.detectBrand(files))
        val p = WearableExportImporter.parseFitbit(files)

        assertEquals(1, p.sleeps.size)
        val s = p.sleeps[0]
        assertEquals(400.0, s.totalSleepMin!!, 1e-6)
        assertEquals(80.0, s.deepMin!!, 1e-6)
        assertEquals(100.0, s.remMin!!, 1e-6)
        assertEquals(94.0, s.efficiencyPct!!, 1e-6)

        assertEquals(1, p.days.size)
        val d = p.days[0]
        assertEquals("2026-06-01", d.day)
        assertEquals(51, d.restingHr)                   // nested value.value, narrowed
        assertEquals(2000, d.steps)                     // intraday steps summed
        assertEquals(400.0, d.totalSleepMin!!, 1e-6)
    }

    // ---------------- Garmin ----------------

    @Test
    fun garminWellnessSleepAndDaily() {
        val startMs = 1_780_272_000_000L            // 2026-06-01 00:00:00 UTC
        val endMs = startMs + 7 * 3600 * 1000
        val sleepData = """
            [ { "calendarDate": "2026-06-01", "sleepStartTimestampGMT": $startMs,
                "sleepEndTimestampGMT": $endMs,
                "deepSleepSeconds": 4800, "lightSleepSeconds": 14400, "remSleepSeconds": 5400,
                "awakeSleepSeconds": 600, "overallSleepScore": 78 } ]
        """
        val daily = """
            [ { "calendarDate": "2026-06-01", "restingHeartRate": 47, "totalSteps": 9100,
                "totalDistanceMeters": 7300.5, "averageStressLevel": 31 } ]
        """
        val files = mapOf(
            "di_connect/di_connect_wellness/2026_sleepdata.json" to bytes(sleepData),
            "di_connect/di_connect_wellness/2026_dailysummary.json" to bytes(daily),
        )
        assertEquals(WearableExportImporter.Brand.GARMIN, WearableExportImporter.detectBrand(files))
        val p = WearableExportImporter.parseGarmin(files)

        assertEquals(1, p.sleeps.size)
        val s = p.sleeps[0]
        assertEquals(80.0, s.deepMin!!, 1e-6)           // 4800s
        assertEquals(240.0, s.lightMin!!, 1e-6)         // 14400s
        assertEquals(90.0, s.remMin!!, 1e-6)            // 5400s
        assertEquals(410.0, s.totalSleepMin!!, 1e-6)
        assertEquals(78, s.sleepScore)                   // reference, never Charge

        assertEquals(1, p.days.size)
        val d = p.days[0]
        assertEquals("2026-06-01", d.day)
        assertEquals(47, d.restingHr)
        assertEquals(9100, d.steps)
        assertEquals(7300.5, d.distanceM!!, 1e-6)
        assertEquals(31, d.avgStress)
    }

    @Test
    fun garminImportedNightRespReachesDailyRow() {
        // #17 parity: Garmin's `averageRespirationValue` on the night must reach the day's resp rollup.
        val startMs = 1_780_272_000_000L            // 2026-06-01 00:00:00 UTC
        val endMs = startMs + 7 * 3600 * 1000
        val sleepData = """
            [ { "calendarDate": "2026-06-01", "sleepStartTimestampGMT": $startMs,
                "sleepEndTimestampGMT": $endMs,
                "deepSleepSeconds": 4800, "lightSleepSeconds": 14400, "remSleepSeconds": 5400,
                "averageRespirationValue": 13.7 } ]
        """
        val p = WearableExportImporter.parseGarmin(
            mapOf("di_connect/di_connect_wellness/2026_sleepdata.json" to bytes(sleepData)),
        )
        val d = p.days.first { it.day == "2026-06-01" }
        assertEquals("the Garmin night's resp must fold onto the day rollup",
            13.7, d.respRateBpm!!, 1e-6)
    }

    // ---------------- Date formatter caching (PR #583) ----------------
    //
    // The Fitbit/dayKey formatters were hoisted to cached fields; these pin that the parse behaviour —
    // and crucially the isDateOnly LocalDate-vs-LocalDateTime split in dayKey — is unchanged.

    @Test
    fun fitbitTimeParsesAllCachedDateTimePatterns() {
        // ISO-with-offset goes through WhoopTime; the three offsetless local patterns go through the
        // cached FITBIT_DT_FMTS list (millis / seconds / minute precision), interpreted at UTC.
        val withMillis = WearableExportImporter.fitbitTime("2026-06-01T23:00:00.000")
        val withSeconds = WearableExportImporter.fitbitTime("2026-06-01 23:00:00")
        val withMinutes = WearableExportImporter.fitbitTime("2026-06-01 23:00")
        assertEquals(withMillis, withSeconds)            // .000 and :00 are the same instant
        assertEquals(withSeconds, withMinutes)           // minute precision lands on the same :00
        assertNull(WearableExportImporter.fitbitTime("not a date"))
        assertNull(WearableExportImporter.fitbitTime(null))
    }

    @Test
    fun dayKeySplitHoldsAcrossMonthDayYearAndIsoDate() {
        // dateTime is the MM/dd/yy HH:mm:ss form (a DAYKEY_DATETIME_FMTS LocalDateTime parse): the RHR
        // row must still fold onto the 2026-06-01 day. A bare yyyy-MM-dd would take the LocalDate branch.
        val rhr = """
            [ { "dateTime": "06/01/26 08:30:00", "value": 53 } ]
        """
        val files = mapOf("resting_heart_rate-2026.json" to bytes(rhr))
        val p = WearableExportImporter.parseFitbit(files)
        val d = p.days.firstOrNull { it.day == "2026-06-01" }
        assertEquals(53, d?.restingHr)                   // MM/dd/yy datetime → correct day, RHR set
    }

    // ---------------- Safety / honesty ----------------

    @Test
    fun junkIsNotMistakenForAWearable() {
        assertNull(WearableExportImporter.detectBrand(mapOf("random.json" to bytes("{\"foo\":1}"))))
    }

    @Test
    fun nonWellnessFilesAreFilteredOut() {
        assertTrue(WearableExportImporter.isWellnessFile("sleep-2026-06-01.json", bytes("[]")))
        assertTrue(WearableExportImporter.isWellnessFile("2026_sleepdata.json", bytes("[]")))
        assertTrue(!WearableExportImporter.isWellnessFile("device_settings.json", bytes("{}")))
        assertTrue(!WearableExportImporter.isWellnessFile("readme.txt", bytes("hi")))
    }
}
