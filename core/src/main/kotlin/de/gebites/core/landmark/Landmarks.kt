package de.gebites.core.landmark

import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.haversineM

/** The bonus of a held landmark: it scores like this many hectares of extra land, 20 points per day. */
const val LANDMARK_HA = 20.0

/** [LANDMARK_HA] in m², as the timeline counts land. */
const val LANDMARK_M2 = LANDMARK_HA * 10_000

/**
 * How near land must come to a landmark's point to hold it: unless a claim took it ([LANDMARK_TAKE_M]), the owners of
 * the nearest land within this many metres hold it (land covering the point is 0 m away).
 */
const val LANDMARK_REACH_M = 25.0

/**
 * How near a claim's land must come to a landmark's point to take it whoever's land covers the point: the edge of a
 * loop run past the point lies a few metres to either side of it, which GPS decides and not the runner. Those who took
 * it so hold it while they have land this near. Less than [LANDMARK_REACH_M].
 */
const val LANDMARK_TAKE_M = 10.0

/** An approved landmark as scoring sees it: its point, and from when it counts. */
data class LandmarkPoint(
    val id: String,
    val lon: Double,
    val lat: Double,
    val approvedAtMs: Long,
)

/**
 * The icon names a landmark can have. The app ships a drawing for each; a name it does not know (added by a newer
 * server) gets a fallback, so new names are additive. The server takes only these on a proposal.
 */
object LandmarkIcons {
    val ALL: List<String> =
        listOf(
            "tower",
            "church",
            "windmill",
            "bridge",
            "fountain",
            "statue",
            "tree",
            "viewpoint",
            "castle",
            "lighthouse",
            "cafe",
            "playground",
            "harbour",
            "stadium",
            "station",
            "museum",
            "market",
            "hill",
            "lake",
            "star",
            "gate",
            "ruin",
            "monument",
            "pool",
            "flag",
        )

    private val known = ALL.toHashSet()

    fun isKnown(icon: String): Boolean = icon in known
}

/**
 * The rules of landmarks, the same on the phone (what it offers) and the server (what it accepts). Players propose
 * landmarks; a proposal needs [YES_VOTES] yes votes from players other than the proposer, who cannot vote. Each player
 * has one vote and may change it while the proposal is pending. It is approved at the vote that makes [YES_VOTES] yes
 * votes and counts from that minute, rejected at the vote that makes [NO_VOTES] no votes; once either, it is decided
 * and no vote changes it. Neither within [EXPIRES_AFTER_MS] after it was proposed, it expires. A new proposal keeps
 * [MIN_DISTANCE_M] from every approved landmark and pending proposal, and from the proposer's own proposals that
 * expired in the last [REPROPOSE_AFTER_MS] (so nobody blocks a place by proposing it again and again; others may
 * propose there); a rejected proposal keeps nobody away. A player has at most [MAX_PENDING] pending proposals.
 */
object Landmarks {
    /** The most code points of a name, after trimming. */
    const val MAX_NAME_CHARS = 40

    /** Yes votes of other players that approve a proposal. */
    const val YES_VOTES = 2

    /** No votes of other players that reject a proposal. */
    const val NO_VOTES = 2

    /** A proposal not approved this long after it was proposed has expired. */
    const val EXPIRES_AFTER_MS = 7 * 24 * 60 * 60 * 1000L

    /** The least distance between a new proposal and an approved landmark or pending proposal. */
    const val MIN_DISTANCE_M = 300.0

    /** How long the proposer's own expired proposal still keeps their new ones [MIN_DISTANCE_M] away. */
    const val REPROPOSE_AFTER_MS = 30 * 24 * 60 * 60 * 1000L

    /** The most pending proposals one player may have. */
    const val MAX_PENDING = 3

    /** How long the proposer still sees their own expired or rejected proposal, from when it ended. */
    const val ENDED_SHOWN_MS = 30 * 24 * 60 * 60 * 1000L

    /** [raw] as a landmark name: normalised and trimmed like player names, 1 to [MAX_NAME_CHARS] code points. */
    fun normalizeName(raw: String): String? =
        de.gebites.core.api
            .normalizeName(raw, MAX_NAME_CHARS)

