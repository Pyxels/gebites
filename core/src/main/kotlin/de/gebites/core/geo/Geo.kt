package de.gebites.core.geo

import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.geom.util.GeometryFixer
import org.locationtech.jts.geom.util.PolygonExtracter
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.overlayng.UnaryUnionNG
import org.locationtech.jts.precision.GeometryPrecisionReducer

/**
 * The one geometry setup of gebites: planar JTS in WGS84 degrees (x = lon, y = lat) on a fixed 1e-7 degree grid
 * (about 1 cm). Overlays use OverlayNG with that precision model, so they snap-round: robust, and the output is on
 * the grid. Results are always reduced to polygons. Never use `jts.awt`, `jts.io.kml` or `jts.io.gml2`: they need
 * java.awt or StAX, which Android lacks. Antimeridian and poles are unsupported.
 */
object Geo {
    val PRECISION = PrecisionModel(1e7)
    val FACTORY = GeometryFactory(PRECISION, 4326)
    val EMPTY: MultiPolygon = FACTORY.createMultiPolygon()

    /** The polygons of [g] as one MultiPolygon; lines and points are dropped. */
    fun polygonal(g: Geometry): MultiPolygon {
        if (g is MultiPolygon && g.factory == FACTORY) return g
        @Suppress("UNCHECKED_CAST")
        val polygons = PolygonExtracter.getPolygons(g) as List<Polygon>
        return FACTORY.createMultiPolygon(polygons.filter { !it.isEmpty }.toTypedArray())
    }

    fun union(
        a: Geometry,
        b: Geometry,
    ): MultiPolygon = polygonal(OverlayNG.overlay(a, b, OverlayNG.UNION, PRECISION))

    fun difference(
        a: Geometry,
        b: Geometry,
    ): MultiPolygon = polygonal(OverlayNG.overlay(a, b, OverlayNG.DIFFERENCE, PRECISION))

    fun intersection(
        a: Geometry,
        b: Geometry,
    ): MultiPolygon = polygonal(OverlayNG.overlay(a, b, OverlayNG.INTERSECTION, PRECISION))

    fun unionAll(gs: List<Geometry>): MultiPolygon {
        val parts = gs.filter { !it.isEmpty }
        if (parts.isEmpty()) return EMPTY
        return polygonal(UnaryUnionNG.union(FACTORY.buildGeometry(parts), PRECISION))
    }

    /**
     * For new or untrusted input: fixed when invalid (all lobes of a self-crossing ring kept), then put on the grid
     * when it is not. Valid input on the grid stays as it is, so coordinates round-trip exactly.
     */
    fun clean(g: Geometry): MultiPolygon {
        if (g.isEmpty) return EMPTY
        var h = if (g.isValid) g else GeometryFixer.fix(g)
        if (h.isEmpty) return EMPTY
        if (!onGrid(h)) h = GeometryPrecisionReducer.reduce(h, PRECISION)
        return polygonal(h)
    }

    private fun onGrid(g: Geometry): Boolean =
        g.coordinates.all { PRECISION.makePrecise(it.x) == it.x && PRECISION.makePrecise(it.y) == it.y }
}
