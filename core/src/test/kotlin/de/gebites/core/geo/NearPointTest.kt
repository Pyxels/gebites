package de.gebites.core.geo

import org.locationtech.jts.geom.Coordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Distances in metres from a point to land in degrees. */
class NearPointTest {
    private fun near(
        lat: Double,
        xM: Double,
        yM: Double,
        radiusM: Double = 25.0,
    ): NearPoint {
        val p = LocalProjection(lat, 8.6)
        return NearPoint(p.lon(xM), p.lat(yM), radiusM)
    }

    @Test
    fun metresAtSeveralLatitudes() {
        // East of the square and north of it: a degree of longitude is shorter the further north
        for (lat in listOf(0.0, 50.1, 70.0)) {
            val land = Geo.clean(squareM(lat, 8.6, 100.0))
            assertEquals(20.0, near(lat, 120.0, 50.0).distanceM(land)!!, 0.01, "east at lat $lat")
            assertEquals(15.0, near(lat, 50.0, 115.0).distanceM(land)!!, 0.01, "north at lat $lat")
            // To a corner: the straight line
            assertEquals(5.0, near(lat, 103.0, 104.0).distanceM(land)!!, 0.01, "corner at lat $lat")
        }
    }

    @Test
    fun landCoveringThePointOrTouchingItIsZero() {
        val land = Geo.clean(squareM(50.1, 8.6, 100.0))
        assertEquals(0.0, near(50.1, 50.0, 50.0).distanceM(land))
        // Exactly on the border
        val corner = land.coordinates[0]
        assertEquals(0.0, NearPoint(corner.x, corner.y, 25.0).distanceM(land))
    }

    @Test
    fun beyondTheRadiusIsNull() {
        val land = Geo.clean(squareM(50.1, 8.6, 100.0))
        assertNull(near(50.1, 126.0, 50.0).distanceM(land))
        assertNull(near(50.1, 500.0, 500.0).distanceM(land))
        assertEquals(26.0, near(50.1, 126.0, 50.0, radiusM = 30.0).distanceM(land)!!, 0.01)
        assertNull(near(50.1, 50.0, 50.0).distanceM(Geo.EMPTY))
    }

    @Test
    fun millimetresAreRoundedDownUpToTheRadius() {
        val land = Geo.clean(squareM(50.1, 8.6, 100.0))
        val east = land.envelopeInternal.maxX
        val kx = LocalProjection(50.1, 0.0).x(1.0)
        val at = { m: Double -> NearPoint(east + m / kx, 50.1, 25.0) }
        assertEquals(12_345L, at(12.3456).distanceMm(land))
        assertEquals(0L, near(50.1, 50.0, 50.0).distanceMm(land))
        assertTrue(at(25.0).distanceMm(land)!! in 24_999L..25_000L)
        assertEquals(25_000L, at(25.0009).distanceMm(land))
        assertNull(at(25.0011).distanceMm(land))
    }

    @Test
    fun aPointInAHoleIsAsFarAsTheHolesBorder() {
        val shell = ringM(50.1, 8.6, listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0))
        val hole = ringM(50.1, 8.6, listOf(50.0 to 50.0, 150.0 to 50.0, 150.0 to 150.0, 50.0 to 150.0))
        val land =
            Geo.clean(
                Geo.FACTORY.createPolygon(
                    Geo.FACTORY.createLinearRing(shell),
                    arrayOf(Geo.FACTORY.createLinearRing(hole)),
                ),
            )
        assertEquals(10.0, near(50.1, 100.0, 60.0).distanceM(land)!!, 0.01)
        assertNull(near(50.1, 100.0, 100.0).distanceM(land))
    }

    @Test
    fun theEnvelopeHoldsEveryPointWithinTheRadius() {
        val n = near(50.1, 0.0, 0.0)
        val p = LocalProjection(50.1, 8.6)
        for (deg in 0 until 360 step 15) {
            val a = Math.toRadians(deg.toDouble())
            val c = Coordinate(p.lon(25.0 * Math.cos(a)), p.lat(25.0 * Math.sin(a)))
            assertTrue(n.envelope.covers(c), "at $deg degrees")
        }
    }
}
