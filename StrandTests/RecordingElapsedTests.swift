import XCTest
@testable import Strand

/// Pins the elapsed-time label of the sensor-recording pill and the collector's recording banner.
///
/// Twin of Kotlin `RecordingStatusPillTest`: the same table of spans and the same expected strings, so a
/// recording that has run for the same time reads identically on both platforms.
final class RecordingElapsedTests: XCTestCase {

    private let cases: [(Int64, String)] = [
        (-5_000, "00:00"),
        (0, "00:00"),
        (999, "00:00"),
        (1_000, "00:01"),
        (59_999, "00:59"),
        (60_000, "01:00"),
        (3_599_999, "59:59"),
        (3_600_000, "1:00:00"),
        (3_661_000, "1:01:01"),
        (36_307_000, "10:05:07"),
        (90_061_000, "25:01:01"),
    ]

    func testFormatMatchesTheCrossPlatformTable() {
        for (ms, expected) in cases {
            XCTAssertEqual(RecordingElapsed.format(ms: ms), expected, "ms=\(ms)")
        }
    }

    func testElapsedMsMeasuresFromTheSessionStart() {
        let start: Int64 = 1_700_000_000_000
        let now = Date(timeIntervalSince1970: TimeInterval(start + 61_000) / 1_000)
        XCTAssertEqual(RecordingElapsed.elapsedMs(since: start, now: now), 61_000)
        XCTAssertEqual(RecordingElapsed.format(ms: RecordingElapsed.elapsedMs(since: start, now: now)), "01:01")
    }

    @MainActor
    func testRecordingRequiresFreshRealtimeSamplesFromTheOpenSession() {
        let live = LiveState()
        let received = Date(timeIntervalSince1970: 10)
        live.connected = true
        live.bonded = true
        live.rawCollectorCaptureID = "current"
        XCTAssertEqual(SensorRecordingPhase.resolve(sessionID: "current", live: live, now: received), .waiting)
        live.rawCollectorLastRealtimeSampleAt = received
        XCTAssertEqual(SensorRecordingPhase.resolve(sessionID: "other", live: live, now: received), .waiting)
        XCTAssertEqual(SensorRecordingPhase.resolve(sessionID: "current", live: live,
                                                    now: received.addingTimeInterval(4)), .recording)
        XCTAssertEqual(SensorRecordingPhase.resolve(sessionID: "current", live: live,
                                                    now: received.addingTimeInterval(4.001)), .paused)
        live.connected = false
        XCTAssertEqual(SensorRecordingPhase.resolve(sessionID: "current", live: live, now: received), .paused)
    }
}
