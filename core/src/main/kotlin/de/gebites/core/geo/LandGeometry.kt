package de.gebites.core.geo

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon

/**
 * Land as the server sends it (`LandDto.polygons` in core's api: polygons of rings of [lon, lat], rounded to 6
 * decimals) as geometry. Unlike a claim's coordinates ([GeoCodec.fromCoords]) it may be all the land of a player, so
 * nothing limits its size.
 */
object LandGeometry {
    /** [polygons] as a valid MultiPolygon on the grid: rounding can make a ring touch itself. Broken rings go. */
    fun of(polygons: List<List<List<List<Double>>>>): MultiPolygon {
        val shapes =
            polygons.mapNotNull { rings ->
                val shell = rings.firstOrNull()?.let(::ringOf) ?: return@mapNotNull null
                Geo.FACTORY.createPolygon(shell, rings.drop(1).mapNotNull(::ringOf).toTypedArray())
            }
        return if (shapes.isEmpty()) Geo.EMPTY else Geo.clean(Geo.FACTORY.createMultiPolygon(shapes.toTypedArray()))
    }

    private fun ringOf(points: List<List<Double>>) =
        points
            .takeIf { it.size >= MIN_RING && it.first() == it.last() }
            ?.map { (lon, lat) -> Coordinate(lon, lat) }
            ?.let { Geo.FACTORY.createLinearRing(it.toTypedArray()) }

    /** A triangle, closed. */
    private const val MIN_RING = 4
}
