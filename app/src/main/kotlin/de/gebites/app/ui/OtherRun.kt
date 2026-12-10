package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.haversineM
import de.gebites.core.pathLengthM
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
 * [land] and its [track] once loaded.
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
) {
    /** The run's track as the map draws it, null until loaded. */
    val trackUi: PlayerTrackUi? get() = (track as? OtherTrackUi.Loaded)?.track

    /** The numbers from the track, null until loaded. */
    val stats: TrackStatsUi? get() = (track as? OtherTrackUi.Loaded)?.stats
}

/** The claims of run [runId] that count (not deleted), all of one runner: its own claim and its closing by hand. */
private fun countedClaimsOf(
    runId: String,
    claims: ClaimState,
): List<ClaimDto> {
    val counted = claims.claims.filter { it.runId == runId && !it.retracted && it.seq !in claims.retracted }
    val runner = counted.firstOrNull()?.playerId ?: return emptyList()
    return counted.filter { it.playerId == runner }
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
    val counted = countedClaimsOf(runId, claims)
    val first = counted.firstOrNull() ?: return null
    val runner = first.playerId
    val own = counted.firstOrNull { !it.closing }
    val closingClaim = counted.firstOrNull { it.closing }
    val seq = own?.seq
    val effect = seq?.let { claims.effects[it] }
    val closing =
        closingClaim?.let { c ->
            val e = claims.effects[c.seq]
            ClosingFactsUi(c.seq, e?.claimM2 ?: 0.0, e?.gainedM2 ?: 0.0, e?.takenFrom.orEmpty())
        }
    val takenFrom = withClosingTaken(effect?.takenFrom.orEmpty(), closing).filterKeys { it != runner }
    // The run's group when it was run together
    val group = if (effect != null && seq != null) groupOf(claims, seq).takeIf { it.size > 1 } else null
    val sharedWith = group?.let { playersOf(it, claims, owners, without = runner) }.orEmpty()
    val sharedM2 =
        when {
            group == null || effect == null -> 0.0
            group.first() == seq -> rootSharedM2(claims, group)
            else -> effect.sharedM2
        }
    val facts =
        RunClaimFacts(
            seq = seq,
            claimM2 = (effect?.claimM2 ?: 0.0) + (closing?.claimM2 ?: 0.0),
            gainedM2 = (effect?.gainedM2 ?: 0.0) + (closing?.gainedM2 ?: 0.0),
            takenFrom = takenFrom.map { (id, m2) -> owners.resolve(id) to m2 },
            sharedWith = sharedWith,
            sharedM2 = sharedM2,
            disputes =
                if (group != null &&
                    seq != null
                ) {
                    myDisputes(claims, owners, group, seq, runner, nowMs)
                } else {
                    emptyList()
                },
            disputedKeeper =
                if (group == null && seq != null &&
                    effect != null
                ) {
                    disputedKeeper(claims, owners, seq)
                } else {
                    null
                },
            closing = closing,
        )
    val closeLine = (track as? OtherTrackUi.Loaded)?.track?.closeLine.orEmpty()
    return OtherRunUi(
        runId = runId,
        runner = owners.resolve(runner),
        acceptedAtMs = counted.minOf { it.acceptedAtMs },
        claimM2 = facts.claimM2,
        facts = facts,
        closed = closing?.let { ClosedByHandUi(lineLengthM(closeLine), it.claimM2) },
        land = landOf(counted),
        track = track,
    )
}

/** The players of [group] but [without], by name ("You" for me), as [runClaimFacts] lists partners. */
private fun playersOf(
    group: List<Long>,
    claims: ClaimState,
    owners: Owners,
    without: String?,
): List<OwnerUi> =
    group
        .mapNotNull { claims.claimsBySeq[it]?.playerId }
        .distinct()
        .filter { it != without }
        .map(owners::resolve)
        .sortedBy { it.name.orEmpty().lowercase() }

/**
 * The disputes of run claim [seq] of [runner] in [group] I can start: those of my own claim in the group (as its
 * detail offers them) that concern [runner]; all of them when the run is mine. None when I did not run with them.
 */
private fun myDisputes(
    claims: ClaimState,
    owners: Owners,
    group: List<Long>,
    seq: Long,
    runner: String,
    nowMs: Long,
): List<DisputeUi> {
    val me = owners.meId ?: return emptyList()
    val mySeq = if (runner == me) seq else group.firstOrNull { claims.claimsBySeq[it]?.playerId == me }
    mySeq ?: return emptyList()
    val myPartners = playersOf(group, claims, owners, without = me)
    return disputesOf(claims, owners, group, mySeq, myPartners, nowMs).filter { dispute ->
        runner == me || dispute.partners.any { it.id == runner }
    }
}

/** The whole land of the run: its claims (its own and its closing by hand) together; empty when the overlay fails. */
private fun landOf(counted: List<ClaimDto>): MultiPolygon =
    runCatching { Geo.unionAll(counted.map { GeoCodec.fromCoords(it.coordinates) }) }.getOrDefault(Geo.EMPTY)

/** The length of a closing [line] (from the run's end back to its start), null when there is none. */
private fun lineLengthM(line: List<TrackPoint>): Double? =
    line.takeIf { it.size >= 2 }?.let { pts -> pts.zipWithNext { a, b -> haversineM(a, b) }.sum() }

/**
 * The numbers of a track of [points] split at [segmentStarts], run from [startedAtMs] to [endedAtMs]: its distance
 * without the jumps between its parts, the time paused (the gaps between the parts) and the time moving.
 */
fun trackStatsOf(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    startedAtMs: Long,
    endedAtMs: Long,
): TrackStatsUi {
    val distanceM = pathLengthM(points, segmentStarts)
    val pausedMs =
        segmentStarts
            .filter { it in 1 until points.size }
            .sumOf { (points[it].tMs - points[it - 1].tMs).coerceAtLeast(0) }
    val movingMs = (endedAtMs - startedAtMs - pausedMs).coerceAtLeast(0)
    return TrackStatsUi(startedAtMs, endedAtMs, distanceM, movingMs, pausedMs, paceMsPerKm(distanceM, movingMs))
}
