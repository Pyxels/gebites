package de.gebites.core.joint

import de.gebites.core.EARTH_RADIUS_M
import de.gebites.core.TrackPoint
import de.gebites.core.api.JointKind
import de.gebites.core.geo.LocalProjection
import de.gebites.core.haversineM
import de.gebites.core.track.TrackFilter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A run's track prepared for [JointMatcher]: the points [TrackFilter] keeps (as loop detection sees them), with
 * strictly increasing times, and where segments start. A segment starts after a pause, after a step longer than
 * [JointMatcher.MAX_STEP_M], and after a gap longer than [JointMatcher.MAX_GAP_MS] that moved more than
 * [JointMatcher.RADIUS_M] (a gap that stayed in place is standing still, and the position holds). Positions are never
 * interpolated across a segment start, and no edge is longer than [JointMatcher.MAX_STEP_M].
 */
class MatchTrack private constructor(
    internal val lat: DoubleArray,
    internal val lon: DoubleArray,
    internal val t: LongArray,
    /** True at index i when a new segment starts there (no edge from i - 1 to i). */
    internal val breakAt: BooleanArray,
) {
    val size: Int get() = t.size
    val startMs: Long get() = t.first()
    val endMs: Long get() = t.last()
    internal val minLat = lat.min()
    internal val maxLat = lat.max()
    internal val minLon = lon.min()
    internal val maxLon = lon.max()

    companion object {
        /** The track of a run's raw [points]; null with fewer than 2 usable points. */
        fun of(
            points: List<TrackPoint>,
            segmentStarts: List<Int> = emptyList(),
        ): MatchTrack? {
            val filtered = TrackFilter.filter(points, segmentStarts)
            val starts = filtered.segmentStarts.toHashSet()
            val lat = ArrayList<Double>()
            val lon = ArrayList<Double>()
            val t = ArrayList<Long>()
            val breaks = ArrayList<Boolean>()
            var pendingBreak = false
            var last: TrackPoint? = null
            for ((k, p) in filtered.points.withIndex()) {
                if (k in starts) pendingBreak = true
                // Times that do not increase (GNSS glitches) are dropped, so the time axis is monotonic
                val prev = last
                if (prev != null && p.tMs <= prev.tMs) continue
                if (prev != null) {
                    val d = haversineM(prev, p)
                    val gap = p.tMs - prev.tMs > JointMatcher.MAX_GAP_MS
                    if (d > JointMatcher.MAX_STEP_M || (gap && d > JointMatcher.RADIUS_M)) pendingBreak = true
                }
                lat += p.lat
                lon += p.lon
                t += p.tMs
                breaks += pendingBreak && t.size > 1
                pendingBreak = false
                last = p
            }
            if (t.size < 2) return null
            return MatchTrack(lat.toDoubleArray(), lon.toDoubleArray(), t.toLongArray(), breaks.toBooleanArray())
        }
    }
}

/**
 * Decides whether two runs of different players were run jointly. Pure; only the server calls it (at upload).
 *
 * - [JointKind.TOGETHER]: the time windows overlap by at least [MIN_OVERLAP] of the shorter run, and sampled over the
 *   overlap, the two positions are within [RADIUS_M] at [TOGETHER_SHARE] of the samples where both are known.
 * - [JointKind.COURSE]: the starts are within [COURSE_START_WINDOW_MS], and each track, resampled by distance, lies
 *   within [RADIUS_M] of the other at [COURSE_SHARE] of its samples.
 *
 * Both tracks are projected with one projection (centred on the first track's first point), so results are
 * reproducible.
 */
object JointMatcher {
    const val RADIUS_M = 30.0
    const val TOGETHER_SHARE = 0.8
    const val MIN_OVERLAP = 0.5
    const val COURSE_SHARE = 0.9
    const val COURSE_START_WINDOW_MS = 3 * 60 * 60 * 1000L

    /** Only claims accepted this long before a new one are candidates. */
    const val CLAIM_WINDOW_MS = 24 * 60 * 60 * 1000L

    /** A gap between fixes longer than this that moved starts a new segment (no interpolation across it). */
    const val MAX_GAP_MS = 60_000L

    /** A step longer than this starts a new segment: no edge is longer, which bounds the work per track. */
    const val MAX_STEP_M = 500.0

