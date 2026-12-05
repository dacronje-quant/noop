import XCTest
@testable import Strand

final class HealthWriteKindTests: XCTestCase {
    private func freshDefaults() -> UserDefaults {
        let suite = "HealthWriteKindTests.\(UUID().uuidString)"
        let d = UserDefaults(suiteName: suite)!
        d.removePersistentDomain(forName: suite)
        return d
    }

    func testStepsStartsOffAndIncumbentKindsStartOn() {
        let d = freshDefaults()
        for kind in HealthWriteKind.allCases {
            if kind == .steps {
                XCTAssertFalse(kind.onByDefault)
                XCTAssertFalse(kind.isOn(defaults: d))
            } else {
                XCTAssertTrue(kind.onByDefault, kind.rawValue)
                XCTAssertTrue(kind.isOn(defaults: d), kind.rawValue)
            }
        }
    }

    func testPersistedChoiceOverridesDefault() {
        let d = freshDefaults()
        HealthWriteKind.steps.set(true, defaults: d)
        XCTAssertTrue(HealthWriteKind.steps.isOn(defaults: d))
        HealthWriteKind.sleep.set(false, defaults: d)
        XCTAssertFalse(HealthWriteKind.sleep.isOn(defaults: d))
    }
}
