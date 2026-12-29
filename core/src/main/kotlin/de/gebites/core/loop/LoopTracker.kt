package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.LocalProjection
import de.gebites.core.track.RunTrack
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * One accepted loop of a run: the points [startIndex]..[endIndex] closed it at the point [endIndex] (fix time
 * [closedAtMs], informational only: fix times are not guaranteed to increase). [geometry] is the area enclosed by the
 * chain path from [startIndex] to [endIndex], so it can include earlier loops of the run, and index ranges can
 * overlap. Loops closed by hand ([LoopTracker.closeToStart]) end at virtual points of the line back, so their
 * indices can lie beyond the run's real points. [addedM2] is what it added to the area of the loops before it (0 or a
 * hair off it inside them), which decides whether it counts ([LoopCount]). Identity equality on purpose.
 */
class Loop(
    val startIndex: Int,
    val endIndex: Int,
    val closedAtMs: Long,
    val geometry: MultiPolygon,
    val areaM2: Double,
    val addedM2: Double,
)

/**
 * Incremental loop detection, the same code for live (one [add] per fix) and final detection ([LoopDetector]).
 *
 * Points are projected around the first point and kept on a "chain" (the path with closed loops cut out) and in a
 * grid of closing targets. A point i is near an earlier target j when the raw path between them is at least
 * [minLoopPathM] and they are at most [closeM] apart. An arrival is a point that is near while the previous point
 * was not. It closes a ring from the earliest near j to i, which becomes a loop when its area is at least
 * [minAreaM2].
 *
 * Re-armed arrival: while near, a point whose earliest near j lies more than [minLoopPathM] of path before every
 * target this stretch was near since its arrival reached another, earlier part of the track, such as the run's start
 * at the end of a spur whose return leg kept the flag up all the way. It closes a ring as well, but that ring only
 * counts when it adds a piece of at least [minAreaM2] beyond the union: the same place passed twice (laps, a block
 * that starts at the run's start) adds only jitter slivers. A re-armed ring that does not count changes nothing. One
 * that counts runs along the return leg, so it also claims the strip between an out-and-back's two legs when that
 * strip is not claimed yet. Comparing with the earliest target of the stretch, not the last one, keeps a track that
 * runs along many earlier passes (a tight spiral) from re-arming at every flicker at the edge of the band.
 *
 * - Rejected ring: its inner chain nodes leave chain and grid, so jitter blobs and hairpins drop out and a plain
 *   out-and-back claims nothing.
 * - Accepted ring: its inner chain nodes leave the chain (it stays short) but stay in the grid, tagged with the
 *   loop, as closing targets: a later loop that only returns to the old boundary (an adjacent block) still closes.
 * - A ring from such a tagged j runs along the old loop's ring from j towards the nearer of its two ends (and on
 *   through loops that cut out that end) up to the first live chain node a, then along the chain to i. The extra
 *   path follows already accepted boundaries, so the union, which is the claim, is the same as for the plain new
 *   region.
 * - The route never repeats a node: a node on several loop rings, met again, cuts the route back to its first visit.
 * - The chain only ever links real track or a closing gap of at most [closeM]: the cut section a..i is replaced by
 *   the route from a back to j plus the gap j -> i, never by a straight a -> i link.
 * - Rings are simplified (Douglas-Peucker, [SIMPLIFY_DEG], about 2 m) before the geometry is built.
 *
 * - [breakSegment] (a pause) is decided at the next point: resumed within [closeM] of the last point, the track goes
 *   on as if there was no pause (the gap is no longer than a closing gap). Resumed farther away, the grid is cleared
 *   and a new chain starts there: no earlier point is a closing target any more, so no loop closes across that
 *   pause. Accepted loops and the union stay.
 *
 * Closing by hand ([closeToStart], rule 21): a run that does not end near its start is treated as if the runner had
 * run straight back. Points along the straight line from the last point to the first point of the current segment
 * are fed through [add] like real ones, so the usual arrival logic closes whatever loops that line closes, crossings
 * of the track included, and its last point (the segment's start) always counts as an arrival. Those points get
 * indices after the real ones. The tracker is terminal after it.
 *
 * Cost: chain segments of rings are cut out, so ring lengths stay near the loop sizes; per fix a 3x3 grid scan.
 * Long rings remain where a path repeats inside the [closeM] band without closing (the near flag stays up, so nothing
 * is cut): the next arrival's ring then runs along all of it.
 */
