package de.gebites.core.geo

import org.locationtech.jts.geom.Coordinate
import kotlin.test.Test
import kotlin.test.assertEquals

/** A square of [sideM] metres with its south west corner at ([lat], [lon]), as a JTS polygon in degrees. */
fun squareM(
    lat: Double,
    lon: Double,
    sideM: Double,
    offsetXM: Double = 0.0,
    offsetYM: Double = 0.0,
) = Geo.FACTORY.createPolygon(
    ringM(lat, lon, listOf(0.0 to 0.0, sideM to 0.0, sideM to sideM, 0.0 to sideM), offsetXM, offsetYM),
)

fun ringM(
    lat: Double,
    lon: Double,
    corners: List<Pair<Double, Double>>,
    offsetXM: Double = 0.0,
    offsetYM: Double = 0.0,
): Array<Coordinate> {
    val p = LocalProjection(lat, lon)
    val coords =
        (corners + corners.first()).map { (x, y) ->
            Coordinate(
                p.lon(x + offsetXM),
                p.lat(y + offsetYM),
            )
        }
    return coords.toTypedArray()
}

class AreasTest {
    @Test
    fun squareAtSeveralLatitudes() {
        for (lat in listOf(0.0, 52.0, 70.0)) {
            assertEquals(10_000.0, Areas.m2(squareM(lat, 8.0, 100.0)), 50.0, "lat $lat")
        }
    }

    @Test
    fun holeIsSubtractedAndPartsSum() {
        val outer = squareM(50.0, 8.0, 100.0)
        val hole = squareM(50.0, 8.0, 50.0, 25.0, 25.0)
        val withHole = Geo.FACTORY.createPolygon(outer.exteriorRing, arrayOf(hole.exteriorRing))
        assertEquals(Areas.m2(outer) - Areas.m2(hole), Areas.m2(withHole), 1e-6)
        assertEquals(7_500.0, Areas.m2(withHole), 40.0)
        val far = squareM(50.0, 8.0, 100.0, 1_000.0)
        val multi = Geo.FACTORY.createMultiPolygon(arrayOf(outer, far))
        assertEquals(Areas.m2(outer) + Areas.m2(far), Areas.m2(multi), 1e-6)
    }
}
