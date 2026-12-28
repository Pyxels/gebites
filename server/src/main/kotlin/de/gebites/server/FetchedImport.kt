package de.gebites.server

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.RunRefusals
import de.gebites.core.api.UploadResult
import de.gebites.core.api.toUpload
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.ImportOutcome
import de.gebites.core.imports.Imports
import de.gebites.core.imports.RunChecks
import de.gebites.core.notify.ImportNotices
import de.gebites.core.notify.OpenLoop
import java.util.concurrent.ConcurrentHashMap

/** What became of a fetched activity's track: see [FetchedImport.importFetched]. */
sealed interface FetchResult {
    /** Uploaded: [result] is the upload's ([UploadResult.deleted] when the player had deleted this run). */
    data class Imported(
        val run: RecordedRun,
        val result: UploadResult,
    ) : FetchResult

    /** Not uploaded by the checks: [outcome] is one of [FetchOutcomes.SKIPPED], listed with Import anyway. */
    data class Skipped(
        val run: RecordedRun,
        val outcome: String,
        val kmh: Int?,
        val overlapRunId: String?,
    ) : FetchResult

    /** No run: the [outcome] to remember, null to try again later (a clock that is off for now, land that cannot be
     * worked out now). */
    data class No(
        val outcome: String?,
    ) : FetchResult
}

/**
 * A run a background check of player [playerId]'s [source] (`garmin`, `polar`) fetched by itself, for the pushes:
 * imported as [runId] with [claimM2] of land (null without; [noLoop] when it closed no loop) and the loop it left open
 * ([openLoop], null without one worth telling), or skipped ([skipped], one of [FetchOutcomes.SKIPPED],
 * with [kmh]) and importable by hand until [untilMs]. Activity [key] at the source; [distanceM] of the run.
 */
data class FetchNotice(
    val playerId: String,
    val source: String,
    val key: String,
    val distanceM: Double,
    val runId: String? = null,
    val claimM2: Double? = null,
    val noLoop: Boolean = false,
    val openLoop: OpenLoop? = null,
    val skipped: String? = null,
    val kmh: Int? = null,
    val untilMs: Long? = null,
)

/** Told about the runs the background checks fetched by themselves (not on Check now): see [FetchNotice]. */
fun interface FetchListener {
    fun fetched(notice: FetchNotice)
}

/**
 * The [FetchNotice] of [done], a background check's import of [key] from [source] for [playerId]; null when there is
 * nothing to tell (no run, or a run the player deleted).
 */
fun fetchNotice(
    playerId: String,
    source: String,
    key: String,
    done: FetchResult,
): FetchNotice? =
    when (done) {
        is FetchResult.No -> {
            null
        }

        is FetchResult.Skipped -> {
            FetchNotice(
                playerId,
                source,
                key,
                done.run.distanceM,
                skipped = done.outcome,
                kmh = done.kmh,
                untilMs = done.run.endedAtMs + Imports.MAX_AGE_MS,
            )
        }

        is FetchResult.Imported -> {
            if (done.result.deleted) {
                null
            } else {
                val own = done.result.claim?.let { GeoCodec.fromCoords(it.coordinates) } ?: Geo.EMPTY
                FetchNotice(
                    playerId,
                    source,
                    key,
                    done.run.distanceM,
                    runId = done.result.runId,
                    claimM2 = done.result.claimM2.takeIf { it > 0 },
                    noLoop = done.result.loops == 0,
                    openLoop = ImportNotices.openLoop(done.run, own),
                )
            }
        }
    }

/** How a seen activity is listed at a moment: its [outcome] then, and until when it can be imported by hand. */
data class ListedOutcome(
    val outcome: String,
    val importUntilMs: Long?,
)

/**
 * The steps every server import of fetched activities (Garmin, Polar) shares: the run built from the track as the app
 * builds it, the checks of the background import (a ride, a duplicate of one of the player's runs), the upload through
 * [GameService.upload] with its errors as outcomes, and how a seen activity is listed later.
 */
