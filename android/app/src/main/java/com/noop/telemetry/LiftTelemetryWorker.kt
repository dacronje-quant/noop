package com.noop.telemetry

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.noop.data.WhoopRepository

/** Background WorkManager worker that uploads one completed sensor session to Lift Telemetry. */
class LiftTelemetryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(KEY_SESSION_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        val settings = LiftTelemetrySettings.from(applicationContext)
        if (settings.enabledEndpoint() == null) {
            return Result.success()
        }
        val outcome = LiftTelemetryUploader.uploadSession(
            context = applicationContext,
            repo = WhoopRepository.from(applicationContext),
            sessionId = sessionId,
            settings = settings,
            requireEnabled = true,
        )
        return when (outcome) {
            is LiftTelemetryUploader.UploadOutcome.Uploaded -> Result.success()
            is LiftTelemetryUploader.UploadOutcome.TerminalFailure -> Result.success()
            is LiftTelemetryUploader.UploadOutcome.RetryableFailure ->
                if (runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_SESSION_ID = "session_id"
        internal const val MAX_ATTEMPTS = 8
    }
}
