package de.gebites.core.api

import de.gebites.core.geo.MultiPolygonCoords
import kotlinx.serialization.Serializable

/**
 * One accepted claim of the append-only claim log: [coordinates] in GeoJSON MultiPolygon order.
 *
 * A claim the server matched as run together with earlier claims of other players carries the seq of their group's
 * root as [jointWith] and how it matched as [jointKind] (see [JointKind]; informational only). Solo claims carry
 * neither key, so they encode as before, and an older app ignores both.
 */
@Serializable
data class ClaimDto(
    val seq: Long,
    val playerId: String,
    val runId: String,
    val acceptedAtMs: Long,
    val coordinates: MultiPolygonCoords,
    val jointWith: Long? = null,
    val jointKind: String? = null,
    /**
     * Its owner deleted the run: the claim counts as never made, and the server no longer hands out its land
     * ([coordinates] empty). Omitted when false.
     */
    val retracted: Boolean = false,
    /**
     * This claim closes the loop of run [runId] by hand (rule 21): the land a straight line from the run's end back to
     * its start adds beyond the run's own claim, accepted when it was closed. Never joint. Omitted when false; an older
     * app takes it as an ordinary claim of its player.
     */
    val closing: Boolean = false,
    /** When the run ended, so its followers are not told of an old import (rule 45); null from an older server. */
    val runEndedAtMs: Long? = null,
)

/** How a joint claim was matched. */
object JointKind {
    /** Run at the same time, side by side. */
    const val TOGETHER = "together"

    /** The same course, started within a few hours of each other. */
    const val COURSE = "course"
}

/**
 * One event of the append-only link log: [kind] `void` (the claim [claimSeq] counts as solo from the start, a dispute),
 * `join` (it is linked to [withSeq]) or `retract` (its owner deleted the run: the claim counts as never made); the
 * last event per claim wins, and a retract is final. [playerId] made it at [atMs].
 */
@Serializable
data class LinkEventDto(
    val seq: Long,
    val kind: String,
    val claimSeq: Long,
    val withSeq: Long? = null,
    val playerId: String,
    val atMs: Long,
)

/** `POST /api/v1/links/void`: "we didn't run together" for the joint claim [claimSeq]. */
@Serializable
data class VoidLinkRequest(
    val claimSeq: Long,
)

/** `POST /api/v1/join-requests`: "we ran together" for my claim [fromClaimSeq] and another player's [toClaimSeq]. */
@Serializable
data class JoinProposal(
    val fromClaimSeq: Long,
    val toClaimSeq: Long,
)

/**
 * A request to make two claims joint by consent: [fromPlayerId] proposed it for their claim [fromClaimSeq] and
 * [toPlayerId]'s claim [toClaimSeq]; [toPlayerId] accepts or declines until [expiresAtMs]. [status] is one of
 * [JoinStatus].
 */
@Serializable
data class JoinRequestDto(
    val id: String,
    val fromPlayerId: String,
    val fromClaimSeq: Long,
    val toPlayerId: String,
    val toClaimSeq: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val status: String,
)

/** The states of a [JoinRequestDto]. */
object JoinStatus {
    const val OPEN = "open"
    const val ACCEPTED = "accepted"
    const val DECLINED = "declined"
    const val EXPIRED = "expired"
}
