import XCTest
import Foundation
@testable import StrandAnalytics
import WhoopProtocol
// DailyMetric (read via DayResult.daily below) lives in WhoopStore; AnalyticsEngineTests imports it for
// the same reason. Harmless if the transitive visibility would have sufficed — and this file already
// cost one CI round by assuming a type's module was reachable without saying so.
import WhoopStore

/// #1545: the Effort recipe has to reach the score, and reach the WORKOUTS INSIDE the day by the same
/// route.
///
/// The denominator work landed the arithmetic; this pins the plumbing. Threading a parameter through a
/// dozen call sites is exactly the kind of change that compiles perfectly while quietly dropping the
/// value somewhere in the middle, and the symptom would be invisible — a score that is merely *wrong*,
/// not missing.
///
/// Byte-parity twin of Kotlin `EffortMethodThreadingTest`.
final class EffortMethodThreadingTests: XCTestCase {

    private let day = "2026-08-23"

    /// A flat hour just UNDER Edwards' 50% HRR floor: it earns nothing there, real credit under Banister.
    private func subThresholdHour() -> [HRSample] {
        let bpm = Int((60.0 + (190.0 - 60.0) * 0.45).rounded())
        return (0 ..< 3600).map { HRSample(ts: $0, bpm: bpm) }
    }

    private func profile() -> UserProfile { UserProfile(age: 30, sex: "male") }

    private func score(_ method: StrainScorer.Method) -> Double? {
        AnalyticsEngine.analyzeDay(day: day, hr: subThresholdHour(), dayHr: subThresholdHour(),
                                   profile: profile(), maxHROverride: 190.0,
                                   effortMethod: method).strain
    }

    /// The default must not move. Every caller that says nothing about a method still gets Edwards, and
    /// an hour below the floor still scores nothing — that is what shipped, and this change is supposed
    /// to add a choice, not alter one.
    func testTheDefaultIsStillEdwardsAndStillScoresTheFlooredHourAtZero() {
        let implicit = AnalyticsEngine.analyzeDay(day: day, hr: subThresholdHour(),
                                                  dayHr: subThresholdHour(),
                                                  profile: profile(), maxHROverride: 190.0).strain
        XCTAssertEqual(implicit ?? -2.0, score(.edwards) ?? -1.0, accuracy: 1e-12)
        XCTAssertEqual(implicit ?? -1.0, 0.0, accuracy: 1e-9)
    }

    /// #2438 step 1 retired the Edwards/Banister split for Effort: both method values now route through the
    /// one WHOOP-fitted Effort curve, so an hour below the day's 50 % HRR floor scores zero either way.
    func testBothMethodsUseTheUnifiedEffortCurveOnDays() {
        let edwards = score(.edwards)
        let banister = score(.banister)
        XCTAssertNotNil(edwards)
        XCTAssertNotNil(banister)
        XCTAssertEqual(banister!, edwards!, accuracy: 1e-12)
        XCTAssertEqual(banister!, 0.0, accuracy: 1e-9)
    }

    /// Detected bouts also use the one unified Effort curve regardless of `effortMethod`, and count
    /// low-intensity work inside the bout (`.counted`).
    func testBothMethodsUseTheUnifiedEffortCurveOnDetectedBouts() {
        let hr = subThresholdHour()
        let grav = (0 ..< 3600).map { GravitySample(ts: $0, x: 0.9, y: 0.1, z: 0.1) }
        let edwards = WorkoutDetector.detect(hr: hr, gravity: grav, restingHR: 60, maxHR: 190,
                                             age: 30, profile: profile(), effortMethod: .edwards)
        let banister = WorkoutDetector.detect(hr: hr, gravity: grav, restingHR: 60, maxHR: 190,
                                              age: 30, profile: profile(), effortMethod: .banister)

        XCTAssertEqual(edwards.count, banister.count, "the method must not change which bouts are detected")
        for (e, b) in zip(edwards, banister) {
            XCTAssertEqual(e.start, b.start)
            XCTAssertEqual(e.strain ?? -1, b.strain ?? -2, accuracy: 1e-12)
        }
    }

    /// A method change must not disturb anything else the day computes.
    func testOnlyEffortMoves() {
        let e = AnalyticsEngine.analyzeDay(day: day, hr: subThresholdHour(), dayHr: subThresholdHour(),
                                           profile: profile(), maxHROverride: 190.0,
                                           effortMethod: .edwards)
        let b = AnalyticsEngine.analyzeDay(day: day, hr: subThresholdHour(), dayHr: subThresholdHour(),
                                           profile: profile(), maxHROverride: 190.0,
                                           effortMethod: .banister)
        XCTAssertEqual(e.daily.restingHr, b.daily.restingHr)
        XCTAssertEqual(e.daily.avgHrv, b.daily.avgHrv)
        XCTAssertEqual(e.sleepSessions.count, b.sleepSessions.count)
        XCTAssertEqual(e.recovery, b.recovery)
    }
}
