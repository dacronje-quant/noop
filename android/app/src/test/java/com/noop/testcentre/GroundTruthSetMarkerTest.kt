package com.noop.testcentre

import android.app.Application
import com.noop.data.WhoopDao
import com.noop.data.WhoopRepository
import java.lang.reflect.Proxy
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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

    private fun emptyRepo(): WhoopRepository {
        val dao = Proxy.newProxyInstance(
            WhoopDao::class.java.classLoader,
            arrayOf(WhoopDao::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "toString" -> "EmptyWhoopDao"
                "hashCode" -> 0
                "equals" -> false
                else -> emptyList<Any>()
            }
        } as WhoopDao
        return WhoopRepository(dao)
    }

    private fun readZipText(zipFile: ZipFile, entryName: String): String =
        zipFile.getInputStream(requireNotNull(zipFile.getEntry(entryName))).bufferedReader().use { it.readText() }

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

        assertFalse(collector.sessions().single().setInProgress)
        assertNull(collector.markSetBoundary(firstId, 15_100))
        assertNull(collector.markSetBoundary("missing", 21_000))
        assertEquals("set_start", collector.sessions().single().markers.single().type)

        val nextId = requireNotNull(collector.start("mg", 20_000).sessionId)
        assertNull(collector.markSetBoundary(firstId, 21_000))
        assertEquals("set_start", collector.markSetBoundary(nextId, 21_000)?.type)
    }

    @Test
    fun exportCarriesExactMillisecondSetBoundariesAndUnfinishedSetThroughAllFormats() = runBlocking {
        val collector = GroundTruthCollector.from(context)
        val sessionId = requireNotNull(collector.start("mg", 10_000).sessionId)
        collector.markSetBoundary(sessionId, 11_250)
        collector.addMarker(sessionId, 11_700, "moment", "Form check")
        collector.markSetBoundary(sessionId, 15_410)
        collector.markSetBoundary(sessionId, 18_205)
        collector.markSetBoundary(sessionId, 22_040)
        collector.markSetBoundary(sessionId, 24_125)
        collector.stop(25_000)

        val zip = collector.export(emptyRepo(), sessionId)
        val expectedTypes = listOf("set_start", "moment", "set_end", "set_start", "set_end", "set_start")
        val expectedTimes = listOf(11_250L, 11_700L, 15_410L, 18_205L, 22_040L, 24_125L)

        ZipFile(zip).use { archive ->
            val meta = JSONObject(readZipText(archive, "meta.json"))
            val metaMarkers = meta.getJSONArray("markers")
            assertEquals(expectedTypes.size, metaMarkers.length())
            assertEquals(expectedTypes, (0 until metaMarkers.length()).map { metaMarkers.getJSONObject(it).getString("type") })
            assertEquals(expectedTimes, (0 until metaMarkers.length()).map { metaMarkers.getJSONObject(it).getLong("at_ms") })
            assertEquals("Form check", metaMarkers.getJSONObject(1).getString("text"))

            val jsonlRows = readZipText(archive, "events.jsonl").trim().lines().map(::JSONObject)
            assertEquals("start", jsonlRows.first().getString("kind"))
            assertEquals("stop", jsonlRows.last().getString("kind"))
            val jsonlMarkers = jsonlRows.filter { it.getString("kind") == "marker" }
            assertEquals(expectedTypes, jsonlMarkers.map { it.getString("marker_type") })
            assertEquals(expectedTimes, jsonlMarkers.map { it.getLong("at_ms") })

            val csvLines = readZipText(archive, "events.csv").trim().lines()
            assertEquals("at_ms,unix_s,kind,marker_id,marker_type,text", csvLines.first())
            val csvMarkerCols = csvLines.drop(1).map { it.split(",") }.filter { it[2] == "marker" }
            assertEquals(expectedTimes.map(Long::toString), csvMarkerCols.map { it[0] })
            assertEquals(expectedTypes, csvMarkerCols.map { it[4] })
            assertEquals("Form check", csvMarkerCols[1][5])
        }
    }

    @Test
    fun backwardClockJumpKeepsMonotonicOrderAndPreservesMarkersOnStopAndExport() = runBlocking {
        val collector = GroundTruthCollector.from(context)
        val sessionId = requireNotNull(collector.start("mg", 10_000).sessionId)

        val firstStart = requireNotNull(collector.markSetBoundary(sessionId, 9_500))
        val firstEnd = requireNotNull(collector.markSetBoundary(sessionId, 9_000))
        assertEquals(10_000L, firstStart.atMs)
        assertEquals("set_start", firstStart.type)
        assertEquals(10_000L, firstEnd.atMs)
        assertEquals("set_end", firstEnd.type)
        assertFalse(collector.sessions().single().setInProgress)

        val secondStart = requireNotNull(collector.markSetBoundary(sessionId, 15_000))
        val secondEnd = requireNotNull(collector.markSetBoundary(sessionId, 12_000))
        assertEquals(15_000L, secondStart.atMs)
        assertEquals(15_000L, secondEnd.atMs)

        val stopped = collector.stop(13_000)
        assertEquals(15_000L, stopped.endedAtMs)

        val zip = collector.export(emptyRepo(), sessionId)
        ZipFile(zip).use { archive ->
            val metaMarkers = JSONObject(readZipText(archive, "meta.json")).getJSONArray("markers")
            assertEquals(listOf("set_start", "set_end", "set_start", "set_end"),
                (0 until metaMarkers.length()).map { metaMarkers.getJSONObject(it).getString("type") })
            assertEquals(listOf(10_000L, 10_000L, 15_000L, 15_000L),
                (0 until metaMarkers.length()).map { metaMarkers.getJSONObject(it).getLong("at_ms") })

            val csvMarkerCols = readZipText(archive, "events.csv").trim().lines()
                .drop(1).map { it.split(",") }.filter { it[2] == "marker" }
            assertEquals(listOf("set_start", "set_end", "set_start", "set_end"), csvMarkerCols.map { it[4] })
        }
    }

    @Test
    fun editingAndDeletingSetMarkersUpdatesActiveSetState() {
        val collector = GroundTruthCollector.from(context)
        val sessionId = requireNotNull(collector.start("mg", 10_000).sessionId)

        val firstStart = requireNotNull(collector.markSetBoundary(sessionId, 11_000))
        assertTrue(collector.sessions().single().setInProgress)

        assertTrue(collector.updateMarker(sessionId, firstStart.copy(text = "Squat 100kg x 5")))
        assertTrue(collector.sessions().single().setInProgress)
        assertEquals("Squat 100kg x 5", collector.sessions().single().markers.single().text)

        assertTrue(collector.updateMarker(sessionId, firstStart.copy(type = "moment", text = "Squat 100kg x 5")))
        assertFalse(collector.sessions().single().setInProgress)

        val secondStart = requireNotNull(collector.markSetBoundary(sessionId, 12_000))
        assertEquals("set_start", secondStart.type)
        assertTrue(collector.sessions().single().setInProgress)

        assertTrue(collector.deleteMarker(sessionId, secondStart.id))
        assertFalse(collector.sessions().single().setInProgress)

        val thirdStart = requireNotNull(collector.markSetBoundary(sessionId, 13_000))
        assertEquals("set_start", thirdStart.type)
        val thirdEnd = requireNotNull(collector.markSetBoundary(sessionId, 14_000))
        assertEquals("set_end", thirdEnd.type)
        assertFalse(collector.sessions().single().setInProgress)

        assertTrue(collector.deleteMarker(sessionId, thirdEnd.id))
        assertTrue(collector.sessions().single().setInProgress)
        assertEquals("set_end", collector.markSetBoundary(sessionId, 15_000)?.type)
    }
}
