package de.gebites.app.sync

/**
 * How long the app on screen waits before its next sync: a minute normally, and while syncs fail (offline, the server
 * down) twice as long after each failure in a row, up to [MAX_MS]. The count starts over on success, when the network
 * comes back and when the app comes on screen.
 */
object SyncPolling {
    const val INTERVAL_MS = 60_000L
    const val MAX_MS = 5 * 60_000L

    /** The wait after [failures] failed syncs in a row (0: the last one went through). */
    fun delayMs(failures: Int): Long {
        if (failures <= 0) return INTERVAL_MS
        // 2, 4, then the cap; the shift is bounded so it cannot overflow
        val factor = 1L shl failures.coerceAtMost(MAX_SHIFT)
        return (INTERVAL_MS * factor).coerceAtMost(MAX_MS)
    }

    /**
     * The failures in a row after a sync that ended in [status], [previous] before it. Only no answer and server errors
     * count (waiting helps there); a refused or unexpected failure, or a sync that went through ([okMoved]: the last
     * good sync time moved, as when only an upload failed), starts over.
     */
    fun failuresAfter(
        previous: Int,
        status: SyncStatus,
        okMoved: Boolean,
    ): Int {
        val waitHelps = status is SyncStatus.Failed && status.reason in BACK_OFF
        return if (waitHelps && !okMoved) previous + 1 else 0
    }

    private val BACK_OFF = setOf(SyncFailure.Network, SyncFailure.Server, SyncFailure.OldServer)

    private const val MAX_SHIFT = 8
}