    /**
     * The state of [l] at [nowMs] (see [LandmarkState]): approved once it has an approval time, rejected once it has a
     * rejection time, else by its age.
     */
    fun stateAt(
        l: LandmarkDto,
        nowMs: Long,
    ): String =
        when {
            l.approvedAtMs != null -> LandmarkState.APPROVED
            l.rejectedAtMs != null -> LandmarkState.REJECTED
            nowMs - l.proposedAtMs >= EXPIRES_AFTER_MS -> LandmarkState.EXPIRED
            else -> LandmarkState.PENDING
        }

    /** When [l] expires, unless approved or rejected before. */
    fun expiresAtMs(l: LandmarkDto): Long = l.proposedAtMs + EXPIRES_AFTER_MS

    /** When [l] ended without being approved (expired or rejected) at [nowMs]; null while pending or once approved. */
    fun endedAtMs(
        l: LandmarkDto,
        nowMs: Long,
    ): Long? =
        when (stateAt(l, nowMs)) {
            LandmarkState.EXPIRED -> expiresAtMs(l)
            LandmarkState.REJECTED -> l.rejectedAtMs
            else -> null
        }

    /**
     * Whether [l] is an expired or rejected proposal of [playerId] that ended less than [ENDED_SHOWN_MS] before
     * [nowMs]: the proposer still sees it on the Landmarks screen.
     */
    fun endedLatelyOf(
        l: LandmarkDto,
        playerId: String,
        nowMs: Long,
    ): Boolean = l.proposedBy == playerId && endedAtMs(l, nowMs)?.let { nowMs - it < ENDED_SHOWN_MS } == true

    /** Whether [l] is an approved landmark or a pending proposal at [nowMs]: those keep every new proposal away. */
    private fun keepsAway(
        l: LandmarkDto,
        nowMs: Long,
    ): Boolean = stateAt(l, nowMs).let { it == LandmarkState.APPROVED || it == LandmarkState.PENDING }

    /** Great circle distance between two points in metres. */
    fun distanceM(
        lon1: Double,
        lat1: Double,
        lon2: Double,
        lat2: Double,
    ): Double = haversineM(TrackPoint(lat1, lon1, 0), TrackPoint(lat2, lon2, 0))

    /** Whether a point is within [MIN_DISTANCE_M] of an approved landmark or a pending proposal of [landmarks]. */
    fun tooClose(
        lon: Double,
        lat: Double,
        landmarks: Collection<LandmarkDto>,
        nowMs: Long,
    ): Boolean =
        landmarks.any {
            keepsAway(it, nowMs) && distanceM(lon, lat, it.lon, it.lat) < MIN_DISTANCE_M
        }

    /**
     * Whether [proposer] has an own proposal among [landmarks] that expired less than [REPROPOSE_AFTER_MS] before
     * [nowMs] within [MIN_DISTANCE_M] of the point.
     */
    fun recentlyExpiredNearby(
        lon: Double,
        lat: Double,
        proposer: String,
        landmarks: Collection<LandmarkDto>,
        nowMs: Long,
    ): Boolean =
        landmarks.any {
            it.proposedBy == proposer &&
                stateAt(it, nowMs) == LandmarkState.EXPIRED &&
                nowMs - expiresAtMs(it) < REPROPOSE_AFTER_MS &&
                distanceM(lon, lat, it.lon, it.lat) < MIN_DISTANCE_M
        }

    /** Whether ([lon], [lat]) is a position the game can use (finite, within the latitudes runs may have). */
    fun validPosition(
        lon: Double,
        lat: Double,
    ): Boolean =
        lon.isFinite() && lat.isFinite() && lon in -180.0..180.0 && lat in -ApiLimits.MAX_RUN_LAT..ApiLimits.MAX_RUN_LAT

    /**
     * Why [proposer] cannot propose a landmark named [name] with [icon] at ([lon], [lat]) at [nowMs], given the
     * [landmarks] so far: a [LandmarkRefusals] code, or null when it may.
     */
    fun proposalRefusal(
        name: String,
        icon: String,
        lon: Double,
        lat: Double,
        proposer: String,
        landmarks: Collection<LandmarkDto>,
        nowMs: Long,
    ): String? =
        when {
            normalizeName(name) == null -> LandmarkRefusals.BAD_NAME
            !LandmarkIcons.isKnown(icon) -> LandmarkRefusals.BAD_ICON
            else -> placeRefusal(lon, lat, proposer, landmarks, nowMs)
        }

