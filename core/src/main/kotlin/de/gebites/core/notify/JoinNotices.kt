package de.gebites.core.notify

import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.joint.LinkEvents
import de.gebites.core.story.ClaimState

/** An incoming "we ran together" request: [fromPlayerId] asks, the claims overlap by [overlapM2]. */
data class JoinNotice(
    val requestId: String,
    val fromPlayerId: String,
    val overlapM2: Double,
)

/** [partnerId] accepted a request of this player (link event [eventSeq]): the runs are shared now. */
data class AcceptedNotice(
    val eventSeq: Long,
    val partnerId: String,
)

/** Join requests and accepted joins for the notifications and the map. Pure. */
object JoinNotices {
    /** The open requests to [meId] that have not expired by [nowMs], oldest first. */
    fun incoming(
        requests: List<JoinRequestDto>,
        meId: String,
        nowMs: Long,
    ): List<JoinRequestDto> =
        requests
            .filter { it.toPlayerId == meId && it.status == JoinStatus.OPEN && it.expiresAtMs > nowMs }
            .sortedBy { it.createdAtMs }

    /** The incoming requests not in [notified] yet, with their overlap from [state] (0 when a claim is not held). */
    fun toNotify(
        requests: List<JoinRequestDto>,
        meId: String,
        notified: Set<String>,
        state: ClaimState,
        nowMs: Long,
    ): List<JoinNotice> =
        incoming(requests, meId, nowMs)
            .filter { it.id !in notified }
            .map { JoinNotice(it.id, it.fromPlayerId, overlapM2(state, it)) }

    /** The land the two claims of [request] have in common, m²; 0 when the log does not hold both. */
    fun overlapM2(
        state: ClaimState,
        request: JoinRequestDto,
    ): Double {
        if (request.fromClaimSeq in state.retracted || request.toClaimSeq in state.retracted) return 0.0
        val a = state.claimsBySeq[request.fromClaimSeq] ?: return 0.0
        val b = state.claimsBySeq[request.toClaimSeq] ?: return 0.0
        return try {
            JoinCandidates.overlapM2(a, b)
        } catch (_: IllegalArgumentException) {
            0.0
        }
    }

    /**
     * `join` events after [afterSeq] made by others on a claim of [meId]: requests of mine they accepted. Joins of a
     * claim deleted since are no news.
     */
    fun accepted(
        state: ClaimState,
        meId: String,
        afterSeq: Long,
    ): List<AcceptedNotice> =
        state.links
            .filter { e ->
                e.seq > afterSeq && e.kind == LinkEvents.JOIN && e.playerId != meId &&
                    e.claimSeq !in state.retracted && e.withSeq?.let { it in state.retracted } != true &&
                    (
                        state.claimsBySeq[e.claimSeq]?.playerId == meId ||
                            e.withSeq?.let { state.claimsBySeq[it]?.playerId } == meId
                    )
            }.map { AcceptedNotice(it.seq, it.playerId) }

    /** [accepted] for the card on the map: only while that join still holds (not disputed since). */
    fun acceptedStanding(
        state: ClaimState,
        meId: String,
        afterSeq: Long,
    ): List<AcceptedNotice> {
        // The last join or dispute of a claim is the one in force
        val inForce =
            state.links
                .filter { it.kind == LinkEvents.JOIN || it.kind == LinkEvents.VOID }
                .groupBy { it.claimSeq }
                .mapNotNull { (claim, events) ->
                    events.maxBy { it.seq }.seq.takeIf { state.effects[claim]?.jointWith != null }
                }.toSet()
        return accepted(state, meId, afterSeq).filter { it.eventSeq in inForce }
    }
}
