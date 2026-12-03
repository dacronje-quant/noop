package com.noop.testcentre

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GroundTruthSetMarkerTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun successiveTapsPersistSetBoundariesWithoutInterruptingTheCapture() {
        val collector = GroundTruthCollector.from(context)
        val sessionId = requireNotNull(collector.start("mg", 10_000).sessionId)
        collector.markSetBoundary(sessionId, 11_250)
        collector.addMarker(sessionId, 11_700, "moment", "Form check")

        val reopened = GroundTruthCollector.from(context)
        assertTrue(reopened.sessions().single().setInProgress)
        reopened.markSetBoundary(sessionId, 15_410)
        assertFalse(reopened.sessions().single().setInProgress)
        reopened.markSetBoundary(sessionId, 18_205)
        reopened.markSetBoundary(sessionId, 22_040)
        assertTrue(reopened.snapshot().active)

        val saved = reopened.sessions().single().markers
        assertEquals(listOf("set_start", "moment", "set_end", "set_start", "set_end"), saved.map { it.type })
        assertEquals(listOf(11_250L, 11_700L, 15_410L, 18_205L, 22_040L), saved.map { it.atMs })
        assertEquals("Form check", saved[1].text)
    }

    @Test
    fun stoppingWithAnOpenSetDoesNotInventAnEndOrCarryOverToTheNextRecording() {
        val collector = GroundTruthCollector.from(context)
        val firstId = requireNotNull(collector.start("mg", 10_000).sessionId)
        collector.markSetBoundary(firstId, 12_000)
        collector.stop(15_000)

        assertNull(collector.markSetBoundary(firstId, 15_100))
        assertEquals("set_start", collector.sessions().single().markers.single().type)

        val nextId = requireNotNull(collector.start("mg", 20_000).sessionId)
        assertNull(collector.markSetBoundary(firstId, 21_000))
        assertEquals("set_start", collector.markSetBoundary(nextId, 21_000)?.type)
    }
}
