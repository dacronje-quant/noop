package com.noop.ingest

import android.content.Context
import com.noop.ui.NoopPrefs

/**
 * The kinds of data NOOP writes to Health Connect — byte-for-byte mirror of Swift `HealthWriteKind`.
 *
 * Every incumbent kind starts ON by default under the master Health Connect writeback switch;
 * [STEPS] starts OFF and requests `WRITE_STEPS` only when switched on.
 */
enum class HealthWriteKind(val id: String, val onByDefault: Boolean) {
    SLEEP("sleep", true),
    HEART_RATE("heartRate", true),
    VITALS("vitals", true),
    WORKOUTS("workouts", true),
    WEIGHT("weight", true),
    STEPS("steps", false);

    fun isEnabled(context: Context): Boolean = NoopPrefs.hcWriteKind(context, id, onByDefault)

    fun setEnabled(context: Context, on: Boolean) {
        NoopPrefs.setHcWriteKind(context, id, on)
    }

    companion object {
        fun enabledSet(context: Context): Set<HealthWriteKind> =
            entries.filter { it.isEnabled(context) }.toSet()

        fun byId(id: String): HealthWriteKind? = entries.firstOrNull { it.id == id }
    }
}
