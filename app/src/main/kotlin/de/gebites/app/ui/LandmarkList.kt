package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkState
import de.gebites.core.landmark.Landmarks
import de.gebites.core.notify.LandmarkNotices
import java.util.Locale

/**
 * A landmark proposal on the Landmarks screen: [name] and [icon] (a fallback for an icon the app does not know) at
 * [lon]/[lat], proposed by [proposer], with [approvals] yes and [rejections] no votes so far; it expires at
 * [expiresAtMs] unless decided before. [myVote] is my vote (null: none yet), [sending] while it is on its way;
 * [expired] and [rejected] for my own ended ones. [mine] is my own proposal, which I cannot vote on.
 */
@Immutable
data class ProposalUi(
    val id: String,
    val name: String,
    val icon: String,
    val lon: Double,
    val lat: Double,
    val proposer: OwnerUi,
    val approvals: Int,
    val expiresAtMs: Long,
    val rejections: Int = 0,
    val myVote: Boolean? = null,
    val sending: Boolean = false,
    val expired: Boolean = false,
    val mine: Boolean = false,
    val rejected: Boolean = false,
) {
    /** Expired or rejected: no longer open, it does not open on the map. */
    val ended: Boolean get() = expired || rejected
}

/**
 * The Landmarks screen. Its first section holds every pending proposal: [toVote], those of others (those without my
 * vote first, then those I voted on, which I may still change), then [mine], my own pending ones; each part expiring
 * first. [approved], the approved landmarks (those I hold first, then by distance); [ended], my proposals that expired
 * or were rejected in the last [Landmarks.ENDED_SHOWN_MS], the latest first. [nowMs] is the time they were built at,
 * for the time left.
 */
@Immutable
data class LandmarksUi(
    val toVote: List<ProposalUi> = emptyList(),
    val approved: List<LandmarkUi> = emptyList(),
    val mine: List<ProposalUi> = emptyList(),
    val nowMs: Long = 0,
    val ended: List<ProposalUi> = emptyList(),
) {
    /** The proposals that need my vote: the badge on the map counts them. */
    val needsVote: List<ProposalUi> get() = toVote.filter { it.myVote == null }

    /** The ones I voted on, still pending. */
    val voted: List<ProposalUi> get() = toVote.filter { it.myVote != null }

    /**
     * The pending proposal [id], of others or mine; null when there is none (approved, expired, rejected or gone): the
     * map shows only a pending one (see [ProposalViewController]).
     */
    fun pending(id: String): ProposalUi? = toVote.firstOrNull { it.id == id } ?: mine.firstOrNull { it.id == id }
}

/** How many proposals of [landmarks] need [meId]'s vote at [nowMs] (none without an identity). */
fun needsVoteCount(
    landmarks: List<LandmarkDto>,
    meId: String?,
    nowMs: Long,
): Int = if (meId == null) 0 else LandmarkNotices.needsVote(landmarks, meId, nowMs).size

/**
 * The Landmarks screen from the [landmarks] of the last sync and the [approved] ones as the map shows them (with
 * their holders now), for [meId] at [nowMs]. Approved landmarks I hold come first, then the rest by distance from
 * [near] (lon, lat; null: by name alone), then by name. [sending] are the proposals with a vote on its
 * way.
 */
