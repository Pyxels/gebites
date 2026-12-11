package de.gebites.core

import kotlinx.serialization.Serializable

/**
 * What a run says about itself without its track: who it is ([id]), when it was run, how far, how long it paused and
 * where it came from (see [RecordedRun] for each). Lists, statuses and checks that only need these take a [RunInfo],
 * so they work on a run whose points are not in memory.
 */
interface RunInfo {
    val id: String
    val startedAtMs: Long
    val endedAtMs: Long
    val distanceM: Double
    val pausedMs: Long
    val imported: Boolean
    val source: String?
    val sourceKey: String?

    val durationMs: Long get() = endedAtMs - startedAtMs

    /** The time spent running: the duration without the pauses. */
    val movingMs: Long get() = (durationMs - pausedMs).coerceAtLeast(0)
}

/**
 * A finished run as stored on the device (and later sent to the server). [id] is a UUID string. [imported] runs came
 * from a GPX file, Health Connect or Garmin Connect ([source] "gpx", "health_connect" or "garmin"); they claim only
 * when they ended in the last 24 hours (rule 8).
 *
 * Version 2 added pauses: [segmentStarts] are the indices into [points] where segments 2..n start (the run resumed
 * there; strictly increasing, within 1 until the point count), and [pausedMs] is the time spent paused. Version 1
 * files decode with one segment and no pause. Indices rather than nested lists, so every reader of [points] keeps
 * working; no loop closes across a segment start and [distanceM] does not count the jump.
 */
@Serializable
data class RecordedRun(
    override val id: String,
    override val startedAtMs: Long,
    override val endedAtMs: Long,
    override val distanceM: Double,
    val points: List<TrackPoint>,
    /** 1 when absent (files from before pauses); new runs are written as [VERSION]. */
    val version: Int = 1,
    override val imported: Boolean = false,
    override val source: String? = null,
    val segmentStarts: List<Int> = emptyList(),
    override val pausedMs: Long = 0,
    /**
     * What an import came from, independent of the player: "gpx:<sha-256 of the file>", "hc:<session id>" or
     * "garmin:<activity id>" (see [de.gebites.core.imports.Imports.sourceKey]). Kept so a deleted import is never
     * imported again. Null for recorded runs and imports saved before it existed.
     */
    override val sourceKey: String? = null,
) : RunInfo {
    /**
     * This run with the pauses its file may lack. Imports once were saved without their paused time, and run files are
     * never rewritten: such a run (imported, [pausedMs] 0, more than one segment) gets the gaps between its segments
     * ([segmentGapsMs]), as [de.gebites.core.imports.Imports.buildRun] sets them now. Every other run comes back as it
     * is: the [pausedMs] of a recorded run is its recorder's and is never worked out again.
     */
    fun withImportPauses(): RecordedRun =
        if (imported && pausedMs == 0L && segmentStarts.isNotEmpty()) {
            copy(pausedMs = segmentGapsMs(points, segmentStarts))
        } else {
            this
        }

    companion object {
        const val VERSION = 2
    }
}

/** Whether [starts] are valid segment starts for [size] points: strictly increasing, each within 1 until [size]. */
fun validSegmentStarts(
    starts: List<Int>,
    size: Int,
): Boolean {
    var last = 0
    for (s in starts) {
        if (s <= last || s >= size) return false
        last = s
    }
    return true
}

/**
 * The time a track spent paused as its [points] tell it: for every index in [segmentStarts] (where the run resumed)
 * the time since the point before it (where it paused). Indices outside 1 until the point count count nothing, nor
 * does a gap that runs backwards. The one definition for tracks that bring no paused time of their own, imports and
 * other players' runs, so the owner of an import and everybody else see the same moving time; a recorded run's
 * [RecordedRun.pausedMs] comes from its recorder instead.
 */
fun segmentGapsMs(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
): Long =
    segmentStarts
        .filter { it in 1 until points.size }
        .sumOf { (points[it].tMs - points[it - 1].tMs).coerceAtLeast(0) }
