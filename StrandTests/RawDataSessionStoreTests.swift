import XCTest
@testable import Strand
import WhoopProtocol
import WhoopStore

@MainActor
final class RawDataSessionStoreTests: XCTestCase {
    private func temporaryDirectory() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    func testRawSessionLifecycleAndReload() throws {
        let directory = try temporaryDirectory()
        let store = RawDataSessionStore(directory: directory)
        XCTAssertNotNil(store.start(deviceId: "strap", now: Date(timeIntervalSince1970: 100)))
        store.stop(now: Date(timeIntervalSince1970: 106))

        let session = try XCTUnwrap(store.sessions.first)
        XCTAssertEqual(session.endedAtMs, 106_000)
        XCTAssertEqual(session.events.map(\.kind), ["start", "stop"])

        let reloaded = RawDataSessionStore(directory: directory)
        XCTAssertEqual(reloaded.sessions.first, session)
    }

    func testHistoryExportUsesRecordingStrapWhenAnotherStrapIsActive() async throws {
        let history = try await WhoopStore.inMemory()
        let recordedStrap = "whoop-mg"
        let activeStrap = "whoop-4"
        try await history.upsertDevice(id: recordedStrap, mac: nil, name: "WHOOP MG")
        try await history.upsertDevice(id: activeStrap, mac: nil, name: "WHOOP 4.0")
        _ = try await history.insert(Streams(hr: [HRSample(ts: 102, bpm: 118)]), deviceId: recordedStrap)
        _ = try await history.insert(Streams(hr: [HRSample(ts: 102, bpm: 71)]), deviceId: activeStrap)

        let sessions = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(sessions.createHistorical(
            deviceId: recordedStrap, from: Date(timeIntervalSince1970: 100), to: Date(timeIntervalSince1970: 106)
        ))
        let collector = Collector(store: history, deviceId: activeStrap)
        let csv = await collector.historySensorsCSV(deviceId: session.deviceId, from: 100, to: 106)

        XCTAssertEqual(String(decoding: csv, as: UTF8.self), "stream,unix_s,v1,v2,v3,v4\nheart_rate,102,118,,,\n")
    }

    func testMarkersCanBeAddedEditedDeletedAndExported() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(store.start(deviceId: "strap", now: Date(timeIntervalSince1970: 100)))
        let marker = try XCTUnwrap(store.addMarker(sessionId: session.id,
            at: Date(timeIntervalSince1970: 102), type: "issue", text: "Bluetooth off"))
        store.updateMarker(sessionId: session.id, markerId: try XCTUnwrap(marker.markerId),
                           at: Date(timeIntervalSince1970: 103), type: "moment", text: "Recovered")
        store.stop(now: Date(timeIntervalSince1970: 106))

        let updated = try XCTUnwrap(store.sessions.first)
        let saved = try XCTUnwrap(updated.events.first(where: { $0.kind == "marker" }))
        XCTAssertEqual(saved.atMs, 103_000)
        XCTAssertEqual(saved.markerType, "moment")
        XCTAssertEqual(saved.text, "Recovered")

