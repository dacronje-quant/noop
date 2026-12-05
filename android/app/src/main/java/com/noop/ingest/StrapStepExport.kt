package com.noop.ingest

import com.noop.analytics.StepsCounter
import com.noop.analytics.WorkoutSport
import com.noop.data.StepSample
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import java.time.Instant
import java.time.ZoneId

/**
 * Builds five-minute strap-step export slots per local calendar day for Health Connect writeback.
 *
 * Byte-for-byte twin of Swift `StrapStepExport`:
 * - uses [StepsCounter.slots] so exported slots sum to the day's own scaled total;
 * - excludes sessions without footfalls (swims, rides, rows — [WorkoutSport.isNoFootfall]);
 * - holds back the currently open five-minute slot (`startTs + SLOT_SECONDS > nowTs`);
 * - computes a per-day witness so unchanged days are skipped without rewriting.
 */
object StrapStepExport {
    const val SLOT_SECONDS = 300L

    data class Day(
        val day: String,
        val startTs: Long,
        val endTs: Long,
        val slots: List<StepsCounter.Slot>,
        val witness: String,
    )

    /** Pure per-day slot & witness planner, unit-testable without Room. */
    fun planDay(
        day: String,
        startTs: Long,
        endTs: Long,
        deviceId: String,
        samples: List<StepSample>,
        noFootfallSpans: List<Pair<Long, Long>>,
        ticksPerStep: Double,
        nowTs: Long,
    ): Day {
        val excluded = noFootfallSpans.filter { it.first < endTs && startTs < it.second }
        val counted = StepsCounter.slots(samples, ticksPerStep, SLOT_SECONDS, excluded)
        val closedSlots = counted.filter { it.startTs + SLOT_SECONDS <= nowTs }
        val hasOpenSlot = closedSlots.size < counted.size
        val sampleSig = "${samples.size}:${samples.firstOrNull()?.ts ?: 0L}:${samples.lastOrNull()?.ts ?: 0L}:${samples.lastOrNull()?.counter ?: 0}"
        val exclSig = excluded.joinToString("") { "|n${it.first}-${it.second}" }
        val baseWitness = "$startTs|$deviceId|$sampleSig|$ticksPerStep$exclSig"
        val witness = if (hasOpenSlot) "open|$baseWitness" else baseWitness
        return Day(day, startTs, endTs, closedSlots, witness)
    }

    /** Extract sorted half-open `[startTs, endTs)` spans for no-footfall workouts. */
    fun noFootfallSpans(workouts: List<WorkoutRow>): List<Pair<Long, Long>> =
        workouts.asSequence()
            .filter { it.endTs > it.startTs && WorkoutSport.isNoFootfall(it.sport) }
            .map { it.startTs to it.endTs }
            .sortedBy { it.first }
            .toList()

    suspend fun changedDays(
        repo: WhoopRepository,
        deviceId: String,
        ticksPerStep: Double,
        fromTs: Long,
        nowTs: Long,
        written: Map<String, String>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Day> {
        val workoutFrom = (fromTs - 2L * 86_400L).coerceAtLeast(0L)
        val workouts = repo.workouts(deviceId, workoutFrom, nowTs) +
            repo.workouts("apple-health", workoutFrom, nowTs) +
            repo.workouts("health-connect", workoutFrom, nowTs)
        val noFootfall = noFootfallSpans(workouts)

        val changed = ArrayList<Day>()
        var date = Instant.ofEpochSecond(fromTs).atZone(zone).toLocalDate()
        while (true) {
            val lo = date.atStartOfDay(zone).toEpochSecond()
            if (lo > nowTs) break
            val nextDate = date.plusDays(1)
            val hi = nextDate.atStartOfDay(zone).toEpochSecond()
            val dayStr = date.toString()
            val samples = repo.stepSamples(deviceId, lo, hi - 1L, 200_000)
            val planned = planDay(dayStr, lo, hi, deviceId, samples, noFootfall, ticksPerStep, nowTs)
            if (written[dayStr] != planned.witness) {
                changed.add(planned)
            }
            date = nextDate
        }
        return changed
    }
}
