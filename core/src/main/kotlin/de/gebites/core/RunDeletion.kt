package de.gebites.core

import de.gebites.core.api.ApiLimits
import de.gebites.core.score.Season

/** When a player may delete their own run: the same answer on the phone (the button) and the server (the check). */
object RunDeletion {
    /**
     * Whether a run the server took at [acceptedAtMs] may still be deleted at [nowMs]: at most
     * [ApiLimits.DELETE_WINDOW_MS] later, and while its season is the current one (finished seasons stay frozen).
     */
    fun isOpen(
        acceptedAtMs: Long,
        nowMs: Long,
    ): Boolean =
        nowMs - acceptedAtMs <= ApiLimits.DELETE_WINDOW_MS &&
            Season.of(acceptedAtMs) == Season.of(nowMs)
}
