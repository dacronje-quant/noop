import Foundation

/// The kinds of data NOOP writes to Apple Health (mirrored on Android by `HealthWriteKind`).
///
/// Each kind has its own switch. What NOOP wrote before stays on by default; `steps` starts OFF and
/// asks for its permission only when switched on, because a wrist strap only estimates steps.
enum HealthWriteKind: String, CaseIterable, Identifiable, Sendable {
    case sleep
    case heartRate
    case vitals
    case workouts
    case weight
    case steps

    var id: String { rawValue }

    /// Whether an untouched switch starts on. Every incumbent kind stays on; steps start off.
    var onByDefault: Bool { self != .steps }

    /// UserDefaults key for this kind's switch.
    var defaultsKey: String { "health.write.\(rawValue)" }

    /// Whether this kind is currently enabled for write-back.
    func isOn(defaults: UserDefaults = .standard) -> Bool {
        guard defaults.object(forKey: defaultsKey) != nil else { return onByDefault }
        return defaults.bool(forKey: defaultsKey)
    }

    /// Persist the wearer's choice for this kind.
    func set(_ on: Bool, defaults: UserDefaults = .standard) {
        defaults.set(on, forKey: defaultsKey)
    }
}