fun buildLandmarksUi(
    landmarks: List<LandmarkDto>,
    approved: List<LandmarkUi>,
    owners: Owners,
    meId: String?,
    nowMs: Long,
    near: Pair<Double, Double>? = null,
    sending: Set<String> = emptySet(),
): LandmarksUi {
    if (meId == null) return LandmarksUi(nowMs = nowMs)

    fun ui(l: LandmarkDto) =
        ProposalUi(
            id = l.id,
            name = l.name,
            icon = landmarkIcon(l.icon),
            lon = l.lon,
            lat = l.lat,
            proposer = owners.resolve(l.proposedBy),
            approvals = l.votes.count { it.yes && it.playerId != l.proposedBy },
            rejections = l.votes.count { !it.yes && it.playerId != l.proposedBy },
            expiresAtMs = Landmarks.expiresAtMs(l),
            myVote = l.votes.firstOrNull { it.playerId == meId }?.yes,
            sending = l.id in sending,
            expired = Landmarks.stateAt(l, nowMs) == LandmarkState.EXPIRED,
            rejected = Landmarks.stateAt(l, nowMs) == LandmarkState.REJECTED,
            mine = l.proposedBy == meId,
        )
    val pending = landmarks.filter { Landmarks.stateAt(it, nowMs) == LandmarkState.PENDING }
    val toVote =
        pending
            .filter { it.proposedBy != meId }
            .map { ui(it) }
            // Without my vote first, then the one that expires first
            .sortedWith(compareBy({ it.myVote != null }, { it.expiresAtMs }, { it.id }))
    val minePending =
        pending
            .filter { it.proposedBy == meId }
            .sortedWith(compareBy({ it.proposedAtMs }, { it.id }))
            .map { ui(it) }
    val mineEnded =
        landmarks
            .filter { Landmarks.endedLatelyOf(it, meId, nowMs) }
            .sortedWith(compareByDescending<LandmarkDto> { Landmarks.endedAtMs(it, nowMs) }.thenBy { it.id })
            .map { ui(it) }
    val byDistance =
        near?.let { (lon, lat) -> compareBy<LandmarkUi> { Landmarks.distanceM(lon, lat, it.lon, it.lat) } }
            ?: compareBy<LandmarkUi> { 0 }
    val sorted =
        approved.sortedWith(
            compareBy<LandmarkUi> { it.holder?.members?.any { m -> m.isMe } != true }
                .then(byDistance)
                .thenBy { it.name.lowercase(Locale.ROOT) },
        )
    return LandmarksUi(toVote, sorted, minePending, nowMs, mineEnded)
}

/**
 * The [landmarks] of the last sync with the answers to my votes since ([answers], landmark id to the server's answer)
 * put in, so a vote shows at once. An answer goes once the synced landmark has my vote as late as the answer's, or is
 * approved or rejected, or is gone ([staleAnswers]).
 */
fun withAnswers(
    landmarks: List<LandmarkDto>,
    answers: Map<String, LandmarkDto>,
    meId: String?,
): List<LandmarkDto> {
    if (answers.isEmpty() || meId == null) return landmarks
    val stale = staleAnswers(landmarks, answers, meId)
    return landmarks.map { l -> answers[l.id]?.takeIf { l.id !in stale } ?: l }
}

/** The ids of [answers] the synced [landmarks] caught up with (see [withAnswers]). */
fun staleAnswers(
    landmarks: List<LandmarkDto>,
    answers: Map<String, LandmarkDto>,
    meId: String,
): Set<String> {
    val byId = landmarks.associateBy { it.id }
    return answers
        .filter { (id, answer) ->
            val synced = byId[id] ?: return@filter true
            val mine = synced.votes.firstOrNull { it.playerId == meId }
            val answered = answer.votes.firstOrNull { it.playerId == meId }
            synced.approvedAtMs != null ||
                synced.rejectedAtMs != null ||
                (mine != null && answered != null && mine.atMs >= answered.atMs)
        }.keys
}

/** Ms in an hour and a day, for the time a proposal has left. */
private const val HOUR_MS = 60 * 60 * 1000L
private const val DAY_MS = 24 * HOUR_MS

/** The time a proposal has left until [expiresAtMs] at [nowMs], as whole days (rounded up), or hours under a day. */
sealed interface TimeLeft {
    data class Days(
        val days: Int,
    ) : TimeLeft

    data class Hours(
        val hours: Int,
    ) : TimeLeft

    companion object {
        fun of(
            expiresAtMs: Long,
            nowMs: Long,
        ): TimeLeft {
            val left = (expiresAtMs - nowMs).coerceAtLeast(0)
            return if (left >= DAY_MS) {
                Days(((left + DAY_MS - 1) / DAY_MS).toInt())
            } else {
                Hours(((left + HOUR_MS - 1) / HOUR_MS).toInt().coerceAtLeast(1))
            }
        }
    }
}
