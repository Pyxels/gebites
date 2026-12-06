package de.gebites.core.geo

import org.locationtech.jts.geom.CoordinateSequence
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.Polygon
import kotlin.math.abs

/** Areas in square metres of geometries in degrees. */
object Areas {
    /**
     * The area of the polygons in [g]: per polygon a [LocalProjection] around its envelope centre, the shoelace of
     * the shell minus those of the holes. Lines and points count 0.
     */
    fun m2(g: Geometry): Double {
        var sum = 0.0
        for (n in 0 until g.numGeometries) {
            val part = g.getGeometryN(n)
            sum +=
                when {
                    part is Polygon -> polygon(part)
                    part !== g -> m2(part)
                    else -> 0.0
                }
        }
        return sum
    }

    private fun polygon(p: Polygon): Double {
        if (p.isEmpty) return 0.0
        val centre = p.envelopeInternal.centre()
        val projection = LocalProjection(centre.y, centre.x)
        var area = abs(shoelace(p.exteriorRing.coordinateSequence, projection))
        for (h in 0 until p.numInteriorRing) area -= abs(shoelace(p.getInteriorRingN(h).coordinateSequence, projection))
        return area
    }

    private fun shoelace(
        seq: CoordinateSequence,
        projection: LocalProjection,
    ): Double {
        val n = seq.size()
        if (n < 3) return 0.0
        var sum = 0.0
        var px = projection.x(seq.getX(n - 1))
        var py = projection.y(seq.getY(n - 1))
        for (k in 0 until n) {
            val x = projection.x(seq.getX(k))
            val y = projection.y(seq.getY(k))
            sum += px * y - x * py
            px = x
            py = y
        }
        return sum / 2
    }
}
