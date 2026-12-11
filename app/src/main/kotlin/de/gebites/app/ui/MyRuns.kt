package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.notify.SharedNotices
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.RunDeletion
import de.gebites.core.RunInfo
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.UploadResult
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.imports.Imports
import de.gebites.core.joint.LinkEvents
import de.gebites.core.loop.ClosingLine
import de.gebites.core.loop.LoopTracker
import de.gebites.core.loop.RunClosing
import de.gebites.core.score.Season
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.version.AppVersion
import org.locationtech.jts.geom.MultiPolygon

/** Where a saved run came from. */
enum class RunSource { Recorded, Gpx, HealthConnect, Garmin }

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
    /** The partners of its group, as its detail lists them ("with Ann"); empty when run alone. */
    val sharedWith: List<OwnerUi> = emptyList(),
    /** Its loop was closed by hand (rule 21): [claimM2] counts the land that added. */
    val closedByHand: Boolean = false,
    /** The HTTP status of the server's error answer to its last upload while it waits for the next try; else null. */
    val uploadFailedStatus: Int? = null,
)

/** "My runs": the saved runs, newest first, and the run whose delete waits for confirmation. */
@Immutable
data class MyRunsUi(
    val runs: List<MyRunUi> = emptyList(),
    val confirm: String? = null,
) {
    /** The run whose delete waits for confirmation had its loop closed by hand: the question says that goes too. */
    val confirmClosed: Boolean get() = confirm != null && runs.any { it.runId == confirm && it.closedByHand }
}

/**
 * The rows of "My runs" from the saved [runs], their upload status in [data] and the synced [claims] (the land a
 * claim took as replayed, so it follows disputes and deletions of others), newest first. A run the server took counts
 * as deletable while [RunDeletion.isOpen] at [nowMs] (unknown acceptance, from an older server: the server decides).
 * Its partners are those of [runClaimFacts], named by [owners].
 */
fun buildMyRuns(
    runs: List<RunInfo>,
    data: SyncData,
    claims: ClaimState,
    nowMs: Long,
    deleting: Set<String> = emptySet(),
    owners: Owners = Owners.EMPTY,
): List<MyRunUi> =
    runs
        .sortedWith(compareByDescending<RunInfo> { it.startedAtMs }.thenBy { it.id })
        .map { run ->
            val result = data.results[run.id]
            val status = statusOf(run, data, claims)
            val claim = result?.claim
            val closing =
                if (status == RunStatus.Uploaded) closingClaim(run.id, data, claims, owners.meId) else null
            val closingM2 = closing?.let { closingFactsOf(it, data, claims).claimM2 } ?: 0.0
            val claimM2 =
                when {
                    status != RunStatus.Uploaded || result == null -> null
                    claim == null -> closingM2
                    else -> (claims.effects[claim.seq]?.claimM2 ?: result.claimM2) + closingM2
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
                sharedWith =
                    if (status == RunStatus.Uploaded) {
                        sharedWithOf(run.id, data, owners, claims)
                    } else {
                        emptyList()
                    },
                closedByHand = closing != null,
                uploadFailedStatus = data.uploadFailures[run.id]?.status,
            )
        }

/**
 * The saved [runs] the home map draws as tracks, in their order: those the server took and still holds. Runs not
 * uploaded yet show their land as a preview instead; refused and deleted runs are not drawn at all.
 */
fun <T : RunInfo> mapRuns(
    runs: List<T>,
    data: SyncData,
    claims: ClaimState,
): List<T> = runs.filter { statusOf(it, data, claims) == RunStatus.Uploaded }

/**
 * The run the home camera frames: the last of [runs] that is not deleted (a run refused during a sync stays framed,
 * so the camera does not jump to an older one).
 */
fun <T : RunInfo> cameraRun(
    runs: List<T>,
    data: SyncData,
    claims: ClaimState,
): T? = runs.lastOrNull { statusOf(it, data, claims) != RunStatus.Deleted }

