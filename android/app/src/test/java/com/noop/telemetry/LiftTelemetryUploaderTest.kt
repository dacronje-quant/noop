package com.noop.telemetry

import android.app.Application
import android.content.Context
import com.noop.protocol.Whoop5RawImu
import com.noop.push.PushEndpointPolicy
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiftTelemetryUploaderTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun sensorLoggerMetricsRecoversGravityAndGyroScale() {
        val count = Whoop5RawImu.sampleCount
        val cols = ShortArray(count * 6)
        for (i in 0 until count) {
            cols[2 * count + i] = 4096.toShort() // az = +1.0 g
            cols[3 * count + i] = 164.toShort()  // gx ~= 10.01 deg/s
        }
        val summary = requireNotNull(SensorLoggerMetrics.fromColumns(cols))
        assertEquals(1.0, summary.accelMagMeanG, 1e-4)
        assertEquals(1.0, summary.accelMagPeakG, 1e-4)
        assertEquals(164 * Whoop5RawImu.gyroScale, summary.gyroMagPeakDps, 1e-3)
        assertNull(SensorLoggerMetrics.fromColumns(ShortArray(10)))
    }

    @Test
    fun settingsDefaultOffAndEnforceEndpointPolicy() {
        val prefs = context.getSharedPreferences("test_lift_telemetry_prefs", Context.MODE_PRIVATE)
        val secrets = context.getSharedPreferences("test_lift_telemetry_secrets", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        secrets.edit().clear().commit()

        val settings = LiftTelemetrySettings(prefs, lazy { secrets })
        assertFalse(settings.enabled())
        assertTrue(settings.autoUploadOnStop())
        assertFalse(settings.wifiOnly())
        assertNull(settings.enabledEndpoint())

        // Public cleartext HTTP must be rejected
        assertTrue(settings.setEndpointText("http://example.com/ingest") is PushEndpointPolicy.Result.Invalid)
        assertNull(settings.configuredEndpoint())

        // Private LAN IP HTTP and HTTPS are allowed
        assertTrue(settings.setEndpointText("http://192.168.1.50:8080/ingest") is PushEndpointPolicy.Result.Valid)
        assertNotNull(settings.configuredEndpoint())
        assertNull(settings.enabledEndpoint())

        settings.setEnabled(true)
        assertEquals("http://192.168.1.50:8080/ingest", settings.enabledEndpoint()?.url)

        settings.setToken("my-secret-token")
        assertEquals("my-secret-token", settings.token())
        settings.setToken("")
        assertNull(settings.token())

        settings.markUploaded("sess-1", "deadbeef", 123_456L)
        val status = settings.sessionStatus("sess-1")
        assertEquals(LiftTelemetrySettings.UploadState.UPLOADED, status.state)
        assertEquals("deadbeef", status.uploadedSha256)
        assertEquals(123_456L, status.uploadedAtMs)

        settings.clearSession("sess-1")
        assertEquals(LiftTelemetrySettings.UploadState.IDLE, settings.sessionStatus("sess-1").state)
    }

    @Test
    fun uploadZipSendsExpectedHeadersAndDoesNotFollowRedirects() = runBlocking {
        val tmpZip = File.createTempFile("noop-lift-telemetry-test-", ".zip").apply {
            writeBytes("PK\u0003\u0004synthetic-imu-zip-payload".toByteArray(Charsets.UTF_8))
            deleteOnExit()
        }
        val expectedSha = LiftTelemetryUploader.sha256Hex(tmpZip)

        val defaultClient = LiftTelemetryUploader.defaultClient()
        assertFalse(defaultClient.followRedirects)
        assertFalse(defaultClient.followSslRedirects)

        val responseCode = AtomicInteger(201)
        val callCount = AtomicInteger(0)
        val lastMethod = AtomicReference<String?>()
        val lastAuth = AtomicReference<String?>()
        val lastSession = AtomicReference<String?>()
        val lastDevice = AtomicReference<String?>()
        val lastSha = AtomicReference<String?>()
        val lastIdempotency = AtomicReference<String?>()
        val lastContentType = AtomicReference<String?>()

        val client = defaultClient.newBuilder()
            .addInterceptor { chain ->
                callCount.incrementAndGet()
                val req = chain.request()
                lastMethod.set(req.method)
                lastAuth.set(req.header("Authorization"))
                lastSession.set(req.header("X-Noop-Session-Id"))
                lastDevice.set(req.header("X-Noop-Device-Id"))
                lastSha.set(req.header("X-Noop-Sha256"))
                lastIdempotency.set(req.header("Idempotency-Key"))
                lastContentType.set(req.body?.contentType()?.toString())
                val code = responseCode.get()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("status-$code")
                    .apply {
                        if (code in 300..399) header("Location", "https://other.example/redirected")
                    }
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            .build()

        val endpoint = (PushEndpointPolicy.validate("https://receiver.example/ingest") as PushEndpointPolicy.Result.Valid).endpoint

        // 1. Happy path 201
        val ok = LiftTelemetryUploader.uploadZip(endpoint, "secret-token", "s123", "mg-5am", tmpZip, client)
        assertTrue(ok is LiftTelemetryUploader.UploadOutcome.Uploaded)
        val uploaded = ok as LiftTelemetryUploader.UploadOutcome.Uploaded
        assertEquals(expectedSha, uploaded.sha256)
        assertEquals(tmpZip.length(), uploaded.bytesSent)
        assertEquals("POST", lastMethod.get())
        assertEquals("Bearer secret-token", lastAuth.get())
        assertEquals("s123", lastSession.get())
        assertEquals("mg-5am", lastDevice.get())
        assertEquals(expectedSha, lastSha.get())
        assertEquals(expectedSha, lastIdempotency.get())
        assertTrue(lastContentType.get().orEmpty().startsWith("application/zip"))

        // 2. Retryable 500 & 429
        responseCode.set(500)
        assertTrue(
            LiftTelemetryUploader.uploadZip(endpoint, "secret-token", "s123", "mg-5am", tmpZip, client)
                is LiftTelemetryUploader.UploadOutcome.RetryableFailure,
        )
        responseCode.set(429)
        assertTrue(
            LiftTelemetryUploader.uploadZip(endpoint, "secret-token", "s123", "mg-5am", tmpZip, client)
                is LiftTelemetryUploader.UploadOutcome.RetryableFailure,
        )

        // 3. Terminal 401
        responseCode.set(401)
        assertTrue(
            LiftTelemetryUploader.uploadZip(endpoint, "secret-token", "s123", "mg-5am", tmpZip, client)
                is LiftTelemetryUploader.UploadOutcome.TerminalFailure,
        )

        // 4. Redirect refused — single request, never followed
        val beforeRedirectCalls = callCount.get()
        responseCode.set(302)
        val redir = LiftTelemetryUploader.uploadZip(endpoint, "secret-token", "s123", "mg-5am", tmpZip, client)
        assertTrue(redir is LiftTelemetryUploader.UploadOutcome.TerminalFailure)
        assertEquals("redirect_refused", (redir as LiftTelemetryUploader.UploadOutcome.TerminalFailure).code)
        assertEquals(beforeRedirectCalls + 1, callCount.get())
    }
}