class FetchedImport(
    private val game: GameService,
) {
    /**
     * The runs whose land could not be worked out, by run id: the tries so far and when the next is due. Only in
     * memory: a restarted server, perhaps one that can, tries at once.
     */
    private val waiting = ConcurrentHashMap<String, Waiting>()

    private class Waiting(
        val tries: Int,
        val untilMs: Long,
    )

    /** Whether the checks leave [runId] alone at [nowMs], its file too: its land could not be worked out lately. */
    fun waits(
        runId: String,
        nowMs: Long,
    ): Boolean = waiting[runId].let { it != null && nowMs < it.untilMs }

    private fun tryLater(
        runId: String,
        nowMs: Long,
    ) {
        waiting.values.removeIf { nowMs - it.untilMs > Imports.MAX_AGE_MS }
        waiting.compute(runId) { _, before ->
            val tries = (before?.tries ?: 0) + 1
            val wait = minOf(FIRST_WAIT_MS shl minOf(tries - 1, MAX_WAIT_SHIFT), MAX_WAIT_MS)
            Waiting(tries, nowMs + wait)
        }
    }

    /**
     * The run [runId] (the import slot's id, see [GameService.importSlot]) of [player]'s activity [key] of [kind] from
     * its [segments] at [nowMs], uploaded with [source]. With [checks] (the background import) a ride or a run one of
     * the player's runs on the server covers at least half of is skipped instead; without (Import anyway) it is
     * uploaded as it is. Errors of the upload other than a stale or bad run go up.
     */
    fun importFetched(
        player: PlayerRow,
        kind: String,
        key: String,
        source: String,
        segments: List<List<TrackPoint>>,
        runId: String,
        nowMs: Long,
        checks: Boolean,
    ): FetchResult {
        if (segments.all { it.isEmpty() }) return FetchResult.No(FetchOutcomes.NO_GPS)
        val sourceKey = Imports.sourceKey(kind, key)
        val run =
            when (val outcome = Imports.buildRun(runId, segments, source, nowMs, sourceKey)) {
                is ImportOutcome.Ok -> outcome.run
                is ImportOutcome.Stale -> return FetchResult.No(FetchOutcomes.STALE)
                is ImportOutcome.FromFuture -> return FetchResult.No(null)
                ImportOutcome.TooFewPoints -> return FetchResult.No(FetchOutcomes.NO_GPS)
                else -> return FetchResult.No(FetchOutcomes.NOT_IMPORTABLE)
            }
        if (checks) {
            // Nobody is asked here, so the narrow duplicate rule: one of the player's runs has to cover half of this one
            val kmh = RunChecks.fastKmh(run)
            val covering = RunChecks.coveringRun(run, game.liveRuns(player.id))?.id
            if (kmh != null || covering != null) {
                val outcome = if (kmh != null) FetchOutcomes.SKIPPED_FAST else FetchOutcomes.SKIPPED_DUPLICATE
                return FetchResult.Skipped(run, outcome, kmh, covering)
            }
        }
        val result =
            try {
                game.upload(player, run.toUpload(), source)
            } catch (e: ApiException) {
                return when (e.code) {
                    STALE_IMPORT -> {
                        FetchResult.No(FetchOutcomes.STALE)
                    }

                    BAD_RUN -> {
                        FetchResult.No(FetchOutcomes.NOT_IMPORTABLE)
                    }

                    // Tried again later ([waits]), and the check goes on with the other runs; by hand the player is told
                    RunRefusals.CLAIM_FAILED -> {
                        if (!checks) throw e
                        tryLater(runId, nowMs)
                        FetchResult.No(null)
                    }

                    else -> {
                        throw e
                    }
                }
            }
        waiting.remove(runId)
        return FetchResult.Imported(run, result)
    }

    /**
     * How an activity [key] of [kind] seen with [outcome], ending at [endMs], is listed for player [playerId] at
     * [nowMs]: a skip too old is stale, an imported run deleted since is deleted; a skipped or deleted one can be
     * imported by hand until 7 days after its end.
     */
    fun listRow(
        playerId: String,
        kind: String,
        key: String,
        outcome: String,
        endMs: Long,
        nowMs: Long,
    ): ListedOutcome {
        val fresh = Imports.isFresh(endMs, nowMs)
        val now =
            when {
                outcome in FetchOutcomes.SKIPPED && !fresh -> {
                    FetchOutcomes.STALE
                }

                outcome == FetchOutcomes.IMPORTED && game.importSlot(playerId, kind, key).deletedBefore -> {
                    FetchOutcomes.DELETED
                }

                else -> {
                    outcome
                }
            }
        val canImport = fresh && (now in FetchOutcomes.SKIPPED || now == FetchOutcomes.DELETED)
        return ListedOutcome(now, if (canImport) endMs + Imports.MAX_AGE_MS else null)
    }

    private companion object {
        const val STALE_IMPORT = "stale_import"
        const val BAD_RUN = "bad_run"

        /** The wait after the first failure to work out a run's land; doubled with each up to [MAX_WAIT_MS]. */
        const val FIRST_WAIT_MS = 60 * 60_000L
        const val MAX_WAIT_MS = 6 * 60 * 60_000L
        const val MAX_WAIT_SHIFT = 3
    }
}