open class LoopTracker(
    val closeM: Double = CLOSE_M,
    val minAreaM2: Double = MIN_AREA_M2,
    val minLoopPathM: Double = 100.0,
) {
    private var n = 0
    private var x = DoubleArray(INITIAL)
    private var y = DoubleArray(INITIAL)
    private var s = DoubleArray(INITIAL)
    private var prev = IntArray(INITIAL)
    private var next = IntArray(INITIAL)

    /** [LIVE] on the chain, [REMOVED] gone from chain and grid, else the index of the loop ring that cut it out. */
    private var cutBy = IntArray(INITIAL)

    /** For a node cut out by a loop: its position in that loop's ring. */
    private var posInRing = IntArray(INITIAL)

    /** The node path of each accepted loop's ring, from its start to its end node. */
    private val rings = ArrayList<IntArray>()
    private val path = IntList()

    /** Marks the nodes of the current route ([stamp]) and their position on it, to cut off repeats. */
    private var seen = IntArray(INITIAL)
    private var at = IntArray(INITIAL)
    private var hopSeen = IntArray(INITIAL)
    private var stamp = 0

    /** How often a route met a cycle and its ring was dropped; 0 on sound data (tests check it). */
    internal var guardTrips = 0
        private set
    private val points = ArrayList<TrackPoint>()
    private val grid = HashMap<Long, IntList>()
    private var projection: LocalProjection? = null
    private var near = false

    /** While [near]: the earliest target any point was near since the arrival that raised it (or re-armed it). */
    private var nearMin = -1

    /** Set by [breakSegment]: the next point starts a new chain, unless it lies within [closeM] of the last one. */
    private var newSegment = false

    /** The first node of the current segment (of the chain: a pause resumed in place starts none). */
    private var segmentFirst = 0
    private val closeM2 = closeM * closeM

    private val mutableLoops = ArrayList<Loop>()

    /** Set by [closeToStart]: no more points. */
    private var closed = false

    /** The accepted loops so far, in closing order. */
    val loops: List<Loop> get() = mutableLoops

    /** The union of all accepted loops. */
    var union: MultiPolygon = Geo.EMPTY
        private set

    var unionAreaM2: Double = 0.0
        private set

    /** Adds the next point; the loop it closed and accepted, else null. Open for tests that make it fail. */
    open fun add(p: TrackPoint): Loop? {
        check(!closed) { "closed to its start" }
        val proj = projection ?: LocalProjection(p.lat, p.lon).also { projection = it }
        val i = n
        grow(i + 1)
        n = i + 1
        points += p
        x[i] = proj.x(p.lon)
        y[i] = proj.y(p.lat)
        val dx = if (i == 0) 0.0 else x[i] - x[i - 1]
        val dy = if (i == 0) 0.0 else y[i] - y[i - 1]
        val step2 = dx * dx + dy * dy
        // Resumed where it paused: the pause splits nothing
        if (newSegment && step2 <= closeM2) newSegment = false
        if (i == 0 || newSegment) {
            // No path across a pause: the new chain starts here, the earlier nodes leave the grid
            grid.clear()
            near = false
            s[i] = if (i == 0) 0.0 else s[i - 1]
            prev[i] = -1
            newSegment = false
            segmentFirst = i
        } else {
            s[i] = s[i - 1] + sqrt(step2)
            // The chain tail is always the previous point: erasure never removes the newest node
            prev[i] = i - 1
            next[i - 1] = i
        }
        next[i] = -1
        cutBy[i] = LIVE
        grid.getOrPut(key(cell(x[i]), cell(y[i]))) { IntList() }.add(i)

        val j = earliestNear(i)
        // Near already, but a jump to a part of the track much earlier than any this stretch was near (the end of a
        // spur reaching the start): an arrival too, which [close] keeps only when it adds land
        val rearmed = j >= 0 && near && s[nearMin] - s[j] > minLoopPathM
        val arrival = (j >= 0 && !near) || rearmed
        near = j >= 0
        nearMin = if (arrival) j else minOf(nearMin, j)
        if (!arrival) return null
        return close(j, i, p.tMs, rearmed)
    }

    /**
     * A pause: unless the next point lies within [closeM] of the last one, it starts a new segment. Every earlier
     * point leaves the grid then, so none is a closing target any more, and the chain starts over (routes and relinks
     * only ever reach nodes of the current segment, since every node they visit was a closing target or chain node of
     * it). [loops] and [union] stay.
     */
    fun breakSegment() {
        newSegment = true
    }

    /**
     * The straight line from the last point added back to the first point of the current segment, null when fewer
     * than 2 points were added or the two lie within [closeM] of each other (the run ends at its start already).
     */
    fun closingLine(): ClosingLine? {
        if (n < 2) return null
        val last = n - 1
        val lengthM = hypot(x[segmentFirst] - x[last], y[segmentFirst] - y[last])
        if (lengthM <= closeM) return null
        return ClosingLine(points[last], points[segmentFirst], lengthM)
    }

    /**
     * Closes the run by hand (rule 21): feeds points every [stepM] metres along the [closingLine] through [add], the
     * last one exactly the segment's first point, all with the fix time of the last real point. A pending
     * [breakSegment] is dropped first, so the line continues the last segment. The last point always counts as an
     * arrival (even when the line ran along the track within [closeM] up to there), so the ring from the segment's
     * start closes; when an earlier arrival on the line closed it already, that ring is a sliver and is rejected.
     * Returns the loops accepted on the line; empty when there is no line. These points are virtual: they get
     * indices after the real points, so the returned loops' [Loop.endIndex] (and possibly [Loop.startIndex]) lie
     * beyond them. Terminal: [add] throws afterwards.
     */
    fun closeToStart(stepM: Double = closeM / 5): List<Loop> {
        check(!closed) { "closed to its start" }
        val line = closingLine()
        if (line == null) {
            closed = true
            return emptyList()
        }
        newSegment = false
        val from = n - 1
        val to = segmentFirst
        val proj = projection!!
        val k = ceil(line.lengthM / stepM).toInt()
        val before = mutableLoops.size
        for (m in 1..k) {
            val p =
                if (m == k) {
                    TrackPoint(line.to.lat, line.to.lon, line.from.tMs)
                } else {
                    val f = m.toDouble() / k
                    TrackPoint(
                        proj.lat(y[from] + (y[to] - y[from]) * f),
                        proj.lon(x[from] + (x[to] - x[from]) * f),
                        line.from.tMs,
                    )
                }
            // The line ends at the segment's start, so it closes there: an arrival even when the line ran within
            // [closeM] of the track before (the near flag stayed up), else the loop it closes would claim nothing
            if (m == k) near = false
            add(p)
        }
        closed = true
        return mutableLoops.subList(before, mutableLoops.size).toList()
    }

    private fun earliestNear(i: Int): Int {
        val cx = cell(x[i])
        val cy = cell(y[i])
        var best = -1
        for (dx in -1L..1L) {
            for (dy in -1L..1L) {
                val list = grid[key(cx + dx, cy + dy)] ?: continue
                for (k in 0 until list.size) {
                    val j = list[k]
                    // Ascending: later points have a shorter path to i
                    if (j >= i || s[i] - s[j] < minLoopPathM) break
                    if (best in 0..j) break
                    val ex = x[i] - x[j]
                    val ey = y[i] - y[j]
                    if (ex * ex + ey * ey <= closeM2) {
                        best = j
                        break
                    }
                }
            }
        }
        return best
    }

    private fun close(
        j: Int,
        i: Int,
        tMs: Long,
        rearmed: Boolean = false,
    ): Loop? {
        // From j to the first live chain node a, along real track only. A node cut out by a loop: along that
        // loop's ring towards its end (or towards its start when that is on the chain and nearer). A node removed by
        // a rejected ring: along its old path. A node can lie on several loops' rings, so the route may pass it
        // again: the piece in between is closed, already claimed track and is cut off (the route stays free of
        // repeats, as relink needs). Only a hop target seen before as a hop target would be a real cycle (possible
        // through removed nodes' old links): then the ring is dropped and counted in [guardTrips].
        path.clear()
        stamp++
        var k = j
        while (cutBy[k] != LIVE) {
            if (hopSeen[k] == stamp) {
                guardTrips++
                return null
            }
            hopSeen[k] = stamp
            routeAdd(k)
            if (cutBy[k] == REMOVED) {
                k = next[k]
                continue
            }
            val ring = rings[cutBy[k]]
            var pos = posInRing[k]
            val back = cutBy[ring[0]] == LIVE && pos <= ring.size - 1 - pos
            val end = if (back) 0 else ring.size - 1
            val step = if (back) -1 else 1
            while (pos != end) {
                pos += step
                val node = ring[pos]
                if (pos == end || cutBy[node] == LIVE) break
                routeAdd(node)
            }
            k = ring[pos]
        }
        val a = k
        val chainStart = path.size
        while (true) {
            path.add(k)
            if (k == i) break
            k = next[k]
        }

        val coords = ArrayList<Coordinate>(path.size + 1)
        for (q in 0 until path.size) {
            val pt = points[path[q]]
            val c = Coordinate(pt.lon, pt.lat)
            Geo.PRECISION.makePrecise(c)
            if (coords.isEmpty() || !coords.last().equals2D(c)) coords += c
        }
        if (coords.size > 1 && coords.last().equals2D(coords.first())) coords.removeAt(coords.size - 1)
        if (coords.size < 3) return null
        coords += Coordinate(coords.first())
        // GPS noise below the simplification tolerance only costs vertices (ring, fixer, union, storage)
        val simple =
            DouglasPeuckerSimplifier
                .simplify(Geo.FACTORY.createLineString(coords.toTypedArray()), SIMPLIFY_DEG)
                .coordinates
        val g = if (simple.size < 4) Geo.EMPTY else Geo.clean(Geo.FACTORY.createPolygon(simple))
        val area = Areas.m2(g)
        // A re-armed arrival only counts when it adds a piece of at least [minAreaM2] beyond the union (laps or a
        // block passed twice add only jitter slivers). Else it changes nothing: its nodes stay on the chain and
        // closing targets for later loops
        if (rearmed && (area < minAreaM2 || !addsLand(g))) return null
        if (area < minAreaM2) {
            // Rejected: the chain nodes between a and i are gone for good
            for (q in chainStart + 1 until path.size - 1) {
                val node = path[q]
                cutBy[node] = REMOVED
                grid[key(cell(x[node]), cell(y[node]))]?.remove(node)
            }
            relink(a, chainStart, i)
            return null
        }
        // Accepted: the chain nodes between a and i leave the chain but stay closing targets
        val id = rings.size
        val ring = path.toIntArray()
        rings += ring
        for (q in chainStart + 1 until ring.size - 1) {
            cutBy[ring[q]] = id
            posInRing[ring[q]] = q
        }
        relink(a, chainStart, i)
        val beforeM2 = unionAreaM2
        union = Geo.union(union, g)
        unionAreaM2 = Areas.m2(union)
        val loop = Loop(j, i, tMs, g, area, unionAreaM2 - beforeM2)
        mutableLoops += loop
        return loop
    }

    /** Whether [g] adds a piece of at least [minAreaM2] to [union]. */
    private fun addsLand(g: MultiPolygon): Boolean {
        val rest = if (union.isEmpty) g else Geo.difference(g, union)
        return (0 until rest.numGeometries).any { Areas.m2(rest.getGeometryN(it)) >= minAreaM2 }
    }

    /** Appends [node] to the route; a node already on it cuts the route back to that first visit. */
    private fun routeAdd(node: Int) {
        if (seen[node] == stamp) {
            for (q in at[node] + 1 until path.size) seen[path[q]] = 0
            path.truncate(at[node] + 1)
            return
        }
        seen[node] = stamp
        at[node] = path.size
        path.add(node)
    }

    /**
     * Replaces the cut chain section a..i by real track: back from a along the route to j (path[chainStart - 1] down
     * to path[0], which come back onto the chain), then the closing gap of at most [closeM] from j to i. A straight
     * a -> i link would let later rings cut across ground no track encloses.
     */
    private fun relink(
        a: Int,
        chainStart: Int,
        i: Int,
    ) {
        var tail = a
        for (q in chainStart - 1 downTo 0) {
            val node = path[q]
            // A node removed by a rejected ring comes back as a closing target too
            if (cutBy[node] == REMOVED) grid.getOrPut(key(cell(x[node]), cell(y[node]))) { IntList() }.insert(node)
            cutBy[node] = LIVE
            next[tail] = node
            prev[node] = tail
            tail = node
        }
        next[tail] = i
        prev[i] = tail
    }

    /**
     * For tests: null when the structure is sound, else what is broken. The current segment's live nodes form one
     * chain ending at the newest point, every one of its nodes not removed is in the grid exactly once, and no node of
     * an earlier segment is.
     */
    internal fun checkInvariants(): String? {
        val live = (segmentFirst until n).filter { cutBy[it] == LIVE }.toSet()
        val heads = live.filter { prev[it] < segmentFirst || cutBy[prev[it]] != LIVE || next[prev[it]] != it }
        if (n > 0 && heads.size != 1) return "heads $heads"
        var k = heads.firstOrNull() ?: -1
        var count = 0
        while (k >= 0) {
            if (k < segmentFirst || cutBy[k] != LIVE) return "node $k on the chain"
            if (++count > live.size) return "cycle at $k"
            val nx = next[k]
            if (nx >= 0 && prev[nx] != k) return "prev of $nx is not $k"
            if (nx < 0 && k != n - 1) return "tail $k is not ${n - 1}"
            k = nx
        }
        if (count != live.size) return "chain $count, live ${live.size}"
        val inGrid = HashSet<Int>()
        for (list in grid.values) {
            for (q in 0 until list.size) {
                if (!inGrid.add(list[q])) return "${list[q]} twice in the grid"
                if (q > 0 && list[q - 1] >= list[q]) return "grid cell not ascending"
            }
        }
        for (q in 0 until n) {
            val expected = q >= segmentFirst && cutBy[q] != REMOVED
            if (expected != (q in inGrid)) return "node $q in grid: ${q in inGrid}"
        }
        return null
    }

    private fun cell(v: Double): Long = floor(v / closeM).toLong()

    private fun key(
        cx: Long,
        cy: Long,
    ): Long = (cx shl 32) or (cy and 0xFFFFFFFFL)

    private fun grow(size: Int) {
        if (size <= x.size) return
        val cap = maxOf(size, x.size * 2)
        x = x.copyOf(cap)
        y = y.copyOf(cap)
        s = s.copyOf(cap)
        prev = prev.copyOf(cap)
        next = next.copyOf(cap)
        cutBy = cutBy.copyOf(cap)
        posInRing = posInRing.copyOf(cap)
        seen = seen.copyOf(cap)
        at = at.copyOf(cap)
        hopSeen = hopSeen.copyOf(cap)
    }

    companion object {
        /** How close the track must come back to an earlier point to close a loop, in metres. */
        const val CLOSE_M = 50.0

        /** Loops below this area are ignored (GPS jitter, rule 2), in m². */
        const val MIN_AREA_M2 = 1000.0

        private const val INITIAL = 256

        /** Douglas-Peucker tolerance for rings: 2e-5 degrees, about 2 m north-south (1.4 m east-west at 50°). */
        private const val SIMPLIFY_DEG = 2e-5
        private const val LIVE = -2
        private const val REMOVED = -1
    }
}