/** A run whose claim is retracted counts as deleted, also before its result says so (deleted on another phone). */
private fun statusOf(
    run: RunInfo,
    data: SyncData,
    claims: ClaimState,
): RunStatus {
    val result = data.results[run.id]
    return when {
        result != null && isGone(result, claims, data) -> RunStatus.Deleted
        result != null -> RunStatus.Uploaded
        run.id in data.rejected -> RunStatus.Rejected
        else -> RunStatus.Pending
    }
}

/**
 * The run [result] is about was deleted: so its result says, or its claim is retracted in the synced log. The seq
 * counts only when the logged claim is this run's own (same run and player), so a seq reissued by another server
 * never deletes a run here. Deleting retracts a closing claim (rule 21) with it, so a retracted closing claim of the
 * run counts too (a run whose only claim is its closing claim).
 */
private fun isGone(
    result: UploadResult,
    claims: ClaimState,
    data: SyncData,
): Boolean {
    if (result.deleted) return true
    val claim = result.claim
    val logged = claim?.let { claims.claimsBySeq[it.seq] }
    if (logged != null &&
        claim.seq in claims.retracted &&
        logged.runId == result.runId &&
        logged.playerId == claim.playerId
    ) {
        return true
    }
    val me = claim?.playerId ?: data.closes[result.runId]?.claim?.playerId ?: return false
    val closing = claims.closingByRun[result.runId] ?: return false
    return closing.playerId == me && (closing.retracted || closing.seq in claims.retracted)
}

/**
 * The closing claim (rule 21) of my run [runId]: the one in the synced log, else the server's answer to closing it
 * ([SyncData.closes]); null when the run is not closed or that claim is retracted (the run was deleted). Without
 * [meId] the player of the run's own claim or of the answer counts as me.
 */
fun closingClaim(
    runId: String,
    data: SyncData,
    claims: ClaimState,
    meId: String?,
): ClaimDto? {
    val answered = data.closes[runId]?.claim
    val me = meId ?: data.results[runId]?.claim?.playerId ?: answered?.playerId
    val logged = claims.closingByRun[runId]?.takeIf { me != null && it.playerId == me }
    val claim = logged ?: answered ?: return null
    return claim.takeUnless { it.retracted || it.seq in claims.retracted }
}

/** What the closing [claim] did: its effect in the synced log, else the numbers of the server's answer. */
private fun closingFactsOf(
    claim: ClaimDto,
    data: SyncData,
    claims: ClaimState,
): ClosingFactsUi {
    val effect = claims.effects[claim.seq]
    if (effect != null) return ClosingFactsUi(claim.seq, effect.claimM2, effect.gainedM2, effect.takenFrom)
    val answer = data.closes[claim.runId]?.takeIf { it.claim.seq == claim.seq }
    return ClosingFactsUi(claim.seq, answer?.claimM2 ?: 0.0, answer?.gainedM2 ?: 0.0, answer?.takenFrom.orEmpty())
}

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

private fun sourceOf(run: RunInfo): RunSource =
    when (run.source) {
        Imports.SOURCE_GPX -> RunSource.Gpx
        Imports.SOURCE_HEALTH_CONNECT -> RunSource.HealthConnect
        Imports.SOURCE_GARMIN -> RunSource.Garmin
        else -> RunSource.Recorded
    }

/** What the closing claim [seq] of a run closed by hand (rule 21) did: [claimM2] is the land the line back added. */
@Immutable
data class ClosingFactsUi(
    val seq: Long,
    val claimM2: Double,
    /** New land, land taken from others included. */
    val gainedM2: Double,
    /** Player id to the land taken from them. */
    val takenFrom: Map<String, Double> = emptyMap(),
)

/**
 * "We didn't run together" with [partners]: it voids the link of claim [seq] (see [SharedNotices.disputeTarget]),
 * possible while [disputable]. Afterwards the [keeper] holds the land the runs have in common, when that is one
 * runner (see [overlapKeeper]).
 */
