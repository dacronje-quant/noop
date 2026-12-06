package com.noop.testcentre

import android.app.Application
import org.junit.Assert.assertArrayEquals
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
            assertEquals(setOf(id), store.append("whoop-a", 1_005L, columns, 0L))
            assertEquals(emptySet<String>(), store.append("whoop-a", 1_005L, columns, 0L))
            assertNull(store.routingGap("whoop-a", 1_005L))

            // Samples filed under a different strap id than the session's are never stored.
            assertEquals(emptySet<String>(), store.append("whoop-b", 1_006L, columns, 0L))
            assertEquals("no session for strap whoop-b; sessions belong to whoop-a",
                store.routingGap("whoop-b", 1_006L))

            assertEquals(emptySet<String>(), store.append("whoop-a", 990L, columns, 0L))
            assertEquals("strap time 990 is 10 s before session window 1000..open",
                store.routingGap("whoop-a", 990L))

            store.complete(id, 1_020_000L)
            assertEquals(emptySet<String>(), store.append("whoop-a", 1_030L, columns, 0L))
            assertEquals("strap time 1030 is 10 s after session window 1000..1020",
                store.routingGap("whoop-a", 1_030L))
        } finally {
            store.deleteFiles(id)
            store.remove(id)
        }
    }

    @Test
    fun previewsExactSamplesAcrossBuffersAndPreservesGaps() {
        val id = "preview-${System.nanoTime()}"
        val samples = ShortArray(columns.size) { (it - 300).toShort() }
        store.start(id, "preview-strap", 1_000_000L)
        try {
            store.append("preview-strap", 1_002L, samples, 1_003_000L)
            store.append("preview-strap", 1_004L, columns, 1_005_000L)
            assertEquals(1_004L, store.signalSecond(id, 1_000, 1_010)?.timestamp)
            assertNull(store.signalSecond(id, 1_003, 1_003))
            assertArrayEquals(samples, requireNotNull(store.signalSecond(id, 1_002, 1_002)).columns)
            store.complete(id, 1_010_000L)
            assertArrayEquals(samples, requireNotNull(store.signalSecond(id, 1_002, 1_002)).columns)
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
