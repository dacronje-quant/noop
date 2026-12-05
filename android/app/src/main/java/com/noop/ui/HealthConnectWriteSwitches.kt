package com.noop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ingest.HealthWriteKind
import com.noop.ui.theme.NoopType
import com.noop.ui.theme.Palette

/**
 * Per-data-type write switches shown under the master Health Connect writeback switch.
 * Mirrors iOS `AppleHealthWriteSwitches`.
 */
@Composable
fun HealthConnectWriteSwitches(
    enabledKinds: Set<HealthWriteKind>,
    onToggle: (HealthWriteKind, Boolean) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider(color = Palette.hairline)
        for (kind in HealthWriteKind.entries) {
            val titleRes = kind.titleRes()
            val noteRes = kind.noteRes()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        uiString(titleRes),
                        style = NoopType.subhead,
                        color = Palette.textPrimary,
                    )
                    if (noteRes != null) {
                        Text(
                            uiString(noteRes),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                    }
                }
                Switch(
                    checked = kind in enabledKinds,
                    onCheckedChange = { on -> onToggle(kind, on) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Palette.surfaceBase,
                        checkedTrackColor = Palette.accent,
                        uncheckedThumbColor = Palette.textSecondary,
                        uncheckedTrackColor = Palette.surfaceInset,
                        uncheckedBorderColor = Palette.hairline,
                    ),
                )
            }
        }
        Text(
            uiString(R.string.health_connect_write_stays),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
    }
}

private fun HealthWriteKind.titleRes(): Int = when (this) {
    HealthWriteKind.SLEEP -> R.string.health_connect_type_sleep
    HealthWriteKind.HEART_RATE -> R.string.health_connect_type_heart_rate
    HealthWriteKind.VITALS -> R.string.health_connect_write_vitals
    HealthWriteKind.WORKOUTS -> R.string.health_connect_type_workouts
    HealthWriteKind.WEIGHT -> R.string.health_connect_type_weight
    HealthWriteKind.STEPS -> R.string.health_connect_type_steps
}

private fun HealthWriteKind.noteRes(): Int? = when (this) {
    HealthWriteKind.VITALS -> R.string.health_connect_write_vitals_detail
    HealthWriteKind.STEPS -> R.string.health_connect_write_steps_note
    else -> null
}
