package de.gebites.core.geo

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.geom.util.PolygonExtracter
import org.locationtech.jts.operation.buffer.BufferParameters
import org.locationtech.jts.operation.buffer.GridBuffer
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.overlayng.UnaryUnionNG

/** Strips of a runner's or group's own land narrower than twice this go to a claim that leaves them (rule 33). */
const val OWN_STRIP_HALF_WIDTH_M = 15.0

/** Strips of other players' land narrower than twice this go to a claim that leaves them (rule 33). */
const val RIVAL_STRIP_HALF_WIDTH_M = 10.0

/** Only strips within this of a claim move to it: a claim leaves strips at its edge, never farther off. */
const val STRIP_NEAR_M = 30.0

/**
 * How far from a claim's land (on the metric grid) a crumb of other players' land under a square metre still goes to
 * it: the gap snap rounding leaves between them (at a sharp tip of the crumb up to a metre, see [ThinStrips.grow]).
 */
const val CRUMB_GAP_M = 0.1

/**
 * How far from a claim an opening looks to see what is thin within [STRIP_NEAR_M] of it: twice the widest half width
 * further, and a metre to spare.
 */
const val STRIP_REACH_M = STRIP_NEAR_M + 2 * OWN_STRIP_HALF_WIDTH_M + 1.0

/**
 * Thin strips (rule 33): the parts of land narrower than twice a half width r, which an opening removes (shrink by r,
 * grow back by r, clip to the land). Computed in metres around a claim ([Metric]) on a fixed 1 cm grid, the same on
 * every device:
 *
 * - shrinking uses bevel joins; growing uses mitre joins with an unlimited mitre limit, capped by a bevel grown twice
 *   as far (so a sharp corner grows no long spike). No corner calls a trigonometric function, as round joins and
 *   limited mitres do;
 * - buffers go through [GridBuffer]: on the grid, with snap rounding from the start, so `BufferOp`'s fallbacks (one
 *   picks a grid with `Math.log` and `Math.pow`) never run;
 * - overlays use OverlayNG on the same grid.
 *
 * One call is left that is not StrictMath: JTS offsets each segment by a length from `Math.hypot`
 * (`OffsetSegmentGenerator.computeOffsetSegment`, and `Coordinate.distance` in its tests). The JVM's `Math.hypot` is
 * StrictMath's fdlibm; Android's goes to bionic's libm, whose hypot is the same fdlibm algorithm. An ulp apart would
 * still only show where an offset point lies on the very border between two 1 cm cells, as every offset point is
 * rounded to the grid. Golden tests pin the output: `ThinStripsGoldenTest` in core, the same in the app's unit tests
 * and as an instrumented test on a device.
 */
object ThinStrips {
    /** The metric grid: 1 cm. */
    val PRECISION = PrecisionModel(100.0)
    val FACTORY = GeometryFactory(PRECISION)
    private val EMPTY: MultiPolygon = FACTORY.createMultiPolygon()

    /** A mitre limit no corner reaches: growing never takes the limited (trigonometric) mitre path. */
    private const val UNLIMITED_MITRE = 1e9

    /** The least distance [grow] caps a buffer at: below it a bevel buffer can collapse (see [grow]). */
    private const val MIN_CAP_M = 1.0

    /** How much a strip's neighbour is grown to see how long a border they share (see [borderM2]). */
    private const val BORDER_M = 0.5

    /**
     * How much further than it shrank an opening grows back, how much a thin part from before is grown, and how much a
     * strip is grown before it is cut from the land in degrees: so the centimetres by which a shape grown back misses
     * its edges (offsets are rounded to the grid twice) leave no hairline along every edge, the same strip worked out
     * before and after a claim leaves no sliver between the two, and a strip, rounded to the grid in metres, takes the
     * land up to its very edge.
     */
    const val SLACK_M = 0.1

