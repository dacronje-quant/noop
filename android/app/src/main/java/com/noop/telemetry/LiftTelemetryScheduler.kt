package com.noop.telemetry

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Queues background Lift Telemetry uploads without blocking BLE capture or UI. */
object LiftTelemetryScheduler {
    private const val BACKOFF_SECONDS = 30L

    fun enqueueSession(context: Context, sessionId: String) {
        val app = context.applicationContext
        val settings = LiftTelemetrySettings.from(app)
        if (settings.enabledEndpoint() == null) return
        settings.markQueued(sessionId)

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (settings.wifiOnly()) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<LiftTelemetryWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString(LiftTelemetryWorker.KEY_SESSION_ID, sessionId).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(
            uniqueName(sessionId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun enqueueOnSessionStop(context: Context, sessionId: String) {
        val settings = LiftTelemetrySettings.from(context)
        if (settings.enabledEndpoint() != null && settings.autoUploadOnStop()) {
            enqueueSession(context, sessionId)
        }
    }

    fun cancelSession(context: Context, sessionId: String) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(sessionId))
    }

    private fun uniqueName(sessionId: String) = "lift-telemetry-$sessionId"
}
