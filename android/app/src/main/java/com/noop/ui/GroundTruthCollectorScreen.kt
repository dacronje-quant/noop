package com.noop.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.noop.R
import com.noop.ble.WhoopConnectionService
import com.noop.protocol.Whoop5RawImu
import com.noop.push.PushEndpointPolicy
import com.noop.telemetry.LiftTelemetryScheduler
import com.noop.telemetry.LiftTelemetrySettings
import com.noop.telemetry.LiftTelemetryUploader
import com.noop.telemetry.SensorLoggerMetrics
import com.noop.testcentre.GroundTruthCollector
import com.noop.testcentre.GroundTruthCollector.Companion.SET_END
import com.noop.testcentre.GroundTruthCollector.Companion.SET_START
import com.noop.testcentre.ImuSessionFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bounded 5/MG raw-data capture and Lift Telemetry sync screen. */
@Composable
fun GroundTruthCollectorScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }
    val collector = remember { GroundTruthCollector.from(context) }
    val telemetrySettings = remember { LiftTelemetrySettings.from(context) }
    val scope = rememberCoroutineScope()
    val live by vm.live.collectAsStateWithLifecycle()
    val imuStatus by vm.ble.groundTruthImuStatus.collectAsStateWithLifecycle()
    val imuStore = remember { ImuSessionFileStore(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var liveSignals by remember { mutableStateOf<ImuSessionFileStore.SignalSecond?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showTelemetryConfig by remember { mutableStateOf(false) }
    var telemetrySnapshot by remember { mutableStateOf(telemetrySettings.snapshot()) }
    var endpointDraft by remember { mutableStateOf(telemetrySettings.endpointText()) }
    var tokenDraft by remember { mutableStateOf("") }
    var endpointError by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf(collector.snapshot()) }
    var exportingSessionId by remember { mutableStateOf<String?>(null) }
    var uploadingSessionId by remember { mutableStateOf<String?>(null) }
    var uploadStatuses by remember { mutableStateOf<Map<String, LiftTelemetrySettings.SessionUploadStatus>>(emptyMap()) }
    var sessions by remember { mutableStateOf(collector.sessions()) }
    var latestSensorTimestamps by remember { mutableStateOf<Map<String, Long?>>(emptyMap()) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var captureStats by remember { mutableStateOf<Map<String, GroundTruthCollector.CaptureStats>>(emptyMap()) }
    var markerEditor by remember { mutableStateOf<MarkerEditor?>(null) }
    var sessionPendingDelete by remember { mutableStateOf<GroundTruthCollector.SessionSummary?>(null) }
    var confirmDeleteAll by remember { mutableStateOf(false) }

    LaunchedEffect(sessions, lifecycle, live.lastSyncAt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val active = sessions.firstOrNull { it.active }
            val finished = withContext(Dispatchers.IO) {
                sessions.filterNot { it.active }.associate { it.id to collector.captureStats(it) }
            }
            captureStats = finished
            liveSignals = null
            val strapIds = sessions.mapNotNull { it.deviceId }.toSet() + vm.ble.deviceId
            do {
                nowMs = System.currentTimeMillis()
                telemetrySnapshot = telemetrySettings.snapshot()
                uploadStatuses = sessions.associate { it.id to telemetrySettings.sessionStatus(it.id) }
                latestSensorTimestamps = strapIds.filter(String::isNotBlank).associateWith { vm.repo.latestCollectorSensorTs(it) }
                if (active != null) {
                    val (stats, signal) = withContext(Dispatchers.IO) {
                        collector.captureStats(active, nowMs) to runCatching {
                            imuStore.signalSecond(active.id, active.startedAtMs / 1_000L, Long.MAX_VALUE)
                        }.getOrNull()
                    }
                    captureStats = finished + (active.id to stats)
                    liveSignals = signal
                    delay(1_000)
                }
            } while (active != null)
        }
    }

    ScreenScaffold(
        title = stringResource(R.string.ground_truth_signal_recording),
        subtitle = stringResource(R.string.ground_truth_signal_summary),
        topBackground = screenBackdropSlot(showDayCycleBackground, skyBehindCards),
        fullBleedBackground = screenBackdropFullBleed(showDayCycleBackground, skyBehindCards),
    ) {
        val activeSession = sessions.firstOrNull { it.active }
        val strapReady = live.historyReady && live.bonded && vm.ble.supportsGroundTruthCapture

        // Fluid Liquid Metal Hero Card
        NoopCard(
            modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
            tint = if (activeSession != null) Palette.accent else null,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space14)) {
                if (activeSession != null) {
                    val phase = SensorRecordingPhase.resolve(activeSession.id, live.connected && live.bonded, imuStatus, nowMs)
                    val tone = if (phase == SensorRecordingPhase.RECORDING) StrandTone.Critical else StrandTone.Warning
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatePill(
                            title = stringResource(phase.label),
                            tone = tone,
                            pulsing = phase == SensorRecordingPhase.RECORDING,
                        )
                        Text(
                            formatRecordingElapsed(nowMs - activeSession.startedAtMs),
                            style = NoopType.tileValueLarge,
                            color = Palette.textPrimary,
                        )
                    }

                    val imuSummary = remember(liveSignals) {
                        liveSignals?.let { SensorLoggerMetrics.fromColumns(it.columns) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                    ) {
                        TelemetryMiniTile(
                            label = stringResource(R.string.sensor_tile_hr),
                            value = live.heartRate?.toString() ?: "—",
                            detail = live.batteryPct?.let { "${it.toInt()}%" } ?: "bpm",
                            accent = Palette.restColor,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetryMiniTile(
                            label = stringResource(R.string.sensor_tile_accel),
                            value = imuSummary?.let { "%.2fg".format(it.accelMagMeanG) } ?: "—",
                            detail = imuSummary?.let { stringResource(R.string.sensor_tile_peak, it.accelMagPeakG) }
                                ?: stringResource(R.string.sensor_tile_rate_100hz),
                            accent = Palette.accent,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetryMiniTile(
                            label = stringResource(R.string.sensor_tile_gyro),
                            value = imuSummary?.let { "%.0f°".format(it.gyroMagPeakDps) } ?: "—",
                            detail = stringResource(R.string.sensor_tile_rate_100hz),
                            accent = Palette.effortColor,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    captureStats[activeSession.id]?.let { stats ->
                        Text(coverageText(stats), style = NoopType.captionNumber, color = Palette.textSecondary)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Metrics.cornerSm))
                            .background(Palette.surfaceInset)
                            .border(Metrics.divider, Palette.hairline, RoundedCornerShape(Metrics.cornerSm))
                            .padding(Metrics.space12),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                            SignalPreview(liveSignals)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatePill(
                            title = stringResource(
                                if (strapReady) R.string.ground_truth_ready_motion else R.string.ground_truth_connect_motion,
                            ),
                            tone = if (strapReady) StrandTone.Positive else StrandTone.Neutral,
                        )
                        live.batteryPct?.let { pct ->
                            Text(
                                "${pct.toInt()}%",
                                style = NoopType.captionNumber,
                                color = Palette.textSecondary,
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.ground_truth_signal_summary),
                        style = NoopType.body,
                        color = Palette.textSecondary,
                    )
                }

                // Focused primary controls
                if (state.active) {
                    val setInProgress = activeSession?.setInProgress == true
                    NoopButton(
                        text = stringResource(if (setInProgress) R.string.ground_truth_set_end else R.string.ground_truth_set_start),
                        fullWidth = true,
                        enabled = activeSession != null,
                        onClick = {
                            if (activeSession != null) {
                                val marker = runCatching { collector.markSetBoundary(activeSession.id) }.getOrNull()
                                if (marker == null) {
                                    Toast.makeText(context, R.string.ground_truth_set_marker_failed, Toast.LENGTH_SHORT).show()
                                }
                                state = collector.snapshot()
                                sessions = collector.sessions()
                            }
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Metrics.space10),
                    ) {
                        NoopButton(
                            text = stringResource(R.string.ground_truth_add_marker),
                            kind = NoopButtonKind.Secondary,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                state.sessionId?.let {
                                    markerEditor = MarkerEditor(it, null, System.currentTimeMillis(), MARKER_MOMENT, "")
                                }
                            },
                        )
                        NoopButton(
                            text = stringResource(R.string.ground_truth_stop),
                            kind = NoopButtonKind.Destructive,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val stoppedId = state.sessionId
                                state = collector.stop()
                                vm.ble.stopGroundTruthImuCapture()
                                if (stoppedId != null) {
                                    LiftTelemetryScheduler.enqueueOnSessionStop(context, stoppedId)
                                }
                                sessions = collector.sessions()
                                uploadStatuses = sessions.associate { it.id to telemetrySettings.sessionStatus(it.id) }
                            },
                        )
                    }
                } else {
                    NoopButton(
                        text = stringResource(R.string.ground_truth_start),
                        fullWidth = true,
                        enabled = strapReady,
                        onClick = {
                            // The id IMU samples and decoded rows are filed under, which can differ from the
                            // registry's active id after the connected strap's identity is adopted (#1881).
                            state = collector.start(vm.ble.deviceId)
                            sessions = collector.sessions()
                            WhoopConnectionService.start(context)
                        },
                    )
                }
            }
        }

        // Minimal, collapsible Lift Telemetry Sync pill card
        NoopCard(modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showTelemetryConfig = !showTelemetryConfig },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = Metrics.space10),
                        verticalArrangement = Arrangement.spacedBy(Metrics.space2),
                    ) {
                        Overline(stringResource(R.string.lift_telemetry_title))
                        Text(
                            text = if (telemetrySnapshot.ready) {
                                telemetrySnapshot.validEndpoint?.host.orEmpty()
                            } else {
                                stringResource(R.string.lift_telemetry_tap_configure)
                            },
                            style = NoopType.subhead,
                            color = Palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatePill(
                            title = stringResource(
                                if (telemetrySnapshot.ready) R.string.lift_telemetry_pill_on else R.string.lift_telemetry_pill_off,
                            ),
                            tone = if (telemetrySnapshot.ready) StrandTone.Positive else StrandTone.Neutral,
                        )
                        Icon(
                            imageVector = if (showTelemetryConfig) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = Palette.textTertiary,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showTelemetryConfig,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                        Text(
                            stringResource(R.string.lift_telemetry_subtitle),
                            style = NoopType.caption,
                            color = Palette.textTertiary,
                        )
                        SettingsToggleRow(
                            title = stringResource(R.string.lift_telemetry_enable),
                            detail = stringResource(R.string.lift_telemetry_enable_detail),
                            checked = telemetrySnapshot.enabled,
                            onCheckedChange = { enabled ->
                                telemetrySettings.setEnabled(enabled)
                                telemetrySnapshot = telemetrySettings.snapshot()
                            },
                        )
                        OutlinedTextField(
                            value = endpointDraft,
                            onValueChange = {
                                endpointDraft = it
                                endpointError = null
                            },
                            label = { Text(stringResource(R.string.lift_telemetry_endpoint_label)) },
                            placeholder = { Text(stringResource(R.string.lift_telemetry_endpoint_placeholder)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        endpointError?.let { err ->
                            Text(err, style = NoopType.caption, color = Palette.statusCritical)
                        }
                        OutlinedTextField(
                            value = tokenDraft,
                            onValueChange = { tokenDraft = it },
                            label = { Text(stringResource(R.string.lift_telemetry_token_label)) },
                            placeholder = {
                                if (telemetrySnapshot.hasToken) {
                                    Text(stringResource(R.string.lift_telemetry_token_saved))
                                }
                            },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SettingsToggleRow(
                            title = stringResource(R.string.lift_telemetry_auto_upload),
                            detail = stringResource(R.string.lift_telemetry_auto_upload_detail),
                            checked = telemetrySnapshot.autoUploadOnStop,
                            onCheckedChange = { auto ->
                                telemetrySettings.setAutoUploadOnStop(auto)
                                telemetrySnapshot = telemetrySettings.snapshot()
                            },
                        )
                        SettingsToggleRow(
                            title = stringResource(R.string.lift_telemetry_wifi_only),
                            detail = stringResource(R.string.lift_telemetry_wifi_only_detail),
                            checked = telemetrySnapshot.wifiOnly,
                            onCheckedChange = { wifi ->
                                telemetrySettings.setWifiOnly(wifi)
                                telemetrySnapshot = telemetrySettings.snapshot()
                            },
                        )
                        NoopButton(
                            text = stringResource(R.string.lift_telemetry_save),
                            leadingIcon = Icons.Filled.CloudUpload,
                            fullWidth = true,
                            onClick = {
                                when (telemetrySettings.setEndpointText(endpointDraft)) {
                                    is PushEndpointPolicy.Result.Valid -> {
                                        if (tokenDraft.isNotBlank()) {
                                            telemetrySettings.setToken(tokenDraft)
                                            tokenDraft = ""
                                        }
                                        endpointError = null
                                        telemetrySnapshot = telemetrySettings.snapshot()
                                        endpointDraft = telemetrySnapshot.endpointText
                                        Toast.makeText(context, R.string.lift_telemetry_saved, Toast.LENGTH_SHORT).show()
                                    }
                                    is PushEndpointPolicy.Result.Invalid -> {
                                        endpointError = context.getString(R.string.lift_telemetry_invalid_endpoint)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // Recorded Sessions
        SectionHeader(
            title = stringResource(R.string.ground_truth_sessions),
            trailing = sessions.takeIf { it.isNotEmpty() }?.size?.toString(),
        )
        if (sessions.isEmpty()) {
            NoopCard {
                Text(
                    stringResource(R.string.ground_truth_no_sessions),
                    style = NoopType.body,
                    color = Palette.textSecondary,
                )
            }
        } else {
            sessions.forEach { session ->
                SessionCard(
                    session = session,
                    latestSensorTs = session.deviceId?.let { latestSensorTimestamps[it] },
                    stats = captureStats[session.id],
                    imuStore = imuStore,
                    exporting = exportingSessionId == session.id,
                    uploading = uploadingSessionId == session.id,
                    telemetryReady = telemetrySnapshot.validEndpoint != null,
                    uploadStatus = uploadStatuses[session.id],
                    onComment = { comment ->
                        collector.setComment(session.id, comment)
                        sessions = sessions.map { if (it.id == session.id) it.copy(comment = comment) else it }
                    },
                    onUpload = {
                        uploadingSessionId = session.id
                        scope.launch {
                            try {
                                val outcome = LiftTelemetryUploader.uploadSession(
                                    context = context,
                                    repo = vm.repo,
                                    sessionId = session.id,
                                    settings = telemetrySettings,
                                    requireEnabled = false,
                                )
                                uploadStatuses = uploadStatuses + (session.id to telemetrySettings.sessionStatus(session.id))
                                when (outcome) {
                                    is LiftTelemetryUploader.UploadOutcome.Uploaded -> {
                                        vm.ble.finishGroundTruthImuCapture(session.id)
                                        sessions = collector.sessions()
                                    }
                                    is LiftTelemetryUploader.UploadOutcome.RetryableFailure -> {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.lift_telemetry_upload_failed, outcome.code),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                    is LiftTelemetryUploader.UploadOutcome.TerminalFailure -> {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.lift_telemetry_upload_failed, outcome.code),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }
                            } finally {
                                uploadingSessionId = null
                            }
                        }
                    },
                    onExport = {
                        exportingSessionId = session.id
                        scope.launch {
                            try {
                                collector.share(collector.export(vm.repo, session.id))
                                vm.ble.finishGroundTruthImuCapture(session.id)
                                sessions = collector.sessions()
                            } catch (failure: Throwable) {
                                if (failure is kotlinx.coroutines.CancellationException) throw failure
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.ground_truth_export_failed,
                                        "${failure.javaClass.simpleName}: ${failure.message ?: "unknown error"}",
                                    ),
                                    Toast.LENGTH_LONG,
                                ).show()
                            } finally {
                                exportingSessionId = null
                            }
                        }
                    },
                    onDelete = { sessionPendingDelete = session },
                    onAddMarker = {
                        markerEditor = MarkerEditor(
                            session.id,
                            null,
                            session.endedAtMs ?: System.currentTimeMillis(),
                            MARKER_MOMENT,
                            "",
                        )
                    },
                    onEditMarker = { marker ->
                        markerEditor = MarkerEditor(session.id, marker.id, marker.atMs, marker.type, marker.text)
                    },
                    onEditStart = {
                        pickDateTime(
                            context,
                            session.startedAtMs,
                            EARLIEST_EXPORT_MS,
                            session.endedAtMs ?: session.capturedEndedAtMs ?: session.startedAtMs,
                        ) { value ->
                            collector.setSessionRange(session.id, value, requireNotNull(session.endedAtMs))
                            sessions = collector.sessions()
                        }
                    },
                    onEditEnd = {
                        pickDateTime(
                            context,
                            requireNotNull(session.endedAtMs),
                            session.startedAtMs,
                            System.currentTimeMillis(),
                        ) { value ->
                            collector.setSessionRange(session.id, session.startedAtMs, value)
                            sessions = collector.sessions()
                        }
                    },
                )
            }
        }

        // Subtle footer: Diagnostics, Historical Window, and Delete All
        TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
            Text(stringResource(R.string.ground_truth_diagnostics), color = Palette.textTertiary)
        }
        AnimatedVisibility(
            visible = showDiagnostics,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                NoopCard {
                    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                        Text(imuStatus.note, style = NoopType.body, color = Palette.textSecondary)
                        if (imuStatus.diagnostics.isNotEmpty()) {
                            Text(imuStatus.diagnostics, style = NoopType.caption, color = Palette.textTertiary)
                        }
                    }
                }
                NoopButton(
                    text = stringResource(R.string.ground_truth_add_historical),
                    kind = NoopButtonKind.Secondary,
                    fullWidth = true,
                    enabled = !state.active && vm.activeStrapId.isNotBlank(),
                    onClick = {
                        val end = System.currentTimeMillis()
                        collector.createHistoricalSession(vm.ble.deviceId, end - 60 * 60 * 1_000L, end)
                        sessions = collector.sessions()
                    },
                )
                if (sessions.isNotEmpty()) {
                    NoopButton(
                        text = stringResource(R.string.ground_truth_delete_all),
                        kind = NoopButtonKind.Destructive,
                        fullWidth = true,
                        enabled = sessions.none { it.active },
                        onClick = { confirmDeleteAll = true },
                    )
                }
            }
        }
    }

    sessionPendingDelete?.let { session ->
        AlertDialog(
            onDismissRequest = { sessionPendingDelete = null },
            title = { Text(stringResource(R.string.ground_truth_delete_session_title)) },
            text = { Text(stringResource(R.string.ground_truth_delete_session_message, sessionTimeRange(session))) },
            dismissButton = {
                TextButton(onClick = { sessionPendingDelete = null }) {
                    Text(stringResource(R.string.ground_truth_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.ble.finishGroundTruthImuCapture(session.id)
                    LiftTelemetryScheduler.cancelSession(context, session.id)
                    telemetrySettings.clearSession(session.id)
                    collector.deleteSession(session.id)
                    sessions = collector.sessions()
                    uploadStatuses = sessions.associate { it.id to telemetrySettings.sessionStatus(it.id) }
                    state = collector.snapshot()
                    sessionPendingDelete = null
                }) {
                    Text(stringResource(R.string.ground_truth_delete_confirm), color = Palette.statusCritical)
                }
            },
        )
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.ground_truth_delete_all_title)) },
            text = { Text(stringResource(R.string.ground_truth_delete_all_message, sessions.size)) },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) {
                    Text(stringResource(R.string.ground_truth_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    sessions.forEach {
                        vm.ble.finishGroundTruthImuCapture(it.id)
                        LiftTelemetryScheduler.cancelSession(context, it.id)
                        telemetrySettings.clearSession(it.id)
                    }
                    collector.deleteAllSessions()
                    sessions = collector.sessions()
                    uploadStatuses = emptyMap()
                    state = collector.snapshot()
                    confirmDeleteAll = false
                }) {
                    Text(stringResource(R.string.ground_truth_delete_confirm), color = Palette.statusCritical)
                }
            },
        )
    }

    markerEditor?.let { editor ->
        val markerSession = sessions.firstOrNull { it.id == editor.sessionId }
        val markerNowMs = if (markerSession?.active == true) nowMs else markerSession?.endedAtMs ?: nowMs
        AlertDialog(
            onDismissRequest = { markerEditor = null },
            title = { Text(stringResource(if (editor.markerId == null) R.string.ground_truth_add_marker else R.string.ground_truth_edit_marker)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Metrics.space10),
                ) {
                    Text(
                        stringResource(
                            R.string.ground_truth_marker_times,
                            diagnosticTime(editor.atMs),
                            diagnosticTime(markerNowMs),
                        ),
                        style = NoopType.headline,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                        NoopButton("−10 s", kind = NoopButtonKind.Secondary, modifier = Modifier.weight(1f),
                            onClick = { markerEditor = editor.copy(atMs = editor.atMs - 10_000) })
                        NoopButton(stringResource(R.string.ground_truth_marker_now_button),
                            kind = NoopButtonKind.Secondary, modifier = Modifier.weight(1f),
                            onClick = { markerEditor = editor.copy(atMs = markerNowMs) })
                        NoopButton("+10 s", kind = NoopButtonKind.Secondary, modifier = Modifier.weight(1f),
                            onClick = { markerEditor = editor.copy(atMs = editor.atMs + 10_000) })
                    }
                    listOf(
                        listOf(MARKER_MOMENT to R.string.ground_truth_marker_moment, MARKER_START to R.string.ground_truth_marker_start),
                        listOf(MARKER_END to R.string.ground_truth_marker_end, MARKER_ISSUE to R.string.ground_truth_marker_issue),
                        listOf(SET_START to R.string.ground_truth_set_start),
                        listOf(SET_END to R.string.ground_truth_set_end),
                    ).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                            row.forEach { (type, label) ->
                                NoopButton(
                                    stringResource(label),
                                    kind = if (editor.type.equals(type, ignoreCase = true)) NoopButtonKind.Primary else NoopButtonKind.Secondary,
                                    modifier = Modifier.weight(1f),
                                    onClick = { markerEditor = editor.copy(type = type) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        editor.text,
                        { markerEditor = editor.copy(text = it.take(500)) },
                        label = { Text(stringResource(R.string.ground_truth_marker_note)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    )
                }
            },
            dismissButton = {
                Row {
                    if (editor.markerId != null) TextButton(onClick = {
                        collector.deleteMarker(editor.sessionId, editor.markerId)
                        sessions = collector.sessions()
                        markerEditor = null
                    }) { Text(stringResource(R.string.ground_truth_delete_confirm), color = Palette.statusCritical) }
                    TextButton(onClick = { markerEditor = null }) { Text(stringResource(R.string.ground_truth_cancel)) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (editor.markerId == null) collector.addMarker(editor.sessionId, editor.atMs, editor.type, editor.text)
                    else collector.updateMarker(editor.sessionId, GroundTruthCollector.Marker(editor.markerId, editor.atMs, editor.type, editor.text))
                    sessions = collector.sessions()
                    markerEditor = null
                }) { Text(stringResource(R.string.ground_truth_save)) }
            },
        )
    }
}

@Composable
private fun TelemetryMiniTile(
    label: String,
    value: String,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(Metrics.cornerSm))
            .background(Palette.surfaceInset)
            .border(Metrics.divider, Palette.hairline, RoundedCornerShape(Metrics.cornerSm))
            .padding(horizontal = Metrics.space10, vertical = Metrics.space10),
        verticalArrangement = Arrangement.spacedBy(Metrics.space2),
    ) {
        Overline(label, color = Palette.textTertiary)
        Text(value, style = NoopType.tileValue, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = NoopType.captionNumber, color = Palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SessionCard(
    session: GroundTruthCollector.SessionSummary,
    latestSensorTs: Long?,
    stats: GroundTruthCollector.CaptureStats?,
    imuStore: ImuSessionFileStore,
    exporting: Boolean,
    uploading: Boolean,
    telemetryReady: Boolean,
    uploadStatus: LiftTelemetrySettings.SessionUploadStatus?,
    onComment: (String) -> Unit,
    onUpload: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onAddMarker: () -> Unit,
    onEditMarker: (GroundTruthCollector.Marker) -> Unit,
    onEditStart: () -> Unit,
    onEditEnd: () -> Unit,
) {
    var expanded by remember(session.id) { mutableStateOf(false) }
    var previewOpen by remember(session.id) { mutableStateOf(false) }
    val time = remember(session.startedAtMs, session.endedAtMs) { sessionTimeRange(session) }

    NoopCard(modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            val sensorCovered = session.endedAtMs?.let { end -> latestSensorTs?.times(1000)?.let { it >= end } } == true
            val captureReady = stats?.complete == true
            val statusText = when {
                session.endedAtMs == null -> stats?.let { coverageText(it) } ?: stringResource(R.string.ground_truth_waiting_imu)
                captureReady -> stringResource(R.string.ground_truth_ready_complete)
                stats != null && stats.coveredSeconds > 0 -> stringResource(R.string.ground_truth_ready_missing, stats.missingSeconds)
                !sensorCovered -> stringResource(R.string.ground_truth_waiting_history, diagnosticTime(requireNotNull(session.endedAtMs)))
                else -> stringResource(R.string.ground_truth_ready_no_imu)
            }
            val statusTone = when {
                session.active -> StrandTone.Warning
                captureReady -> StrandTone.Positive
                stats != null && stats.coveredSeconds > 0 -> StrandTone.Warning
                else -> StrandTone.Critical
            }

            // Compact clickable header
            Column(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalArrangement = Arrangement.spacedBy(Metrics.space6),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Metrics.space6),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatePill(title = statusText, tone = statusTone, pulsing = session.active)
                        uploadStatus?.let { status ->
                            when (status.state) {
                                LiftTelemetrySettings.UploadState.UPLOADED ->
                                    StatePill(stringResource(R.string.lift_telemetry_pill_synced), StrandTone.Positive)
                                LiftTelemetrySettings.UploadState.QUEUED ->
                                    StatePill(stringResource(R.string.lift_telemetry_pill_queued), StrandTone.Accent)
                                LiftTelemetrySettings.UploadState.UPLOADING ->
                                    StatePill(stringResource(R.string.lift_telemetry_uploading), StrandTone.Accent, pulsing = true)
                                LiftTelemetrySettings.UploadState.FAILED ->
                                    StatePill(stringResource(R.string.lift_telemetry_pill_failed), StrandTone.Critical)
                                LiftTelemetrySettings.UploadState.IDLE -> Unit
                            }
                        }
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = stringResource(if (expanded) R.string.ground_truth_hide_details else R.string.ground_truth_details),
                        tint = Palette.textTertiary,
                    )
                }

                Text(time, style = NoopType.headline, color = Palette.textPrimary)

                val durationSize = stringResource(
                    R.string.ground_truth_duration_size,
                    formatDuration((session.endedAtMs ?: System.currentTimeMillis()) - session.startedAtMs),
                    formatBytes(stats?.bytes ?: 0),
                )
                val markerSuffix = if (session.markers.isNotEmpty()) {
                    " · " + stringResource(R.string.sensor_session_markers_count, session.markers.size)
                } else {
                    ""
                }
                Text(durationSize + markerSuffix, style = NoopType.captionNumber, color = Palette.textSecondary)
            }

            // Primary quick-action bar for completed sessions
            if (!session.active) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Metrics.space10),
                ) {
                    NoopButton(
                        text = if (uploading) stringResource(R.string.lift_telemetry_uploading) else stringResource(R.string.lift_telemetry_upload_short),
                        leadingIcon = Icons.Filled.CloudUpload,
                        kind = if (uploadStatus?.state == LiftTelemetrySettings.UploadState.UPLOADED) NoopButtonKind.Secondary else NoopButtonKind.Primary,
                        modifier = Modifier.weight(1f),
                        enabled = !uploading && !exporting && telemetryReady,
                        onClick = onUpload,
                    )
                    NoopButton(
                        text = if (exporting) stringResource(R.string.ground_truth_exporting) else stringResource(R.string.ground_truth_export),
                        kind = NoopButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                        enabled = !exporting && !uploading,
                        onClick = onExport,
                    )
                }
            }

            // Expandable details drawer (keeps default cards super clean)
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space10)) {
                    session.lastExportedAtMs?.let {
                        Text(
                            stringResource(R.string.ground_truth_last_exported, diagnosticTime(it)),
                            style = NoopType.caption,
                            color = Palette.statusPositive,
                        )
                    }
                    if (uploadStatus?.state == LiftTelemetrySettings.UploadState.UPLOADED) {
                        uploadStatus.uploadedAtMs?.let { atMs ->
                            Text(
                                stringResource(R.string.lift_telemetry_uploaded_at, diagnosticTime(atMs)),
                                style = NoopType.caption,
                                color = Palette.statusPositive,
                            )
                        }
                    } else if (uploadStatus?.state == LiftTelemetrySettings.UploadState.FAILED) {
                        Text(
                            stringResource(R.string.lift_telemetry_upload_failed, uploadStatus.lastError ?: "unknown"),
                            style = NoopType.caption,
                            color = Palette.statusCritical,
                        )
                    }

                    if (!session.active && (stats?.coveredSeconds ?: 0) > 0) {
                        TextButton(onClick = { previewOpen = !previewOpen }) {
                            Text(stringResource(if (previewOpen) R.string.ground_truth_hide_signals else R.string.ground_truth_show_signals))
                        }
                        if (previewOpen) SavedSignalPreview(imuStore, session)
                    }

                    if (!session.active) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Metrics.space10)) {
                            NoopButton(
                                text = stringResource(R.string.ground_truth_edit_start),
                                kind = NoopButtonKind.Secondary,
                                modifier = Modifier.weight(1f),
                                onClick = onEditStart,
                            )
                            NoopButton(
                                text = stringResource(R.string.ground_truth_edit_end),
                                kind = NoopButtonKind.Secondary,
                                modifier = Modifier.weight(1f),
                                onClick = onEditEnd,
                            )
                        }
                    }

                    NoopButton(
                        stringResource(R.string.ground_truth_add_marker),
                        kind = NoopButtonKind.Secondary,
                        fullWidth = true,
                        onClick = onAddMarker,
                    )
                    session.markers.forEach { marker ->
                        TextButton(onClick = { onEditMarker(marker) }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(
                                    R.string.ground_truth_marker_row,
                                    diagnosticTime(marker.atMs),
                                    markerTypeLabel(marker.type),
                                    marker.text.takeIf(String::isNotBlank)
                                        ?.let { stringResource(R.string.ground_truth_marker_note_suffix, it) }.orEmpty(),
                                ),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = session.comment,
                        onValueChange = onComment,
                        label = { Text(stringResource(R.string.ground_truth_comment)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                    )
                    if (session.deviceId == null) {
                        Text(
                            stringResource(R.string.ground_truth_legacy_no_sensors),
                            style = NoopType.caption,
                            color = Palette.textSecondary,
                        )
                    }
                    NoopButton(
                        text = stringResource(R.string.ground_truth_delete_session),
                        kind = NoopButtonKind.Destructive,
                        fullWidth = true,
                        enabled = !session.active && !exporting && !uploading,
                        onClick = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedSignalPreview(store: ImuSessionFileStore, session: GroundTruthCollector.SessionSummary) {
    val from = (session.startedAtMs + 999L) / 1_000L
    val to = (session.endedAtMs ?: return) / 1_000L - 1L
    if (to < from) return
    var selected by remember(session.id, from, to) { mutableStateOf<Long?>(null) }
    var signal by remember(session.id, from, to) { mutableStateOf<ImuSessionFileStore.SignalSecond?>(null) }
    LaunchedEffect(session.id, from, to, selected) {
        val second = selected
        if (second != null) delay(100)
        signal = withContext(Dispatchers.IO) {
            runCatching { store.signalSecond(session.id, second ?: from, second ?: to) }.getOrNull()
        }
    }
    val second = selected ?: signal?.timestamp ?: to
    if (to > from) {
        Slider(
            value = (second - from).toFloat(),
            onValueChange = { selected = from + it.toLong() },
            valueRange = 0f..(to - from).toFloat(),
        )
    }
    SignalPreview(signal?.takeIf { it.timestamp == second }, second)
}

@Composable
private fun SignalPreview(signal: ImuSessionFileStore.SignalSecond?, second: Long? = signal?.timestamp) {
    if (second != null) Text(diagnosticTime(second * 1_000L), style = NoopType.captionNumber, color = Palette.textTertiary)
    if (signal == null) {
        Text(stringResource(R.string.ground_truth_no_motion_samples), style = NoopType.body, color = Palette.textSecondary)
        return
    }
    val colors = listOf(Palette.accent, Palette.effortColor, Palette.restColor)
    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
        listOf("X", "Y", "Z").forEachIndexed { index, axis ->
            Text(axis, style = NoopType.captionNumber, color = colors[index])
        }
    }
    SignalTrace(signal, R.string.ground_truth_accelerometer, 0, Whoop5RawImu.accelScale)
    SignalTrace(signal, R.string.ground_truth_gyroscope, 3, Whoop5RawImu.gyroScale)
}

@Composable
private fun SignalTrace(signal: ImuSessionFileStore.SignalSecond, label: Int, firstAxis: Int, scale: Double) {
    val samples = Whoop5RawImu.sampleCount
    val axes = remember(signal, firstAxis) {
        List(3) { axis -> List(samples) { i -> signal.columns[(firstAxis + axis) * samples + i] * scale } }
    }
    val limit = axes.maxOf { axis -> axis.maxOf { kotlin.math.abs(it) } }.coerceAtLeast(scale)
    val colors = listOf(Palette.accent, Palette.effortColor, Palette.restColor)
    val baseline = Palette.hairline
    Text(stringResource(label), style = NoopType.caption, color = Palette.textSecondary)
    Canvas(Modifier.fillMaxWidth().height(64.dp)) {
        drawLine(baseline, Offset(0f, center.y), Offset(size.width, center.y))
        axes.forEachIndexed { axis, values ->
            val trace = Path().apply {
                values.forEachIndexed { index, sample ->
                    val x = size.width * index / (samples - 1)
                    val y = center.y - (sample / limit).toFloat() * center.y
                    if (index == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            drawPath(trace, colors[axis], style = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

private fun sessionTimeRange(session: GroundTruthCollector.SessionSummary): String {
    val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT)
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
    val from = java.util.Date(session.startedAtMs)
    val to = session.endedAtMs?.let { java.util.Date(it) }
    return if (to == null) {
        "${date.format(from)} · ${time.format(from)}–…"
    } else {
        "${date.format(from)} · ${time.format(from)}–${time.format(to)}"
    }
}

private fun pickDateTime(
    context: Context,
    initialMs: Long,
    minimumMs: Long,
    maximumMs: Long,
    onPicked: (Long) -> Unit,
) {
    val initial = java.util.Calendar.getInstance().apply { timeInMillis = initialMs }
    val dateDialog = DatePickerDialog(context, { _, year, month, day ->
        TimePickerDialog(context, { _, hour, minute ->
            val picked = java.util.Calendar.getInstance().apply {
                set(year, month, day, hour, minute, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis.coerceIn(minimumMs, maximumMs)
            onPicked(picked)
        }, initial.get(java.util.Calendar.HOUR_OF_DAY), initial.get(java.util.Calendar.MINUTE),
            android.text.format.DateFormat.is24HourFormat(context)).show()
    }, initial.get(java.util.Calendar.YEAR), initial.get(java.util.Calendar.MONTH),
        initial.get(java.util.Calendar.DAY_OF_MONTH))
    dateDialog.datePicker.minDate = minimumMs
    dateDialog.datePicker.maxDate = maximumMs
    dateDialog.show()
}

private fun diagnosticTime(epochMs: Long): String =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(epochMs))

private data class MarkerEditor(
    val sessionId: String,
    val markerId: String?,
    val atMs: Long,
    val type: String,
    val text: String,
)

private fun formatDuration(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1_000
    val hours = seconds / 3_600
    val minutes = (seconds % 3_600) / 60
    val tail = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, tail) else "%d:%02d".format(minutes, tail)
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun coverageText(stats: GroundTruthCollector.CaptureStats): String {
    val percent = if (stats.expectedSeconds == 0) 0.0 else 100.0 * stats.coveredSeconds / stats.expectedSeconds
    val startup = if (stats.startupSeconds > 0) stringResource(R.string.ground_truth_coverage_startup, stats.startupSeconds) else ""
    return stringResource(R.string.ground_truth_coverage, stats.coveredSeconds, stats.expectedSeconds,
        percent, stats.missingSeconds, startup)
}

@Composable
private fun markerTypeLabel(type: String): String = stringResource(when (type.lowercase()) {
    MARKER_START -> R.string.ground_truth_marker_start
    MARKER_END -> R.string.ground_truth_marker_end
    SET_START -> R.string.ground_truth_set_start
    SET_END -> R.string.ground_truth_set_end
    MARKER_ISSUE -> R.string.ground_truth_marker_issue
    else -> R.string.ground_truth_marker_moment
})

private const val MARKER_MOMENT = "moment"
private const val MARKER_START = "start"
private const val MARKER_END = "end"
private const val MARKER_ISSUE = "issue"

private const val EARLIEST_EXPORT_MS = 946_684_800_000L
