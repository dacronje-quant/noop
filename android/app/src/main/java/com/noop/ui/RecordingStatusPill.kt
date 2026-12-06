package com.noop.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.ble.GroundTruthImuStatus
import com.noop.testcentre.GroundTruthCollector
import kotlinx.coroutines.delay
import java.util.Locale

// MARK: - Sensor-recording indicator
//
// A 5/MG raw-data session runs for minutes to hours and outlives whichever screen started it, so "am I
// recording?" must be answerable from ANY screen, not only from inside the collector. The shell shows
// this pill above every screen while a session is active; tapping it opens the collector. Twin of the
// Apple `RecordingStatusPill`.
//
// The pill reads the collector's own persisted session state rather than a UI flag, so it shows exactly
// what the collector will export: if the session is active on disk, the pill is up.

internal enum class SensorRecordingPhase(val label: Int) {
    WAITING(R.string.ground_truth_waiting_motion),
    RECORDING(R.string.recording_chip_title_recording),
    PAUSED(R.string.ground_truth_capture_paused);

    companion object {
        fun resolve(id: String, connected: Boolean, status: GroundTruthImuStatus, now: Long): SensorRecordingPhase {
            if (!connected) return PAUSED
            if (id != status.sessionId) return WAITING
            val last = status.lastRealtimeSampleAtMs ?: return WAITING
            return if (status.requested && now - last in 0L..4_000L) RECORDING else PAUSED
        }
    }
}

@Composable
internal fun rememberActiveRecording(): GroundTruthCollector.Snapshot? {
    val context = LocalContext.current
    val collector = remember { GroundTruthCollector.from(context) }
    val snapshots = remember(collector) { collector.observeSnapshot() }
    val snapshot by snapshots.collectAsStateWithLifecycle(collector.snapshot())
    return snapshot.takeIf { it.active && it.sessionId != null }
}

@Composable
internal fun RecordingStatusPill(
    session: GroundTruthCollector.Snapshot,
    connected: Boolean,
    status: GroundTruthImuStatus,
    onOpen: () -> Unit,
) {
    val startedAtMs = session.startedAtMs
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val phase = SensorRecordingPhase.resolve(requireNotNull(session.sessionId), connected, status, now)
    val label = stringResource(phase.label)
    val elapsed = formatRecordingElapsed(now - startedAtMs)
    val red = if (phase == SensorRecordingPhase.RECORDING) Palette.recording else Palette.statusWarning
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(Palette.surfaceRaised)
            .background(red.copy(alpha = if (Palette.isLight) 0.10f else 0.18f))
            .border(1.dp, red.copy(alpha = 0.55f), shape)
            .clickable(role = Role.Button, onClick = onOpen)
            // One TalkBack stop that reads "Recording" and the time. Deliberately NOT a live region: the
            // time changes every second, and a live region would announce every tick.
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (phase == SensorRecordingPhase.RECORDING) RecordingDot(red)
        else Box(Modifier.size(10.dp).clip(CircleShape).background(red))
        Text(label.uppercase(), style = NoopType.overline, color = Palette.textPrimary)
        Text(
            elapsed,
            style = NoopType.captionNumber.copy(fontWeight = FontWeight.Bold),
            color = Palette.textPrimary,
        )
    }
}

/** The red dot. It pulses, except when [rememberPoseStill] poses the UI still (Reduce Motion, battery
 *  saver, "Reduce motion in NOOP"): then it is a solid dot and no infinite transition is created at all,
 *  so nothing keeps running a frame loop underneath it. Twin of Apple `RecordingDot`. */
@Composable
private fun RecordingDot(red: Color) {
    val dot = Modifier.size(10.dp)
    if (rememberPoseStill()) {
        Box(dot.clip(CircleShape).background(red))
    } else {
        val pulse = rememberInfiniteTransition()
        val alpha = pulse.animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 800), RepeatMode.Reverse),
        )
        // Read inside graphicsLayer, a deferred read: the pulse redraws the layer, never recomposes.
        Box(dot.graphicsLayer { this.alpha = alpha.value }.clip(CircleShape).background(red))
    }
}

/** Elapsed time as `MM:SS`, or `H:MM:SS` from an hour on. Negative input (a clock step) clamps to zero.
 *  Locale.ROOT so the digits are always ASCII. Twin of Apple `RecordingElapsed.format(ms:)`. */
internal fun formatRecordingElapsed(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1_000L
    val h = total / 3_600L
    val m = (total % 3_600L) / 60L
    val s = total % 60L
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}
