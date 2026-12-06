package de.gebites.app.run

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import androidx.core.content.edit

/**
 * Whether Android may stop the recording in the background ([status]), and when the battery and background notice
 * last showed (SharedPreferences "recording_notices").
 */
class BackgroundCheck(
    context: Context,
) {
    private val context = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Battery optimisation and background restriction for this app, now. */
    fun status(): BackgroundStatus {
        val power = context.getSystemService(PowerManager::class.java)
        val activities = context.getSystemService(ActivityManager::class.java)
        return BackgroundStatus(
            batteryOptimized = power?.isIgnoringBatteryOptimizations(context.packageName) == false,
            backgroundRestricted = activities?.isBackgroundRestricted == true,
        )
    }

    /** Whether the notice shows before a run starts now ([RecordingNotices.backgroundNoticeDue]). */
    fun dueBeforeRun(
        status: BackgroundStatus,
        nowMs: Long,
    ): Boolean = RecordingNotices.backgroundNoticeDue(status, memo(), nowMs)

    /** The notice showed before a run at [nowMs]. */
    fun shown(nowMs: Long) {
        prefs.edit {
            putBoolean(KEY_SEEN, true)
            putLong(KEY_LAST_SHOWN, nowMs)
        }
    }

    /** "Don't show again": no more notices before runs (the settings still show the status). */
    fun neverAgain() {
        prefs.edit { putBoolean(KEY_NEVER, true) }
    }

    private fun memo() =
        BackgroundNoticeMemo(
            seen = prefs.getBoolean(KEY_SEEN, false),
            lastShownMs = if (prefs.contains(KEY_LAST_SHOWN)) prefs.getLong(KEY_LAST_SHOWN, 0L) else null,
            never = prefs.getBoolean(KEY_NEVER, false),
        )

    private companion object {
        const val PREFS = "recording_notices"
        const val KEY_SEEN = "background_seen"
        const val KEY_LAST_SHOWN = "background_last_shown_ms"
        const val KEY_NEVER = "background_never"
    }
}
