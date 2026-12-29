package de.gebites.core.api

import kotlinx.serialization.Serializable

/*
 * Reactions to landmark photos (rule 47). Routes: `GET /api/v1/landmark-photos/reactions` (with an `ETag`), what the
 * web app polls; `POST /api/v1/landmark-photos/{pictureId}/reaction`. The phone gets them as a part of its sync
 * ([SyncPartDto.reactions]). An older server has neither the routes (404) nor the part.
 */

/** The [reactions] to picture [pictureId] ([LandmarkPhotoDto.pictureId]), the oldest first. */
@Serializable
data class PhotoReactionsDto(
    val pictureId: String,
    val reactions: List<PhotoReactionDto>,
)

/**
 * The reaction of player [playerId] to a picture. [id] stays the same whatever they change, also when they take it back
 * and react again, so its adder is told once. [emoji] is a `Reaction` key (one the app does not know, from a newer
 * server, is not shown); null for a reaction taken back, which only the player who added the photo gets.
 */
@Serializable
data class PhotoReactionDto(
    val id: Long,
    val playerId: String,
    val emoji: String? = null,
)

/**
 * `POST /api/v1/landmark-photos/{pictureId}/reaction`: my reaction to the picture is [emoji] now, a `Reaction` key;
 * null takes it back. Idempotent. The answer is the picture's [PhotoReactionsDto].
 */
@Serializable
data class PhotoReactionChange(
    val emoji: String? = null,
)

/** The codes with which the server refuses a reaction, besides [LandmarkRefusals.NO_PHOTO] (404: no such picture). */
object ReactionRefusals {
    /** 400: not one of the emojis. */
    const val BAD_REACTION = "bad_reaction"

    /** 403: nobody reacts to a photo they added. */
    const val OWN_PHOTO = "own_photo"
}