        let events = try XCTUnwrap(store.exportEntries(for: updated)
            .first(where: { $0.name == "events.jsonl" }))
        XCTAssertTrue(String(decoding: events.data, as: UTF8.self).contains("\"marker_type\":\"moment\""))
        let meta = try XCTUnwrap(store.exportEntries(for: updated)
            .first(where: { $0.name == "meta.json" }))
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: meta.data) as? [String: Any])
        let markers = try XCTUnwrap(object["markers"] as? [[String: Any]])
        XCTAssertEqual(markers.first?["type"] as? String, "moment")

        store.deleteMarker(sessionId: session.id, markerId: try XCTUnwrap(saved.markerId))
        XCTAssertFalse(try XCTUnwrap(store.sessions.first).events.contains(where: { $0.kind == "marker" }))
    }

    func testMarkerTimeIsClampedToSession() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(store.start(deviceId: "strap", now: Date(timeIntervalSince1970: 100)))
        store.stop(now: Date(timeIntervalSince1970: 110))
        let marker = try XCTUnwrap(store.addMarker(sessionId: session.id,
            at: Date(timeIntervalSince1970: 200), type: "end", text: ""))
        XCTAssertEqual(marker.atMs, 110_000)
    }

    func testEditedRangeFiltersExportWithoutDestroyingMarkers() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(store.start(deviceId: "strap", now: Date(timeIntervalSince1970: 100)))
        _ = store.addMarker(sessionId: session.id, at: Date(timeIntervalSince1970: 102),
                            type: "start", text: "outside")
        _ = store.addMarker(sessionId: session.id, at: Date(timeIntervalSince1970: 105),
                            type: "moment", text: "inside")
        store.stop(now: Date(timeIntervalSince1970: 110))
        store.setRange(sessionId: session.id, from: Date(timeIntervalSince1970: 104),
                       to: Date(timeIntervalSince1970: 108))

        let edited = try XCTUnwrap(store.sessions.first)
        XCTAssertEqual(edited.events.filter { $0.kind == "marker" }.count, 2)
        let events = try XCTUnwrap(store.exportEntries(for: edited)
            .first(where: { $0.name == "events.jsonl" }))
        let text = String(decoding: events.data, as: UTF8.self)
        XCTAssertFalse(text.contains("outside"))
        XCTAssertTrue(text.contains("inside"))
    }

    func testExportReportsSensorAvailabilityFromAssembledPayload() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        _ = store.start(deviceId: "strap", now: Date(timeIntervalSince1970: 100))
        store.stop(now: Date(timeIntervalSince1970: 110))
        let session = try XCTUnwrap(store.sessions.first)
        let meta = try XCTUnwrap(store.exportEntries(for: session, sensorAvailable: true)
            .first(where: { $0.name == "meta.json" }))
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: meta.data) as? [String: Any])
        XCTAssertEqual(object["sensor_export_available"] as? Bool, true)
        XCTAssertFalse(store.exportEntries(for: session).contains { $0.name == "raw-frames.jsonl" })
    }

    func testFullSecondBoundsExcludePartialEndpointSeconds() {
        let bounds = RawDataCollectorView.fullSecondBounds(fromMs: 100_001, toMs: 104_999)
        XCTAssertEqual(bounds?.from, 101)
        XCTAssertEqual(bounds?.to, 103)
        XCTAssertNil(RawDataCollectorView.fullSecondBounds(fromMs: 100_001, toMs: 100_999))
    }

    func testMarkerCurrentTimeTicksOnlyForActiveSession() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        _ = store.start(deviceId: "strap", now: Date(timeIntervalSince1970: 100))
        let active = try XCTUnwrap(store.sessions.first)
        XCTAssertEqual(RawDataCollectorView.markerCurrentTime(session: active,
            now: Date(timeIntervalSince1970: 105)).timeIntervalSince1970, 105)
        store.stop(now: Date(timeIntervalSince1970: 110))
        let stopped = try XCTUnwrap(store.sessions.first)
        XCTAssertEqual(RawDataCollectorView.markerCurrentTime(session: stopped,
            now: Date(timeIntervalSince1970: 999)).timeIntervalSince1970, 110)
    }

    func testActiveSessionCannotBeDeleted() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let active = try XCTUnwrap(store.start(deviceId: "strap"))
        store.removeMetadata(active.id)
        XCTAssertEqual(store.sessions.map(\.id), [active.id])
    }

    func testLastExportTimePersists() throws {
        let directory = try temporaryDirectory()
        let store = RawDataSessionStore(directory: directory)
        let session = try XCTUnwrap(store.start(deviceId: "strap"))
        store.stop()
        store.markExported(session.id, now: Date(timeIntervalSince1970: 123))

        let restored = try XCTUnwrap(RawDataSessionStore(directory: directory).sessions.first)
        XCTAssertTrue(restored.exported)
        XCTAssertEqual(restored.lastExportedAtMs, 123_000)
    }

    func testCompletedSessionCanBeDeleted() throws {
        let directory = try temporaryDirectory()
        let store = RawDataSessionStore(directory: directory)
        let session = try XCTUnwrap(store.start(deviceId: "strap"))
        store.stop()
        XCTAssertTrue(store.removeMetadata(session.id))
        XCTAssertTrue(store.sessions.isEmpty)
        XCTAssertTrue(RawDataSessionStore(directory: directory).sessions.isEmpty)
    }

    func testFailedSourceDeletionKeepsSessionRetryable() throws {
        let directory = try temporaryDirectory()
        let store = RawDataSessionStore(directory: directory)
        let session = try XCTUnwrap(store.start(deviceId: "strap"))
        store.stop()

        XCTAssertFalse(store.removeMetadata(session.id) { _ in
            throw CocoaError(.fileWriteNoPermission)
        })
        XCTAssertEqual(store.sessions.map(\.id), [session.id])
        XCTAssertEqual(RawDataSessionStore(directory: directory).sessions.map(\.id), [session.id])
        XCTAssertTrue(store.removeMetadata(session.id))
    }

    func testSuccessiveSetTapsPersistBoundariesWithoutInterruptingCapture() throws {
        let directory = try temporaryDirectory()
        let store = RawDataSessionStore(directory: directory)
        let session = try XCTUnwrap(store.start(deviceId: "mg", now: Date(timeIntervalSince1970: 10)))
        _ = store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 11.250))
        _ = store.addMarker(sessionId: session.id, at: Date(timeIntervalSince1970: 11.700),
                            type: "moment", text: "Form check")

        let reopened = RawDataSessionStore(directory: directory)
        XCTAssertTrue(try XCTUnwrap(reopened.sessions.first).setInProgress)
        _ = reopened.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 15.410))
        XCTAssertFalse(try XCTUnwrap(reopened.sessions.first).setInProgress)
        _ = reopened.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 18.205))
        _ = reopened.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 22.040))
        XCTAssertNotNil(reopened.active)

        let saved = try XCTUnwrap(reopened.sessions.first).markers
        XCTAssertEqual(saved.compactMap(\.markerType), ["set_start", "moment", "set_end", "set_start", "set_end"])
        XCTAssertEqual(saved.map(\.atMs), [11_250, 11_700, 15_410, 18_205, 22_040])
        XCTAssertEqual(saved[1].text, "Form check")
    }

    func testStoppingWithOpenSetDoesNotInventEndOrCarryOverToNextRecording() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let first = try XCTUnwrap(store.start(deviceId: "mg", now: Date(timeIntervalSince1970: 10)))
        _ = store.markSetBoundary(sessionId: first.id, now: Date(timeIntervalSince1970: 12))
        store.stop(now: Date(timeIntervalSince1970: 15))

        let stopped = try XCTUnwrap(store.sessions.first)
        XCTAssertFalse(stopped.setInProgress)
        XCTAssertNil(store.markSetBoundary(sessionId: first.id, now: Date(timeIntervalSince1970: 15.1)))
        XCTAssertNil(store.markSetBoundary(sessionId: "missing", now: Date(timeIntervalSince1970: 21)))
        XCTAssertEqual(stopped.markers.compactMap(\.markerType), ["set_start"])

        let next = try XCTUnwrap(store.start(deviceId: "mg", now: Date(timeIntervalSince1970: 20)))
        XCTAssertNil(store.markSetBoundary(sessionId: first.id, now: Date(timeIntervalSince1970: 21)))
        XCTAssertEqual(store.markSetBoundary(sessionId: next.id, now: Date(timeIntervalSince1970: 21))?.markerType,
                       "set_start")
    }

    func testExportCarriesExactMillisecondSetBoundariesAndUnfinishedSetThroughAllFormats() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(store.start(deviceId: "mg", now: Date(timeIntervalSince1970: 10)))
        _ = store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 11.250))
        _ = store.addMarker(sessionId: session.id, at: Date(timeIntervalSince1970: 11.700),
                            type: "moment", text: "Form check")
        _ = store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 15.410))
        _ = store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 18.205))
        _ = store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 22.040))
        _ = store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 24.125))
        store.stop(now: Date(timeIntervalSince1970: 25))

        let stopped = try XCTUnwrap(store.sessions.first)
        let entries = store.exportEntries(for: stopped)
        let expectedTypes = ["set_start", "moment", "set_end", "set_start", "set_end", "set_start"]
        let expectedTimes: [Int64] = [11_250, 11_700, 15_410, 18_205, 22_040, 24_125]

        let metaEntry = try XCTUnwrap(entries.first(where: { $0.name == "meta.json" }))
        let meta = try XCTUnwrap(JSONSerialization.jsonObject(with: metaEntry.data) as? [String: Any])
        let metaMarkers = try XCTUnwrap(meta["markers"] as? [[String: Any]])
        XCTAssertEqual(metaMarkers.compactMap { $0["type"] as? String }, expectedTypes)
        XCTAssertEqual(metaMarkers.compactMap { ($0["at_ms"] as? NSNumber)?.int64Value }, expectedTimes)
        XCTAssertEqual(metaMarkers[1]["text"] as? String, "Form check")

        let jsonlEntry = try XCTUnwrap(entries.first(where: { $0.name == "events.jsonl" }))
        let jsonlRows = try String(decoding: jsonlEntry.data, as: UTF8.self)
            .split(separator: "\n")
            .map { line -> [String: Any] in
                try XCTUnwrap(JSONSerialization.jsonObject(with: Data(line.utf8)) as? [String: Any])
            }
        XCTAssertEqual(jsonlRows.first?["kind"] as? String, "start")
        XCTAssertEqual(jsonlRows.last?["kind"] as? String, "stop")
        let jsonlMarkers = jsonlRows.filter { ($0["kind"] as? String) == "marker" }
        XCTAssertEqual(jsonlMarkers.compactMap { $0["marker_type"] as? String }, expectedTypes)
        XCTAssertEqual(jsonlMarkers.compactMap { ($0["at_ms"] as? NSNumber)?.int64Value }, expectedTimes)

        let csvEntry = try XCTUnwrap(entries.first(where: { $0.name == "events.csv" }))
        let csvLines = String(decoding: csvEntry.data, as: UTF8.self).split(separator: "\n").map(String.init)
        XCTAssertEqual(csvLines.first, "at_ms,unix_s,kind,marker_id,marker_type,text")
        let csvMarkerCols = csvLines.dropFirst()
            .map { $0.split(separator: ",", omittingEmptySubsequences: false).map(String.init) }
            .filter { $0[2] == "marker" }
        XCTAssertEqual(csvMarkerCols.map { $0[0] }, expectedTimes.map(String.init))
        XCTAssertEqual(csvMarkerCols.map { $0[4] }, expectedTypes)
        XCTAssertEqual(csvMarkerCols[1][5], "Form check")
    }

    func testBackwardClockJumpKeepsMonotonicOrderAndPreservesMarkersOnStopAndExport() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(store.start(deviceId: "mg", now: Date(timeIntervalSince1970: 10)))

        let firstStart = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 9.5)))
        let firstEnd = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 9)))
        XCTAssertEqual(firstStart.atMs, 10_000)
        XCTAssertEqual(firstStart.markerType, "set_start")
        XCTAssertEqual(firstEnd.atMs, 10_000)
        XCTAssertEqual(firstEnd.markerType, "set_end")
        XCTAssertFalse(try XCTUnwrap(store.sessions.first).setInProgress)

        let secondStart = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 15)))
        let secondEnd = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 12)))
        XCTAssertEqual(secondStart.atMs, 15_000)
        XCTAssertEqual(secondEnd.atMs, 15_000)

        store.stop(now: Date(timeIntervalSince1970: 13))
        let stopped = try XCTUnwrap(store.sessions.first)
        XCTAssertEqual(stopped.endedAtMs, 15_000)

        let entries = store.exportEntries(for: stopped)
        let metaEntry = try XCTUnwrap(entries.first(where: { $0.name == "meta.json" }))
        let meta = try XCTUnwrap(JSONSerialization.jsonObject(with: metaEntry.data) as? [String: Any])
        let metaMarkers = try XCTUnwrap(meta["markers"] as? [[String: Any]])
        XCTAssertEqual(metaMarkers.compactMap { $0["type"] as? String },
                       ["set_start", "set_end", "set_start", "set_end"])
        XCTAssertEqual(metaMarkers.compactMap { ($0["at_ms"] as? NSNumber)?.int64Value },
                       [10_000, 10_000, 15_000, 15_000])

        let csvEntry = try XCTUnwrap(entries.first(where: { $0.name == "events.csv" }))
        let csvMarkerCols = String(decoding: csvEntry.data, as: UTF8.self)
            .split(separator: "\n").dropFirst()
            .map { $0.split(separator: ",", omittingEmptySubsequences: false).map(String.init) }
            .filter { $0[2] == "marker" }
        XCTAssertEqual(csvMarkerCols.map { $0[4] }, ["set_start", "set_end", "set_start", "set_end"])
    }

    func testEditingAndDeletingSetMarkersUpdatesActiveSetState() throws {
        let store = RawDataSessionStore(directory: try temporaryDirectory())
        let session = try XCTUnwrap(store.start(deviceId: "mg", now: Date(timeIntervalSince1970: 10)))

        let firstStart = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 11)))
        let firstStartId = try XCTUnwrap(firstStart.markerId)
        XCTAssertTrue(try XCTUnwrap(store.sessions.first).setInProgress)

        store.updateMarker(sessionId: session.id, markerId: firstStartId,
                           at: Date(timeIntervalSince1970: 11), type: "set_start", text: "Squat 100kg x 5")
        XCTAssertTrue(try XCTUnwrap(store.sessions.first).setInProgress)
        XCTAssertEqual(try XCTUnwrap(store.sessions.first).markers.first?.text, "Squat 100kg x 5")

        store.updateMarker(sessionId: session.id, markerId: firstStartId,
                           at: Date(timeIntervalSince1970: 11), type: "moment", text: "Squat 100kg x 5")
        XCTAssertFalse(try XCTUnwrap(store.sessions.first).setInProgress)

        let secondStart = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 12)))
        XCTAssertEqual(secondStart.markerType, "set_start")
        XCTAssertTrue(try XCTUnwrap(store.sessions.first).setInProgress)

        store.deleteMarker(sessionId: session.id, markerId: try XCTUnwrap(secondStart.markerId))
        XCTAssertFalse(try XCTUnwrap(store.sessions.first).setInProgress)

        let thirdStart = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 13)))
        XCTAssertEqual(thirdStart.markerType, "set_start")
        let thirdEnd = try XCTUnwrap(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 14)))
        XCTAssertEqual(thirdEnd.markerType, "set_end")
        XCTAssertFalse(try XCTUnwrap(store.sessions.first).setInProgress)

        store.deleteMarker(sessionId: session.id, markerId: try XCTUnwrap(thirdEnd.markerId))
        XCTAssertTrue(try XCTUnwrap(store.sessions.first).setInProgress)
        XCTAssertEqual(store.markSetBoundary(sessionId: session.id, now: Date(timeIntervalSince1970: 15))?.markerType,
                       "set_end")
    }
}
