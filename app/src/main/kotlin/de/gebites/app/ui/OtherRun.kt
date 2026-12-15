package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.TrackPoint
import de.gebites.core.haversineM
import de.gebites.core.pathLengthM
import de.gebites.core.score.Season
import de.gebites.core.segmentGapsMs
import de.gebites.core.story.countedClaimsOf
import de.gebites.core.story.runLandOf
import de.gebites.core.story.runStoryOf
import org.locationtech.jts.geom.MultiPolygon

/** The numbers of a run worked out from its track: its times, distance, moving and paused time and pace. */
@Immutable
data class TrackStatsUi(
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceM: Double,
    val movingMs: Long,
    val pausedMs: Long,
    /** Moving time per kilometre; null below 100 m. */
    val paceMsPerKm: Long?,
)

/** Where the track of another player's run stands: asked for, there (with its numbers), or not to be had. */
sealed interface OtherTrackUi {
    data object Loading : OtherTrackUi

    /** No answer (offline), an older server, or a run the server no longer has: only the land shows. */
    data object Missing : OtherTrackUi

    @Immutable
    data class Loaded(
        val track: PlayerTrackUi,
        val stats: TrackStatsUi,
    ) : OtherTrackUi
}

/**
 * The detail of another player's run (or of mine when this phone does not have it), from the synced claim log: its
 * [runner], when the server took it ([acceptedAtMs], the day shown until the track tells the run's own times), the land
 * it claimed ([claimM2], its closing by hand counted in) and the [facts] as my own run's detail shows them (from whom,
 * shared with, "we didn't run together" when I ran it with them), [closed] when its loop was closed by hand, its whole
 * [land] and its [track] once loaded. For my run that is only on the server, [mine] is its "My runs" row: where it came
 * from and Delete.
 */
@Immutable
data class OtherRunUi(
    val runId: String,
    val runner: OwnerUi,
    val acceptedAtMs: Long,
    val claimM2: Double,
    val facts: RunClaimFacts,
    val closed: ClosedByHandUi?,
    val land: MultiPolygon,
    val track: OtherTrackUi = OtherTrackUi.Loading,
    val mine: MyRunUi? = null,
) {
    /** The run's track as the map draws it, null until loaded. */
    val trackUi: PlayerTrackUi? get() = (track as? OtherTrackUi.Loaded)?.track

    /** The numbers from the track, null until loaded. */
    val stats: TrackStatsUi? get() = (track as? OtherTrackUi.Loaded)?.stats
}

/**
 * The run whose track the detail of run [runId] draws, in its runner's colour, closed when its loop was closed by hand;
 * null when the run is not (or no longer) in the claim log. Cheap: no geometry.
 */
fun otherTrackRunOf(
    runId: String,
    claims: ClaimState,
    owners: Owners,
): PlayerTrackRun? {
    val counted = countedClaimsOf(runId, claims)
    val first = counted.firstOrNull() ?: return null
    return PlayerTrackRun(runId, first.playerId, owners.resolve(first.playerId).colorIndex, counted.any { it.closing })
}

/**
 * The detail of run [runId] from the claim log at [nowMs], with its [track] as it stands; null when no claim of the run
 * counts (deleted, or never known). The facts are those of [runClaimFacts] for my own runs, seen from its runner: whom
 * the run (with its closing by hand) took land from, with whom it is shared (me as "You"), and who keeps the land in
 * common after a dispute. "We didn't run together" shows only when I am one of its runners: the disputes my own run of
 * the group offers that concern this runner, under the same rules.
 */
fun buildOtherRun(
    runId: String,
    claims: ClaimState,
    owners: Owners,
    nowMs: Long,
    track: OtherTrackUi = OtherTrackUi.Loading,
): OtherRunUi? {
    val story = runStoryOf(runId, claims, owners.meId, nowMs) { owners.resolve(it).name.orEmpty() } ?: return null
    val facts =
        RunClaimFacts(
            seq = story.seq,
            claimM2 = story.claimM2,
            gainedM2 = story.gainedM2,
            takenFrom = story.takenFrom.map { (id, m2) -> owners.resolve(id) to m2 },
            sharedWith = story.sharedWith.map(owners::resolve),
            sharedM2 = story.sharedM2,
            disputes =
                story.disputes.map {
                    DisputeUi(it.seq, it.partners.map(owners::resolve), it.keeper?.let(owners::resolve), it.disputable)
                },
            disputedKeeper = story.disputedKeeper?.let(owners::resolve),
            closing = story.closing,
            stealPoints = story.stealPoints,
            // My run only on the server offers "Ran with someone?" as my own run's detail does
            askJoinSeq =
                story.seq?.takeIf { seq ->
                    story.runner == owners.meId &&
                        story.group == null &&
                        claims.effects[seq] != null &&
                        claims.claimsBySeq[seq]?.let { Season.isOpenFor(it.acceptedAtMs, nowMs) } == true &&
                        joinCandidatesOf(claims, seq, owners.meId, nowMs).isNotEmpty()
                },
        )
    val closeLine = (track as? OtherTrackUi.Loaded)?.track?.closeLine.orEmpty()
    return OtherRunUi(
        runId = runId,
        runner = owners.resolve(story.runner),
        acceptedAtMs = story.acceptedAtMs,
        claimM2 = facts.claimM2,
        facts = facts,
        closed = story.closing?.let { ClosedByHandUi(lineLengthM(closeLine), it.claimM2) },
        land = runLandOf(story.claims, claims.history),
        track = track,
    )
}

/** The length of a closing [line] (from the run's end back to its start), null when there is none. */
private fun lineLengthM(line: List<TrackPoint>): Double? =
    line.takeIf { it.size >= 2 }?.let { pts -> pts.zipWithNext { a, b -> haversineM(a, b) }.sum() }

/**
 * The numbers of a track of [points] split at [segmentStarts], run from [startedAtMs] to [endedAtMs]: its distance
 * without the jumps between its parts, the time paused (the gaps between the parts, [segmentGapsMs]) and the time
 * moving.
 */
fun trackStatsOf(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    startedAtMs: Long,
    endedAtMs: Long,
): TrackStatsUi {
    val distanceM = pathLengthM(points, segmentStarts)
    val pausedMs = segmentGapsMs(points, segmentStarts)
    val movingMs = (endedAtMs - startedAtMs - pausedMs).coerceAtLeast(0)
    return TrackStatsUi(startedAtMs, endedAtMs, distanceM, movingMs, pausedMs, paceMsPerKm(distanceM, movingMs))
}
