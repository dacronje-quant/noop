import SwiftUI
import StrandDesign

// MARK: - Sensor-recording indicator
//
// A 5/MG raw-data session runs for minutes to hours and outlives whichever screen started it, so "am I
// recording?" must be answerable from ANY screen, not only from inside the collector. The shell shows the
// pill while a session is active (iOS: above every tab; macOS: in the sidebar), and the collector itself
// leads with the hero card. Both read `RawDataSessionStore.shared`, the store the collector writes, so
// neither can claim a recording the export would not contain. Twin of Android `RecordingStatusPill`.

/// Elapsed time of a recording as `MM:SS`, or `H:MM:SS` from an hour on. A negative span (a clock step)
/// clamps to zero. Built by hand rather than with `String(format:)` so the digits never depend on a
/// locale or on a C varargs width. Twin of Android `formatRecordingElapsed`.
enum RecordingElapsed {
    static func format(ms: Int64) -> String {
        let total = max(ms, 0) / 1_000
        let hours = total / 3_600
        let minutes = (total % 3_600) / 60
        let seconds = total % 60
        return hours > 0
            ? "\(hours):\(twoDigits(minutes)):\(twoDigits(seconds))"
            : "\(twoDigits(minutes)):\(twoDigits(seconds))"
    }

    /// Milliseconds from `startedAtMs` to `now`, the span `format(ms:)` renders.
    static func elapsedMs(since startedAtMs: Int64, now: Date) -> Int64 {
        Int64((now.timeIntervalSince1970 * 1_000).rounded()) - startedAtMs
    }

    private static func twoDigits(_ value: Int64) -> String { value < 10 ? "0\(value)" : String(value) }
}

/// The red dot both recording surfaces share. It pulses, except when the quiet-motion gate poses the UI
/// still (system Reduce Motion, Low Power Mode, "Reduce motion in NOOP"): then it is a solid dot, and the
/// pulsing view is not built at all, so no repeating animation is left running underneath it.
struct RecordingDot: View {
    var size: CGFloat = 10
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var motion = NoopMotionState.shared

    var body: some View {
        Group {
            if motion.poseStill(reduceMotion) {
                Circle().fill(StrandPalette.recording).frame(width: size, height: size)
            } else {
                PulsingRecordingDot(size: size)
            }
        }
        .accessibilityHidden(true)
    }
}

/// The animated half of `RecordingDot`. Its own view, so swapping it out ends the repeating animation.
private struct PulsingRecordingDot: View {
    let size: CGFloat
    @State private var dimmed = false

    var body: some View {
        Circle()
            .fill(StrandPalette.recording)
            .frame(width: size, height: size)
            .opacity(dimmed ? 0.25 : 1)
            .onAppear {
                withAnimation(.easeInOut(duration: 0.8).repeatForever(autoreverses: true)) { dimmed = true }
            }
    }
}

/// The compact capsule: dot, "RECORDING", elapsed time. Tapping it opens the collector.
struct RecordingStatusPill: View {
    let startedAtMs: Int64
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    init(startedAtMs: Int64, action: @escaping () -> Void) {
        self.startedAtMs = startedAtMs
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                RecordingDot()
                Text("Recording")
                    .font(StrandFont.overline)
                    .tracking(StrandFont.overlineTracking)
                    .textCase(.uppercase)
                    .foregroundStyle(StrandPalette.textPrimary)
                TimelineView(.periodic(from: .now, by: 1)) { context in
                    Text(verbatim: RecordingElapsed.format(
                        ms: RecordingElapsed.elapsedMs(since: startedAtMs, now: context.date)))
                        .font(StrandFont.captionNumber.weight(.bold))
                        .foregroundStyle(StrandPalette.textPrimary)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 9)
            .background {
                Capsule()
                    .fill(NoopVisualStyle.surface)
                    .overlay(Capsule().fill(StrandPalette.recording.opacity(scheme == .dark ? 0.18 : 0.10)))
                    .overlay(Capsule().strokeBorder(StrandPalette.recording.opacity(0.55), lineWidth: 1))
            }
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Shell host for the pill. It observes the shared session store by itself, so a session starting or
/// stopping re-renders this view alone, never the tab or sidebar shell around it. With no active session
/// it renders nothing and takes no space.
struct RecordingStatusHost: View {
    @StateObject private var store = RawDataSessionStore.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private let onOpen: () -> Void

    init(onOpen: @escaping () -> Void) {
        self.onOpen = onOpen
    }

    var body: some View {
        VStack(spacing: 0) {
            if let active = store.active {
                RecordingStatusPill(startedAtMs: active.startedAtMs, action: onOpen)
                    .padding(.top, 4)
                    .padding(.bottom, 6)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .frame(maxWidth: .infinity)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.25), value: store.active?.id)
    }
}

/// The collector's own banner while a session records: large, red-washed, first on the screen, so the
/// state is unmistakable on the screen that controls it as well as from the shell pill.
struct RecordingHeroCard: View {
    let startedAtMs: Int64

    var body: some View {
        HStack(alignment: .center, spacing: 14) {
            RecordingDot(size: 14)
            Text("Recording")
                .font(StrandFont.title2)
                .foregroundStyle(StrandPalette.textPrimary)
            Spacer(minLength: 8)
            TimelineView(.periodic(from: .now, by: 1)) { context in
                Text(verbatim: RecordingElapsed.format(
                    ms: RecordingElapsed.elapsedMs(since: startedAtMs, now: context.date)))
                    .font(StrandFont.number(34))
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .foregroundStyle(StrandPalette.textPrimary)
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .noopPanel(tint: StrandPalette.recording)
        .accessibilityElement(children: .combine)
    }
}
