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
    /**
     * The photo changes of an approved landmark (rule 38), oldest first; which one shows is worked out by
     * `de.gebites.core.landmark.LandmarkPhotos`. Empty for a proposal. An app older than photos ignores them.
     */
    val photos: List<LandmarkPhotoDto> = emptyList(),
)

/**
 * A change of a landmark's photo (rules 38 to 40): [playerId] set the photo [pictureId] at [atMs], or removed the photo
 * of their holding then (a null [pictureId]). It belongs to the holding that covers [atMs] and has [playerId] among its
 * holders; the newest such change of a holding is its photo. [id] is a UUID the device chose; a new picture has its
 * change's id as [pictureId], and one used again (rule 40) the id of the change that first sent it. The picture
 * itself is `GET /api/v1/landmark-photos/{pictureId}`, a JPEG.
 */
@Serializable
data class LandmarkPhotoDto(
    val id: String,
    val playerId: String,
    val atMs: Long,
    val pictureId: String? = null,
)

/**
 * `POST /api/v1/landmarks/{id}/photo`: sets the photo of the caller's holding of the landmark. [jpeg] is a new picture
 * (base64, see [LandmarkPhotoLimits]); [reuse] the id of a picture of the caller's for that landmark, sent before (rule
 * 40); neither removes the holding's photo, deleting its picture everywhere. [id] is a UUID the device chose, so a
 * retry returns the stored change. The answer is the [LandmarkDto] with its photos.
 */
@Serializable
data class LandmarkPhotoChange(
    val id: String,
    val jpeg: String? = null,
    val reuse: String? = null,
    /**
     * For a removal: the picture shown when it was asked for. Only while the holding still shows it is it removed;
     * else (another photo came meanwhile) the removal changes nothing. Absent from older apps: whatever shows goes.
     */
    val removes: String? = null,
)

/** The limits of landmark photos (rule 41): what the devices make, and what the server takes. */
object LandmarkPhotoLimits {
    /** The long side of the JPEG a device makes, in pixels. */
    const val DEVICE_LONG_SIDE_PX = 1600

    /** The quality of the JPEG a device makes, 0 to 100. */
    const val DEVICE_QUALITY = 80

    /** The most bytes of a picture the server takes (before base64). */
    const val MAX_BYTES = 1024 * 1024

    /** The longest side of a picture the server takes, in pixels. */
    const val MAX_SIDE_PX = 2048

    /** The request body of [LandmarkPhotoChange]: the picture in base64 and a little more. */
    const val MAX_REQUEST_BYTES = MAX_BYTES / 3 * 4 + 8 * 1024

    /**
     * New pictures one player may send within 24 hours (rolling, by the server's clock), removed ones included; reuses
     * and removals are free.
     */
    const val PER_DAY = 20
}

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

    /** The caller does not hold the landmark (or it is no approved landmark): only its holders change its photo. */
    const val NOT_HOLDER = "not_holder"

    /** The photo is no JPEG the server takes (see [LandmarkPhotoLimits]). */
    const val BAD_PHOTO = "bad_photo"

    /** The picture to use again is none of the caller's for that landmark, or was removed. */
    const val NO_PHOTO = "no_photo"

    /** The caller sent [LandmarkPhotoLimits.PER_DAY] new pictures in the last 24 hours. */
    const val TOO_MANY_PHOTOS = "too_many_photos"

    /** Another change with that id is stored already, by another player or for another landmark. */
    const val PHOTO_CONFLICT = "photo_conflict"
}
