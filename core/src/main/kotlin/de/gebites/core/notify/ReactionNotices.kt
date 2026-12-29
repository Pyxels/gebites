package de.gebites.core.notify

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.landmark.LandmarkPhotos
import de.gebites.core.landmark.Reaction

/**
 * Player [playerId] reacted with [reaction] to the player's photo [pictureId] of landmark [landmarkId], named
 * [landmarkName]; [id] is the reaction's.
 */
data class ReactionNotice(
    val id: Long,
    val pictureId: String,
    val landmarkId: String,
    val landmarkName: String,
    val playerId: String,
    val reaction: Reaction,
)

/**
 * The reactions to a player's photos they are told about (rule 47), once per picture and reacting player: a reaction
 * keeps its id when it is changed, taken back or set again. Pure.
 */
object ReactionNotices {
    /**
     * What a sync tells [meId]: the [reactions] of others to their photos of [landmarks] that are not in [notified]
     * yet, oldest first; one taken back is told once it is set again. Null [notified] (no baseline: the first look at
     * reactions of this device) tells nothing.
     */
    fun toNotify(
        reactions: List<PhotoReactionsDto>,
        landmarks: List<LandmarkDto>,
        meId: String,
        notified: Set<Long>?,
    ): List<ReactionNotice> {
        if (notified == null) return emptyList()
        return mine(reactions, landmarks, meId)
            .flatMap { (landmark, of) ->
                of.reactions.mapNotNull { r ->
                    val reaction = Reaction.of(r.emoji)?.takeIf { r.id !in notified && r.playerId != meId }
                    reaction?.let { ReactionNotice(r.id, of.pictureId, landmark.id, landmark.name, r.playerId, it) }
                }
            }.sortedBy { it.id }
    }

    /**
     * The reactions remembered as told after a sync: on the first one ([notified] null) all there are, those taken back
     * too, else [notified] and [told]; either way only those there still are, so the set stays small.
     */
    fun notifiedAfter(
        reactions: List<PhotoReactionsDto>,
        landmarks: List<LandmarkDto>,
        meId: String,
        notified: Set<Long>?,
        told: List<ReactionNotice>,
    ): Set<Long> {
        val ids = mine(reactions, landmarks, meId).flatMapTo(HashSet()) { (_, of) -> of.reactions.map { it.id } }
        val seen = notified ?: ids
        return (seen + told.map { it.id }) intersect ids
    }

    /** The [reactions] to the photos [meId] added, each with its landmark. */
    private fun mine(
        reactions: List<PhotoReactionsDto>,
        landmarks: List<LandmarkDto>,
        meId: String,
    ): List<Pair<LandmarkDto, PhotoReactionsDto>> =
        reactions.mapNotNull { of ->
            LandmarkPhotos.added(landmarks, of.pictureId)?.takeIf { it.second == meId }?.let { it.first to of }
        }
}
