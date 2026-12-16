package de.gebites.core.notify

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkState
import de.gebites.core.landmark.Landmarks

/**
 * A proposal that needs this player's vote, or one of their own that was rejected: [proposerId] proposed [name]
 * ([landmarkId]).
 */
data class LandmarkNotice(
    val landmarkId: String,
    val name: String,
    val proposerId: String,
)

/**
 * The landmark proposals that need this player's vote, for the badge, the Landmarks screen and the notifications, and
 * their own proposals that were rejected, for a notification each. Pure.
 */
object LandmarkNotices {
    /**
     * The proposals of [landmarks] that need [meId]'s vote at [nowMs]: pending, proposed by someone else, and not voted
     * on by [meId] yet; oldest first.
     */
    fun needsVote(
        landmarks: List<LandmarkDto>,
        meId: String,
        nowMs: Long,
    ): List<LandmarkDto> =
        landmarks
            .filter { l ->
                l.proposedBy != meId &&
                    Landmarks.stateAt(l, nowMs) == LandmarkState.PENDING &&
                    l.votes.none { it.playerId == meId }
            }.sortedWith(compareBy({ it.proposedAtMs }, { it.id }))

    /**
     * What a sync tells [meId] about: the proposals that need their vote and are not in [notified] yet. Null
     * [notified] (no baseline: the first sync after installing, registering or rejoining) tells nothing, so proposals
     * from before only show in the badge.
     */
    fun toNotify(
        landmarks: List<LandmarkDto>,
        meId: String,
        notified: Set<String>?,
        nowMs: Long,
    ): List<LandmarkNotice> {
        if (notified == null) return emptyList()
        return needsVote(landmarks, meId, nowMs)
            .filter { it.id !in notified }
            .map { LandmarkNotice(it.id, it.name, it.proposedBy) }
    }

    /**
     * The proposals remembered as told after a sync: on the first one ([notified] null) every pending proposal of
     * others there is, else [notified] and [told]; either way only those still pending, so the set stays small.
     */
    fun notifiedAfter(
        landmarks: List<LandmarkDto>,
        meId: String,
        notified: Set<String>?,
        told: List<LandmarkNotice>,
        nowMs: Long,
    ): Set<String> {
        val pending =
            landmarks
                .filter { it.proposedBy != meId && Landmarks.stateAt(it, nowMs) == LandmarkState.PENDING }
                .mapTo(HashSet()) { it.id }
        val seen = notified ?: pending
        return (seen + told.map { it.landmarkId }) intersect pending
    }

    /**
     * What a sync tells [meId] about their own proposals: those of [landmarks] rejected and not in [notified] yet,
     * oldest rejection first. Null [notified] (no baseline, as for [toNotify]) tells nothing.
     */
    fun rejectedToNotify(
        landmarks: List<LandmarkDto>,
        meId: String,
        notified: Set<String>?,
        nowMs: Long,
    ): List<LandmarkNotice> {
        if (notified == null) return emptyList()
        return rejectedOf(landmarks, meId, nowMs)
            .filter { it.id !in notified }
            .sortedWith(compareBy({ it.rejectedAtMs }, { it.id }))
            .map { LandmarkNotice(it.id, it.name, it.proposedBy) }
    }

    /**
     * The rejected proposals remembered as told after a sync: on the first one ([notified] null) every rejected
     * proposal of [meId]'s there is, else [notified] and [told]; either way only those [landmarks] still hold (the
     * server answers them for [de.gebites.core.landmark.Landmarks.ENDED_SHOWN_MS]), so the set stays small and none is
     * told twice.
     */
    fun rejectedNotifiedAfter(
        landmarks: List<LandmarkDto>,
        meId: String,
        notified: Set<String>?,
        told: List<LandmarkNotice>,
        nowMs: Long,
    ): Set<String> {
        val rejected = rejectedOf(landmarks, meId, nowMs).mapTo(HashSet()) { it.id }
        val seen = notified ?: rejected
        return (seen + told.map { it.landmarkId }) intersect rejected
    }

    private fun rejectedOf(
        landmarks: List<LandmarkDto>,
        meId: String,
        nowMs: Long,
    ): List<LandmarkDto> =
        landmarks.filter { it.proposedBy == meId && Landmarks.stateAt(it, nowMs) == LandmarkState.REJECTED }
}
