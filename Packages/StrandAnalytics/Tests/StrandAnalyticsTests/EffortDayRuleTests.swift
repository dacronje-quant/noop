import XCTest
import WhoopProtocol
@testable import StrandAnalytics

/// The day rule (#2438) and five-minute workout session gate (DX23876/noop#80, ed4a6bb8).
final class EffortDayRuleTests: XCTestCase {

    private let resting = 60.0
    private let maximum = 160.0
    private let t0 = 1_790_000_000

    private func series(_ blocks: [(minutes: Int, pctHRR: Int)]) -> [HRSample] {
        var out: [HRSample] = []
        var ts = t0
        for block in blocks {
            for _ in 0 ..< block.minutes * 60 {
                out.append(HRSample(ts: ts, bpm: 60 + block.pctHRR))
                ts += 1
            }
        }
        return out
    }

    private func effort(_ hr: [HRSample], _ low: StrainScorer.LowIntensity) throws -> Double {
        try XCTUnwrap(StrainScorer.strain(hr, maxHR: maximum, restingHR: resting, lowIntensity: low))
    }

    private func minutes(_ from: Int, _ to: Int) -> Range<Int> { (t0 + from * 60) ..< (t0 + to * 60) }

    func testTwoWalksMakeADayAsStrongAsOneOfThem() throws {
        let day = series([(30, 35), (60, 5), (30, 35)])
        let walks = [minutes(0, 30), minutes(90, 120)]
        let oneWalk = try effort(series([(30, 35)]), .counted)
        let bothWalks = try effort(series([(60, 35)]), .counted)
        XCTAssertEqual(try effort(day, .day(workouts: walks)), oneWalk, accuracy: 1e-9)
        XCTAssertLessThan(oneWalk, bothWalks)
    }

    func testLowIntensityInsideAWorkoutDoesNotAddToTheDay() throws {
        let day = series([(600, 25)])
        XCTAssertEqual(try effort(day, .day(workouts: [])), 0)
        let firstHour = try effort(series([(60, 25)]), .counted)
        XCTAssertEqual(try effort(day, .day(workouts: [minutes(0, 60)])), firstHour, accuracy: 1e-9)
    }

    func testTimeAboveZoneOneCountsOutsideWorkouts() throws {
        let tempo = series([(60, 75)])
        XCTAssertEqual(try effort(tempo, .day(workouts: [])), try effort(tempo, .counted), accuracy: 1e-9)
    }

    func testTheFloorNeverLowersADay() throws {
        let day = series([(20, 40), (120, 70)])
        let walk = [minutes(0, 20)]
        let dayAlone = try effort(day, .day(workouts: []))
        XCTAssertGreaterThan(dayAlone, try effort(series([(20, 40)]), .counted))
        XCTAssertEqual(try effort(day, .day(workouts: walk)), dayAlone, accuracy: 1e-9)
    }

    func testAWorkoutOutsideTheSeriesFloorsNothing() throws {
        let day = series([(60, 25)])
        XCTAssertEqual(try effort(day, .day(workouts: [minutes(600, 660)])), 0)
    }

    /// DX23876/noop#80: a workout scores from five minutes of HR; a day still asks for ten.
    func testWorkoutScoresFromFiveMinutesWhileDayStillAsksForTen() {
        let five = series([(5, 60)])
        let four = series([(4, 60)])
        XCTAssertNil(StrainScorer.strain(four, maxHR: maximum, restingHR: resting, lowIntensity: .counted))
        XCTAssertNotNil(StrainScorer.strain(five, maxHR: maximum, restingHR: resting, lowIntensity: .counted))
        XCTAssertNil(StrainScorer.strain(five, maxHR: maximum, restingHR: resting))
    }

    /// ed4a6bb8: strays across a long session are no trace, whatever the session gate allows a short one.
    func testTenStraysAcrossAnHourScoreNothing() {
        let strays = (0..<10).map { HRSample(ts: t0 + $0 * 360, bpm: 140) }
        XCTAssertNil(StrainScorer.strain(strays, maxHR: 190, restingHR: 60, lowIntensity: .counted))
    }
}