@Immutable
data class DisputeUi(
    val seq: Long,
    val partners: List<OwnerUi>,
    val keeper: OwnerUi?,
    val disputable: Boolean,
)

/**
 * What a run's claim did and who it is shared with, as the run summary and the run detail show it: once the claim is
 * in the synced log, its effect there (so a dispute or a deletion of others changes it too); else the server's
 * numbers once it took the run; else the [runClaimFacts] preview (which is always solo). A deleted run (its claim
 * retracted) has none of them: no land, nobody to share or dispute with.
 */
@Immutable
data class RunClaimFacts(
    /** The run's claim, once the server took it with a loop. */
    val seq: Long? = null,
    val claimM2: Double = 0.0,
    /** New land, land taken from others included. */
    val gainedM2: Double = 0.0,
    val takenFrom: List<Pair<OwnerUi, Double>> = emptyList(),
    /** The other runners of the run's group (the first run of a group included); their shared land is [sharedM2]. */
    val sharedWith: List<OwnerUi> = emptyList(),
    val sharedM2: Double = 0.0,
    /** "We didn't run together": one for a later run of a group, one per partner for its first run. */
    val disputes: List<DisputeUi> = emptyList(),
    /** The run was shared and is run alone now (disputed): who holds the land in common since. */
    val disputedKeeper: OwnerUi? = null,
    /**
     * The claim "Ran with someone?" asks for (synced, in no group, its season not final), and what came of the
     * requests sent.
     */
    val askJoinSeq: Long? = null,
    val outgoingJoins: List<OutgoingJoinUi> = emptyList(),
    /**
     * The run's loop was closed by hand (rule 21): what its closing claim did. [claimM2], [gainedM2] and [takenFrom]
     * count it in (it never overlaps the run's own claim, so the sums are exact).
     */
    val closing: ClosingFactsUi? = null,
) {
    /** The part of the claim that was yours already: land taken from others is part of the gain. */
    val alreadyOwnedM2: Double get() = (claimM2 - gainedM2).coerceAtLeast(0.0)
}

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
    if (result != null && isGone(result, claims, data)) return RunClaimFacts(seq = seq)
    val effect = seq?.let { claims.effects[it] }
    val closing =
        result?.let { closingClaim(runId, data, claims, owners.meId) }?.let { closingFactsOf(it, data, claims) }
    val claimM2 = (effect?.claimM2 ?: result?.claimM2 ?: preview?.claimM2 ?: 0.0) + (closing?.claimM2 ?: 0.0)
    val gainedM2 = (effect?.gainedM2 ?: result?.gainedM2 ?: preview?.gainedM2 ?: 0.0) + (closing?.gainedM2 ?: 0.0)
    val takenFrom = withClosingTaken(effect?.takenFrom ?: result?.takenFrom ?: preview?.takenFrom.orEmpty(), closing)
    val group = if (effect != null && seq != null) groupOf(claims, seq) else null
    val joint = if (group != null) group.size > 1 else result?.jointWith != null
    val me = effect?.playerId ?: owners.meId
    val sharedWith = partnersOf(result, claims, owners, group, joint, me)
    val sharedM2 =
        when {
            !joint -> 0.0
            effect == null -> result?.sharedM2 ?: 0.0
            seq != null && group?.first() == seq -> rootSharedM2(claims, group)
            else -> effect.sharedM2
        }
    val disputes =
        when {
            !joint || seq == null -> emptyList()
            group == null -> listOf(DisputeUi(seq, sharedWith, owners.resolve(me.orEmpty()), disputable = false))
            else -> disputesOf(claims, owners, group, seq, sharedWith, nowMs)
        }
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
        sharedWith = sharedWith,
        sharedM2 = sharedM2,
        disputes = disputes,
        disputedKeeper = if (!joint && seq != null && effect != null) disputedKeeper(claims, owners, seq) else null,
        askJoinSeq = seq?.takeIf { !joint && effect != null && seasonOpen(claims, it, nowMs) },
        outgoingJoins = outgoing,
        closing = closing,
    )
}

