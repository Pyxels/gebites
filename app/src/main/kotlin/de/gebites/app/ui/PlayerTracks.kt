package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.TrackPoint
import de.gebites.core.api.RunTrackDto
import de.gebites.core.version.AppVersion

/**
 * The run whose track the player view draws: run [runId] of [playerId], in the colour [colorIndex]; [closed] when its
 * loop was closed by hand (rule 21), so its line back shows dashed.
 */
@Immutable
data class PlayerTrackRun(
    val runId: String,
    val playerId: String,
    val colorIndex: Int,
    val closed: Boolean = false,
)

/**
 * A run's track as the player view and another player's run detail draw it: [points] split at [segmentStarts], with
 * the [closeLine] of a run closed by hand (empty otherwise), in the colour [colorIndex].
 */
@Immutable
data class PlayerTrackUi(
    val runId: String,
    val colorIndex: Int,
    val points: List<TrackPoint>,
    val segmentStarts: List<Int> = emptyList(),
    val closeLine: List<TrackPoint> = emptyList(),
    /** When the run started and ended; 0 when not known. */
    val startedAtMs: Long = 0,
    val endedAtMs: Long = 0,
)

/** The first server version that serves any player's run track (`GET /runs/{id}/track`). */
val TRACK_SERVER_VERSION = AppVersion(0, 8, 0)

/** The server, as last heard ([SyncData.serverVersion]), serves run tracks; unknown (not asked yet, older) does not. */
fun serverServesTracks(data: SyncData): Boolean =
    data.serverVersion
        ?.version
        ?.let(AppVersion::parse)
        ?.let { it >= TRACK_SERVER_VERSION } == true

/**
 * The tracks the player view draws, one run at a time and only on demand (never during a sync). My own runs come from
 * this phone ([localRun], read from the run's file each time: only the track shown is in memory) when it has them; the
 * others from the server ([fetch]), only when it serves them
 * ([serverServes]), kept in memory for the last [capacity] runs. A failed fetch (offline, a deleted run) is not kept,
 * so the next tap asks again, and draws nothing: the outline still shows.
 */
class PlayerTracks(
    private val meId: () -> String?,
    private val localRun: (String) -> RecordedRun?,
    private val serverServes: () -> Boolean,
    private val fetch: suspend (String) -> RunTrackDto?,
    /** The line back of my closed run (two points), from its replay. */
    private val closeLineOf: (RecordedRun) -> List<TrackPoint>,
    private val capacity: Int = CACHE_SIZE,
) {
    private val cache =
        object : LinkedHashMap<String, RunTrackDto>(capacity, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RunTrackDto>?) = size > capacity
        }

    /**
     * The track of [run] when it needs no network: my own run on this phone, or one kept from the server. Blocking
     * (my run is read from its file, and the line back of my closed run is a replay): call it off the main thread.
     */
    fun known(run: PlayerTrackRun): PlayerTrackUi? {
        if (run.playerId == meId()) {
            localRun(run.runId)?.takeIf { it.points.isNotEmpty() }?.let { local ->
                val line = if (run.closed) closeLineOf(local) else emptyList()
                return PlayerTrackUi(
                    run.runId,
                    run.colorIndex,
                    local.points,
                    local.segmentStarts,
                    line,
                    local.startedAtMs,
                    local.endedAtMs,
                )
            }
        }
        // A run closed after it was kept: asked again for its line
        return cached(run.runId)?.takeIf { !run.closed || it.closingLine.isNotEmpty() }?.toUi(run)
    }

    /** The track of [run], [known] or else from the server; null when there is none to draw. Off the main thread. */
    suspend fun load(run: PlayerTrackRun): PlayerTrackUi? {
        known(run)?.let { return it }
        if (!serverServes()) return null
        val dto = fetch(run.runId)?.takeIf { it.runId == run.runId && it.points.isNotEmpty() } ?: return null
        synchronized(cache) { cache[run.runId] = dto }
        return dto.toUi(run)
    }

    /**
     * My run [run] with its points from the server: for a run whose points this phone gave up (see
     * `OldRunPoints`), fetched and kept as any track. Null when the server does not serve tracks, gives none or no
     * answer (offline), or gives the track of another run. Off the main thread.
     */
    suspend fun serverRoute(run: RunInfo): RecordedRun? {
        val track = load(PlayerTrackRun(run.id, meId().orEmpty(), 0)) ?: return null
        return RecordedRun(
            id = run.id,
            startedAtMs = run.startedAtMs,
            endedAtMs = run.endedAtMs,
            distanceM = run.distanceM,
            points = track.points,
            version = RecordedRun.VERSION,
            imported = run.imported,
            source = run.source,
            segmentStarts = track.segmentStarts,
            pausedMs = run.pausedMs,
            sourceKey = run.sourceKey,
        )
    }

    /** The track of [runId] when it is kept. */
    fun cached(runId: String): RunTrackDto? = synchronized(cache) { cache[runId] }

    private fun RunTrackDto.toUi(run: PlayerTrackRun) =
        PlayerTrackUi(run.runId, run.colorIndex, points, segmentStarts, closingLine, startedAtMs, endedAtMs)

    companion object {
        /** Tracks kept in memory: a handful of taps back and forth through a list. */
        const val CACHE_SIZE = 8
        private const val LOAD_FACTOR = 0.75f
    }
}
