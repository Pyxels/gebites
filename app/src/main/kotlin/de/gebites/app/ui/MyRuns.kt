package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.notify.SharedNotices
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.RunDeletion
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.UploadResult
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.imports.Imports
import de.gebites.core.joint.LinkEvents
import de.gebites.core.territory.ClaimEffect
import org.locationtech.jts.geom.MultiPolygon

/** Where a saved run came from. */
enum class RunSource { Recorded, Gpx, HealthConnect }

/** Where a saved run stands with the server. */
enum class RunStatus { Pending, Uploaded, Rejected, Deleted }

/** One row of "My runs": [claimM2] once the server took it (null while pending or refused). */
@Immutable
data class MyRunUi(
    val runId: String,
    val startedAtMs: Long,
    val distanceM: Double,
    val claimM2: Double?,
    val source: RunSource,
    val status: RunStatus,
    /** Delete is offered: always before the upload, else within the window (see [RunDeletion]). */
    val deletable: Boolean,
    /** A delete of it is running. */
    val deleting: Boolean = false,
)

/** "My runs": the saved runs, newest first, and the run whose delete waits for confirmation. */
@Immutable
data class MyRunsUi(
    val runs: List<MyRunUi> = emptyList(),
    val confirm: String? = null,
)

/**
 * The rows of "My runs" from the saved [runs], their upload status in [data] and the synced [claims] (the land a
 * claim took as replayed, so it follows disputes and deletions of others), newest first. A run the server took counts
 * as deletable while [RunDeletion.isOpen] at [nowMs] (unknown acceptance, from an older server: the server decides).
 */
fun buildMyRuns(
    runs: List<RecordedRun>,
    data: SyncData,
    claims: ClaimState,
    nowMs: Long,
    deleting: Set<String> = emptySet(),
): List<MyRunUi> =
    runs
        .sortedWith(compareByDescending<RecordedRun> { it.startedAtMs }.thenBy { it.id })
        .map { run ->
            val result = data.results[run.id]
            val status = statusOf(run, data, claims)
            val claim = result?.claim
            val claimM2 =
                when {
                    status != RunStatus.Uploaded || result == null -> null
                    claim == null -> 0.0
                    else -> claims.effects[claim.seq]?.claimM2 ?: result.claimM2
                }
            MyRunUi(
                runId = run.id,
                startedAtMs = run.startedAtMs,
                distanceM = run.distanceM,
                claimM2 = claimM2,
                source = sourceOf(run),
                status = status,
                deletable = deletableOf(status, result, nowMs),
                deleting = run.id in deleting,
            )
        }

/** A run whose claim is retracted counts as deleted, also before its result says so (deleted on another phone). */
private fun statusOf(
    run: RecordedRun,
    data: SyncData,
    claims: ClaimState,
): RunStatus {
    val result = data.results[run.id]
    return when {
        result != null && isGone(result, claims) -> RunStatus.Deleted
        result != null -> RunStatus.Uploaded
        run.id in data.rejected -> RunStatus.Rejected
        else -> RunStatus.Pending
    }
}

/** The run [result] is about was deleted: so its result says, or its claim is retracted in the synced log. */
private fun isGone(
    result: UploadResult,
    claims: ClaimState,
): Boolean = result.deleted || result.claim?.seq?.let { it in claims.retracted } == true

private fun deletableOf(
    status: RunStatus,
    result: UploadResult?,
    nowMs: Long,
): Boolean {
    val acceptedAtMs = result?.claim?.acceptedAtMs ?: result?.acceptedAtMs
    return when (status) {
        RunStatus.Pending, RunStatus.Rejected -> true
        RunStatus.Uploaded -> acceptedAtMs == null || RunDeletion.isOpen(acceptedAtMs, nowMs)
        RunStatus.Deleted -> false
    }
}

private fun sourceOf(run: RecordedRun): RunSource =
    when (run.source) {
        Imports.SOURCE_GPX -> RunSource.Gpx
        Imports.SOURCE_HEALTH_CONNECT -> RunSource.HealthConnect
        else -> RunSource.Recorded
    }

/**
 * What a run's claim did and who it is shared with, as the run summary and the run detail show it: once the claim is
 * in the synced log, its effect there (so a dispute or a deletion of others changes it too); else the server's
 * numbers once it took the run; else the [preview] (which is always solo). A deleted run (its claim retracted) has
 * none of them: no land, nobody to share or dispute with.
 */