    /** Above this many grid pieces a track is not matched at all (a pathological upload, not a run). */
    const val MAX_GRID_PIECES = 200_000
    private const val MIN_STEP_MS = 10_000L
    private const val MAX_SAMPLES = 2_000
    private const val MIN_KNOWN = 12
    private const val RESAMPLE_M = 10.0
    private const val M_PER_DEG = EARTH_RADIUS_M * PI / 180

    /** [JointKind.TOGETHER], [JointKind.COURSE] or null. */
    fun match(
        a: MatchTrack,
        b: MatchTrack,
    ): String? = Prepared(a).match(b)

    /**
     * A track matched against many others (a new upload against its candidates): its projection (centred on its
     * first point), resampling and grid are built once.
     */
    class Prepared(
        val track: MatchTrack,
    ) {
        private val projection = LocalProjection(track.lat[0], track.lon[0])
        private val projected = Projected(track, projection)
        private val samples by lazy { resample(projected) }
        private val grid by lazy { SegmentGrid.of(projected) }

        /** [JointKind.TOGETHER], [JointKind.COURSE] or null for [other]. */
        fun match(other: MatchTrack): String? {
            if (!envelopesMeet(track, other)) return null
            val po = Projected(other, projection)
            return when {
                together(projected, po) -> JointKind.TOGETHER
                sameCourse(po) -> JointKind.COURSE
                else -> null
            }
        }

        private fun sameCourse(other: Projected): Boolean {
            if (abs(track.startMs - other.track.startMs) > COURSE_START_WINDOW_MS) return false
            val mine = grid ?: return false
            val theirs = SegmentGrid.of(other) ?: return false
            return covers(samples, theirs) && covers(resample(other), mine)
        }
    }

    private fun envelopesMeet(
        a: MatchTrack,
        b: MatchTrack,
    ): Boolean {
        val dLat = 2 * RADIUS_M / M_PER_DEG
        val maxAbsLat = max(max(abs(a.minLat), abs(a.maxLat)), max(abs(b.minLat), abs(b.maxLat)))
        val dLon = dLat / StrictMath.cos(StrictMath.toRadians(min(maxAbsLat, 89.0)))
        return a.minLat - dLat <= b.maxLat && b.minLat - dLat <= a.maxLat &&
            a.minLon - dLon <= b.maxLon && b.minLon - dLon <= a.maxLon
    }

    private class Projected(
        val track: MatchTrack,
        p: LocalProjection,
    ) {
        val x = DoubleArray(track.size) { p.x(track.lon[it]) }
        val y = DoubleArray(track.size) { p.y(track.lat[it]) }
        val t get() = track.t
        val breakAt get() = track.breakAt
    }

    /** Positions at increasing times, by a moving pointer. */
    private class Cursor(
        val p: Projected,
    ) {
        private var i = 0
        var x = 0.0
        var y = 0.0

        /** Sets [x]/[y] to the position at [time] (not before the previous call's); false when unknown there. */
        fun at(time: Long): Boolean {
            val t = p.t
            if (time < t[0] || time > t[t.lastIndex]) return false
            while (i + 1 < t.size && t[i + 1] < time) i++
            if (t[i] == time) return set(i)
            val j = i + 1
            if (j >= t.size) return false
            if (t[j] == time) return set(j)
            // Longer gaps that moved are segment starts (see MatchTrack): a long gap left is standing still
            if (p.breakAt[j]) return false
            val f = (time - t[i]).toDouble() / (t[j] - t[i])
            x = p.x[i] + (p.x[j] - p.x[i]) * f
            y = p.y[i] + (p.y[j] - p.y[i]) * f
            return true
        }

        private fun set(k: Int): Boolean {
            x = p.x[k]
            y = p.y[k]
            return true
        }
    }

    private fun together(
        a: Projected,
        b: Projected,
    ): Boolean {
        val spanA = a.track.endMs - a.track.startMs
        val spanB = b.track.endMs - b.track.startMs
        val from = max(a.track.startMs, b.track.startMs)
        val to = min(a.track.endMs, b.track.endMs)
        if (to <= from) return false
        val overlap = to - from
        if (overlap < MIN_OVERLAP * min(spanA, spanB)) return false
        val step = max(MIN_STEP_MS, overlap / MAX_SAMPLES)
        val ca = Cursor(a)
        val cb = Cursor(b)
        var samples = 0
        var known = 0
        var close = 0
        var time = from
        while (time <= to) {
            samples++
            if (ca.at(time) && cb.at(time)) {
                known++
                if (hypot(ca.x - cb.x, ca.y - cb.y) <= RADIUS_M) close++
            }
            time += step
        }
        return known >= max(MIN_KNOWN.toDouble(), 0.5 * samples) && close >= TOGETHER_SHARE * known
    }