/** What a run's own claim took ([own], by player id) with what its [closing] took, merged per owner, most first. */
internal fun withClosingTaken(
    own: Map<String, Double>,
    closing: ClosingFactsUi?,
): Map<String, Double> {
    if (closing == null) return own
    return closing.takenFrom.entries
        .fold(own) { sum, (id, m2) -> sum + (id to (sum[id] ?: 0.0) + m2) }
        .entries
        .sortedByDescending { it.value }
        .associate { it.key to it.value }
}

/** Whether claim [seq]'s season is not final at [nowMs] (a join or a dispute would change it then). */
private fun seasonOpen(
    claims: ClaimState,
    seq: Long,
    nowMs: Long,
): Boolean = claims.claimsBySeq[seq]?.let { Season.isOpenFor(it.acceptedAtMs, nowMs) } == true

/**
 * With whom run [runId] shares its land, by name: what [runClaimFacts] says as `sharedWith`, without the rest of the
 * facts (for the My runs list, which needs only this per row). Empty for a run not taken, gone, or run alone.
 */
fun sharedWithOf(
    runId: String,
    data: SyncData,
    owners: Owners,
    claims: ClaimState,
): List<OwnerUi> {
    val result = data.results[runId] ?: return emptyList()
    if (isGone(result, claims, data)) return emptyList()
    val seq = result.claim?.seq
    val effect = seq?.let { claims.effects[it] }
    val group = if (effect != null && seq != null) groupOf(claims, seq) else null
    val joint = if (group != null) group.size > 1 else result.jointWith != null
    return partnersOf(result, claims, owners, group, joint, effect?.playerId ?: owners.meId)
}

/** The partners of a run in [group] (or, not replayed yet, from its [result]) other than [me], sorted by name. */
private fun partnersOf(
    result: UploadResult?,
    claims: ClaimState,
    owners: Owners,
    group: List<Long>?,
    joint: Boolean,
    me: String?,
): List<OwnerUi> {
    val ids =
        when {
            !joint -> emptyList()
            group != null -> group.mapNotNull { claims.claimsBySeq[it]?.playerId }.distinct().filter { it != me }
            else -> result?.sharedWith.orEmpty()
        }
    return ids.map(owners::resolve).sortedBy { it.name.orEmpty().lowercase() }
}

/** The claims of [seq]'s group as replayed: its root first, then the members. */
internal fun groupOf(
    claims: ClaimState,
    seq: Long,
): List<Long> {
    val root = claims.rootOf(seq)
    return listOf(root) + claims.groups[root].orEmpty()
}

/** The land of the [group]'s root claim that its members ran around too. */
internal fun rootSharedM2(
    claims: ClaimState,
    group: List<Long>,
): Double {
    val root = claims.claimsBySeq[group.first()] ?: return 0.0
    val members = group.drop(1).mapNotNull { claims.claimsBySeq[it] }.map { GeoCodec.fromCoords(it.coordinates) }
    if (members.isEmpty()) return 0.0
    return Areas.m2(Geo.intersection(GeoCodec.fromCoords(root.coordinates), Geo.unionAll(members)))
}

/**
 * The disputes of claim [seq] in [group], as for the "Shared with" notification ([SharedNotices.disputeTarget]): a
 * member voids its own link, with all its [partners]; the root voids each member's link, one dispute per member.
 * Each is open while its link is younger than the dispute window.
 */
internal fun disputesOf(
    claims: ClaimState,
    owners: Owners,
    group: List<Long>,
    seq: Long,
    partners: List<OwnerUi>,
    nowMs: Long,
): List<DisputeUi> {
    val root = group.first()
    val targets = if (seq == root) group.drop(1) else listOf(SharedNotices.disputeTarget(seq, root, root))
    return targets.mapNotNull { target ->
        val owner = claims.claimsBySeq[target]?.playerId?.let(owners::resolve) ?: return@mapNotNull null
        val with = if (seq == root) listOf(owner) else partners
        val keeper = overlapKeeper(claims, target)?.let(owners::resolve)
        DisputeUi(target, with, keeper, SharedNotices.isDisputable(claims, target, nowMs))
    }
}

