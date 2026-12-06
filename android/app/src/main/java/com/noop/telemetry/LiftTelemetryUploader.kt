package com.noop.telemetry

import android.content.Context
import com.noop.data.WhoopRepository
import com.noop.push.PushEndpointPolicy
import com.noop.testcentre.GroundTruthCollector
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

/**
 * One-way HTTP uploader for NOOP 5/MG sensor sessions (compressed NOOPIMU2 .imus segments,
 * set markers, and 1 Hz sensor timelines packaged in the canonical session ZIP).
 *
 * Redirects are disabled so bearer tokens are never forwarded across hosts.
 */
object LiftTelemetryUploader {
    private val ZIP_MEDIA_TYPE = "application/zip".toMediaType()
    const val TELEMETRY_VERSION = "1"

    sealed interface UploadOutcome {
        data class Uploaded(val sha256: String, val bytesSent: Long, val statusCode: Int) : UploadOutcome
        data class RetryableFailure(val code: String, val statusCode: Int? = null) : UploadOutcome
        data class TerminalFailure(val code: String, val statusCode: Int? = null) : UploadOutcome
    }

    fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun uploadZip(
        endpoint: PushEndpointPolicy.ValidEndpoint,
        bearerToken: String?,
        sessionId: String,
        deviceId: String?,
        zipFile: File,
        client: OkHttpClient = defaultClient(),
    ): UploadOutcome = withContext(Dispatchers.IO) {
        if (!zipFile.isFile) return@withContext UploadOutcome.TerminalFailure("missing_export")
        val sha256 = sha256Hex(zipFile)
        val bytesSent = zipFile.length()

        val request = Request.Builder()
            .url(endpoint.url)
            .header("Accept", "application/json")
            .header("X-Noop-Telemetry-Version", TELEMETRY_VERSION)
            .header("X-Noop-Session-Id", sessionId)
            .header("X-Noop-Sha256", sha256)
            .header("Idempotency-Key", sha256)
            .apply {
                if (!deviceId.isNullOrBlank()) header("X-Noop-Device-Id", deviceId)
                if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken")
            }
            .post(zipFile.asRequestBody(ZIP_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val code = response.code
                when {
                    code in 200..299 -> UploadOutcome.Uploaded(sha256, bytesSent, code)
                    code in 300..399 -> UploadOutcome.TerminalFailure("redirect_refused", code)
                    code == 408 || code == 429 || code in 500..599 ->
                        UploadOutcome.RetryableFailure("http_$code", code)
                    else -> UploadOutcome.TerminalFailure("http_$code", code)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            UploadOutcome.RetryableFailure("timeout")
        } catch (_: IOException) {
            UploadOutcome.RetryableFailure("network_io")
        }
    }

    suspend fun uploadSession(
        context: Context,
        repo: WhoopRepository,
        sessionId: String,
        settings: LiftTelemetrySettings = LiftTelemetrySettings.from(context),
        requireEnabled: Boolean = true,
        client: OkHttpClient = defaultClient(),
    ): UploadOutcome {
        val endpoint = if (requireEnabled) settings.enabledEndpoint() else settings.configuredEndpoint()
        if (endpoint == null) {
            return UploadOutcome.TerminalFailure("not_configured")
        }
        val collector = GroundTruthCollector.from(context)
        val summary = collector.sessions().firstOrNull { it.id == sessionId }
            ?: return UploadOutcome.TerminalFailure("session_missing")
        if (summary.active) {
            return UploadOutcome.TerminalFailure("session_active")
        }

        settings.markUploading(sessionId)
        val zip = try {
            collector.export(repo, sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            settings.markFailed(sessionId, "export_failed")
            return UploadOutcome.TerminalFailure("export_failed")
        }

        val outcome = uploadZip(
            endpoint = endpoint,
            bearerToken = settings.token(),
            sessionId = sessionId,
            deviceId = summary.deviceId,
            zipFile = zip,
            client = client,
        )
        when (outcome) {
            is UploadOutcome.Uploaded -> settings.markUploaded(sessionId, outcome.sha256)
            is UploadOutcome.RetryableFailure -> settings.markFailed(sessionId, outcome.code)
            is UploadOutcome.TerminalFailure -> settings.markFailed(sessionId, outcome.code)
        }
        return outcome
    }
}
