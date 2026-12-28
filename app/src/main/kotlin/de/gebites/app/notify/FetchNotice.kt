package de.gebites.app.notify

import de.gebites.app.imports.FetchedActivity
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.ServerFetch
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.knownOnServer
import de.gebites.app.ui.serverCanClose
import de.gebites.core.RecordedRun
import de.gebites.core.RunDeletion
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.geo.Geo
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.notify.ImportNotices
import de.gebites.core.story.ClaimFacts
import org.locationtech.jts.geom.MultiPolygon

/** What the background job tells about the server's own checks, and the activities told about [toldAfter] it. */
data class FetchNotices(
    val imported: List<GarminImportNotice> = emptyList(),
    val skipped: List<GarminSkipNotice> = emptyList(),
    val toldAfter: Set<String>,
)

/** The activities of [source] told about already; null without a baseline. */
fun SyncData.toldOf(source: ImportSource): Set<String>? =
    when (source) {
        ImportSource.Garmin -> notifiedGarminIds
        ImportSource.Polar -> notifiedPolarIds
    }

fun SyncData.withTold(
    source: ImportSource,
    told: Set<String>,
): SyncData =
    when (source) {
        ImportSource.Garmin -> copy(notifiedGarminIds = told)
        ImportSource.Polar -> copy(notifiedPolarIds = told)
    }

/** The activities of [state] there is something to tell about: imported, or skipped with Import anyway. */
private fun tellable(state: ServerFetch): List<FetchedActivity> =
    state.activities.filter { it.outcome == FetchOutcomes.IMPORTED || it.outcome in FetchOutcomes.SKIPPED }

/** Ids kept as told beyond those listed now; far more than the server lists of its last 8 days. */
private const val MAX_TOLD = 200

/**
 * The activities that count as told once [state] was seen on screen, or without a baseline yet. Those told [before]
 * stay: a server whose key or access went and came back lists them again, as new. The newest [MAX_TOLD] are kept.
 */
fun fetchTold(
    state: ServerFetch,
    before: Set<String>?,
): Set<String> = before.orEmpty().toldToo(tellable(state).map { it.id })

private fun Set<String>.toldToo(ids: Collection<String>): Set<String> {
    val listed = ids.toSet()
    return filter { it !in listed }.takeLast((MAX_TOLD - listed.size).coerceAtLeast(0)).toSet() + listed
}

/**
 * With the Garmin activities this phone's own check knows ([ids]) as told: should my key move to the server, its first
 * check finds the same ones again. They are a baseline too: the first look at the server can come before it lists any.
 */
fun SyncData.withPhoneGarminTold(ids: Collection<String>): SyncData {
    val told = notifiedGarminIds.orEmpty()
    return if (told.containsAll(ids)) this else copy(notifiedGarminIds = told.toldToo(ids))
}

/** [state] lists an import this player was not told about: its run may be one the claims cannot tell of. */
fun hasNewImports(
    state: ServerFetch,
    data: SyncData,
): Boolean {
    val told = data.toldOf(state.source) ?: return false
    return state.activities.any { it.outcome == FetchOutcomes.IMPORTED && it.id !in told }
}

/**
 * What to tell [meId] at [nowMs] about the activities in [state], as the server's push does: each once ([toldOf]),
 * nothing from before the first look. [claims] and [data] are those of a sync made after [state] was asked for, so an
 * imported run without a claim closed no loop. A run whose claim the map showed when the app was last left
 * ([SyncData.visit]) is told already, and so is one [onPhone]: this phone imported it itself, before my key moved to
 * the server. [startOf] is when a run of mine started, if known.
 */
fun fetchNotices(
    state: ServerFetch,
    claims: ClaimFacts,
    data: SyncData,
    meId: String,
    nowMs: Long,
    onPhone: (String) -> Boolean,
    startOf: (String) -> Long?,
): FetchNotices {
    val before = data.toldOf(state.source)
    val after = fetchTold(state, before)
    val told = before ?: return FetchNotices(toldAfter = after)
    val fresh = tellable(state).filter { it.id !in told }
    return FetchNotices(
        imported =
            fresh
                .filter { it.outcome == FetchOutcomes.IMPORTED && it.runId?.let(onPhone) != true }
                .mapNotNull { importNotice(it, state.source, claims, data, meId) },
        skipped =
            fresh.filter { it.outcome in FetchOutcomes.SKIPPED }.mapNotNull { a ->
                val until = a.importUntilMs?.takeIf { it > nowMs } ?: return@mapNotNull null
                GarminSkipNotice(
                    activityId = a.id,
                    ride = a.outcome == FetchOutcomes.SKIPPED_FAST,
                    kmh = a.kmh,
                    overlapStartMs = a.overlapRunId?.let(startOf),
                    untilMs = until,
                    source = state.source,
                    onServer = true,
                )
            },
        toldAfter = after,
    )
}

private fun importNotice(
    a: FetchedActivity,
    source: ImportSource,
    claims: ClaimFacts,
    data: SyncData,
    meId: String,
): GarminImportNotice? {
    val runId = a.runId ?: return null
    val distanceM = a.distanceM ?: return null
    val claim = claims.claims.lastOrNull { it.runId == runId && !it.closing && claims.counts(it) }
    val seen = data.visit?.claimSeq
    if (claim != null && seen != null && claim.seq <= seen) return null
    val plain =
        GarminImportNotice(
            runId,
            distanceM,
            claimM2 = claim?.let { claims.effects[it.seq]?.claimM2 }?.takeIf { it > 0 },
            noLoop = claim == null && claims.closingByRun[runId] == null,
            source = source,
            opens = if (knownOnServer(runId, claims, data)) NoticeTarget.ServerRun else NoticeTarget.Import,
        )
    return if (claim == null) plain else plain.withNews(claims, claim, data, meId)
}

/**
 * With the loop the run left open, as a run on this phone has it ([garminImportNotice]): from its [track] on the server
 * and the [land] of its claim there (null without an answer: nothing is offered then), asked for only while the loop
 * can be closed there.
 */
fun GarminImportNotice.withOpenLoop(
    claims: ClaimFacts,
    data: SyncData,
    nowMs: Long,
    track: (String) -> RunTrackDto?,
    land: (ClaimDto) -> MultiPolygon?,
): GarminImportNotice {
    val claim = claims.claims.lastOrNull { it.runId == runId && !it.closing && claims.counts(it) }
    val listed = data.serverRuns?.unclaimed?.firstOrNull { it.runId == runId }
    val acceptedAtMs = claim?.acceptedAtMs ?: listed?.uploadedAtMs ?: return this
    val closable = serverCanClose(data) && RunDeletion.isOpen(acceptedAtMs, nowMs) && runId !in claims.closingByRun
    if (!closable) return this
    val route = track(runId) ?: return this
    val run =
        RecordedRun(
            runId,
            route.startedAtMs,
            route.endedAtMs,
            distanceM,
            route.points,
            segmentStarts = route.segmentStarts,
        )
    val own = if (claim == null) Geo.EMPTY else land(claim) ?: return this
    return copy(openLoop = ImportNotices.openLoop(run, own))
}