/**
 * Who holds the land in common since the last "we didn't run together" that left solo claim [seq] alone: its owner
 * when its own link was voided, else the partner whose link to it was. Null when none was (a partner's run deleted
 * since does not count).
 */
internal fun disputedKeeper(
    claims: ClaimState,
    owners: Owners,
    seq: Long,
): OwnerUi? {
    val voids = claimVoids(claims)
    val void =
        voids.lastOrNull { v ->
            v.claimSeq !in claims.retracted && claims.rootOf(v.claimSeq) == v.claimSeq &&
                (v.claimSeq == seq || v.targetSeq?.let { it == seq || claims.rootOf(it) == seq } == true)
        } ?: return null
    // The group this run left, or that left it; with more than one other run in it the overlap went several ways
    val root = if (void.claimSeq == seq) void.targetSeq?.let(claims::rootOf) ?: return null else seq
    if (everLinked(claims, voids, root) != setOf(void.claimSeq)) return null
    return claims.claimsBySeq[void.claimSeq]?.playerId?.let(owners::resolve)
}

private fun claimVoids(claims: ClaimState): List<LinkEvents.Void> =
    LinkEvents.voids(claims.links) { claims.claimsBySeq[it]?.jointWith }

/** The claims ever linked to the group of [root] (not deleted): its members now and those voided out of it since. */
private fun everLinked(
    claims: ClaimState,
    voids: List<LinkEvents.Void>,
    root: Long,
): Set<Long> {
    val out = claims.groups[root].orEmpty().toHashSet()
    voids
        .filter { v ->
            v.targetSeq?.let { it == root || claims.rootOf(it) == root } == true
        }.mapTo(out) { it.claimSeq }
    return out - claims.retracted - root
}

/**
 * The player who keeps the overlap once the link of the joint member [target] is voided, when that is exact: [target]
 * is the latest claim ever linked to its group, so as a solo run it wins over all of them. Else null (the overlap
 * then goes several ways, and the app does not name anybody).
 */
fun overlapKeeper(
    claims: ClaimState,
    target: Long,
): String? {
    val root = claims.rootOf(target)
    if (root == target) return null
    val linked = everLinked(claims, claimVoids(claims), root)
    return claims.claimsBySeq[target]?.playerId?.takeIf { linked.maxOrNull() == target }
}

/**
 * The players [meId] said "we didn't run together" to about my claim [mySeq]: "Ran with someone?" does not offer
 * them (they still can ask).
 */
fun disputedPartners(
    claims: ClaimState,
    mySeq: Long,
    meId: String,
): Set<String> {
    val out = HashSet<String>()
    val voids = claimVoids(claims)
    for (v in voids) {
        if (v.by != meId) continue
        val target = v.targetSeq ?: continue
        if (v.claimSeq == mySeq) {
            // I left the group of the target: its runs then, not those that joined it later
            val root = claims.rootOf(target)
            claims.claimsBySeq[root]?.playerId?.let(out::add)
            claims.groups[root].orEmpty().filter { (claims.linkedAt[it] ?: Long.MAX_VALUE) < v.atMs }.mapNotNullTo(
                out,
            ) {
                claims.claimsBySeq[it]?.playerId
            }
            // Those that left after me were in it too
            voids
                .filter { w -> w.seq > v.seq && w.claimSeq != mySeq && w.targetSeq?.let(claims::rootOf) == root }
                .mapNotNull { claims.claimsBySeq[it.claimSeq] }
                .filter { it.acceptedAtMs < v.atMs }
                .mapTo(out) { it.playerId }
        } else if (target == mySeq || claims.rootOf(target) == claims.rootOf(mySeq)) {
            // I sent a partner out of my group
            claims.claimsBySeq[v.claimSeq]?.playerId?.let(out::add)
        }
    }
    return out - meId
}