@Immutable
data class RunClaimFacts(
    /** The run's claim, once the server took it with a loop. */
    val seq: Long?,
    val claimM2: Double,
    /** New land, land taken from others included. */
    val gainedM2: Double,
    val takenFrom: List<Pair<OwnerUi, Double>>,
    /** The other runners the run counts as run with; their shared land is [sharedM2]. */
    val sharedWith: List<OwnerUi>,
    val sharedM2: Double,
    /** The link "we didn't run together" voids (this run's claim), and whether that is still possible. */
    val disputeSeq: Long?,
    val disputable: Boolean,
    /** The run was shared and is run alone now (disputed). */
    val disputed: Boolean,
    /** The claim "Ran with someone?" asks for (synced, not shared), and what came of the requests sent. */
    val askJoinSeq: Long?,
    val outgoingJoins: List<OutgoingJoinUi>,
)

/** The [RunClaimFacts] of run [runId] at [nowMs]; [preview] is this phone's guess until the server took the run. */
fun runClaimFacts(
    runId: String,
    data: SyncData,
    owners: Owners,
    claims: ClaimState,
    nowMs: Long,
    preview: ClaimEffect?,
): RunClaimFacts {
    val result = data.results[runId]
    val seq = result?.claim?.seq
    if (result != null && isGone(result, claims)) {
        return RunClaimFacts(seq, 0.0, 0.0, emptyList(), emptyList(), 0.0, null, false, false, null, emptyList())
    }
    val effect = seq?.let { claims.effects[it] }
    val claimM2 = effect?.claimM2 ?: result?.claimM2 ?: preview?.claimM2 ?: 0.0
    val gainedM2 = effect?.gainedM2 ?: result?.gainedM2 ?: preview?.gainedM2 ?: 0.0
    val takenFrom = effect?.takenFrom ?: result?.takenFrom ?: preview?.takenFrom.orEmpty()
    val joint = if (effect != null) effect.jointWith != null else result?.jointWith != null
    val sharedIds =
        when {
            !joint -> emptyList()
            effect != null -> effect.owners - effect.playerId
            else -> result?.sharedWith.orEmpty()
        }
    val disputed =
        seq != null && !joint && claims.links.lastOrNull { it.claimSeq == seq }?.kind == LinkEvents.VOID
    // Requests I sent for this run; accepted ones show as shared above
    val outgoing =
        data.joinRequests
            .filter { it.fromClaimSeq == seq && it.fromPlayerId == owners.meId && it.status != JoinStatus.ACCEPTED }
            .map {
                val status =
                    if (it.status == JoinStatus.OPEN && it.expiresAtMs <= nowMs) JoinStatus.EXPIRED else it.status
                OutgoingJoinUi(owners.resolve(it.toPlayerId), status)
            }
    return RunClaimFacts(
        seq = seq,
        claimM2 = claimM2,
        gainedM2 = gainedM2,
        takenFrom = takenFrom.map { (id, m2) -> owners.resolve(id) to m2 },
        sharedWith = sharedIds.map(owners::resolve).sortedBy { it.name.orEmpty().lowercase() },
        sharedM2 = if (joint) effect?.sharedM2 ?: result?.sharedM2 ?: 0.0 else 0.0,
        disputeSeq = seq.takeIf { joint },
        disputable = joint && seq != null && SharedNotices.isDisputable(claims, seq, nowMs),
        disputed = disputed,
        askJoinSeq = seq.takeIf { !joint && effect != null },
        outgoingJoins = outgoing,
    )
}

/** Pace is shown from this distance on; below it the number would mean nothing. */
private const val PACE_MIN_M = 100.0

private const val M_PER_KM = 1_000.0

