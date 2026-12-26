package de.gebites.core.notify

import de.gebites.core.story.ClaimState

/** Followed player [playerId] claimed [m2] with run [runId], claimed first by claim [claimSeq]. */
data class FollowNotice(
    val claimSeq: Long,
    val runId: String,
    val playerId: String,
    val m2: Double,
)

/** Which runs of followed players claimed land (rule 45), for the notifications. Pure. */
object FollowNotices {
    /** A run that ended longer ago is no news: somebody importing their last week tells nobody. */
    const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    /**
     * The runs of the players in [follows] (since when each is followed, by id) that first claimed land after
     * [lastNotifiedSeq] and since they are followed, oldest first, each once: closing by hand tells of a run that had
     * no claim, not again of one that had. Left out are runs that ended more than [MAX_AGE_MS] before [nowMs], those
     * that took land from the player ([meId]), who is told that, and those run together with them.
     */
    fun collect(
        state: ClaimState,
        meId: String,
        follows: Map<String, Long>,
        lastNotifiedSeq: Long,
        nowMs: Long,
    ): List<FollowNotice> {
        if (follows.isEmpty()) return emptyList()
        val fresh =
            state.claims.filter {
                it.seq > lastNotifiedSeq && it.playerId in follows && it.playerId != meId && state.counts(it) &&
                    nowMs - (it.runEndedAtMs ?: it.acceptedAtMs) <= MAX_AGE_MS
            }
        if (fresh.isEmpty()) return emptyList()
        val runIds = fresh.mapTo(HashSet()) { it.runId }
        val claimsOf = state.claims.filter { it.runId in runIds && state.counts(it) }.groupBy { it.runId }
        val taking = TakenNotices.claimSeqs(state.effects.values, meId, lastNotifiedSeq).toSet()
        return claimsOf.values
            .mapNotNull { claims ->
                val first = claims.minBy { it.seq }
                if (first.seq <= lastNotifiedSeq || first.acceptedAtMs < follows.getValue(first.playerId)) {
                    return@mapNotNull null
                }
                if (claims.any { it.seq in taking || runWith(state, it.seq, meId) }) return@mapNotNull null
                val m2 = claims.sumOf { state.effects[it.seq]?.claimM2 ?: 0.0 }
                FollowNotice(first.seq, first.runId, first.playerId, m2)
            }.sortedBy { it.claimSeq }
    }

    /** Whether claim [seq] is in a group run together with [meId], whoever's run came first. */
    private fun runWith(
        state: ClaimState,
        seq: Long,
        meId: String,
    ): Boolean {
        val root = state.rootOf(seq)
        return (state.groups[root].orEmpty() + root).any { state.claimsBySeq[it]?.playerId == meId }
    }
}