    /**
     * The parts of [land] (in metres) narrower than twice [halfWidthM]: [land] minus its opening (grown back by
     * [SLACK_M] more, which leaves the width that counts as it is). Null when a buffer or overlay fails (it never has;
     * the same input fails the same everywhere).
     */
    fun thin(
        land: MultiPolygon,
        halfWidthM: Double,
    ): MultiPolygon? {
        if (land.isEmpty) return EMPTY
        return try {
            val core = buffer(land, -halfWidthM, BufferParameters.JOIN_BEVEL)
            if (core.isEmpty) return land
            val back =
                intersection(
                    buffer(core, halfWidthM + SLACK_M, BufferParameters.JOIN_MITRE),
                    buffer(core, 2 * halfWidthM, BufferParameters.JOIN_BEVEL),
                )
            difference(land, back)
        } catch (e: RuntimeException) {
            null
        }
    }

    /**
     * [land] (in metres) with the gaps narrower than twice [halfWidthM] filled: its closing, grown by [halfWidthM] (as
     * [grow] does) and shrunk back by as much with bevel joins (as [thin] shrinks; a tapering gap fills up to where it
     * reaches the width, and a concave corner fills a small triangle), joined with [land] itself. Null when a buffer
     * or overlay fails (the same input fails the same everywhere).
     */
    fun closed(
        land: MultiPolygon,
        halfWidthM: Double,
    ): MultiPolygon? {
        if (land.isEmpty) return EMPTY
        return try {
            val shrunk = buffer(grow(land, halfWidthM), -halfWidthM, BufferParameters.JOIN_BEVEL)
            unionAll(listOf(land, shrunk))
        } catch (e: RuntimeException) {
            null
        }
    }

    /**
     * Whether [land] (in metres) is narrower than twice [halfWidthM] everywhere: nothing is left of it shrunk by
     * [halfWidthM]. Null when the buffer fails.
     */
    fun narrow(
        land: MultiPolygon,
        halfWidthM: Double,
    ): Boolean? =
        try {
            land.isEmpty || buffer(land, -halfWidthM, BufferParameters.JOIN_BEVEL).isEmpty
        } catch (e: RuntimeException) {
            null
        }

    /**
     * What a claim made thin: the parts of [after] narrower than twice [halfWidthM] that were not in [before] (all in
     * metres), within [near], grown by [SLACK_M] (cut it from the land). Both are cut to [reach] first, which must hold
     * all within twice the half width (and a bit) of [near]: an opening looks no further, so the result is the same as
     * for the whole land, and land far from the claim costs nothing. [before] is only asked for when something is thin
     * now. Empty when the openings of either fail: then nothing moves.
     */
    fun created(
        before: () -> MultiPolygon,
        after: MultiPolygon,
        halfWidthM: Double,
        near: MultiPolygon,
        reach: Envelope,
    ): MultiPolygon {
        if (after.isEmpty || near.isEmpty) return EMPTY
        val now = thin(clip(after, reach), halfWidthM) ?: return EMPTY
        if (now.isEmpty) return EMPTY
        val kept = intersection(now, near)
        if (kept.isEmpty) return EMPTY
        val was =
            try {
                thin(clip(before(), reach), halfWidthM)
            } catch (e: RuntimeException) {
                null
            } ?: return EMPTY
        val made = if (was.isEmpty) kept else difference(kept, grow(was, SLACK_M))
        return if (made.isEmpty) EMPTY else grow(made, SLACK_M)
    }

    /**
     * [g] (in metres) grown by [distanceM]: with mitre corners, capped by a bevel twice as far but at least
     * [MIN_CAP_M], so a sharp corner grows no long spike (for a small [distanceM] a spike may reach [MIN_CAP_M]). Why
     * the minimum: JTS drops the offset curve of a ring of fewer than 9 points when all of it lies within 0.99 of the
     * distance of the ring, and rounding to the 1 cm grid puts it there for distances under about 0.7 m, so a bevel
     * buffer by a few centimetres can come out empty. The mitre buffer's corners lie further out and stay; but for
     * such a distance a small hole of [g] may close in it, and is then only kept open by the cap (shrunk by
     * [MIN_CAP_M], not by [distanceM]): callers cut the result by the land around it. Should the cap ever fail to hold
     * [g], the mitre buffer alone. Along a ragged edge (turns of nearly 180°) the bevel's chords can cut into [g] and
     * the land near it; [g] itself is always kept, the land near such a turn may grow less.
     */
    fun grow(
        g: MultiPolygon,
        distanceM: Double,
    ): MultiPolygon {
        if (g.isEmpty) return EMPTY
        val mitre = buffer(g, distanceM, BufferParameters.JOIN_MITRE)
        val cap = buffer(g, maxOf(2 * distanceM, MIN_CAP_M), BufferParameters.JOIN_BEVEL)
        if (cap.isEmpty || cap.area < g.area) return mitre
        // Along a ragged edge a bevel's chords can cut into [g] itself: what grows never loses any of it
        val grown = intersection(mitre, cap)
        val lost = difference(g, grown)
        return if (lost.isEmpty) grown else unionAll(listOf(grown, g))
    }

