package de.gebites.core.geo

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/** The most positions a claim may have in all (a 10k point run gives far fewer). */
const val MAX_CLAIM_POSITIONS = 200_000

/** The most polygons and the most rings per polygon a claim may have. */
const val MAX_CLAIM_POLYGONS = 10_000
const val MAX_POLYGON_RINGS = 10_000

/** GeoJSON MultiPolygon coordinates: polygons, rings (shell first), positions `[lon, lat]`. */
typealias MultiPolygonCoords = List<List<List<List<Double>>>>

/** Conversion between [MultiPolygonCoords] (files and wire) and JTS. The one way in for untrusted geometry. */
object GeoCodec {
    /** Closed rings as in GeoJSON; orientation as JTS has it. */
    fun toCoords(g: MultiPolygon): MultiPolygonCoords =
        (0 until g.numGeometries).map { n ->
            val p = g.getGeometryN(n) as Polygon
            buildList {
                add(ring(p.exteriorRing))
                for (h in 0 until p.numInteriorRing) add(ring(p.getInteriorRingN(h)))
            }
        }

    private fun ring(r: LinearRing): List<List<Double>> = r.coordinates.map { listOf(it.x, it.y) }

    /**
     * Untrusted coordinates to a valid MultiPolygon on the grid. Unclosed rings are closed; rings with fewer than 4
     * positions, or with a position that is not finite or outside lon -180..180 / lat -90..90, are skipped (a polygon
     * without its shell is skipped whole). Throws [IllegalArgumentException] above the size limits
     * ([MAX_CLAIM_POSITIONS], [MAX_CLAIM_POLYGONS], [MAX_POLYGON_RINGS]).
     */
    fun fromCoords(c: MultiPolygonCoords): MultiPolygon {
        require(c.size <= MAX_CLAIM_POLYGONS) { "claim has ${c.size} polygons" }
        require(c.all { it.size <= MAX_POLYGON_RINGS }) { "claim has a polygon with too many rings" }
        val positions = c.sumOf { rings -> rings.sumOf { it.size.toLong() } }
        require(positions <= MAX_CLAIM_POSITIONS) { "claim has $positions positions" }
        val polygons =
            c.mapNotNull { rings ->
                val shell = rings.firstOrNull()?.let(::linearRing) ?: return@mapNotNull null
                val holes = rings.drop(1).mapNotNull(::linearRing)
                Geo.FACTORY.createPolygon(shell, holes.toTypedArray())
            }
        if (polygons.isEmpty()) return Geo.EMPTY
        return Geo.clean(Geo.FACTORY.createMultiPolygon(polygons.toTypedArray()))
    }

    private fun linearRing(positions: List<List<Double>>): LinearRing? {
        val coords = ArrayList<Coordinate>(positions.size + 1)
        for (pos in positions) {
            if (pos.size < 2 || !validLon(pos[0]) || !validLat(pos[1])) return null
            coords += Coordinate(pos[0], pos[1]).also(Geo.PRECISION::makePrecise)
        }
        if (coords.isNotEmpty() && !coords.first().equals2D(coords.last())) coords += Coordinate(coords.first())
        if (coords.size < 4) return null
        return Geo.FACTORY.createLinearRing(coords.toTypedArray())
    }

    private fun validLon(v: Double) = v.isFinite() && v in -180.0..180.0

    private fun validLat(v: Double) = v.isFinite() && v in -90.0..90.0
}
