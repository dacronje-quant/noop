#if os(iOS)
import SwiftUI
import StrandDesign

/// Per-data-type write switches for Apple Health (`HealthWriteKind`).
///
/// Incumbent kinds start on; strap steps start off and ask for their share permission only when
/// switched on, with a clear note that a wrist strap only estimates steps.
struct AppleHealthWriteSwitches: View {
    @EnvironmentObject private var health: HealthKitBridge

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Divider().overlay(StrandPalette.hairline)
            Text("Write to Apple Health")
                .font(StrandFont.subhead.weight(.semibold))
                .foregroundStyle(StrandPalette.textPrimary)
            ForEach(HealthWriteKind.allCases) { kind in
                VStack(alignment: .leading, spacing: 4) {
                    Toggle(isOn: Binding(
                        get: { kind.isOn() },
                        set: { on in Task { await health.setWriteKind(kind, on: on) } }
                    )) {
                        Text(title(for: kind))
                            .font(StrandFont.subhead)
                            .foregroundStyle(StrandPalette.textPrimary)
                    }
                    .tint(StrandPalette.metricCyan)
                    if let note = note(for: kind) {
                        Text(note)
                            .font(StrandFont.footnote)
                            .foregroundStyle(StrandPalette.textTertiary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            Text("Switching something off stops new entries. What is already in Apple Health stays there.")
                .font(StrandFont.footnote)
                .foregroundStyle(StrandPalette.textTertiary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func title(for kind: HealthWriteKind) -> String {
        switch kind {
        case .sleep:     return String(localized: "Sleep")
        case .heartRate: return String(localized: "Heart rate")
        case .vitals:    return String(localized: "Night values")
        case .workouts:  return String(localized: "Workouts")
        case .weight:    return String(localized: "Weight")
        case .steps:     return String(localized: "Steps")
        }
    }

    private func note(for kind: HealthWriteKind) -> String? {
        switch kind {
        case .vitals:
            return String(localized: "Resting heart rate, heart rate variability, blood oxygen and breathing rate")
        case .steps:
            return String(localized: "The strap only estimates steps from how your wrist moves, and the number is usually well off. WHOOP 5.0 and MG count them. A WHOOP 4.0 has no step counter, so nothing is written. We do not recommend this, least of all when your iPhone or Apple Watch already counts your steps.")
        case .sleep, .heartRate, .workouts, .weight:
            return nil
        }
    }
}
#endif
