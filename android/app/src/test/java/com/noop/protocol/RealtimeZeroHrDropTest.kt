package com.noop.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #2800: startup heart_rate = 0 in REALTIME_DATA must be dropped before it reaches storage.
 * Twin of Swift `StreamsTests.testRealtimeHRZeroDropped`.
 */
class RealtimeZeroHrDropTest {

    @Test
    fun realtimeHrZeroDropped() {
        val deviceClockRef = 1_000
        val wallClockRef = 1_700_000_000
        val zeroFrame = ParsedFrame(
            ok = true,
            crcOk = true,
            typeName = "REALTIME_DATA",
            parsed = mapOf("timestamp" to deviceClockRef, "heart_rate" to 0),
        )
        val positiveFrame = ParsedFrame(
            ok = true,
            crcOk = true,
            typeName = "REALTIME_DATA",
            parsed = mapOf("timestamp" to deviceClockRef + 1, "heart_rate" to 64),
        )
        val streams = extractStreams(listOf(zeroFrame, positiveFrame), deviceClockRef, wallClockRef)
        assertEquals(1, streams.hr.size)
        assertEquals(64, streams.hr[0].bpm)
        assertTrue(extractStreams(listOf(zeroFrame), deviceClockRef, wallClockRef).hr.isEmpty())
    }
}
