import XCTest
@testable import StrandAnalytics
import WhoopProtocol

/// Effort's workouts (#2438): a day never scores below a recorded workout or a detected bout, and a detected bout
/// the wearer dismissed is not one (`AnalyticsEngine.effortSpans`).
final class EffortSpansTests: XCTestCase {

    private func bout(_ start: Int, _ end: Int) -> ExerciseSession {
        ExerciseSession(start: start, end: end, avgHR: 130, peakHR: 150, strain: 10,
                        durationS: Double(end - start), zoneTimePct: [:], avgHRRPct: 55,
                        hrmax: 190, hrmaxSource: "caller", caloriesKcal: 100, caloriesKJ: 418,
                        hrCoveragePct: 100)
    }

    func testDismissedBoutsAreExcludedWhileRecordedWorkoutsStay() {
        let spans = AnalyticsEngine.effortSpans(
            workouts: [1_000 ..< 2_000],
            detected: [bout(3_000, 4_000), bout(5_000, 6_000), bout(7_000, 8_000)],
            dismissed: [3_500 ..< 3_600])
        XCTAssertEqual(spans, [1_000 ..< 2_000, 5_000 ..< 6_000, 7_000 ..< 8_000])
    }
}
