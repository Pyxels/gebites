package de.gebites.app.imports

import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.fit.Fit
import de.gebites.core.fit.FitException
import de.gebites.core.gpx.Gpx
import de.gebites.core.gpx.GpxException
import de.gebites.core.imports.ImportOutcome
import de.gebites.core.imports.Imports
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

    /** The player deleted this run: it is never imported again. */
    Deleted,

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

    /** Built and checked, not saved yet ([RunImporter.prepareGpx], [RunImporter.prepareHealth]): see [RunImporter.save]. */
    data class Ready(
        val run: RecordedRun,
    ) : ImportResult

    /** The same file or session was imported before (same id). */
    data class AlreadyImported(
        val run: RecordedRun,
    ) : ImportResult

    data class Failed(
        val error: ImportError,
    ) : ImportResult
}

/**
 * Turns GPX files and Health Connect routes into saved runs. Ids are deterministic (per player and file or session),
 * so a second import finds the first. A run that may not claim (ended 24 hours ago or more) is not saved, and neither
 * is one the player deleted ([tombstones], by run id or by file or session). Blocking; call it off the main thread.
 */
class RunImporter(
    private val runStore: RunStore,
    private val tombstones: Tombstones,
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

    /** Saves a run [prepareGpx] or [prepareHealth] made: [ImportResult.Imported], or failed to save. */
    fun save(run: RecordedRun): ImportResult =
        try {
            runStore.save(run)
            ImportResult.Imported(run)
        } catch (_: IOException) {
            ImportResult.Failed(ImportError.SaveFailed)
        }

    /** The run of the GPX file [bytes] for [playerId], [ImportResult.Ready] but not saved (or why not). */
    fun prepareGpx(
        bytes: ByteArray,
        playerId: String,
    ): ImportResult {
        if (bytes.size > MAX_GPX_BYTES) return ImportResult.Failed(ImportError.TooLarge)
        val hash = Imports.sha256Hex(bytes)
        val id = Imports.runId(Imports.KIND_GPX, playerId, hash)
        val sourceKey = Imports.sourceKey(Imports.KIND_GPX, hash)
        if (tombstones.isDeleted(id, sourceKey)) return ImportResult.Failed(ImportError.Deleted)
        runStore.load(id)?.let { return ImportResult.AlreadyImported(it) }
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
        return finish(Imports.buildRun(id, track.segments, Imports.SOURCE_GPX, clock(), sourceKey))
    }

    /** The run of the route of Health Connect session [sessionId], [ImportResult.Ready] but not saved (or why not). */
    fun prepareHealth(
        sessionId: String,
        points: List<RoutePoint>,
        playerId: String,
    ): ImportResult {
        val id = healthRunId(sessionId, playerId)
        if (isDeletedHealth(sessionId, playerId)) return ImportResult.Failed(ImportError.Deleted)
        runStore.load(id)?.let { return ImportResult.AlreadyImported(it) }
        if (points.isEmpty()) return ImportResult.Failed(ImportError.NoRoute)
        val track = points.filter { it.lat.isFinite() && it.lon.isFinite() }.map(::toTrackPoint)
        // A route has no segments: a long gap between two points is taken as a pause
        return finish(
            Imports.buildRun(
                id,
                Imports.splitAtGaps(track),
                Imports.SOURCE_HEALTH_CONNECT,
                clock(),
                Imports.sourceKey(Imports.KIND_HEALTH_CONNECT, sessionId),
            ),
        )
    }

    /**
     * The run of Garmin Connect activity [activityId] from its FIT file [fitBytes], [ImportResult.Ready] but not saved
     * (or why not). Timer pauses become segments.
     */
    fun prepareGarmin(
        activityId: Long,
        fitBytes: ByteArray,
        playerId: String,
    ): ImportResult {
        val id = garminRunId(activityId, playerId)
        if (tombstones.isDeleted(id, garminSourceKey(activityId))) return ImportResult.Failed(ImportError.Deleted)
        runStore.load(id)?.let { return ImportResult.AlreadyImported(it) }
        val fit =
            try {
                Fit.decode(fitBytes)
            } catch (_: FitException) {
                return ImportResult.Failed(ImportError.NotFit)
            }
        if (fit.points.isEmpty()) return ImportResult.Failed(ImportError.NoRoute)
        return finish(
            Imports.buildRun(id, fit.segments, Imports.SOURCE_GARMIN, clock(), garminSourceKey(activityId)),
        )
    }

    /** Whether the player deleted the run of Garmin activity [activityId]. */
    fun isDeletedGarmin(
        activityId: Long,
        playerId: String,
    ): Boolean = tombstones.isDeleted(garminRunId(activityId, playerId), garminSourceKey(activityId))

    /** The saved run of Garmin activity [activityId], if it was imported. */
    fun importedGarminRun(
        activityId: Long,
        playerId: String,
    ): RecordedRun? = runStore.load(garminRunId(activityId, playerId))

    /** Whether the player deleted the run of the Health Connect session [sessionId]. */
    fun isDeletedHealth(
        sessionId: String,
        playerId: String,
    ): Boolean =
        tombstones.isDeleted(
            healthRunId(sessionId, playerId),
            Imports.sourceKey(Imports.KIND_HEALTH_CONNECT, sessionId),
        )

    /** The saved run of the Health Connect session [sessionId], if it was imported. */
    fun importedHealthRun(
        sessionId: String,
        playerId: String,
    ): RecordedRun? = runStore.load(healthRunId(sessionId, playerId))

    private fun garminSourceKey(activityId: Long) = Imports.sourceKey(Imports.KIND_GARMIN, activityId.toString())

    private fun healthRunId(
        sessionId: String,
        playerId: String,
    ) = Imports.runId(Imports.KIND_HEALTH_CONNECT, playerId, sessionId)

    private fun finish(outcome: ImportOutcome): ImportResult =
        when (outcome) {
            is ImportOutcome.Ok -> {
                ImportResult.Ready(outcome.run)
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
        /** The run id of Garmin activity [activityId] for [playerId]. */
        fun garminRunId(
            activityId: Long,
            playerId: String,
        ): String = Imports.runId(Imports.KIND_GARMIN, playerId, activityId.toString())

        /** GPX files above this are refused (100k points at about 150 bytes each, with room). */
        const val MAX_GPX_BYTES = 20 * 1024 * 1024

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
