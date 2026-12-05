import XCTest
@testable import Strand

final class HealthConnectionPolicyTests: XCTestCase {
    func testResumesWhenWriteGrantedOrAskedAndDecided() {
        XCTAssertTrue(HealthConnectionPolicy.resumes(anyWriteGranted: true, everyWriteUndecided: false, askedBefore: false))
        XCTAssertTrue(HealthConnectionPolicy.resumes(anyWriteGranted: false, everyWriteUndecided: false, askedBefore: true))
        // All writes still undecided means no sheet was ever answered.
        XCTAssertFalse(HealthConnectionPolicy.resumes(anyWriteGranted: false, everyWriteUndecided: true, askedBefore: true))
        XCTAssertFalse(HealthConnectionPolicy.resumes(anyWriteGranted: false, everyWriteUndecided: false, askedBefore: false))
    }

    func testRequestConnectsOnlyWhenSheetWasAnswered() {
        XCTAssertTrue(HealthConnectionPolicy.requestConnects(everyWriteUndecided: false))
        XCTAssertFalse(HealthConnectionPolicy.requestConnects(everyWriteUndecided: true))
    }

    func testAsksAgainRespectsForegroundAndOncePerLaunch() {
        XCTAssertFalse(HealthConnectionPolicy.asksAgain(inForeground: false, typeListChanged: true, healthReportsUndecided: true, askedThisLaunch: false))
        XCTAssertTrue(HealthConnectionPolicy.asksAgain(inForeground: true, typeListChanged: true, healthReportsUndecided: false, askedThisLaunch: true))
        XCTAssertTrue(HealthConnectionPolicy.asksAgain(inForeground: true, typeListChanged: false, healthReportsUndecided: true, askedThisLaunch: false))
        XCTAssertFalse(HealthConnectionPolicy.asksAgain(inForeground: true, typeListChanged: false, healthReportsUndecided: true, askedThisLaunch: true))
    }

    func testSetupOffersConnectOnlyWhenEntitledAndAvailable() {
        XCTAssertTrue(HealthConnectionPolicy.setupOffersConnect(available: true, hasEntitlement: true))
        XCTAssertFalse(HealthConnectionPolicy.setupOffersConnect(available: false, hasEntitlement: true))
        XCTAssertFalse(HealthConnectionPolicy.setupOffersConnect(available: true, hasEntitlement: false))
    }
}