/** Pace is shown from this distance on; below it the number would mean nothing. */
private const val PACE_MIN_M = 100.0

private const val M_PER_KM = 1_000.0

/** Moving time per kilometre over [distanceM] in [movingMs]; null below 100 m. */
internal fun paceMsPerKm(
    distanceM: Double,
    movingMs: Long,
): Long? = if (distanceM < PACE_MIN_M) null else (movingMs / (distanceM / M_PER_KM)).toLong()

/**
 * One saved run in detail, over the map that shows its [track] and its [land]. The track is read from the run's file
 * when the detail opens; when it cannot be read the detail still shows the run's facts, without a track
 * ([routeMissing]).
 */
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
    /** Opened by importing the run again: nothing new happened. */
    val alreadyImported: Boolean = false,
    /** The HTTP status of the server's error answer to its last upload while it waits for the next try; else null. */
    val uploadFailedStatus: Int? = null,
    /** Its loop was closed by hand (rule 21); [loops], [claimM2] and [land] count that in. */
    val closed: ClosedByHandUi? = null,
    /** "Close the loop" is offered (see [closeOffer]). */
    val close: RunCloseUi? = null,
    /** Closing it runs. */
    val closing: Boolean = false,
    /** The line back of a closed run, from its last point to its start, drawn dashed; empty when not closed. */
    val closeLine: List<TrackPoint> = emptyList(),
    /**
     * No route to draw: the run's file could not be read, or its points are only on the server (an old run) and it
     * gave none. No [track], and the card says so.
     */
    val routeMissing: Boolean = false,
)

/** A run whose loop was closed by hand (rule 21): the line back [lineM] long (null: not known here) added [addedM2]. */
@Immutable
data class ClosedByHandUi(
    val lineM: Double?,
    val addedM2: Double,
)

/**
 * "Close the loop" on run [runId] (rule 21): the straight [line] back from its last point to its start, [lineM] long,
 * adds [addedM2] beyond the run's own claim, as this phone works it out the way the server does.
 */
@Immutable
data class RunCloseUi(
    val runId: String,
    val lineM: Double,
    val addedM2: Double,
    val line: List<TrackPoint>,
    /** The line goes to the run's start; false: to where its last part began, after a pause that resumed away. */
    val toRunStart: Boolean = true,
)

/** The first server version with closing by hand (`POST /runs/{id}/close`, rule 21). */
val CLOSE_SERVER_VERSION = AppVersion(0, 7, 0)

/** The server, as last heard ([SyncData.serverVersion]), can close runs; unknown (not asked yet, older) cannot. */
fun serverCanClose(data: SyncData): Boolean =
    data.serverVersion
        ?.version
        ?.let(AppVersion::parse)
        ?.let { it >= CLOSE_SERVER_VERSION } == true

/**
 * "Close the loop" for run [runId] when offered: the server can close runs ([serverCloses], see [serverCanClose]), it
 * took this one ([status] Uploaded), it is not [closed] yet, it was accepted at a known time ([acceptedAtMs]; an older
 * server does not say) and can still be deleted at [nowMs] (the same window, [RunDeletion]), it does not end at its
 * start ([closing] has a line) and the line adds at least [LoopTracker.MIN_AREA_M2] ([addedM2]). Else null. So the
 * server practically never refuses it. [toRunStart] as in [RunCloseUi].
 */
fun closeOffer(
    runId: String,
    status: RunStatus,
    closed: Boolean,
    acceptedAtMs: Long?,
    nowMs: Long,
    closing: RunClosing?,
    addedM2: Double,
    serverCloses: Boolean = true,
    toRunStart: Boolean = true,
): RunCloseUi? {
    val line = closing?.line ?: return null
    return when {
        !serverCloses || status != RunStatus.Uploaded || closed || acceptedAtMs == null -> null
        !RunDeletion.isOpen(acceptedAtMs, nowMs) -> null
        addedM2 < LoopTracker.MIN_AREA_M2 -> null
        else -> RunCloseUi(runId, line.lengthM, addedM2, listOf(line.from, line.to), toRunStart)
    }
}

