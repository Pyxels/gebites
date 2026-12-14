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

/** Strips of a runner's or group's own land narrower than twice this go to a claim that leaves them (rule 33). */
const val OWN_STRIP_HALF_WIDTH_M = 15.0

/** Strips of other players' land narrower than twice this go to a claim that leaves them (rule 33). */
const val RIVAL_STRIP_HALF_WIDTH_M = 10.0

/** Only strips within this of a claim move to it: a claim leaves strips at its edge, never farther off. */
const val STRIP_NEAR_M = 30.0

/**
 * How far from a claim's land (on the metric grid) a crumb of other players' land under a square metre still goes to
 * it: the gap snap rounding leaves between them.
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
     * [g] (in metres) grown by [distanceM]: with mitre corners, capped by a bevel twice as far, so a sharp corner grows
     * no long spike.
     */
    fun grow(
        g: MultiPolygon,
        distanceM: Double,
    ): MultiPolygon {
        if (g.isEmpty) return EMPTY
        return intersection(
            buffer(g, distanceM, BufferParameters.JOIN_MITRE),
            buffer(g, 2 * distanceM, BufferParameters.JOIN_BEVEL),
        )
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
