package de.gebites.core

import de.gebites.core.api.ApiLimits
import de.gebites.core.score.Season

/** When a player may delete their own run: the same answer on the phone (the button) and the server (the check). */
object RunDeletion {
    /**
     * Whether a run the server took at [acceptedAtMs] may still be deleted at [nowMs]: at most
     * [ApiLimits.DELETE_WINDOW_MS] later, and while its season is not final ([Season.isOpenFor]): a run of last
     * month can still be deleted in the first 48 hours of the next. Closing a run's loop by hand (rule 21) uses the
     * same window.
     */
    fun isOpen(
        acceptedAtMs: Long,
        nowMs: Long,
    ): Boolean =
        nowMs - acceptedAtMs <= ApiLimits.DELETE_WINDOW_MS &&
            Season.isOpenFor(acceptedAtMs, nowMs)

    /** The last moment a run the server took at [acceptedAtMs] may be deleted (or closed by hand): see [isOpen]. */
    fun closesAt(acceptedAtMs: Long): Long =
        minOf(acceptedAtMs + ApiLimits.DELETE_WINDOW_MS, Season.of(acceptedAtMs).finalAtMs - 1)
}