/**
 * Whether [run]'s closing [line] goes to its start: its end point lies in the run's first part (a pause resumed in
 * place keeps the start; one resumed away starts a new part, rule 2).
 */
fun closesToRunStart(
    run: RecordedRun,
    line: ClosingLine,
): Boolean {
    val firstBreak = run.segmentStarts.firstOrNull() ?: return true
    // The tracker keeps the run's own points (the filter only drops some)
    val at = run.points.indexOfFirst { it === line.to }.takeIf { it >= 0 } ?: run.points.indexOf(line.to)
    return at in 0 until firstBreak
}

/** When [run] was accepted by the server: its claim's acceptance, else the result's (null from an older server). */
private fun acceptedAtOf(
    run: RunInfo,
    data: SyncData,
): Long? {
    val result = data.results[run.id]
    return result?.claim?.acceptedAtMs ?: result?.acceptedAtMs
}

/**
 * Closing [run] by hand as far as the server took it: its replay for closing ([RunClaimCache.closingOf]) and the land
 * closing would add (m², 0 when it is closed already or ends at its start), for a run the server took only (null and
 * 0 for the others). The replay is only made for a closed run (its line) or one that can be closed at [nowMs] (the
 * server can, the window is open). Off the main thread: the first call per run replays it.
 */
fun closingInputs(
    run: RecordedRun,
    data: SyncData,
    claims: ClaimState,
    meId: String?,
    cache: RunClaimCache,
    nowMs: Long,
): Pair<RunClosing?, Double> {
    if (statusOf(run, data, claims) != RunStatus.Uploaded) return null to 0.0
    val closed = closingClaim(run.id, data, claims, meId) != null
    if (!closed) {
        val acceptedAtMs = acceptedAtOf(run, data)
        if (!serverCanClose(data) || acceptedAtMs == null || !RunDeletion.isOpen(acceptedAtMs, nowMs)) {
            return null to 0.0
        }
    }
    val closing = cache.closingOf(run)
    if (closing.line == null || closed) return closing to 0.0
    val claim = data.results[run.id]?.claim
    val own = claim?.let(cache::landOf) ?: Geo.EMPTY
    return closing to Areas.m2(cache.addedLandOf(run, claim?.seq, own))
}

/** The parts of closing by hand a run's detail and summary show; see [closeOffer]. */
class RunCloseState(
    val closed: ClosedByHandUi?,
    val offer: RunCloseUi?,
    /** The line back of a closed run, else empty. */
    val line: List<TrackPoint>,
    /** The loops the line closed, for a closed run. */
    val loops: Int,
)

/**
 * What closing by hand means for [run] with its claim [facts] at [nowMs], from its [closing] replay and the land it
 * would add ([addedM2]; see [closingInputs]). [route] is the run with its points ([run] itself when it has them),
 * which tell where the line back goes; without them it counts as going to the run's start.
 */
fun runCloseState(
    run: RunInfo,
    data: SyncData,
    claims: ClaimState,
    facts: RunClaimFacts,
    nowMs: Long,
    closing: RunClosing?,
    addedM2: Double,
    route: RecordedRun? = run as? RecordedRun,
): RunCloseState {
    val status = statusOf(run, data, claims)
    val done = facts.closing
    val answer = data.closes[run.id]
    val line = closing?.line
    if (done != null) {
        return RunCloseState(
            closed = ClosedByHandUi(answer?.lineM ?: line?.lengthM, done.claimM2),
            offer = null,
            line = line?.let { listOf(it.from, it.to) }.orEmpty(),
            loops = answer?.loops ?: closing?.closingLoops?.size ?: 0,
        )
    }
    val toStart = if (line != null && route != null) closesToRunStart(route, line) else true
    val offer =
        closeOffer(
            run.id,
            status,
            false,
            acceptedAtOf(run, data),
            nowMs,
            closing,
            addedM2,
            serverCanClose(data),
            toStart,
        )
    return RunCloseState(null, offer, emptyList(), 0)
}

