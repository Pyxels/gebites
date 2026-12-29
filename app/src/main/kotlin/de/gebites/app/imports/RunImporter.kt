package de.gebites.app.imports

import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.fit.Fit
import de.gebites.core.fit.FitException
import de.gebites.core.gpx.Gpx
import de.gebites.core.gpx.GpxException
import de.gebites.core.imports.ImportOutcome
import de.gebites.core.imports.Imports
import de.gebites.core.imports.RunChecks
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** One point of a Health Connect exercise route, free of the SDK's types. */
data class RoutePoint(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val accM: Double?,
)

/** Why an import gave no run. */
enum class ImportError {
    TooLarge,
    NotGpx,
    NoTrack,
    NoTimes,
    TooFewPoints,
    TooManyPoints,
    TooManySegments,
    OutOfRange,
    TooLong,
    Stale,
    FromFuture,
    ReadFailed,
    SaveFailed,
    NoRoute,
    RouteDenied,
    HealthFailed,

    /** The player deleted this run: it is imported again only when asked for (`again`). */
    Deleted,

    /** Import again while the deletion of its earlier run has not reached the server yet. */
    DeletePending,

    /** A Garmin download that is no readable FIT activity file. */
    NotFit,

    /** Garmin did not answer (offline, busy, the key refused). */
    GarminFailed,
}

/** What an import did. */
sealed interface ImportResult {
    /** Saved as a new run. */
    data class Imported(
        val run: RecordedRun,
    ) : ImportResult

    /**
     * Built and checked, not saved yet ([RunImporter.prepareGpx], [RunImporter.prepareHealth]): see [RunImporter.save].
     * [again]: the player deleted this source before, and this is its import again as a new run.
     */
    data class Ready(
        val run: RecordedRun,
        val again: Boolean = false,
    ) : ImportResult

    /**
     * The same file or session was imported before (same id), or the same activity another way
     * ([RunImporter.sameImport]): that [run] as the phone has it, with its points or, for an old run that gave them up,
     * without.
     */
    data class AlreadyImported(
        val run: RunInfo,
    ) : ImportResult

    data class Failed(
        val error: ImportError,
    ) : ImportResult
}

/**
 * Turns GPX files, Health Connect routes and Garmin activities into saved runs. Ids are deterministic (per player and
 * file, session or activity), so a second import finds the first. A run that may not claim (ended 7 days ago or
 * more) is not saved, and neither is one the player deleted ([tombstones], by run id or by source), unless the player
 * asks to import it again (`again`): then it gets the id of the source's n-th import again (n deleted runs of it so
 * far), a run of its own on the server too, and the source no longer counts as deleted once it is saved. Blocking;
 * call it off the main thread.
 */
