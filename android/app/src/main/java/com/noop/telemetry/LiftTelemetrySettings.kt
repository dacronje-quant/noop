package com.noop.telemetry

import android.content.Context
import android.content.SharedPreferences
import com.noop.data.SecurePrefs
import com.noop.push.PushEndpointPolicy

/**
 * Stores Lift Telemetry sync settings without ever placing the bearer token in plain preferences.
 * Off by default until explicitly enabled by the user.
 */
class LiftTelemetrySettings internal constructor(
    private val prefs: SharedPreferences,
    private val secrets: Lazy<SharedPreferences>,
) {
    enum class UploadState { IDLE, QUEUED, UPLOADING, UPLOADED, FAILED }

    data class Snapshot(
        val enabled: Boolean,
        val endpointText: String,
        val validEndpoint: PushEndpointPolicy.ValidEndpoint?,
        val hasToken: Boolean,
        val autoUploadOnStop: Boolean,
        val wifiOnly: Boolean,
    ) {
        val ready: Boolean get() = enabled && validEndpoint != null
    }

    data class SessionUploadStatus(
        val state: UploadState,
        val uploadedAtMs: Long?,
        val uploadedSha256: String?,
        val lastError: String?,
    )

    fun snapshot(): Snapshot {
        val rawEndpoint = endpointText()
        val valid = (PushEndpointPolicy.validate(rawEndpoint) as? PushEndpointPolicy.Result.Valid)?.endpoint
        return Snapshot(
            enabled = enabled(),
            endpointText = rawEndpoint,
            validEndpoint = valid,
            hasToken = !token().isNullOrBlank(),
            autoUploadOnStop = autoUploadOnStop(),
            wifiOnly = wifiOnly(),
        )
    }

    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun endpointText(): String = prefs.getString(KEY_ENDPOINT, "").orEmpty()

    fun setEndpointText(raw: String): PushEndpointPolicy.Result {
        val trimmed = raw.trim()
        val result = PushEndpointPolicy.validate(trimmed)
        if (result is PushEndpointPolicy.Result.Valid) {
            prefs.edit().putString(KEY_ENDPOINT, result.endpoint.url).apply()
        }
        return result
    }

    fun autoUploadOnStop(): Boolean = prefs.getBoolean(KEY_AUTO_UPLOAD_ON_STOP, true)

    fun setAutoUploadOnStop(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_UPLOAD_ON_STOP, value).apply()
    }

    fun wifiOnly(): Boolean = prefs.getBoolean(KEY_WIFI_ONLY, false)

    fun setWifiOnly(value: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()
    }

    fun token(): String? = secrets.value.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun setToken(raw: String) {
        val trimmed = raw.trim()
        val editor = secrets.value.edit()
        if (trimmed.isEmpty()) editor.remove(KEY_TOKEN) else editor.putString(KEY_TOKEN, trimmed)
        editor.apply()
    }

    /** Returns the validated endpoint only when sync is explicitly enabled. */
    fun enabledEndpoint(): PushEndpointPolicy.ValidEndpoint? {
        if (!enabled()) return null
        return configuredEndpoint()
    }

    /** Returns the validated endpoint when saved, for explicit user-triggered uploads. */
    fun configuredEndpoint(): PushEndpointPolicy.ValidEndpoint? =
        (PushEndpointPolicy.validate(endpointText()) as? PushEndpointPolicy.Result.Valid)?.endpoint

    fun sessionStatus(sessionId: String): SessionUploadStatus {
        val stateName = prefs.getString(stateKey(sessionId), UploadState.IDLE.name).orEmpty()
        val state = runCatching { UploadState.valueOf(stateName) }.getOrDefault(UploadState.IDLE)
        val uploadedAt = prefs.getLong(uploadedAtKey(sessionId), 0L).takeIf { it > 0L }
        val sha256 = prefs.getString(shaKey(sessionId), null)
        val lastError = prefs.getString(errorKey(sessionId), null)
        return SessionUploadStatus(state, uploadedAt, sha256, lastError)
    }

    fun markQueued(sessionId: String) {
        prefs.edit()
            .putString(stateKey(sessionId), UploadState.QUEUED.name)
            .remove(errorKey(sessionId))
            .apply()
    }

    fun markUploading(sessionId: String) {
        prefs.edit()
            .putString(stateKey(sessionId), UploadState.UPLOADING.name)
            .remove(errorKey(sessionId))
            .apply()
    }

    fun markUploaded(sessionId: String, sha256: String, atMs: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putString(stateKey(sessionId), UploadState.UPLOADED.name)
            .putLong(uploadedAtKey(sessionId), atMs)
            .putString(shaKey(sessionId), sha256)
            .remove(errorKey(sessionId))
            .apply()
    }

    fun markFailed(sessionId: String, errorCode: String) {
        prefs.edit()
            .putString(stateKey(sessionId), UploadState.FAILED.name)
            .putString(errorKey(sessionId), errorCode.take(64))
            .apply()
    }

    fun clearSession(sessionId: String) {
        prefs.edit()
            .remove(stateKey(sessionId))
            .remove(uploadedAtKey(sessionId))
            .remove(shaKey(sessionId))
            .remove(errorKey(sessionId))
            .apply()
    }

    private fun stateKey(id: String) = "session.$id.state"
    private fun uploadedAtKey(id: String) = "session.$id.uploadedAtMs"
    private fun shaKey(id: String) = "session.$id.sha256"
    private fun errorKey(id: String) = "session.$id.error"

    companion object {
        private const val PREFS_NAME = "noop_lift_telemetry_prefs"
        private const val SECRETS_NAME = "noop_lift_telemetry_secrets"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_AUTO_UPLOAD_ON_STOP = "auto_upload_on_stop"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_TOKEN = "bearer_token"

        fun from(context: Context): LiftTelemetrySettings {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val secrets = lazy { SecurePrefs.of(app, SECRETS_NAME) }
            return LiftTelemetrySettings(prefs, secrets)
        }
    }
}
