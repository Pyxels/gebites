package de.gebites.core.api

import kotlinx.serialization.Serializable

/**
 * A landmark: a point with a [name] and an [icon] that earns its holder a bonus once approved (see
 * `de.gebites.core.landmark.Landmarks`). [proposedBy] proposed it at [proposedAtMs]; [votes] are the other players'
 * votes, one per player. [state] is one of [LandmarkState] as of the answer; [approvedAtMs] is set once approved, from
 * when it counts; [rejectedAtMs] once rejected (an app older than rejections does not know it and gets no rejected
 * proposal, see [LANDMARKS_WITH_REJECTED]). The [icon] is a name from `LandmarkIcons`; an unknown one (from a newer
 * server) stays as it is, and the app shows a fallback.
 */
@Serializable
data class LandmarkDto(
    val id: String,
    val name: String,
    val icon: String,
    val lon: Double,
    val lat: Double,
    val proposedBy: String,
    val proposedAtMs: Long,
    val votes: List<LandmarkVoteDto> = emptyList(),
    val state: String = LandmarkState.PENDING,
    val approvedAtMs: Long? = null,
    val rejectedAtMs: Long? = null,
)

/** [playerId]'s vote on a landmark proposal, yes or no, last changed at [atMs]. */
@Serializable
data class LandmarkVoteDto(
    val playerId: String,
    val yes: Boolean,
    val atMs: Long,
)

/** The states of a [LandmarkDto]. */
object LandmarkState {
    /** Proposed, waiting for votes. */
    const val PENDING = "pending"

    /** Approved by enough yes votes: it counts from [LandmarkDto.approvedAtMs] on. */
    const val APPROVED = "approved"

    /** Not approved in time; it never counts. */
    const val EXPIRED = "expired"

    /** Rejected by enough no votes: it never counts, and keeps nobody away. */
    const val REJECTED = "rejected"
}

/**
 * The query parameter with which `GET /api/v1/landmarks` also answers the caller's own rejected proposals (with the
 * value "1"). Apps older than rejections do not send it: they would take a rejected proposal for a pending one.
 */
const val LANDMARKS_WITH_REJECTED = "rejected"

/**
 * `POST /api/v1/landmarks`: proposes a landmark at [lon]/[lat]. [id] is a UUID chosen by the phone, so a retry returns
 * the stored proposal. The answer is the [LandmarkDto].
 */
@Serializable
data class LandmarkProposal(
    val id: String,
    val name: String,
    val icon: String,
    val lon: Double,
    val lat: Double,
)

/** `POST /api/v1/landmarks/{id}/vote`: yes or no on a pending proposal; a later vote replaces the earlier one. */
@Serializable
data class LandmarkVote(
    val yes: Boolean,
)

/** The codes with which the server refuses a landmark proposal or vote. */
object LandmarkRefusals {
    /** The name is empty or too long after trimming, or holds invisible characters. */
    const val BAD_NAME = "bad_name"

    /** The icon is not one of `LandmarkIcons`. */
    const val BAD_ICON = "bad_icon"

    /** The point is not a valid position. */
    const val BAD_POSITION = "bad_position"

    /**
     * Within the minimum distance of an approved landmark, a pending proposal, or the proposer's own proposal that
     * expired lately.
     */
    const val TOO_CLOSE = "too_close"

    /** The player has the most pending proposals already. */
    const val TOO_MANY_PENDING = "too_many_pending"

    /** The proposer cannot vote on their own proposal. */
    const val OWN_PROPOSAL = "own_proposal"

    /** The proposal is approved, expired or rejected already. */
    const val NOT_PENDING = "not_pending"

    /** No landmark with that id. */
    const val NO_LANDMARK = "no_landmark"

    /** Another player proposed a landmark with that id. */
    const val LANDMARK_CONFLICT = "landmark_conflict"
}
