package de.gebites.app.notify

import de.gebites.app.run.ClaimState
import de.gebites.core.api.ApiLimits
import de.gebites.core.joint.DisputeWindow

/**
 * Another player's run was matched as run together with this player's: [partnerIds] now share [m2] with this player
 * through claim [claimSeq]. [disputeSeq] is the link "we didn't run together" voids (see
 * [SharedNotices.disputeTarget]), [disputable] while its window is open (a hint: the server decides).
 */
data class SharedNotice(
    val claimSeq: Long,
    val partnerIds: List<String>,
    val m2: Double,
    val disputeSeq: Long,
    val disputable: Boolean,
)

/** Which runs of others were found to be shared with this player, for the notifications. Pure. */
object SharedNotices {
    /**
     * The joint claims of others after [lastNotifiedSeq] that [meId] co-owns, with a shared part of at least [min].
     */
    fun collect(
        state: ClaimState,
        meId: String,
        lastNotifiedSeq: Long,
        nowMs: Long,
        min: Double = TakenNotices.MIN_M2,
    ): List<SharedNotice> =
        state.effects.values
            .filter { e ->
                e.seq > lastNotifiedSeq && e.playerId != meId && e.jointWith != null && meId in e.owners &&
                    e.sharedM2 >= min
            }.sortedBy { it.seq }
            .mapNotNull { e ->
                val root = e.jointWith ?: return@mapNotNull null
                val mine =
                    (listOf(root) + state.groups[root].orEmpty())
                        .firstOrNull { state.claimsBySeq[it]?.playerId == meId } ?: return@mapNotNull null
                val target = disputeTarget(mine, e.seq, root)
                SharedNotice(
                    claimSeq = e.seq,
                    partnerIds = e.owners - meId,
                    m2 = e.sharedM2,
                    disputeSeq = target,
                    disputable = isDisputable(state, target, nowMs),
                )
            }

    /**
     * Which link "we didn't run together" voids between my claim [mySeq] and their claim [theirSeq] of the group
     * [root]: mine (I leave the group), unless mine is the root; then theirs (they leave).
     */
    fun disputeTarget(
        mySeq: Long,
        theirSeq: Long,
        root: Long,
    ): Long = if (mySeq == root) theirSeq else mySeq

    /**
     * Whether the joint member [seq]'s link can still be voided: less than [ApiLimits.DISPUTE_WINDOW_MS] old, and its
     * season not final ([DisputeWindow]).
     */
    fun isDisputable(
        state: ClaimState,
        seq: Long,
        nowMs: Long,
    ): Boolean {
        val linkedAt = state.linkedAt[seq] ?: return false
        val claimAt = state.claimsBySeq[seq]?.acceptedAtMs ?: linkedAt
        return DisputeWindow.isOpen(linkedAt, claimAt, nowMs)
    }
}
