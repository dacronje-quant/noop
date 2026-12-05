import Foundation
import WhoopProtocol

/// Wrap-aware step derivation from the strap's cumulative `step_motion_counter@57`, shared by the daily
/// total (`AnalyticsEngine.analyzeDay`) and any windowed total (a manual workout's `[start, end]`, #398).
///
/// `step_motion_counter@57` is a CUMULATIVE u16 motion counter: it climbs for both locomotion and some
/// non-step wrist motion, and wraps at 65536. On classed WHOOP 5/MG records, the increment ending at each
/// sample is counted only when the strap labels that sample walk (1) or run (2); still (0) and unknown are
/// rejected. A wholly unclassed legacy window retains the old counter-only estimate so pre-migration history
/// remains readable. The caller applies its per-user `stepTicksPerStep` calibration afterwards. The result is
/// still an estimate, not cloud/clinical parity.
///
/// Kept byte-for-byte in lockstep with the Kotlin twin `StepsCounter.stepsInWindow`.
public enum StepsCounter {
    private static let locomotionActivityClasses: Set<Int> = [1, 2]

    static func hasActivityClasses(_ samples: [StepSample]) -> Bool {
        samples.contains { $0.activityClass != nil }
    }

    /// Kotlin twin: `StepsCounter.shouldCountDelta`.
    static func shouldCountDelta(activityClass: Int?, hasActivityClasses: Bool) -> Bool {
        !hasActivityClasses || activityClass.map(locomotionActivityClasses.contains) == true
    }

    /// Absolute reboot/wrap guard, independent from the per-second plausibility gate below.
    public static let maxStepDelta = 512
    public static let maxTicksPerSecond = 4

    /// Kotlin twin: `StepsCounter.isPlausibleDelta`.
    static func isPlausibleDelta(previousTs: Int, currentTs: Int, delta: Int) -> Bool {
        guard delta >= 1, delta < maxStepDelta else { return false }
        let elapsed = currentTs - previousTs
        guard elapsed > 0 else { return false }
        let rateAllowance = elapsed >= maxStepDelta / maxTicksPerSecond
            ? maxStepDelta - 1
            : elapsed * maxTicksPerSecond
        return delta <= rateAllowance
    }

    /// Whether `ts` lies in one of `windows`: the `[start, end)` of sessions without footfalls (a swim, a ride),
    /// whose arm strokes and pedalling the counter takes for steps. An increment is judged by the later sample,
    /// as the activity class is.
    public static func isExcluded(_ ts: Int, by windows: [Range<Int>]) -> Bool {
        windows.contains { $0.contains(ts) }
    }

    /// The steps counted inside one fixed slot of a day, for an export that carries when a wearer walked.
    public struct Slot: Equatable, Sendable {
        public let startTs: Int
        public let steps: Int
        public init(startTs: Int, steps: Int) {
            self.startTs = startTs
            self.steps = steps
        }
    }

    /// One day's steps cut into slots of `slotSeconds`, slots without steps left out. `samples` is the day's
    /// stream of one strap. Ticks land in the slot of the sample they were read at, and each slot takes the
    /// rise of the rounded running total, so the slots always add up to the day's own figure
    /// (`AnalyticsEngine.analyzeDay`) whatever `ticksPerStep` is.
    public static func slots(_ samples: [StepSample], ticksPerStep: Double, slotSeconds: Int,
                             excluding windows: [Range<Int>] = []) -> [Slot] {
        guard slotSeconds > 0 else { return [] }
        let scale = max(ticksPerStep, 0.5)
        var slots: [Slot] = []
        var current = 0, inCurrent = 0, ticks = 0, counted = 0
        forEachCountedDelta(samples.sorted { $0.ts < $1.ts }, excluding: windows) { ts, delta in
            let slot = ts / slotSeconds * slotSeconds
            if slot != current {
                if inCurrent > 0 { slots.append(Slot(startTs: current, steps: inCurrent)) }
                current = slot
                inCurrent = 0
            }
            ticks += delta
            let total = Int((Double(ticks) / scale).rounded())
            inCurrent += total - counted
            counted = total
        }
        if inCurrent > 0 { slots.append(Slot(startTs: current, steps: inCurrent)) }
        return slots
    }

    /// Raw wrap-aware locomotion-tick total across `samples`. When any sample carries `activityClass`, each
    /// positive increment is attributed to the later sample and retained only for walk/run. When the whole
    /// window is legacy-unclassed, all valid increments retain the historical counter-only fallback. Sorts
    /// by `ts` internally and returns `nil` for fewer than two samples or no retained movement.
    public static func stepsInWindow(_ samples: [StepSample]) -> Int? {
        stepsInWindowExcluding(samples, excluding: [])
    }

    /// Windowed total excluding increments inside sessions without footfalls (`[start, end)`).
    /// Kotlin twin: `StepsCounter.stepsInWindowExcluding`.
    public static func stepsInWindowExcluding(_ samples: [StepSample], excluding windows: [Range<Int>]) -> Int? {
        let sorted = samples.sorted { $0.ts < $1.ts }
        if sorted.count < 2 { return nil }
        var total = 0
        forEachCountedDelta(sorted, excluding: windows) { total += $1 }
        return total > 0 ? total : nil
    }

    /// Every increment that counts as steps, in time order. Kotlin twin: `StepsCounter.forEachCountedDelta`.
    private static func forEachCountedDelta(_ sorted: [StepSample], excluding windows: [Range<Int>],
                                            _ body: (_ ts: Int, _ delta: Int) -> Void) {
        guard sorted.count >= 2 else { return }
        let hasActivityClasses = hasActivityClasses(sorted)
        for i in 1..<sorted.count {
            let delta = (sorted[i].counter - sorted[i - 1].counter) & 0xFFFF  // wrap-aware u16 increment
            guard shouldCountDelta(activityClass: sorted[i].activityClass, hasActivityClasses: hasActivityClasses),
                  !isExcluded(sorted[i].ts, by: windows),
                  isPlausibleDelta(previousTs: sorted[i - 1].ts, currentTs: sorted[i].ts, delta: delta)
            else { continue }
            body(sorted[i].ts, delta)
        }
    }
}