/** One saved run in detail, over the map that shows its [track] and its [land]. */
@Immutable
data class RunDetailUi(
    val runId: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceM: Double,
    val movingMs: Long,
    val pausedMs: Long,
    /** Moving time per kilometre; null below 100 m. */
    val paceMsPerKm: Long?,
    val loops: Int,
    /** The land claimed: the server's (replayed) numbers once it took the run, the preview's while pending, else null. */
    val claimM2: Double?,
    val source: RunSource,
    val status: RunStatus,
    /** The server's reason when it did not accept the run. */
    val rejectedCode: String?,
    val deletable: Boolean,
    val deleting: Boolean,
    val facts: RunClaimFacts,
    val track: List<TrackPoint>,
    val segmentStarts: List<Int>,
    /** The land the run claimed (or would claim, while [landIsPreview]); empty without one. */
    val land: MultiPolygon,
    val landIsPreview: Boolean,
    /** The part of [land] that is still mine (alone or shared), once uploaded. */
    val heldNowM2: Double?,
)

/**
 * The land to show for [run]: the claim's own geometry once the server took it, as [synced] makes it (nothing once it
 * is retracted, or for a deleted or refused run); while pending this phone's [local] claim geometry (a preview). Both
 * are only called when needed, so a caller can cache them.
 */
fun runLand(
    run: RecordedRun,
    data: SyncData,
    claims: ClaimState,
    synced: (ClaimDto) -> MultiPolygon = { GeoCodec.fromCoords(it.coordinates) },
    local: () -> MultiPolygon,
): MultiPolygon =
    when (statusOf(run, data, claims)) {
        RunStatus.Pending -> {
            local()
        }

        RunStatus.Uploaded -> {
            data.results[run.id]?.claim?.let(synced) ?: Geo.EMPTY
        }

        RunStatus.Rejected, RunStatus.Deleted -> {
            Geo.EMPTY
        }
    }

/**
 * The detail of [run]: its times and numbers, upload status and Delete as in "My runs" ([deleting] when a delete runs),
 * the claim facts as in its summary, its [loops], its [land] (see [runLand]) and how much of it is [heldNowM2] (a
 * caller can pass it computed already: it does not change with the time).
 */
fun buildRunDetail(
    run: RecordedRun,
    data: SyncData,
    claims: ClaimState,
    owners: Owners,
    nowMs: Long,
    deleting: Boolean,
    loops: Int,
    land: MultiPolygon,
    heldNowM2: Double? = heldNowM2(run, data, claims, owners, land),
): RunDetailUi {
    val status = statusOf(run, data, claims)
    val facts = runClaimFacts(run.id, data, owners, claims, nowMs, preview = null)
    val claimM2 =
        when (status) {
            RunStatus.Uploaded -> facts.claimM2
            RunStatus.Pending -> Areas.m2(land)
            RunStatus.Rejected, RunStatus.Deleted -> null
        }
    return RunDetailUi(
        runId = run.id,
        startedAtMs = run.startedAtMs,
        endedAtMs = run.endedAtMs,
        distanceM = run.distanceM,
        movingMs = run.movingMs,
        pausedMs = run.pausedMs,
        paceMsPerKm = if (run.distanceM < PACE_MIN_M) null else (run.movingMs / (run.distanceM / M_PER_KM)).toLong(),
        loops = loops,
        claimM2 = claimM2,
        source = sourceOf(run),
        status = status,
        rejectedCode = data.rejected[run.id],
        deletable = deletableOf(status, data.results[run.id], nowMs),
        deleting = deleting,
        facts = facts,
        track = run.points,
        segmentStarts = run.segmentStarts,
        land = land,
        landIsPreview = status == RunStatus.Pending,
        heldNowM2 = heldNowM2,
    )
}

/** The part of [run]'s [land] that is still mine (alone or shared) once uploaded, else null. */
fun heldNowM2(
    run: RecordedRun,
    data: SyncData,
    claims: ClaimState,
    owners: Owners,
    land: MultiPolygon,
): Double? {
    val me = owners.meId
    val uploaded = statusOf(run, data, claims) == RunStatus.Uploaded
    return if (uploaded && me != null && !land.isEmpty) heldM2(land, claims, me) else null
}

/** The part of [land] held now by owner sets with [me] (they never overlap, so their parts add up). */
private fun heldM2(
    land: MultiPolygon,
    claims: ClaimState,
    me: String,
): Double {
    val envelope = land.envelopeInternal
    return claims.territory.byOwner.entries
        .filter { (owners, held) -> me in owners.ids && held.envelopeInternal.intersects(envelope) }
        .sumOf { (_, held) -> Areas.m2(Geo.intersection(land, held)) }
}
