import XCTest
@testable import StrandAnalytics

/// #2438 step 0: `MaxHeartRate` resolves the wearer's maximum in one place:
/// manual setting > measured workout level (two days in 90, plausibility-capped, age-decayed) > Gellish > default.
final class MaxHeartRateTests: XCTestCase {

    func testGellishFormulaRoundsToWholeBpm() {
        XCTAssertEqual(MaxHeartRate.gellish(age: 30), 186)   // 192 - 6.3 = 185.7 -> 186
        XCTAssertEqual(MaxHeartRate.gellish(age: 40), 181)   // 192 - 11.2 = 180.8 -> 181
        XCTAssertEqual(MaxHeartRate.gellish(age: 41), 180)   // 192 - 11.767 = 180.233 -> 180
        XCTAssertNil(MaxHeartRate.gellish(age: 0))
        XCTAssertNil(MaxHeartRate.gellish(age: -5))
    }

    func testResolvePrecedenceOrder() {
        // Override always wins, even below formula or without age.
        let ov = MaxHeartRate.resolve(override: 175.4, age: 30, measured: 195)
        XCTAssertEqual(ov, MaxHeartRate.Resolved(bpm: 175, source: .override))
        XCTAssertEqual(ov.wholeBpm, 175)

        // Measured wins over Gellish when >= formula.
        let m = MaxHeartRate.resolve(override: nil, age: 30, measured: 193)
        XCTAssertEqual(m, MaxHeartRate.Resolved(bpm: 193, source: .measured))

        // Measured below Gellish falls back to Gellish.
        let below = MaxHeartRate.resolve(override: nil, age: 30, measured: 170)
        XCTAssertEqual(below, MaxHeartRate.Resolved(bpm: 186, source: .gellish))

        // No override, no measured, no age -> default.
        let def = MaxHeartRate.resolve(override: nil, age: 0)
        XCTAssertEqual(def, MaxHeartRate.Resolved(bpm: nil, source: .default))
        XCTAssertEqual(def.wholeBpm, StrainScorer.defaultMaxHR())
    }

    func testLevelStoredRoundTrip() {
        let level = MaxHeartRate.Level(bpm: 191.4, confirmedOn: "2026-10-20")
        XCTAssertEqual(level.stored, "191|2026-10-20")
        let decoded = MaxHeartRate.Level(stored: level.stored)
        XCTAssertEqual(decoded, MaxHeartRate.Level(bpm: 191, confirmedOn: "2026-10-20"))
        XCTAssertNil(MaxHeartRate.Level(stored: nil))
        XCTAssertNil(MaxHeartRate.Level(stored: "bad"))
        XCTAssertNil(MaxHeartRate.Level(stored: "0|2026-10-20"))
    }

    func testMeasuredLevelsRequiresTwoConfirmingDaysAndCapsArtefacts() {
        // Age 30 -> Gellish 186, artefact cap 211.
        let peaks: [String: Double] = [
            "2026-09-01": 195,
            "2026-09-05": 230, // artefact (> 186 + 25 = 211), ignored
            "2026-09-10": 192,
        ]
        let levels = MaxHeartRate.measuredLevels(
            days: ["2026-09-01", "2026-09-06", "2026-09-10", "2026-09-11"],
            peaks: peaks, age: 30)
        XCTAssertNil(levels["2026-09-01"], "a day reads only peaks before it")
        XCTAssertNil(levels["2026-09-06"], "only one plausible peak so far; artefact ignored")
        XCTAssertNil(levels["2026-09-10"], "2026-09-10's own peak is not visible on 2026-09-10")
        let confirmed = levels["2026-09-11"]
        XCTAssertNotNil(confirmed)
        XCTAssertEqual(confirmed?.confirmedOn, "2026-09-10")
        XCTAssertEqual(confirmed?.bpm ?? 0, 192.0, accuracy: 0.01)
    }
}
