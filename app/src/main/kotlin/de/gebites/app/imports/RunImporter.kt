package de.gebites.app.imports

import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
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
}

/** What an import did. */
sealed interface ImportResult {
    /** Saved as a new run. */
    data class Imported(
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
    /** Imports the GPX file [bytes] for [playerId]. */
    fun importGpx(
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

    /** Imports the route of the Health Connect session [sessionId] for [playerId]. */
    fun importHealth(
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

    private fun healthRunId(
        sessionId: String,
        playerId: String,
    ) = Imports.runId(Imports.KIND_HEALTH_CONNECT, playerId, sessionId)

    private fun finish(outcome: ImportOutcome): ImportResult =
        when (outcome) {
            is ImportOutcome.Ok -> {
                try {
                    runStore.save(outcome.run)
                    ImportResult.Imported(outcome.run)
                } catch (_: IOException) {
                    ImportResult.Failed(ImportError.SaveFailed)
                }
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
