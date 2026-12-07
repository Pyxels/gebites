package de.gebites.core.joint

import de.gebites.core.api.ApiLimits
import de.gebites.core.score.Season

/**
 * When "we didn't run together" is allowed: the same answer on the phone (the button) and the server (the check). A
 * link can be voided [ApiLimits.DISPUTE_WINDOW_MS] after it was made, and never once the season of the voided claim
 * is final.
 *
 * The cut at finality is a guard: with the 24 hour limits it cannot bind on real data. A link is made at the claim's
 * acceptance (a match) or at a join, which needs the later claim to be at most 24 hours old; so it is at most 24
 * hours after the claim, and its window ends at most 48 hours after it, before the claim's season is final (48 hours
 * after its end). The guard keeps the rule true should the windows ever change.
 */
object DisputeWindow {
    /** The last moment a link made at [linkedAtMs] on a claim accepted at [claimAtMs] can be voided. */
    fun closesAt(
        linkedAtMs: Long,
        claimAtMs: Long,
    ): Long = minOf(linkedAtMs + ApiLimits.DISPUTE_WINDOW_MS, Season.of(claimAtMs).finalAtMs - 1)

    /** Whether that link can still be voided at [nowMs]. */
    fun isOpen(
        linkedAtMs: Long,
        claimAtMs: Long,
        nowMs: Long,
    ): Boolean = nowMs <= closesAt(linkedAtMs, claimAtMs)
}
