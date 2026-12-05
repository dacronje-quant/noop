package com.noop.ingest

import com.noop.data.AppleDaily
import com.noop.data.DailyMetric
import com.noop.data.MetricSeriesRow
import com.noop.data.SleepSession
import com.noop.data.SleepSessionUpsertPolicy
import com.noop.data.WorkoutRow

/**
 * Pure change-detection and non-destructive merge filter for Health Connect imports (`a7a8b12d`).
 *
 * Every Health Connect import re-reads its window. Comparing fresh rows against what is already stored
 * guarantees:
 * - repeated imports count ONLY rows that are new or whose imported values actually changed;
 * - a field the import did not read (`null`) never erases an existing stored value;
 * - analysis-owned columns (`strain`, `zonesJSON`, `steps`, `recovery`, `efficiency`, etc.) survive
 *   repeated imports untouched;
 * - multiple Health Connect records for the same `(deviceId, startTs, sport)` session collapse into one
 *   row deterministically (longer `endTs` wins, null fields filled from the other).
 */
object HealthConnectChangeFilter {

    fun changedAppleDaily(fresh: List<AppleDaily>, storedByDay: Map<String, AppleDaily>): List<AppleDaily> =
        fresh.mapNotNull { row ->
            val prev = storedByDay[row.day] ?: return@mapNotNull row
            val merged = prev.copy(
                steps = row.steps ?: prev.steps,
                activeKcal = row.activeKcal ?: prev.activeKcal,
                basalKcal = row.basalKcal ?: prev.basalKcal,
                vo2max = row.vo2max ?: prev.vo2max,
                avgHr = row.avgHr ?: prev.avgHr,
                walkingHr = row.walkingHr ?: prev.walkingHr,
                weightKg = row.weightKg ?: prev.weightKg,
            )
            if (merged == prev) null else merged
        }

    fun changedDailyMetrics(fresh: List<DailyMetric>, storedByDay: Map<String, DailyMetric>): List<DailyMetric> =
        fresh.mapNotNull { row ->
            val prev = storedByDay[row.day] ?: return@mapNotNull row
            val merged = prev.copy(
                totalSleepMin = row.totalSleepMin ?: prev.totalSleepMin,
                restingHr = row.restingHr ?: prev.restingHr,
                avgHrv = row.avgHrv ?: prev.avgHrv,
                spo2Pct = row.spo2Pct ?: prev.spo2Pct,
                respRateBpm = row.respRateBpm ?: prev.respRateBpm,
                exerciseCount = row.exerciseCount ?: prev.exerciseCount,
            )
            if (merged == prev) null else merged
        }

    fun changedMetricSeries(
        fresh: List<MetricSeriesRow>,
        storedByKey: Map<Pair<String, String>, Double>,
    ): List<MetricSeriesRow> =
        fresh.filter { row ->
            val prev = storedByKey[row.day to row.key]
            prev == null || prev != row.value
        }

    fun changedSleepSessions(
        fresh: List<SleepSession>,
        storedByStart: Map<Long, SleepSession>,
    ): List<SleepSession> =
        fresh.mapNotNull { read ->
            val night = storedByStart[read.startTs] ?: return@mapNotNull read
            val merged = SleepSessionUpsertPolicy.merge(night, read) ?: return@mapNotNull null
            if (merged.endTs == night.endTs && merged.stagesJSON == night.stagesJSON) return@mapNotNull null
            read.copy(
                efficiency = night.efficiency,
                restingHr = night.restingHr,
                avgHrv = night.avgHrv,
                stagingSparse = night.stagingSparse,
            )
        }

    /** Merge duplicate Health Connect records sharing `(deviceId, startTs, sport)` deterministically. */
    fun mergeWorkouts(rows: List<WorkoutRow>): List<WorkoutRow> {
        if (rows.size <= 1) return rows
        val order = ArrayList<Triple<String, Long, String>>()
        val groups = LinkedHashMap<Triple<String, Long, String>, MutableList<WorkoutRow>>()
        for (row in rows) {
            val key = Triple(row.deviceId, row.startTs, row.sport)
            val list = groups[key]
            if (list == null) {
                order.add(key)
                groups[key] = mutableListOf(row)
            } else {
                list.add(row)
            }
        }
        return order.map { key ->
            val ranked = groups[key]!!.sortedWith(
                compareByDescending<WorkoutRow> { it.endTs }
                    .thenByDescending { filledFieldCount(it) }
                    .thenBy { it.notes ?: "" },
            )
            ranked.drop(1).fold(ranked.first()) { kept, other ->
                kept.copy(
                    durationS = kept.durationS ?: other.durationS,
                    energyKcal = kept.energyKcal ?: other.energyKcal,
                    avgHr = kept.avgHr ?: other.avgHr,
                    maxHr = kept.maxHr ?: other.maxHr,
                    distanceM = kept.distanceM ?: other.distanceM,
                    notes = kept.notes ?: other.notes,
                    routePolyline = kept.routePolyline ?: other.routePolyline,
                )
            }
        }
    }

    fun changedWorkouts(
        fresh: List<WorkoutRow>,
        storedByKey: Map<Pair<Long, String>, WorkoutRow>,
    ): List<WorkoutRow> =
        mergeWorkouts(fresh).mapNotNull { row ->
            val prev = storedByKey[row.startTs to row.sport] ?: return@mapNotNull row
            val merged = prev.copy(
                endTs = row.endTs,
                source = row.source,
                durationS = row.durationS ?: prev.durationS,
                energyKcal = row.energyKcal ?: prev.energyKcal,
                avgHr = row.avgHr ?: prev.avgHr,
                maxHr = row.maxHr ?: prev.maxHr,
                distanceM = row.distanceM ?: prev.distanceM,
                notes = row.notes ?: prev.notes,
                routePolyline = row.routePolyline ?: prev.routePolyline,
            )
            if (merged == prev) null else merged
        }

    private fun filledFieldCount(row: WorkoutRow): Int =
        listOf(row.durationS, row.energyKcal, row.avgHr, row.maxHr, row.distanceM, row.notes, row.routePolyline)
            .count { it != null }
}
