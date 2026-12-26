package de.gebites.core.notify

import de.gebites.core.joint.LinkEvents
import de.gebites.core.story.ClaimState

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
     * [collect] for the card on the map: without the claims joined by consent of [meId], whose request and answer said
     * it already. One that others of the group joined is told.
     */
    fun matched(
        state: ClaimState,
        meId: String,
        afterSeq: Long,
        nowMs: Long,
    ): List<SharedNotice> {
        val joined =
            state.links
                .filter { e ->
                    e.kind == LinkEvents.JOIN &&
                        (e.playerId == meId || e.withSeq?.let { state.claimsBySeq[it]?.playerId } == meId)
                }.mapTo(HashSet()) { it.claimSeq }
        return collect(state, meId, afterSeq, nowMs).filter { it.claimSeq !in joined }
    }

    /** See [de.gebites.core.story.disputeTarget]. */
    fun disputeTarget(
        mySeq: Long,
        theirSeq: Long,
        root: Long,
    ): Long =
        de.gebites.core.story
            .disputeTarget(mySeq, theirSeq, root)

    /** See [de.gebites.core.story.isDisputable]. */
    fun isDisputable(
        state: ClaimState,
        seq: Long,
        nowMs: Long,
    ): Boolean =
        de.gebites.core.story
            .isDisputable(state, seq, nowMs)
}
