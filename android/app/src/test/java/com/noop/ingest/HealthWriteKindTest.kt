package com.noop.ingest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthWriteKindTest {
    @Test
    fun stepsStartsOffAndIncumbentKindsStartOn() {
        for (kind in HealthWriteKind.entries) {
            if (kind == HealthWriteKind.STEPS) {
                assertFalse(kind.onByDefault)
            } else {
                assertTrue(kind.id, kind.onByDefault)
            }
        }
    }

    @Test
    fun idsMatchSwiftContractByteForByte() {
        assertEquals(
            listOf("sleep", "heartRate", "vitals", "workouts", "weight", "steps"),
            HealthWriteKind.entries.map { it.id },
        )
    }
}
