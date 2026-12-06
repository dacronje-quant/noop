package com.noop.testcentre

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Pins [ImuSessionFileStore.routingGap], the Raw Data Collector's explanation for a decoded IMU second
 * that [ImuSessionFileStore.append] did not store. A history replay of a second that realtime already
 * stored is normal and must not read as a fault; a strap-id or session-window gap must name its cause.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImuSessionRoutingGapTest {
    private val store get() = ImuSessionFileStore(RuntimeEnvironment.getApplication())
    private val columns = ShortArray(ImuSessionFileStore.SAMPLE_RATE * ImuSessionFileStore.AXES)

    @Test
    fun explainsEachReasonASecondWasNotStored() {
        val id = "routing-gap-${System.nanoTime()}"
        store.start(id, "whoop-a", 1_000_000L)
        try {
            assertEquals(1, store.append("whoop-a", 1_005L, columns, 0L))
            assertEquals(0, store.append("whoop-a", 1_005L, columns, 0L))
            assertNull(store.routingGap("whoop-a", 1_005L))

            // Samples filed under a different strap id than the session's are never stored.
            assertEquals(0, store.append("whoop-b", 1_006L, columns, 0L))
            assertEquals("no session for strap whoop-b; sessions belong to whoop-a",
                store.routingGap("whoop-b", 1_006L))

            assertEquals(0, store.append("whoop-a", 990L, columns, 0L))
            assertEquals("strap time 990 is 10 s before session window 1000..open",
                store.routingGap("whoop-a", 990L))

            store.complete(id, 1_020_000L)
            assertEquals(0, store.append("whoop-a", 1_030L, columns, 0L))
            assertEquals("strap time 1030 is 10 s after session window 1000..1020",
                store.routingGap("whoop-a", 1_030L))
        } finally {
            store.deleteFiles(id)
            store.remove(id)
        }
    }

    @Test
    fun reportsNoStrapWhenNoSessionExists() {
        assertEquals("no session for strap whoop-a; sessions belong to no strap",
            store.routingGap("whoop-a", 1_000L))
    }
}
