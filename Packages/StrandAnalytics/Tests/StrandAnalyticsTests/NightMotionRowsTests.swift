import XCTest
@testable import StrandAnalytics
import WhoopProtocol

/// The gate that decides whether a day's night can be staged from motion at all (#2890).
final class NightMotionRowsTests: XCTestCase {

    private let dayStart = 1_763_337_600

    private func grav(_ offsets: [Int]) -> [GravitySample] {
        offsets.map { GravitySample(ts: dayStart + $0, x: 0, y: 0, z: 1) }
    }

    func testMotionFromBeforeTheNightDoesNotCount() {
        let staleLookback = grav([-30 * 3_600, -26 * 3_600, -20 * 3_600, -13 * 3_600])
        XCTAssertEqual(SleepStager.nightMotionRows(staleLookback, dayStart: dayStart), 0)
    }

    func testMotionInTheNightCounts() {
        let night = grav([-2 * 3_600, -3_600, 0, 3_600, 3 * 3_600, 6 * 3_600])
        XCTAssertEqual(SleepStager.nightMotionRows(night, dayStart: dayStart), 6)
    }

    func testTheSpanIsNoonToNoon() {
        XCTAssertEqual(SleepStager.nightMotionRows(grav([-12 * 3_600, 12 * 3_600]), dayStart: dayStart), 2)
        XCTAssertEqual(SleepStager.nightMotionRows(grav([-12 * 3_600 - 1, 12 * 3_600 + 1]), dayStart: dayStart), 0)
    }

    func testNoMotionAtAllIsZero() {
        XCTAssertEqual(SleepStager.nightMotionRows([], dayStart: dayStart), 0)
    }

    func testTheRowsNeedNotBeSorted() {
        let shuffled = grav([6 * 3_600, -30 * 3_600, 0, -2 * 3_600, 20 * 3_600])
        XCTAssertEqual(SleepStager.nightMotionRows(shuffled, dayStart: dayStart), 3)
    }
}