class RunImporter(
    private val runStore: RunStore,
    private val tombstones: Tombstones,
    /** The ids of the runs on this phone the server refused ([sameImport]). */
    private val refused: () -> Set<String> = { emptySet() },
    private val clock: () -> Long,
) {
    /** Imports the GPX file [bytes] for [playerId]: [prepareGpx], then [save]. */
    fun importGpx(
        bytes: ByteArray,
        playerId: String,
    ): ImportResult = saveReady(prepareGpx(bytes, playerId))

    /** Imports the route of the Health Connect session [sessionId] for [playerId]: [prepareHealth], then [save]. */
    fun importHealth(
        sessionId: String,
        points: List<RoutePoint>,
        playerId: String,
    ): ImportResult = saveReady(prepareHealth(sessionId, points, playerId))

    /** Saves a [ImportResult.Ready] run; anything else stays as it is. */
    private fun saveReady(result: ImportResult): ImportResult =
        if (result is ImportResult.Ready) save(result.run) else result

    /**
     * Saves a run [prepareGpx], [prepareHealth] or [prepareGarmin] made: [ImportResult.Imported], or failed to save. A
     * run of a deleted source (imported again) marks the source as imported again.
     */
    fun save(run: RecordedRun): ImportResult {
        try {
            runStore.save(run)
        } catch (_: IOException) {
            return ImportResult.Failed(ImportError.SaveFailed)
        }
        try {
            run.sourceKey?.let { if (tombstones.isDeleted(null, it)) tombstones.markReimported(it) }
        } catch (_: IOException) {
            // Saved all the same: this player's lookups find the run by its id, the flag only frees the source for
            // other players on this phone
        }
        return ImportResult.Imported(run)
    }

    /**
     * The run on this phone that is the same activity as [run], imported another way ([RunChecks.sameImport]); null
     * when there is none. One still waiting for its upload counts, one the server refused (of another account, say)
     * does not: it claims nothing and must not stand in the way of [run].
     */
    fun sameImport(run: RecordedRun): RunInfo? {
        val refused = refused()
        return RunChecks.sameImport(run, runStore.runs.value.filter { it.id !in refused })
    }

    /** The id of the [n]-th import again of [source] ([kind]) by [playerId]; 0 is the first import. */
    private fun importId(
        kind: String,
        playerId: String,
        source: String,
        n: Int,
    ): String = Imports.runId(kind, playerId, if (n == 0) source else "$source#$n")

    /**
     * How many imports of [source] ([kind]) by [playerId] were deleted: the number of the first one not deleted, so
     * its id is the current one. Counted by run id, so a deletion remembered without its source counts too.
     */
    private fun deletedImports(
        kind: String,
        playerId: String,
        source: String,
    ): Int {
        var n = 0
        while (tombstones.isDeleted(importId(kind, playerId, source, n))) n++
        return n
    }

    /** The id of the current import of [source] ([kind]) by [playerId]: the first one not deleted. */
    private fun currentId(
        kind: String,
        playerId: String,
        source: String,
    ): String = importId(kind, playerId, source, deletedImports(kind, playerId, source))

    /**
     * Whether [source] ([kind], [sourceKey]) counts as deleted for [playerId]: no run saved under its current id, and
     * an import of it deleted (this player's, or any import of the source not imported again since).
     */
    private fun isDeleted(
        kind: String,
        playerId: String,
        source: String,
        sourceKey: String,
    ): Boolean {
        val n = deletedImports(kind, playerId, source)
        if (runStore.loadInfo(importId(kind, playerId, source, n)) != null) return false
        return n > 0 || tombstones.isDeleted(null, sourceKey)
    }

    /**
     * The id for an import of [source] ([kind], [sourceKey]) by [playerId], and whether it is an import again: the
     * current id. Failed with [ImportError.Deleted] when the source counts as deleted and not [again], and with
     * [ImportError.DeletePending] on [again] while a deletion of it may still be on its way to the server (else the
     * server could keep the old run next to the new one).
     */
    private fun idFor(
        kind: String,
        playerId: String,
        source: String,
        sourceKey: String,
        again: Boolean,
    ): Result<Pair<String, Boolean>> {
        val n = deletedImports(kind, playerId, source)
        val id = importId(kind, playerId, source, n)
        if (!isDeleted(kind, playerId, source, sourceKey)) return Result.success(id to false)
        if (!again) return Result.failure(Refused(ImportError.Deleted))
        val earlier = (0 until n).map { importId(kind, playerId, source, it) }
        if (tombstones.anyUnconfirmed(earlier, sourceKey)) return Result.failure(Refused(ImportError.DeletePending))
        return Result.success(id to true)
    }

    /** Why [idFor] gives no id. */
    private class Refused(
        val error: ImportError,
    ) : Exception()

    /**
     * The run of the GPX file [bytes] for [playerId], [ImportResult.Ready] but not saved (or why not). A file the player
     * deleted the run of is [ImportError.Deleted], unless [again].
     */
    fun prepareGpx(
        bytes: ByteArray,
        playerId: String,
        again: Boolean = false,
    ): ImportResult {
        if (bytes.size > MAX_GPX_BYTES) return ImportResult.Failed(ImportError.TooLarge)
        val hash = Imports.sha256Hex(bytes)
        val sourceKey = Imports.sourceKey(Imports.KIND_GPX, hash)
        val (id, isAgain) =
            idFor(Imports.KIND_GPX, playerId, hash, sourceKey, again).getOrElse {
                return ImportResult.Failed((it as Refused).error)
            }
        runStore.loadInfo(id)?.let { return ImportResult.AlreadyImported(it) }
        val track =
            try {
                Gpx.parse(bytes.inputStream())
            } catch (e: GpxException) {
                return ImportResult.Failed(
                    when (e.reason) {
                        GpxException.Reason.NoTrack -> ImportError.NoTrack
                        GpxException.Reason.NoTimes -> ImportError.NoTimes
                        GpxException.Reason.Malformed -> ImportError.NotGpx
                    },
                )
            } catch (_: IOException) {
                return ImportResult.Failed(ImportError.ReadFailed)
            }
        return finish(Imports.buildRun(id, track.segments, Imports.SOURCE_GPX, clock(), sourceKey), isAgain)
    }

    /**
     * The run of the route of Health Connect session [sessionId], [ImportResult.Ready] but not saved (or why not). A
     * session the player deleted the run of is [ImportError.Deleted], unless [again].
     */
    fun prepareHealth(
        sessionId: String,
        points: List<RoutePoint>,
        playerId: String,
        again: Boolean = false,
    ): ImportResult {
        val sourceKey = healthSourceKey(sessionId)
        val (id, isAgain) =
            idFor(Imports.KIND_HEALTH_CONNECT, playerId, sessionId, sourceKey, again).getOrElse {
                return ImportResult.Failed((it as Refused).error)
            }
        runStore.loadInfo(id)?.let { return ImportResult.AlreadyImported(it) }
        if (points.isEmpty()) return ImportResult.Failed(ImportError.NoRoute)
        val track = points.filter { it.lat.isFinite() && it.lon.isFinite() }.map(::toTrackPoint)
        // A route has no segments: a long gap between two points is taken as a pause
        return finish(
            Imports.buildRun(
                id,
                Imports.splitAtGaps(track),
                Imports.SOURCE_HEALTH_CONNECT,
                clock(),
                sourceKey,
            ),
            isAgain,
        )
    }

    /**
     * The run of Garmin Connect activity [activityId] from its FIT file [fitBytes], [ImportResult.Ready] but not saved
     * (or why not). Timer pauses become segments. An activity the player deleted the run of is [ImportError.Deleted],
     * unless [again].
     */
    fun prepareGarmin(
        activityId: Long,
        fitBytes: ByteArray,
        playerId: String,
        again: Boolean = false,
    ): ImportResult {
        val (id, isAgain) =
            idFor(Imports.KIND_GARMIN, playerId, activityId.toString(), garminSourceKey(activityId), again).getOrElse {
                return ImportResult.Failed((it as Refused).error)
            }
        runStore.loadInfo(id)?.let { return ImportResult.AlreadyImported(it) }
        val fit =
            try {
                Fit.decode(fitBytes)
            } catch (_: FitException) {
                return ImportResult.Failed(ImportError.NotFit)
            }
        if (fit.points.isEmpty()) return ImportResult.Failed(ImportError.NoRoute)
        return finish(
            Imports.buildRun(id, fit.segments, Imports.SOURCE_GARMIN, clock(), garminSourceKey(activityId)),
            isAgain,
        )
    }

    /** Whether the player deleted the (latest) run of Garmin activity [activityId]. */
    fun isDeletedGarmin(
        activityId: Long,
        playerId: String,
    ): Boolean = isDeleted(Imports.KIND_GARMIN, playerId, activityId.toString(), garminSourceKey(activityId))

    /** The saved (latest) run of Garmin activity [activityId], if it was imported (with its points or without). */
    fun importedGarminRun(
        activityId: Long,
        playerId: String,
    ): RunInfo? = runStore.loadInfo(currentId(Imports.KIND_GARMIN, playerId, activityId.toString()))

    /** Whether the player deleted the (latest) run of the Health Connect session [sessionId]. */
    fun isDeletedHealth(
        sessionId: String,
        playerId: String,
    ): Boolean = isDeleted(Imports.KIND_HEALTH_CONNECT, playerId, sessionId, healthSourceKey(sessionId))

    /**
     * The saved (latest) run of the Health Connect session [sessionId], if it was imported (with its points or
     * without).
     */
    fun importedHealthRun(
        sessionId: String,
        playerId: String,
    ): RunInfo? = runStore.loadInfo(currentId(Imports.KIND_HEALTH_CONNECT, playerId, sessionId))

    private fun garminSourceKey(activityId: Long) = Imports.sourceKey(Imports.KIND_GARMIN, activityId.toString())

    private fun healthSourceKey(sessionId: String) = Imports.sourceKey(Imports.KIND_HEALTH_CONNECT, sessionId)

    private fun finish(
        outcome: ImportOutcome,
        again: Boolean,
    ): ImportResult =
        when (outcome) {
            is ImportOutcome.Ok -> {
                ImportResult.Ready(outcome.run, again)
            }

            is ImportOutcome.Stale -> {
                ImportResult.Failed(ImportError.Stale)
            }

            is ImportOutcome.FromFuture -> {
                ImportResult.Failed(ImportError.FromFuture)
            }

            ImportOutcome.TooFewPoints -> {
                ImportResult.Failed(ImportError.TooFewPoints)
            }

            ImportOutcome.TooManyPoints -> {
                ImportResult.Failed(ImportError.TooManyPoints)
            }

            ImportOutcome.TooManySegments -> {
                ImportResult.Failed(ImportError.TooManySegments)
            }

            ImportOutcome.OutOfRange -> {
                ImportResult.Failed(ImportError.OutOfRange)
            }

            ImportOutcome.TooLong -> {
                ImportResult.Failed(ImportError.TooLong)
            }
        }

    companion object {
        /** The run id of Garmin activity [activityId] for [playerId] (its first import). */
        fun garminRunId(
            activityId: Long,
            playerId: String,
        ): String = Imports.runId(Imports.KIND_GARMIN, playerId, activityId.toString())

        /** GPX files above this are refused ([ApiLimits.MAX_GPX_BYTES]). */
        const val MAX_GPX_BYTES = ApiLimits.MAX_GPX_BYTES

        /** [input] read whole, or null when it holds more than [max] bytes. */
        @Throws(IOException::class)
        fun readCapped(
            input: InputStream,
            max: Int = MAX_GPX_BYTES,
        ): ByteArray? {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > max) return null
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        private const val BUFFER_BYTES = 64 * 1024

        fun toTrackPoint(p: RoutePoint) = TrackPoint(p.lat, p.lon, p.timeMs, p.accM?.toFloat())
    }
}