    /**
     * Why [proposer] cannot propose a landmark at ([lon], [lat]) at [nowMs], whatever its name and icon, given the
     * [landmarks] so far: a [LandmarkRefusals] code, or null when the place may hold one. The app's picking mode
     * asks this while the map moves under its pin.
     */
    fun placeRefusal(
        lon: Double,
        lat: Double,
        proposer: String,
        landmarks: Collection<LandmarkDto>,
        nowMs: Long,
    ): String? =
        when {
            !validPosition(lon, lat) -> LandmarkRefusals.BAD_POSITION
            pendingOf(proposer, landmarks, nowMs) >= MAX_PENDING -> LandmarkRefusals.TOO_MANY_PENDING
            tooClose(lon, lat, landmarks, nowMs) -> LandmarkRefusals.TOO_CLOSE
            recentlyExpiredNearby(lon, lat, proposer, landmarks, nowMs) -> LandmarkRefusals.TOO_CLOSE
            else -> null
        }

    /**
     * The landmark of [landmarks] that keeps [proposer] from proposing at ([lon], [lat]) at [nowMs] (see
     * [placeRefusal]): the nearest approved landmark or pending proposal within [MIN_DISTANCE_M], else the nearest of
     * the proposer's own proposals that expired lately within it; null when none does.
     */
    fun blocker(
        lon: Double,
        lat: Double,
        proposer: String,
        landmarks: Collection<LandmarkDto>,
        nowMs: Long,
    ): LandmarkDto? {
        fun nearest(which: (LandmarkDto) -> Boolean): LandmarkDto? =
            landmarks
                .filter(which)
                .map { it to distanceM(lon, lat, it.lon, it.lat) }
                .filter { it.second < MIN_DISTANCE_M }
                .minByOrNull { it.second }
                ?.first
        return nearest { keepsAway(it, nowMs) }
            ?: nearest { recentlyExpiredNearby(lon, lat, proposer, listOf(it), nowMs) }
    }

    /** How many of [landmarks] are [proposer]'s pending proposals at [nowMs] (at most [MAX_PENDING] are allowed). */
    fun pendingOf(
        proposer: String,
        landmarks: Collection<LandmarkDto>,
        nowMs: Long,
    ): Int = landmarks.count { it.proposedBy == proposer && stateAt(it, nowMs) == LandmarkState.PENDING }

    /** Why [playerId] cannot vote on [l] at [nowMs]: a [LandmarkRefusals] code, or null when they may. */
    fun voteRefusal(
        l: LandmarkDto,
        playerId: String,
        nowMs: Long,
    ): String? =
        when {
            l.proposedBy == playerId -> LandmarkRefusals.OWN_PROPOSAL
            stateAt(l, nowMs) != LandmarkState.PENDING -> LandmarkRefusals.NOT_PENDING
            else -> null
        }

    /**
     * [l] with [playerId]'s vote [yes] at [nowMs], replacing an earlier vote of theirs: approved at [approveAtMs]
     * (default [nowMs]) when it now has [YES_VOTES] yes votes, rejected at [nowMs] when it now has [NO_VOTES] no votes.
     * The vote must be allowed ([voteRefusal]). The server passes an [approveAtMs] no earlier than its last claim, so a
     * clock that stepped back never approves into the past.
     */
    fun withVote(
        l: LandmarkDto,
        playerId: String,
        yes: Boolean,
        nowMs: Long,
        approveAtMs: Long = nowMs,
    ): LandmarkDto {
        val refusal = voteRefusal(l, playerId, nowMs)
        require(refusal == null) { "vote refused: $refusal" }
        val vote = LandmarkVoteDto(playerId, yes, nowMs)
        val votes =
            if (l.votes.any { it.playerId == playerId }) {
                l.votes.map { if (it.playerId == playerId) vote else it }
            } else {
                l.votes + vote
            }
        val approved = votes.count { it.yes && it.playerId != l.proposedBy } >= YES_VOTES
        val rejected = !approved && votes.count { !it.yes && it.playerId != l.proposedBy } >= NO_VOTES
        return l.copy(
            votes = votes,
            state =
                when {
                    approved -> LandmarkState.APPROVED
                    rejected -> LandmarkState.REJECTED
                    else -> LandmarkState.PENDING
                },
            approvedAtMs = if (approved) approveAtMs else null,
            rejectedAtMs = if (rejected) nowMs else null,
        )
    }

    /** The approved landmarks of [landmarks], as scoring needs them. */
    fun scored(landmarks: Collection<LandmarkDto>): List<LandmarkPoint> =
        landmarks.mapNotNull { l -> l.approvedAtMs?.let { LandmarkPoint(l.id, l.lon, l.lat, it) } }
}
