import Foundation

/// Whether Apple Health may be called connected, and whether the wearer has to be asked.
///
/// HealthKit never says which reads were allowed, so "connected" used to mean that NOOP had asked once without
/// an error. That also held after a request nobody saw, and the app then said it was connected, read nothing and
/// never asked again. The share status settles it: the permission sheet decides every type at once, so types
/// that are all still undecided mean no decision was ever made.
enum HealthConnectionPolicy {
    /// A launch may resume the connection.
    static func resumes(anyWriteGranted: Bool, everyWriteUndecided: Bool, askedBefore: Bool) -> Bool {
        anyWriteGranted || (askedBefore && !everyWriteUndecided)
    }

    /// A request that came back without an error connected Apple Health.
    static func requestConnects(everyWriteUndecided: Bool) -> Bool { !everyWriteUndecided }

    /// The wearer is asked again, only where a sheet can be shown. A changed list of types always asks. Types
    /// HealthKit reports as undecided ask once a launch, so a sheet put away unanswered does not come back with
    /// every refresh.
    static func asksAgain(inForeground: Bool, typeListChanged: Bool, healthReportsUndecided: Bool,
                          askedThisLaunch: Bool) -> Bool {
        inForeground && (typeListChanged || (healthReportsUndecided && !askedThisLaunch))
    }

    /// Setup offers to connect Apple Health only where the build can actually reach it.
    static func setupOffersConnect(available: Bool, hasEntitlement: Bool) -> Bool {
        available && hasEntitlement
    }
}
