package de.gebites.app.notify

import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.core.api.PolarExerciseDto
import de.gebites.core.api.PolarStateDto
import de.gebites.core.imports.FetchOutcomes

/** What the background job tells about the server's Polar checks, and the exercises told about [toldAfter] it. */
data class PolarNotices(
    val imported: List<GarminImportNotice> = emptyList(),
    val skipped: List<GarminSkipNotice> = emptyList(),
    val toldAfter: Set<String>,
)

/** The exercises of [state] there is something to tell about: imported, or skipped with Import anyway. */
private fun tellable(state: PolarStateDto): List<PolarExerciseDto> =
    state.activities.filter { it.outcome == FetchOutcomes.IMPORTED || it.outcome in FetchOutcomes.SKIPPED }

/**
 * The exercises that count as told once [state] was seen on screen, or without a baseline yet. Only those still
 * listed, so the set stays small.
 */
fun polarTold(state: PolarStateDto): Set<String> = tellable(state).mapTo(HashSet()) { it.id }

/**
 * What to tell [meId] at [nowMs] about the exercises in [state], as the server's push does: each once
 * ([SyncData.notifiedPolarIds]), nothing from before the first look. [claims] and [data] are those of a sync made
 * after [state] was asked for, so an imported run without a claim closed no loop. A run whose claim the map showed
 * when the app was last left ([SyncData.visit]) is told already. [startOf] is when a run of mine started, if known.
 */
fun polarNotices(
    state: PolarStateDto,
    claims: ClaimState,
    data: SyncData,
    meId: String,
    nowMs: Long,
    startOf: (String) -> Long?,
): PolarNotices {
    val after = polarTold(state)
    val told = data.notifiedPolarIds ?: return PolarNotices(toldAfter = after)
    val fresh = tellable(state).filter { it.id !in told }
    return PolarNotices(
        imported =
            fresh
                .filter { it.outcome == FetchOutcomes.IMPORTED }
                .mapNotNull { importNotice(it, claims, data, meId, nowMs) },
        skipped =
            fresh.filter { it.outcome in FetchOutcomes.SKIPPED }.mapNotNull { e ->
                val until = e.importUntilMs?.takeIf { it > nowMs } ?: return@mapNotNull null
                GarminSkipNotice(
                    activityId = e.id,
                    ride = e.outcome == FetchOutcomes.SKIPPED_FAST,
                    kmh = e.kmh,
                    overlapStartMs = e.overlapRunId?.let(startOf),
                    untilMs = until,
                    source = ImportSource.Polar,
                )
            },
        toldAfter = after,
    )
}

private fun importNotice(
    e: PolarExerciseDto,
    claims: ClaimState,
    data: SyncData,
    meId: String,
    nowMs: Long,
): GarminImportNotice? {
    val runId = e.runId ?: return null
    val distanceM = e.distanceM ?: return null
    val claim = claims.claims.lastOrNull { it.runId == runId && !it.closing && claims.counts(it) }
    val seen = data.visit?.claimSeq
    if (claim != null && seen != null && claim.seq <= seen) return null
    val plain =
        GarminImportNotice(
            runId,
            distanceM,
            claimM2 = claim?.let { claims.effects[it.seq]?.claimM2 }?.takeIf { it > 0 },
            noLoop = claim == null && claims.closingByRun[runId] == null,
            source = ImportSource.Polar,
        )
    return if (claim == null) plain else plain.withNews(claims, claim.seq, data, meId, nowMs)
}
