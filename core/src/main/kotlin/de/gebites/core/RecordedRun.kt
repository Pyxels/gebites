package de.gebites.core

import de.gebites.core.imports.Imports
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
 * when they ended in the last 7 days (rule 8).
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
     * This run with the paused time its file may lack. Imports once were saved without their pauses, and every run
     * without the stops nobody paused for; run files are never rewritten. So the larger of [pausedMs] and what the
     * track tells ([trackPausedMs]) counts: the track's has every pause between two of its points in it, so nothing
     * is added twice, however often a run is read and saved again. A run without its points comes back as it is.
     */
    fun withTrackPauses(): RecordedRun {
        val trackMs = trackPausedMs(points, segmentStarts, startedAtMs, endedAtMs)
        return if (trackMs > pausedMs) copy(pausedMs = trackMs) else this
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
 * does a gap that runs backwards. The stops nobody marked as a pause are [stopsOf]; [trackPausedMs] has both.
 */
fun segmentGapsMs(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
): Long =
    segmentStarts
        .filter { it in 1 until points.size }
        .sumOf { (points[it].tMs - points[it - 1].tMs).coerceAtLeast(0) }

/** A gap inside a segment longer than this may be a stop ([stopsOf]): the gap that splits a Health Connect route. */
const val STOP_GAP_MS = Imports.HEALTH_GAP_MS

/** The two points around a stop ([stopsOf]) lie less than this apart. */
const val STOP_MAX_M = 50.0

/**
 * The stops inside the segments of a track that neither watch nor phone marked as a pause: two consecutive [points] of
 * the same segment more than [STOP_GAP_MS] apart in time but less than [STOP_MAX_M] in distance. The track filter drops
 * the points of somebody standing still, so this is what a stop leaves; a longer way was run without GPS. A gap at an
 * index in [segmentStarts] is a pause already ([segmentGapsMs]) and never a stop, nor is one that runs backwards. Stops
 * count as paused time only: they start no segment, so loops and distance do not know them.
 *
 * Points whose time is wrong are passed over ([wellTimed]); [startMs] and [endMs] are the run's, for how long it took.
 */
fun stopsOf(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    startMs: Long,
    endMs: Long,
): List<Pause> {
    val starts = segmentStarts.toSet()
    val stops = ArrayList<Pause>()
    for ((i, j) in wellTimed(points, startMs, endMs).zipWithNext()) {
        val a = points[i]
        val b = points[j]
        if (b.tMs - a.tMs <= STOP_GAP_MS || (i + 1..j).any { it in starts }) continue
        // Along the points passed over: many of them may have run a small round
        val alongM = (i + 1..j).sumOf { haversineM(points[it - 1], points[it]) }
        if (alongM < STOP_MAX_M) stops += Pause(a.tMs, b.tMs, i + 1)
    }
    return stops
}

/**
 * The indices of the [points] whose times fit together, ascending, their times never running backwards. A recorder
 * keeps its fixes in the order they came, but a fix carries the receiver's own time, which can be off by minutes or
 * years (a future-dated fix, a week rollover): one such time would look like a long stop. So of all points only those
 * within the time the run took count, wherever most of them lie, and of these the longest row in ascending order.
 *
 * Only the length from [startMs] to [endMs] is used, never the two times themselves: they come from the phone's clock,
 * which may be minutes away from the receiver's. [STOP_GAP_MS] on top is slack no wrong time can make a stop of.
 *
 * The length itself is off when the two times come from different clocks: a run found interrupted ends at its last
 * fix, by the receiver, but started by the phone. With the phone more than [STOP_GAP_MS] ahead the length is too short
 * by the difference, and points at the start or the end of the run do not count, nor do the pauses and stops there.
 */
private fun wellTimed(
    points: List<TrackPoint>,
    startMs: Long,
    endMs: Long,
): List<Int> {
    if (points.isEmpty()) return emptyList()
    val times = LongArray(points.size) { points[it].tMs }.apply { sort() }
    val tookMs = (endMs - startMs).coerceIn(0, Long.MAX_VALUE - STOP_GAP_MS) + STOP_GAP_MS
    var within = LongRange.EMPTY
    var most = 0
    var lo = 0
    for (hi in times.indices) {
        // A difference too large for a Long is negative
        while (times[hi] - times[lo] !in 0..tookMs) lo++
        if (hi - lo + 1 > most) {
            most = hi - lo + 1
            within = times[lo]..times[hi]
        }
    }
    // The longest ascending row: ends[n] is the earliest point a row of n + 1 can end with, before[k] the one before k
    val ends = IntArray(points.size)
    val before = IntArray(points.size)
    var length = 0
    for ((k, p) in points.withIndex()) {
        if (p.tMs !in within) continue
        var from = 0
        var to = length
        while (from < to) {
            val mid = (from + to) / 2
            if (points[ends[mid]].tMs <= p.tMs) from = mid + 1 else to = mid
        }
        before[k] = if (from == 0) -1 else ends[from - 1]
        ends[from] = k
        if (from == length) length++
    }
    return generateSequence(ends[length - 1]) { k -> before[k].takeIf { it >= 0 } }.toList().asReversed()
}

/**
 * All the time a track spent paused in a run from [startMs] to [endMs]: the gaps between its segments
 * ([segmentGapsMs]) and the stops inside them ([stopsOf]), each counted once, over the points whose time is right
 * ([wellTimed]). The one definition for every run, so its owner and everybody else see the same moving time. Two
 * exceptions: the owner of a recorded run also has the pauses before its first point and after its last, which the
 * track does not know ([recordedPausedMs]); and a run whose points the phone gave up before stops counted shows its
 * owner the old number until the server gives the track (offline).
 */
fun trackPausedMs(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    startMs: Long,
    endMs: Long,
): Long {
    val starts = segmentStarts.toSet()
    val timed = wellTimed(points, startMs, endMs)
    // A segment starts at the first point with a right time from its start on
    val timedStarts = (1 until timed.size).filter { n -> (timed[n - 1] + 1..timed[n]).any { it in starts } }
    return segmentGapsMs(timed.map(points::get), timedStarts) +
        stopsOf(points, segmentStarts, startMs, endMs).sumOf { it.lengthMs }
}

/**
 * The paused time of a recorded run from [startMs] to [endMs] whose recorder knows its [pauses]: those before its
 * first point and after its last, up to its end, and the time its track spent paused ([trackPausedMs]). That has the
 * pauses between two points in it, from the last point before Pause to the first one after Resume; only when these
 * pauses are longer (one whose resume never reached the run log goes on over later points) do they count instead.
 * Which pause lies where is told by its place among the points, not by its times: those are the phone's, and may be
 * minutes away from the track's.
 */
fun recordedPausedMs(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    pauses: List<Pause>,
    startMs: Long,
    endMs: Long,
): Long {
    val (between, outside) = pauses.partition { it.afterPoints in 1 until points.size }
    return outside.sumOf { it.lengthBeforeMs(endMs) } +
        maxOf(between.sumOf { it.lengthBeforeMs(endMs) }, trackPausedMs(points, segmentStarts, startMs, endMs))
}