/**
 * The land to show for [run]: the claim's own geometry once the server took it, as [synced] makes it, with that of
 * its closing claim when closed by hand ([closingClaim] of [meId]; nothing once it is retracted, or for a deleted or
 * refused run); while pending this phone's [local] claim geometry (a preview). Both
 * are only called when needed, so a caller can cache them.
 */
fun runLand(
    run: RunInfo,
    data: SyncData,
    claims: ClaimState,
    synced: (ClaimDto) -> MultiPolygon = { GeoCodec.fromCoords(it.coordinates) },
    meId: String? = null,
    local: () -> MultiPolygon,
): MultiPolygon =
    when (statusOf(run, data, claims)) {
        RunStatus.Pending -> {
            local()
        }

        RunStatus.Uploaded -> {
            val own = data.results[run.id]?.claim?.let(synced)
            val closing = closingClaim(run.id, data, claims, meId)?.let(synced)
            when {
                closing == null -> own ?: Geo.EMPTY
                own == null -> closing
                else -> Geo.union(own, closing)
            }
        }

        RunStatus.Rejected, RunStatus.Deleted -> {
            Geo.EMPTY
        }
    }

/**
 * The detail of [run]: its times and numbers, upload status and Delete as in "My runs" ([deleting] when a delete runs),
 * the claim facts as in its summary, its own [loops], its [land] (see [runLand]) and how much of it is [heldNowM2] (a
 * caller can pass it computed already: it does not change with the time). Closing by hand (rule 21) comes from its
 * [closing] replay and the land that would add ([addedM2], see [closingInputs]); [closingNow] while it runs.
 *
 * [route] is the run with its points ([run] itself when it has them), for the track on the map: from its file, or from
 * the server for an old run whose points the phone gave up. Null when there is none: the detail then has everything
 * but the track ([RunDetailUi.routeMissing]).
 */
fun buildRunDetail(
    run: RunInfo,
    data: SyncData,
    claims: ClaimState,
    owners: Owners,
    nowMs: Long,
    deleting: Boolean,
    loops: Int,
    land: MultiPolygon,
    heldNowM2: Double? = heldNowM2(run, data, claims, owners, land),
    closing: RunClosing? = null,
    addedM2: Double = 0.0,
    closingNow: Boolean = false,
    route: RecordedRun? = run as? RecordedRun,
): RunDetailUi {
    val status = statusOf(run, data, claims)
    val facts = runClaimFacts(run.id, data, owners, claims, nowMs, preview = null)
    val close = runCloseState(run, data, claims, facts, nowMs, closing, addedM2, route)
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
        paceMsPerKm = paceMsPerKm(run.distanceM, run.movingMs),
        loops = loops + close.loops,
        claimM2 = claimM2,
        source = sourceOf(run),
        status = status,
        rejectedCode = data.rejected[run.id],
        uploadFailedStatus = data.uploadFailures[run.id]?.status,
        deletable = deletableOf(status, data.results[run.id], nowMs),
        deleting = deleting,
        facts = facts,
        track = route?.points.orEmpty(),
        segmentStarts = route?.segmentStarts.orEmpty(),
        land = land,
        landIsPreview = status == RunStatus.Pending,
        heldNowM2 = heldNowM2,
        closed = close.closed,
        // Not while it is deleted
        close = close.offer.takeUnless { deleting },
        closing = closingNow,
        closeLine = close.line,
        routeMissing = route == null,
    )
}

/** The part of [run]'s [land] that is still mine (alone or shared) once uploaded, else null. */
fun heldNowM2(
    run: RunInfo,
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