    /**
     * Whether all of [p]'s outer ring lies within [distanceM] of [land] (in the same units, on any grid): inside it or
     * that near one of its edges, judged at its corners and at points along each edge no more than half [distanceM]
     * apart. Plain arithmetic on squared distances (and a correctly rounded square root), so the same on every device,
     * and no buffer whose corners could cut it short.
     */
    fun within(
        p: Polygon,
        land: MultiPolygon,
        distanceM: Double,
    ): Boolean {
        if (land.isEmpty) return false
        val d2 = distanceM * distanceM
        val box = Envelope(land.envelopeInternal).apply { expandBy(distanceM) }
        val rings = ArrayList<Array<org.locationtech.jts.geom.Coordinate>>()
        for (n in 0 until land.numGeometries) {
            val q = land.getGeometryN(n) as Polygon
            rings += q.exteriorRing.coordinates
            for (h in 0 until q.numInteriorRing) rings += q.getInteriorRingN(h).coordinates
        }
        val located =
            org.locationtech.jts.algorithm.locate
                .IndexedPointInAreaLocator(land)
        val ring = p.exteriorRing.coordinates
        val points = ArrayList<org.locationtech.jts.geom.Coordinate>()
        for (i in 0 until ring.size - 1) {
            val a = ring[i]
            val b = ring[i + 1]
            val len = Math.sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y))
            val steps = maxOf(1, Math.ceil(len / (distanceM / 2)).toInt())
            for (k in 0 until steps) {
                val t = k.toDouble() / steps
                points +=
                    org.locationtech.jts.geom
                        .Coordinate(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
        }
        for (c in points) {
            if (!box.covers(c)) return false
            if (located.locate(c) != org.locationtech.jts.geom.Location.EXTERIOR) continue
            var near = false
            for (ring in rings) {
                for (i in 0 until ring.size - 1) {
                    if (squaredDistance(c, ring[i], ring[i + 1]) <= d2) {
                        near = true
                        break
                    }
                }
                if (near) break
            }
            if (!near) return false
        }
        return true
    }