/**
 * The straight line a run closed by hand gets ([LoopTracker.closeToStart]): from its last point [from] to the first
 * point [to] of its current segment, [lengthM] metres long (projected, as the tracker measures).
 */
data class ClosingLine(
    val from: TrackPoint,
    val to: TrackPoint,
    val lengthM: Double,
)

/**
 * Final detection: the points fed through a [RunTrack] ([de.gebites.core.track.TrackFilter] plus a [LoopTracker], with
 * a break before every index in [segmentStarts]), the same path as live detection, so the results are equal by
 * construction. The filter is idempotent, so it changes nothing on stored (already filtered) runs and cleans raw old
 * runs, imports and the server's input. Loop indices refer to the kept points; for stored runs those are the stored
 * indices.
 */
object LoopDetector {
    fun detect(
        points: List<TrackPoint>,
        segmentStarts: List<Int> = emptyList(),
        closeM: Double = LoopTracker.CLOSE_M,
        minAreaM2: Double = LoopTracker.MIN_AREA_M2,
        minLoopPathM: Double = 100.0,
    ): List<Loop> {
        val tracker = LoopTracker(closeM, minAreaM2, minLoopPathM)
        RunTrack(tracker).replay(points, segmentStarts)
        return tracker.loops
    }

    /**
     * The claim of a run: the union of its loops without the parts too thin to claim ([ClaimTrim]). Empty also for a
     * run whose loops are all that thin: such a run closed no loop ([LoopCount]).
     */
    fun claimGeometry(loops: List<Loop>): MultiPolygon = ClaimTrim.of(Geo.unionAll(loops.map { it.geometry }))
}

/** A growable, ascending int list with removal by value. */
private class IntList {
    private var a = IntArray(4)
    var size = 0
        private set

    operator fun get(k: Int): Int = a[k]

    fun clear() {
        size = 0
    }

    fun toIntArray(): IntArray = a.copyOf(size)

    fun truncate(newSize: Int) {
        size = newSize
    }

    /** Inserts [v] keeping the list ascending (no-op when present). */
    fun insert(v: Int) {
        val k = a.binarySearch(v, 0, size)
        if (k >= 0) return
        val p = -k - 1
        if (size == a.size) a = a.copyOf(size * 2)
        System.arraycopy(a, p, a, p + 1, size - p)
        a[p] = v
        size++
    }

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(size * 2)
        a[size++] = v
    }

    fun remove(v: Int) {
        val k = a.binarySearch(v, 0, size)
        if (k < 0) return
        System.arraycopy(a, k + 1, a, k, size - k - 1)
        size--
    }
}
