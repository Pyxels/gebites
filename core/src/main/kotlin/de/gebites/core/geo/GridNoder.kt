package de.gebites.core.geo

import org.locationtech.jts.algorithm.Distance
import org.locationtech.jts.algorithm.RobustLineIntersector
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.CoordinateList
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.geom.Quadrant
import org.locationtech.jts.noding.NodedSegmentString
import org.locationtech.jts.noding.Noder
import org.locationtech.jts.noding.snapround.HotPixel
import org.locationtech.jts.noding.snapround.SnapRoundingNoder

/** The nearness [SnapRoundingNoder] takes a vertex to lie on a segment at: this part of a grid cell. */
private const val NEARNESS_FACTOR = 100

/**
 * JTS's [SnapRoundingNoder] on the fixed grid [pm], made fast: the same steps with the same arithmetic, so the result
 * is the same to the last bit (phones and server replay alike, whichever of the two noders they run;
 * `GridNoderTest` compares them). Replaying claims spends most of its time here. What differs is only how much is
 * looked at:
 *
 * - the segments near each other are found by a sweep over plain arrays instead of an R-tree of monotone chains;
 * - a vertex outside a segment's box by more than the nearness is not near it, which needs no distance (JTS works out
 *   up to twelve `Math.hypot` per pair);
 * - the hot pixels lie in a hash table and a uniform grid instead of a k-d tree. Their order does not matter: each is
 *   tested against a segment on its own, and a segment keeps its nodes sorted.
 *
 * For one use, as every JTS noder.
 */
internal class GridNoder(
    private val pm: PrecisionModel,
) : Noder {
    private var snapped: List<NodedSegmentString> = emptyList()

    override fun getNodedSubstrings(): Collection<*> = NodedSegmentString.getNodedSubstrings(snapped)

    override fun computeNodes(segStrings: Collection<*>) {
        @Suppress("UNCHECKED_CAST")
        val input = segStrings as Collection<NodedSegmentString>
        val nearness = 1.0 / pm.scale / NEARNESS_FACTOR
        val crossings = Crossings(nearness)
        crossings.find(input)
        val pixels = HotPixels(pm, input.sumOf { it.size() } + crossings.points.size)
        for (p in crossings.points) pixels.add(p).setToNode()
        for (s in input) for (p in s.coordinates) pixels.add(p)
        pixels.index()
        snapped = input.mapNotNull { snapSegments(it, pixels) }
        for (s in snapped) {
            val pts = s.coordinates
            for (i in 1 until pts.size - 1) if (pixels.at(pts[i])?.isNode == true) s.addIntersection(pts[i], i)
        }
    }

    private fun round(p: Coordinate): Coordinate = p.copy().also(pm::makePrecise)

    /** [s] on the grid with a node at each hot pixel its segments pass; null when all of it falls on one point. */
    private fun snapSegments(
        s: NodedSegmentString,
        pixels: HotPixels,
    ): NodedSegmentString? {
        val pts = s.nodedCoordinates
        val rounded = CoordinateList()
        for (p in pts) rounded.add(round(p), false)
        if (rounded.size <= 1) return null
        val out = NodedSegmentString(rounded.toCoordinateArray(), s.data)
        var at = 0
        for (i in 0 until pts.size - 1) {
            // A segment within one cell has no segment in out
            if (round(pts[i + 1]).equals2D(out.getCoordinate(at))) continue
            pixels.snap(pts[i], pts[i + 1], out, at)
            at++
        }
        return out
    }
}

/**
 * Finds where segments cross and where a vertex lies within [nearness] of a segment, as JTS's MCIndexNoder does with
 * its SnapRoundingIntersectionAdder: the same pairs of segments (none within one monotone chain, which JTS never
 * compares), the one that comes first in the input first, as the rounding of a crossing depends on it. The order of the
 * pairs does not matter. JTS finds them through an R-tree of the chains; here the segments are swept from left to right.
 */
