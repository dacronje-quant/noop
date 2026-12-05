package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Kotlin twin of `SleepStagerV2DeepLatencyTests`: descent into N3 runs through N1 and N2, so
 * `SleepStagerV2` holds deep back for the first minutes after sleep onset. From ayiskakov/noop.
 */
class SleepStagerV2DeepLatencyTest {

    @Test
    fun guardShape() {
        assertEquals(3.0, SleepStagerV2.deepLatencyGuard(0.0), 0.0)
        assertEquals(1.5, SleepStagerV2.deepLatencyGuard(10.0), 1e-12)
        assertEquals(0.0, SleepStagerV2.deepLatencyGuard(20.0), 0.0)
        assertEquals(0.0, SleepStagerV2.deepLatencyGuard(45.0), 0.0)
        assertEquals("a pre-onset epoch is never penalised past onset's",
            3.0, SleepStagerV2.deepLatencyGuard(-90.0), 0.0)
    }

    @Test
    fun constantsArePinned() {
        assertEquals(3.0, SleepStagerV2.deepLatencyPenalty, 0.0)
        assertEquals(20.0, SleepStagerV2.deepLatencyMinutes, 0.0)
        assertEquals("the deep guard takes the REM guard's magnitude",
            SleepStagerV2.remLatencyPenalty, SleepStagerV2.deepLatencyPenalty, 0.0)
    }
}
