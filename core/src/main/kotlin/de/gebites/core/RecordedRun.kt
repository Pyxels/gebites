package de.gebites.core

import kotlinx.serialization.Serializable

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
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceM: Double,
    val points: List<TrackPoint>,
    /** 1 when absent (files from before pauses); new runs are written as [VERSION]. */
    val version: Int = 1,
    val imported: Boolean = false,
    val source: String? = null,
    val segmentStarts: List<Int> = emptyList(),
    val pausedMs: Long = 0,
    /**
     * What an import came from, independent of the player: "gpx:<sha-256 of the file>", "hc:<session id>" or
     * "garmin:<activity id>" (see [de.gebites.core.imports.Imports.sourceKey]). Kept so a deleted import is never
     * imported again. Null for recorded runs and imports saved before it existed.
     */
    val sourceKey: String? = null,
) {
    val durationMs: Long get() = endedAtMs - startedAtMs

    /** The time spent running: the duration without the pauses. */
    val movingMs: Long get() = (durationMs - pausedMs).coerceAtLeast(0)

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