private class Crossings(
    private val nearness: Double,
) {
    val points = ArrayList<Coordinate>()
    private val li = RobustLineIntersector()

    /** More than [nearness], so what rounding does to a difference never matters. */
    private val far = 2 * nearness

    fun find(strings: Collection<NodedSegmentString>) {
        val count = strings.sumOf { maxOf(it.size() - 1, 0) }
        if (count == 0) return
        val owners = arrayOfNulls<NodedSegmentString>(count)
        val indices = IntArray(count)
        val chains = IntArray(count)
        val minX = DoubleArray(count)
        val maxX = DoubleArray(count)
        val minY = DoubleArray(count)
        val maxY = DoubleArray(count)
        var n = 0
        var chain = 0
        var left = Double.POSITIVE_INFINITY
        var right = Double.NEGATIVE_INFINITY
        for (s in strings) {
            val pts = s.coordinates
            // The quadrant of the chain, -1 while it only has segments without length
            var quadrant = -1
            chain++
            for (i in 0 until pts.size - 1) {
                val p = pts[i]
                val q = pts[i + 1]
                if (!p.equals2D(q)) {
                    val now = Quadrant.quadrant(p, q)
                    if (quadrant != -1 && now != quadrant) chain++
                    quadrant = now
                }
                owners[n] = s
                indices[n] = i
                chains[n] = chain
                minX[n] = Math.min(p.x, q.x)
                maxX[n] = Math.max(p.x, q.x)
                minY[n] = Math.min(p.y, q.y)
                maxY[n] = Math.max(p.y, q.y)
                if (minX[n] < left) left = minX[n]
                if (maxX[n] > right) right = maxX[n]
                n++
            }
        }
        // Sorted by where they start, as whole numbers with the segment's own number below: no boxing, no comparator.
        // Rounding down keeps the order, so nothing in reach comes after the first beyond it
        val perStep = if (right > left) STEPS / (right - left) else 0.0

        fun step(x: Double): Long = ((x - left) * perStep).toLong()
        val sorted = LongArray(count) { (step(minX[it]) shl Int.SIZE_BITS) or it.toLong() }
        sorted.sort()
        for (k in 0 until count) {
            val a = sorted[k].toInt()
            val top = maxY[a] + far
            val bottom = minY[a] - far
            val end = maxX[a] + far
            val last = step(end)
            for (m in k + 1 until count) {
                val key = sorted[m]
                if ((key ushr Int.SIZE_BITS) > last) break
                val b = key.toInt()
                if (minY[b] > top || maxY[b] < bottom || minX[b] > end || chains[a] == chains[b]) continue
                val first = if (a < b) a else b
                val second = if (a < b) b else a
                compare(owners[first]!!, indices[first], owners[second]!!, indices[second])
            }
        }
    }

    private fun compare(
        e0: NodedSegmentString,
        i0: Int,
        e1: NodedSegmentString,
        i1: Int,
    ) {
        val p00 = e0.getCoordinate(i0)
        val p01 = e0.getCoordinate(i0 + 1)
        val p10 = e1.getCoordinate(i1)
        val p11 = e1.getCoordinate(i1 + 1)
        li.computeIntersection(p00, p01, p10, p11)
        if (li.hasIntersection() && li.isInteriorIntersection) {
            for (k in 0 until li.intersectionNum) points += li.getIntersection(k)
            e0.addIntersections(li, i0, 0)
            e1.addIntersections(li, i1, 1)
            return
        }
        near(p00, e1, i1, p10, p11)
        near(p01, e1, i1, p10, p11)
        near(p10, e0, i0, p00, p01)
        near(p11, e0, i0, p00, p01)
    }

    /** Adds a node to segment [i] of [edge], from [p0] to [p1], when [p] lies on it but at neither end. */
    private fun near(
        p: Coordinate,
        edge: NodedSegmentString,
        i: Int,
        p0: Coordinate,
        p1: Coordinate,
    ) {
        if (outside(p.x, p0.x, p1.x) || outside(p.y, p0.y, p1.y)) return
        if (at(p, p0) || at(p, p1)) return
        if (Distance.pointToSegment(p, p0, p1) < nearness) {
            points += p
            edge.addIntersection(p, i)
        }
    }

    /** Whether [v] is more than [far] outside the range of [a] and [b]. */
    private fun outside(
        v: Double,
        a: Double,
        b: Double,
    ) = v < (if (a < b) a else b) - far || v > (if (a > b) a else b) + far

    private fun at(
        p: Coordinate,
        q: Coordinate,
    ): Boolean = Math.abs(p.x - q.x) <= far && Math.abs(p.y - q.y) <= far && p.distance(q) < nearness

    private companion object {
        /** How many steps the sweep sorts by: what fits above an Int in a Long, without its sign. */
        const val STEPS = 1e9
    }
}

