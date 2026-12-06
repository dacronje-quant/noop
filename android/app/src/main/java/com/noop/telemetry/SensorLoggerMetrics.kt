package com.noop.telemetry

import com.noop.protocol.Whoop5RawImu
import kotlin.math.sqrt

/** Summary statistics computed from one 100 Hz 6-axis IMU second (600 columnar int16 samples). */
data class LiveImuSummary(
    val accelMagMeanG: Double,
    val accelMagPeakG: Double,
    val gyroMagPeakDps: Double,
    val lastAxG: Double,
    val lastAyG: Double,
    val lastAzG: Double,
    val lastGxDps: Double,
    val lastGyDps: Double,
    val lastGzDps: Double,
)

/** Pure signal math for live Sensor Logger readouts, sharing Whoop5RawImu scaling constants. */
object SensorLoggerMetrics {
    fun fromColumns(columns: ShortArray): LiveImuSummary? {
        val count = Whoop5RawImu.sampleCount
        if (columns.size < count * 6) return null

        val aScale = Whoop5RawImu.accelScale
        val gScale = Whoop5RawImu.gyroScale
        var aSum = 0.0
        var aPeak = 0.0
        var gPeak = 0.0

        for (i in 0 until count) {
            val ax = columns[i] * aScale
            val ay = columns[count + i] * aScale
            val az = columns[2 * count + i] * aScale
            val aMag = sqrt(ax * ax + ay * ay + az * az)
            aSum += aMag
            if (aMag > aPeak) aPeak = aMag

            val gx = columns[3 * count + i] * gScale
            val gy = columns[4 * count + i] * gScale
            val gz = columns[5 * count + i] * gScale
            val gMag = sqrt(gx * gx + gy * gy + gz * gz)
            if (gMag > gPeak) gPeak = gMag
        }

        val last = count - 1
        return LiveImuSummary(
            accelMagMeanG = aSum / count,
            accelMagPeakG = aPeak,
            gyroMagPeakDps = gPeak,
            lastAxG = columns[last] * aScale,
            lastAyG = columns[count + last] * aScale,
            lastAzG = columns[2 * count + last] * aScale,
            lastGxDps = columns[3 * count + last] * gScale,
            lastGyDps = columns[4 * count + last] * gScale,
            lastGzDps = columns[5 * count + last] * gScale,
        )
    }
}
