package de.gebites.core.geo

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimDto
import org.locationtech.jts.geom.Coordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GeoCodecTest {
    private fun onGrid(v: Double) = Geo.PRECISION.makePrecise(v) == v

    @Test
    fun bowTieGivesTwoPolygons() {
        val bowTie =
            Geo.FACTORY.createPolygon(
                ringM(
                    50.0,
                    8.0,
                    listOf(
                        0.0 to 0.0,
                        100.0 to 100.0,
                        100.0 to 0.0,
                        0.0 to 100.0,
                    ),
                ),
            )
        val g = Geo.clean(bowTie)
        assertEquals(2, g.numGeometries)
        assertTrue(g.isValid)
        assertEquals(5_000.0, Areas.m2(g), 50.0)
    }

    @Test
    fun cleanPutsCoordinatesOnTheGrid() {
        val g = Geo.clean(squareM(50.123456789, 8.987654321, 100.0))
        assertTrue(g.coordinates.all { onGrid(it.x) && onGrid(it.y) })
    }

    @Test
    fun coordsRoundTrip() {
        val g =
            Geo.clean(
                Geo.FACTORY.createMultiPolygon(arrayOf(squareM(50.0, 8.0, 100.0), squareM(50.0, 8.0, 50.0, 500.0))),
            )
        val back = GeoCodec.fromCoords(GeoCodec.toCoords(g))
        assertTrue(back.equalsExact(g))
    }

    @Test
    fun claimDtoJsonRoundTrip() {
        val g = Geo.clean(squareM(50.0, 8.0, 100.0))
        val dto = ClaimDto(3, "local", "run-1", 1234, GeoCodec.toCoords(g))
        val json = GebitesJson.encodeToString(ClaimDto.serializer(), dto)
        val back = GebitesJson.decodeFromString(ClaimDto.serializer(), json)
        assertEquals(dto, back)
        assertTrue(GeoCodec.fromCoords(back.coordinates).equalsExact(g))
    }

    /** One polygon with one ring through [positions] (lon, lat). */
    private fun onePolygon(vararg positions: Pair<Double, Double>): MultiPolygonCoords =
        listOf(listOf(positions.map { (lon, lat) -> listOf(lon, lat) }))

    @Test
    fun selfCrossingInputIsFixed() {
        val g = GeoCodec.fromCoords(onePolygon(8.0 to 50.0, 8.001 to 50.001, 8.001 to 50.0, 8.0 to 50.001, 8.0 to 50.0))
        assertTrue(g.isValid)
        assertEquals(2, g.numGeometries)
    }

    @Test
    fun unclosedAndShortRings() {
        val unclosed = GeoCodec.fromCoords(onePolygon(8.0 to 50.0, 8.001 to 50.0, 8.001 to 50.001))
        assertEquals(1, unclosed.numGeometries)
        assertTrue(unclosed.isValid)
        assertTrue(GeoCodec.fromCoords(onePolygon(8.0 to 50.0, 8.001 to 50.0)).isEmpty)
        assertTrue(GeoCodec.fromCoords(onePolygon(8.0 to Double.NaN, 8.001 to 50.0, 8.001 to 50.001)).isEmpty)
        assertTrue(GeoCodec.fromCoords(emptyList()).isEmpty)
    }

    @Test
    fun outOfRangeAndOversizedInput() {
        assertTrue(GeoCodec.fromCoords(onePolygon(1e300 to 50.0, 8.001 to 50.0, 8.001 to 50.001)).isEmpty)
        assertTrue(GeoCodec.fromCoords(onePolygon(8.0 to 91.0, 8.001 to 50.0, 8.001 to 50.001)).isEmpty)
        val huge = List(MAX_CLAIM_POSITIONS + 1) { listOf(8.0 + it * 1e-7, 50.0) }
        assertFailsWith<IllegalArgumentException> { GeoCodec.fromCoords(listOf(listOf(huge))) }
    }

    @Test
    fun touchingPolygonsIntersectEmpty() {
        val a =
            Geo.FACTORY.createPolygon(
                arrayOf(
                    Coordinate(8.0, 50.0),
                    Coordinate(8.001, 50.0),
                    Coordinate(8.001, 50.001),
                    Coordinate(8.0, 50.001),
                    Coordinate(8.0, 50.0),
                ),
            )
        val b =
            Geo.FACTORY.createPolygon(
                arrayOf(
                    Coordinate(8.001, 50.0),
                    Coordinate(8.002, 50.0),
                    Coordinate(8.002, 50.001),
                    Coordinate(8.001, 50.001),
                    Coordinate(8.001, 50.0),
                ),
            )
        val i = Geo.intersection(a, b)
        assertTrue(i.isEmpty)
        assertEquals(2, Geo.union(a, b).let { Areas.m2(it) / Areas.m2(a) }.let { Math.round(it).toInt() })
    }
}
