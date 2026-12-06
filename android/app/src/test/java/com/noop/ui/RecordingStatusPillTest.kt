package com.noop.ui

import com.noop.ble.GroundTruthImuStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the elapsed-time label of the sensor-recording pill. Twin of the Swift `RecordingElapsedTests`: the
 * same table of spans and the same expected strings, so a recording that has run for the same time reads
 * identically on both platforms.
 */
class RecordingStatusPillTest {

    private val cases = listOf(
        -5_000L to "00:00",
        0L to "00:00",
        999L to "00:00",
        1_000L to "00:01",
        59_999L to "00:59",
        60_000L to "01:00",
        3_599_999L to "59:59",
        3_600_000L to "1:00:00",
        3_661_000L to "1:01:01",
        36_307_000L to "10:05:07",
        90_061_000L to "25:01:01",
    )

    @Test
    fun formatMatchesTheCrossPlatformTable() {
        for ((ms, expected) in cases) {
            assertEquals("ms=$ms", expected, formatRecordingElapsed(ms))
        }
    }

    @Test
    fun recordingRequiresFreshRealtimeSamplesFromTheOpenSession() {
        val waiting = GroundTruthImuStatus(sessionId = "current", requested = true, lastPacketAtMs = 10_000)
        val receiving = waiting.copy(lastRealtimeSampleAtMs = 10_000)
        assertEquals(SensorRecordingPhase.WAITING, SensorRecordingPhase.resolve("current", true, waiting, 10_000))
        assertEquals(SensorRecordingPhase.WAITING, SensorRecordingPhase.resolve("other", true, receiving, 10_000))
        assertEquals(SensorRecordingPhase.RECORDING, SensorRecordingPhase.resolve("current", true, receiving, 14_000))
        assertEquals(SensorRecordingPhase.PAUSED, SensorRecordingPhase.resolve("current", true, receiving, 14_001))
        assertEquals(SensorRecordingPhase.PAUSED, SensorRecordingPhase.resolve("current", false, receiving, 10_000))
    }
}
