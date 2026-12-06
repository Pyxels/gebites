package de.gebites.app.run

/** Whether Android may stop the recording in the background. */
data class BackgroundStatus(
    /** Battery optimisation is on for the app (not "Unrestricted"). */
    val batteryOptimized: Boolean,
    /** The user restricted the app's background use. */
    val backgroundRestricted: Boolean,
) {
    val ok: Boolean get() = !batteryOptimized && !backgroundRestricted
}

/** What is remembered about the battery and background notice. */
data class BackgroundNoticeMemo(
    /** Shown at least once (before the first run). */
    val seen: Boolean = false,
    /** When it was last shown before a run, by the wall clock. */
    val lastShownMs: Long? = null,
    /** "Don't show again" was tapped. */
    val never: Boolean = false,
)

/** When to show the battery and background notice and the "Run interrupted" notification. Pure. */
object RecordingNotices {
    /** The notice shows at most once in this time before runs. */
    const val NOTICE_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /**
     * Whether the notice shows before a run starts at [nowMs]: never after "Don't show again"; before the first run
     * whatever [status] says; later only while the problem persists, at most once per [NOTICE_INTERVAL_MS] (a clock
     * set back counts as a day gone).
     */
    fun backgroundNoticeDue(
        status: BackgroundStatus,
        memo: BackgroundNoticeMemo,
        nowMs: Long,
    ): Boolean {
        if (memo.never) return false
        if (!memo.seen) return true
        if (status.ok) return false
        val last = memo.lastShownMs ?: return true
        return nowMs - last >= NOTICE_INTERVAL_MS || nowMs < last
    }

    /**
     * The key of an interrupted run to notify about, or null: a run that records (not paused: a paused run loses
     * nothing) while the location service is not running and the app is not on screen (it restarts the service on
     * resume). The key is the run id plus its last fix time, so one interruption notifies once; [lastNotified] is the
     * key notified last.
     */
    fun interruptToNotify(
        state: RecordingState,
        serviceRunning: Boolean,
        foreground: Boolean,
        lastNotified: String?,
    ): String? {
        val run = state as? RecordingState.Recording ?: return null
        if (run.paused || serviceRunning || foreground) return null
        val key = "${run.id}@${run.points.lastOrNull()?.tMs ?: run.startedAtMs}"
        return key.takeIf { it != lastNotified }
    }
}