/** The hot pixels of a noding on the grid [pm], at most [capacity]: added first ([add]), then found once [index]ed. */
private class HotPixels(
    private val pm: PrecisionModel,
    capacity: Int,
) {
    private val scale = pm.scale
    private val pixels = arrayOfNulls<HotPixel>(capacity)
    private var size = 0

    /** By cell, open addressing: the number of the pixel and one, 0 for none. */
    private val table = IntArray(Integer.highestOneBit(maxOf(capacity, 4)) * 4)

    private var minX = Double.POSITIVE_INFINITY
    private var minY = Double.POSITIVE_INFINITY
    private var maxX = Double.NEGATIVE_INFINITY
    private var maxY = Double.NEGATIVE_INFINITY

    // The uniform grid: the pixels of bin b are order[starts[b]] until order[starts[b + 1]]
    private var columns = 1
    private var rows = 1
    private var perX = 0.0
    private var perY = 0.0
    private var starts = IntArray(0)
    private var order = emptyArray<HotPixel?>()
    private var centreX = DoubleArray(0)
    private var centreY = DoubleArray(0)

    /** The pixel of [p]; one there already becomes a node, as more than one vertex lies in it. */
    fun add(p: Coordinate): HotPixel {
        val c = p.copy().also(pm::makePrecise)
        val slot = slotOf(c)
        if (table[slot] != 0) return pixels[table[slot] - 1]!!.also { it.setToNode() }
        val pixel = HotPixel(c, scale)
        pixels[size++] = pixel
        table[slot] = size
        if (c.x < minX) minX = c.x
        if (c.x > maxX) maxX = c.x
        if (c.y < minY) minY = c.y
        if (c.y > maxY) maxY = c.y
        return pixel
    }

    /** The pixel whose centre is [c], or null. */
    fun at(c: Coordinate): HotPixel? = table[slotOf(c)].let { if (it == 0) null else pixels[it - 1] }

    /** Where the pixel with centre [c] is in [table], or the free slot it goes to. */
    private fun slotOf(c: Coordinate): Int {
        val mask = table.size - 1
        val h = (Math.round(c.x * scale) * -0x61c8864680b583ebL + Math.round(c.y * scale)) * -0x4b47d0c5a1b2d1abL
        var slot = (h ushr 32).toInt() and mask
        while (table[slot] != 0 && !pixels[table[slot] - 1]!!.coordinate.equals2D(c)) slot = (slot + 1) and mask
        return slot
    }

    /** Sorts the pixels into bins, about two to a bin; no pixel is added after. */
    fun index() {
        if (size == 0) return
        val width = maxX - minX
        val height = maxY - minY
        val side = Math.sqrt(size / 2.0)
        // As many columns to rows as the box is wide to high, within reason
        val aspect = Math.sqrt(((width + 1 / scale) / (height + 1 / scale)).coerceIn(0.01, 100.0))
        columns = (side * aspect).toInt().coerceIn(1, size)
        rows = (side / aspect).toInt().coerceIn(1, size)
        perX = if (width > 0) columns / width else 0.0
        perY = if (height > 0) rows / height else 0.0
        starts = IntArray(columns * rows + 1)
        for (k in 0 until size) starts[binOf(k) + 1]++
        for (b in 1 until starts.size) starts[b] += starts[b - 1]
        val next = starts.copyOf()
        order = arrayOfNulls(size)
        centreX = DoubleArray(size)
        centreY = DoubleArray(size)
        for (k in 0 until size) {
            val n = next[binOf(k)]++
            val pixel = pixels[k]!!
            order[n] = pixel
            centreX[n] = pixel.coordinate.x
            centreY[n] = pixel.coordinate.y
        }
    }

    private fun column(x: Double) = ((x - minX) * perX).toInt().coerceIn(0, columns - 1)

    private fun row(y: Double) = ((y - minY) * perY).toInt().coerceIn(0, rows - 1)

    private fun binOf(k: Int): Int = pixels[k]!!.coordinate.let { row(it.y) * columns + column(it.x) }

    /** Adds a node to segment [i] of [s] for each hot pixel the segment from [p0] to [p1] passes, which become nodes. */
    fun snap(
        p0: Coordinate,
        p1: Coordinate,
        s: NodedSegmentString,
        i: Int,
    ) {
        // A pixel reaches half a cell from its centre: a whole one is on the safe side
        val reach = 1 / scale
        val loX = Math.min(p0.x, p1.x) - reach
        val hiX = Math.max(p0.x, p1.x) + reach
        val loY = Math.min(p0.y, p1.y) - reach
        val hiY = Math.max(p0.y, p1.y) + reach
        val fromColumn = column(loX)
        val toColumn = column(hiX)
        for (r in row(loY)..row(hiY)) {
            for (n in starts[r * columns + fromColumn] until starts[r * columns + toColumn + 1]) {
                if (centreX[n] < loX || centreX[n] > hiX || centreY[n] < loY || centreY[n] > hiY) continue
                val pixel = order[n]!!
                if (!pixel.isNode && (pixel.intersects(p0) || pixel.intersects(p1))) continue
                if (pixel.intersects(p0, p1)) {
                    s.addIntersection(pixel.coordinate, i)
                    pixel.setToNode()
                }
            }
        }
    }
}