    private fun covers(
        samples: List<DoubleArray>,
        grid: SegmentGrid,
    ): Boolean {
        if (samples.isEmpty()) return false
        val near = samples.count { grid.within(it[0], it[1], RADIUS_M) }
        return near >= COURSE_SHARE * samples.size
    }

    /** Points every 10 m along each segment (spaced wider for long runs, so at most about 2000). */
    private fun resample(p: Projected): List<DoubleArray> {
        var length = 0.0
        for (i in 1 until p.x.size) if (!p.breakAt[i]) length += hypot(p.x[i] - p.x[i - 1], p.y[i] - p.y[i - 1])
        val step = max(RESAMPLE_M, length / MAX_SAMPLES)
        val out = ArrayList<DoubleArray>()
        var carry = 0.0
        for (i in p.x.indices) {
            if (i == 0 || p.breakAt[i]) {
                out += doubleArrayOf(p.x[i], p.y[i])
                carry = 0.0
                continue
            }
            val x0 = p.x[i - 1]
            val y0 = p.y[i - 1]
            val len = hypot(p.x[i] - x0, p.y[i] - y0)
            var d = step - carry
            while (d <= len) {
                val f = d / len
                out += doubleArrayOf(x0 + (p.x[i] - x0) * f, y0 + (p.y[i] - y0) * f)
                d += step
            }
            carry = len - (d - step)
        }
        return out
    }

    /** A track's edges (not across a segment start) in a hash grid of [RADIUS_M] cells. */
    private class SegmentGrid private constructor(
        val p: Projected,
    ) {
        private val cells = HashMap<Long, MutableList<Int>>()

        /** False when the track needs more than [MAX_GRID_PIECES] pieces (the grid is then incomplete). */
        private fun build(): Boolean {
            var total = 0
            for (i in p.x.indices) {
                // Edge i runs from i - 1 to i; a segment's first point is edge i on its own (i to i)
                val from = if (i == 0 || p.breakAt[i]) i else i - 1
                val x0 = p.x[from]
                val y0 = p.y[from]
                val len = hypot(p.x[i] - x0, p.y[i] - y0)
                // Pieces no longer than a cell, so each covers at most 2 x 2 cells
                val pieces = max(1, ceil(len / RADIUS_M).toInt())
                total += pieces
                if (total > MAX_GRID_PIECES) return false
                for (k in 0 until pieces) {
                    val ax = x0 + (p.x[i] - x0) * k / pieces
                    val ay = y0 + (p.y[i] - y0) * k / pieces
                    val bx = x0 + (p.x[i] - x0) * (k + 1) / pieces
                    val by = y0 + (p.y[i] - y0) * (k + 1) / pieces
                    for (cx in cell(min(ax, bx))..cell(max(ax, bx))) {
                        for (cy in cell(min(ay, by))..cell(max(ay, by))) {
                            val list = cells.getOrPut(key(cx, cy)) { ArrayList(2) }
                            if (list.lastOrNull() != i) list += i
                        }
                    }
                }
            }
            return true
        }

        fun within(
            x: Double,
            y: Double,
            r: Double,
        ): Boolean {
            val cx = cell(x)
            val cy = cell(y)
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val edges = cells[key(cx + dx, cy + dy)] ?: continue
                    for (i in edges) if (distance(i, x, y) <= r) return true
                }
            }
            return false
        }

        private fun distance(
            i: Int,
            x: Double,
            y: Double,
        ): Double {
            val from = if (i == 0 || p.breakAt[i]) i else i - 1
            val ax = p.x[from]
            val ay = p.y[from]
            val dx = p.x[i] - ax
            val dy = p.y[i] - ay
            val len2 = dx * dx + dy * dy
            val f = if (len2 == 0.0) 0.0 else (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0.0, 1.0)
            return hypot(x - (ax + dx * f), y - (ay + dy * f))
        }

        private fun cell(v: Double): Int = floor(v / RADIUS_M).toInt()

        private fun key(
            cx: Int,
            cy: Int,
        ): Long = (cx.toLong() shl 32) or (cy.toLong() and 0xFFFFFFFFL)

        companion object {
            /** The grid of [p], or null above [MAX_GRID_PIECES] pieces. */
            fun of(p: Projected): SegmentGrid? = SegmentGrid(p).takeIf { it.build() }
        }
    }
}
