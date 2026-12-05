import Foundation
import StrandAnalytics
import WhoopStore

/// Builds five-minute strap-step export slots per local calendar day for Apple Health write-back.
///
/// Mirrors the Android `StrapStepExport` twin:
/// - uses `StepsCounter.slots` so the exported slots sum to the day's own scaled total;
/// - excludes sessions without footfalls (swims, rides, rows — `WorkoutCatalog.isNoFootfall`) so Apple
///   Health never receives more steps than NOOP's own daily count;
/// - holds back the currently open five-minute slot (`startTs + slotSeconds > nowTs`);
/// - tracks a per-day witness so unchanged days are skipped without rewriting.
enum StrapStepExport {
    static let slotSeconds = 300

    struct Day: Equatable, Sendable {
        let day: String
        let startTs: Int
        let endTs: Int
        let slots: [StepsCounter.Slot]
        let witness: String
    }

    static func changedDays(
        store: WhoopStore,
        deviceId: String,
        ticksPerStep: Double,
        fromTs: Int,
        nowTs: Int,
        written: [String: String],
        calendar: Calendar = .current
    ) async throws -> [Day] {
        // Leave out swims, rides and rows just as daily step scoring does (`WorkoutCatalog.isNoFootfall`).
        var workoutRows = (try? await store.workouts(deviceId: deviceId, from: max(0, fromTs - 2 * 86_400),
                                                     to: nowTs, limit: 2_000)) ?? []
        workoutRows += (try? await store.workouts(deviceId: "apple-health", from: max(0, fromTs - 2 * 86_400),
                                                  to: nowTs, limit: 2_000)) ?? []
        let noFootfall: [Range<Int>] = workoutRows
            .filter { $0.endTs > $0.startTs && WorkoutCatalog.isNoFootfall($0.sport) }
            .map { $0.startTs..<$0.endTs }
            .sorted { $0.lowerBound < $1.lowerBound }

        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.timeZone = calendar.timeZone
        fmt.dateFormat = "yyyy-MM-dd"

        var changed: [Day] = []
        var cursor = calendar.startOfDay(for: Date(timeIntervalSince1970: TimeInterval(fromTs)))
        while Int(cursor.timeIntervalSince1970) <= nowTs {
            guard let nextDay = calendar.date(byAdding: .day, value: 1, to: cursor) else { break }
            let lo = Int(cursor.timeIntervalSince1970)
            let hi = Int(nextDay.timeIntervalSince1970)
            let day = fmt.string(from: cursor)
            let samples = try await store.stepSamples(deviceId: deviceId, from: lo, to: hi - 1, limit: 200_000)
            let excluded = noFootfall.filter { $0.lowerBound < hi && lo < $0.upperBound }
            let counted = StepsCounter.slots(samples, ticksPerStep: ticksPerStep,
                                             slotSeconds: slotSeconds, excluding: excluded)
            let slots = counted.filter { $0.startTs + slotSeconds <= nowTs }
            // Hold back the witness when an open slot is still owed, so the next pass writes it.
            let hasOpenSlot = slots.count < counted.count
            let sampleSig = "\(samples.count):\(samples.first?.ts ?? 0):\(samples.last?.ts ?? 0):\(samples.last?.counter ?? 0)"
            let exclSig = excluded.map { "|n\($0.lowerBound)-\($0.upperBound)" }.joined()
            let witness = hasOpenSlot
                ? "open|\(lo)|\(deviceId)|\(sampleSig)|\(ticksPerStep)\(exclSig)"
                : "\(lo)|\(deviceId)|\(sampleSig)|\(ticksPerStep)\(exclSig)"
            if written[day] != witness {
                changed.append(Day(day: day, startTs: lo, endTs: hi, slots: slots, witness: witness))
            }
            cursor = nextDay
        }
        return changed
    }
}