    /** The squared distance from [c] to the segment from [a] to [b]. */
    private fun squaredDistance(
        c: org.locationtech.jts.geom.Coordinate,
        a: org.locationtech.jts.geom.Coordinate,
        b: org.locationtech.jts.geom.Coordinate,
    ): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        var t = if (len2 == 0.0) 0.0 else ((c.x - a.x) * dx + (c.y - a.y) * dy) / len2
        if (t < 0.0) {
            t = 0.0
        } else if (t > 1.0) {
            t = 1.0
        }
        val ex = a.x + t * dx - c.x
        val ey = a.y + t * dy - c.y
        return ex * ex + ey * ey
    }

    /** Whether [a] and [b] (in metres) share any area on the grid. */
    fun meets(
        a: MultiPolygon,
        b: MultiPolygon,
    ): Boolean {
        if (a.isEmpty || b.isEmpty || !a.envelopeInternal.intersects(b.envelopeInternal)) return false
        return !intersection(a, b).isEmpty
    }

    /** How much of [part] lies within [BORDER_M] of [strip] (both in metres): a measure of their common border. */
    fun borderM2(
        strip: MultiPolygon,
        part: MultiPolygon,
    ): Double {
        if (part.isEmpty || strip.isEmpty) return 0.0
        val grown = grow(strip, BORDER_M)
        if (!grown.envelopeInternal.intersects(part.envelopeInternal)) return 0.0
        return intersection(grown, part).area
    }

    /** The polygons of [g] (in metres) within [box]; those whose box misses it are left out before the overlay. */
    fun clip(
        g: MultiPolygon,
        box: Envelope,
    ): MultiPolygon {
        if (g.isEmpty || box.covers(g.envelopeInternal)) return g
        val inside = ArrayList<Polygon>()
        for (n in 0 until g.numGeometries) {
            val p = g.getGeometryN(n) as Polygon
            if (p.envelopeInternal.intersects(box)) inside += p
        }
        if (inside.isEmpty()) return EMPTY
        return intersection(FACTORY.createMultiPolygon(inside.toTypedArray()), FACTORY.toGeometry(box))
    }

    fun intersection(
        a: Geometry,
        b: Geometry,
    ): MultiPolygon = polygonal(OverlayNG.overlay(a, b, OverlayNG.INTERSECTION, PRECISION))

    fun difference(
        a: Geometry,
        b: Geometry,
    ): MultiPolygon = polygonal(OverlayNG.overlay(a, b, OverlayNG.DIFFERENCE, PRECISION))

    /** The union of [gs] (in metres) on the grid. */
    fun unionAll(gs: List<MultiPolygon>): MultiPolygon {
        val parts = gs.filter { !it.isEmpty }
        if (parts.isEmpty()) return EMPTY
        return polygonal(UnaryUnionNG.union(FACTORY.buildGeometry(parts), PRECISION))
    }

    private fun buffer(
        g: MultiPolygon,
        distanceM: Double,
        join: Int,
    ): MultiPolygon {
        val params =
            BufferParameters(
                BufferParameters.DEFAULT_QUADRANT_SEGMENTS,
                BufferParameters.CAP_ROUND,
                join,
                UNLIMITED_MITRE,
            )
        return polygonal(GridBuffer.buffer(g, distanceM, params, PRECISION))
    }

    private fun polygonal(g: Geometry): MultiPolygon {
        if (g is MultiPolygon && g.factory == FACTORY) return g
        @Suppress("UNCHECKED_CAST")
        val polygons = PolygonExtracter.getPolygons(g) as List<Polygon>
        return FACTORY.createMultiPolygon(polygons.filter { !it.isEmpty }.toTypedArray())
    }
}

/**
 * Metres around a claim: [LocalProjection] at the centre of [envelope] (in degrees), to [ThinStrips.FACTORY] and back
 * to [Geo.FACTORY]. Back in degrees a geometry is off the grid until an overlay of [Geo] puts it on.
 */
class Metric(
    envelope: Envelope,
) {
    private val projection = envelope.centre().let { LocalProjection(it.y, it.x) }

    fun toMetres(g: MultiPolygon): MultiPolygon =
        map(g, ThinStrips.FACTORY) { Coordinate(projection.x(it.x), projection.y(it.y)) }

    /** The polygons of [g] whose box meets [within] (in degrees) in metres, the others left out. */
    fun toMetres(
        g: MultiPolygon,
        within: Envelope,
    ): MultiPolygon {
        if (within.covers(g.envelopeInternal)) return toMetres(g)
        val kept =
            (0 until g.numGeometries)
                .map {
                    g.getGeometryN(it) as Polygon
                }.filter { it.envelopeInternal.intersects(within) }
        return toMetres(Geo.FACTORY.createMultiPolygon(kept.toTypedArray()))
    }

    /** [e] (in metres) in degrees: the projection keeps boxes boxes. */
    fun toDegrees(e: Envelope): Envelope =
        Envelope(projection.lon(e.minX), projection.lon(e.maxX), projection.lat(e.minY), projection.lat(e.maxY))

    fun toDegrees(g: MultiPolygon): MultiPolygon =
        map(g, Geo.FACTORY) {
            Coordinate(projection.lon(it.x), projection.lat(it.y))
        }

    private fun map(
        g: MultiPolygon,
        factory: GeometryFactory,
        f: (Coordinate) -> Coordinate,
    ): MultiPolygon {
        fun ring(r: LinearRing): LinearRing = factory.createLinearRing(r.coordinates.map(f).toTypedArray())
        val polygons =
            Array(g.numGeometries) { n ->
                val p = g.getGeometryN(n) as Polygon
                factory.createPolygon(
                    ring(p.exteriorRing),
                    Array(p.numInteriorRing) { ring(p.getInteriorRingN(it)) },
                )
            }
        return factory.createMultiPolygon(polygons)
    }
}
