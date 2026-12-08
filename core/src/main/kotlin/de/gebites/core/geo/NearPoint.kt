package de.gebites.core.geo

import org.locationtech.jts.algorithm.locate.SimplePointInAreaLocator
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.CoordinateSequence
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.Location
import org.locationtech.jts.geom.Polygon
import kotlin.math.sqrt

/**
 * Distances in metres from the point ([lon], [lat]) to land in degrees, up to [radiusM]: in a [LocalProjection]
 * around the point, so a degree of longitude counts cos(lat) of one of latitude. Plain arithmetic, a correctly rounded
 * square root and JTS's exact point in polygon test, so phones and the server get bit-identical results. Good at
 * running scale. Only segments near the point are measured; a polygon is tested for covering the point only when its
 * envelope does.
 */
class NearPoint(
    val lon: Double,
    val lat: Double,
    val radiusM: Double,
) {
    private val projection = LocalProjection(lat, lon)
    private val coordinate = Coordinate(lon, lat)
    private val radiusMm = Math.floor(radiusM * MM_PER_M).toLong()

    /** A box in degrees that holds every point within [radiusM] (with a little room for rounding). */
    val envelope: Envelope =
        (radiusM * (1 + BOX_ROOM)).let { r ->
            Envelope(projection.lon(-r), projection.lon(r), projection.lat(-r), projection.lat(r))
        }

    /**
     * The distance in metres from the point to the polygons of [land]: 0 when it covers the point (its border
     * included), null when more than [radiusM] away (or no polygons).
     */
    fun distanceM(land: Geometry): Double? = rawDistanceM(land).takeIf { it <= radiusM }

    /**
     * [distanceM] in whole millimetres, rounded down, so that lands the same millimetre away are equally near; null
     * when that is more than [radiusM] (in whole millimetres) away.
     */
    fun distanceMm(land: Geometry): Long? {
        val m = rawDistanceM(land)
        if (m.isInfinite()) return null
        return Math.floor(m * MM_PER_M).toLong().takeIf { it <= radiusMm }
    }

    /** The distance in metres to [land], infinite when no segment of it lies in [envelope] and it does not cover. */
    private fun rawDistanceM(land: Geometry): Double {
        if (!land.envelopeInternal.intersects(envelope)) return Double.POSITIVE_INFINITY
        var best = Double.POSITIVE_INFINITY
        for (n in 0 until land.numGeometries) {
            val p = land.getGeometryN(n) as? Polygon ?: continue
            if (p.isEmpty || !p.envelopeInternal.intersects(envelope)) continue
            if (p.envelopeInternal.covers(coordinate) &&
                SimplePointInAreaLocator.locate(coordinate, p) != Location.EXTERIOR
            ) {
                return 0.0
            }
            best = minOf(best, ringDistance(p.exteriorRing.coordinateSequence))
            for (h in 0 until p.numInteriorRing) {
                val hole = p.getInteriorRingN(h)
                if (!hole.envelopeInternal.intersects(envelope)) continue
                best = minOf(best, ringDistance(hole.coordinateSequence))
            }
        }
        return best
    }

    /** The least distance in metres from the point to the segments of [seq] that meet [envelope]. */
    private fun ringDistance(seq: CoordinateSequence): Double {
        var best = Double.POSITIVE_INFINITY
        val minX = envelope.minX
        val maxX = envelope.maxX
        val minY = envelope.minY
        val maxY = envelope.maxY
        var lon1 = seq.getX(0)
        var lat1 = seq.getY(0)
        for (k in 1 until seq.size()) {
            val lon2 = seq.getX(k)
            val lat2 = seq.getY(k)
            val away =
                (lon1 < minX && lon2 < minX) || (lon1 > maxX && lon2 > maxX) ||
                    (lat1 < minY && lat2 < minY) || (lat1 > maxY && lat2 > maxY)
            if (!away) {
                val d = segmentDistance(projection.x(lon1), projection.y(lat1), projection.x(lon2), projection.y(lat2))
                best = minOf(best, d)
            }
            lon1 = lon2
            lat1 = lat2
        }
        return best
    }

    private companion object {
        /** Extra room of the [envelope], as a share of the radius. */
        const val BOX_ROOM = 0.001

        const val MM_PER_M = 1000.0

        /** The distance from the origin to the segment from ([x1], [y1]) to ([x2], [y2]). */
        fun segmentDistance(
            x1: Double,
            y1: Double,
            x2: Double,
            y2: Double,
        ): Double {
            val dx = x2 - x1
            val dy = y2 - y1
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(x1 * dx + y1 * dy) / len2).coerceIn(0.0, 1.0)
            val px = x1 + t * dx
            val py = y1 + t * dy
            return sqrt(px * px + py * py)
        }
    }
}
