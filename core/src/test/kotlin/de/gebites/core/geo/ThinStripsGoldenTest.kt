package de.gebites.core.geo

import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.io.WKTReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Thin strips decide who holds land, so phone and server must work them out to the bit (rule 33). [ThinStrips] uses
 * one function that is not StrictMath (JTS offsets segments with `Math.hypot`): this test pins its output for the
 * fixed shape of [ThinStripsGolden]. The app runs the same check in its unit tests (`ThinStripsGoldenAppTest`) and on
 * a device (`ThinStripsGoldenDeviceTest`). When it fails after a deliberate change: raise `WorldSnapshot.REPLAY`, then
 * put the new digest here and in both of the app's tests.
 */
class ThinStripsGoldenTest {
    @Test
    fun thinStripsOfAFixedShapeAreWhatTheyWere() {
        assertEquals(GOLDEN, ThinStripsGolden.digest())
    }

    @Test
    fun theFixedShapeHasThinPartsAndWideOnesAndTheClaimMakesStrips() {
        val land = ThinStripsGolden.land()
        assertTrue(land.isValid)
        val thin = assertNotNull(ThinStrips.thin(land, OWN_STRIP_HALF_WIDTH_M))
        assertTrue(thin.area > 100.0 && thin.area < land.area - 10_000.0, "${thin.area} of ${land.area}")
        val claim = ThinStripsGolden.claim()
        val after = ThinStrips.difference(land, claim)
        val near = ThinStrips.grow(claim, STRIP_NEAR_M)
        val reach =
            org.locationtech.jts.geom
                .Envelope(claim.envelopeInternal)
                .apply { expandBy(STRIP_REACH_M) }
        val made = ThinStrips.created({ land }, after, OWN_STRIP_HALF_WIDTH_M, near, reach)
        // The strips 8 m wide along two edges, about 190 m and 140 m long
        assertTrue(made.area > 2_000.0 && made.area < 4_000.0, "${made.area}")
    }

    @Test
    fun theClosingFillsTheNarrowNotchButNotTheWideHole() {
        val land = ThinStripsGolden.land()
        val closed = assertNotNull(ThinStrips.closed(land, OWN_STRIP_HALF_WIDTH_M))
        val box = {
            x0: Double,
            x1: Double,
            y0: Double,
            y1: Double,
            ->
            ThinStrips.FACTORY.toGeometry(Envelope(x0, x1, y0, y1))
        }
        // The notch between 100 m and 120 m along the top edge, 20 m wide at its mouth
        val notch = ThinStrips.difference(ThinStrips.intersection(closed, box(100.0, 120.0, 160.0, 199.0)), land)
        assertTrue(notch.area > 300.0, "${notch.area}")
        // The hole, about 40 m across, stays open but for small triangles in its corners
        assertTrue(ThinStrips.intersection(closed, box(62.0, 78.0, 62.0, 78.0)).isEmpty)
        // Nothing of the land is lost
        assertTrue(ThinStrips.difference(land, closed).isEmpty)
    }

    @Test
    fun aSlantedStreetGrowsByAFewCentimetres() {
        val street = WKTReader(ThinStrips.FACTORY).read(ThinStripsGolden.SLANTED_WKT) as MultiPolygon
        val grown = ThinStrips.grow(street, ThinStrips.SLACK_M)
        assertTrue(grown.area > street.area, "${grown.area} of ${street.area}")
        assertTrue(ThinStrips.difference(street, grown).isEmpty)
    }

    @Test
    fun oneCrumbLiesWithinTheGapAndTheThinPartsAreNarrow() {
        assertEquals(listOf(true, false), ThinStripsGolden.crumbsWithinGap())
        val land = ThinStripsGolden.land()
        assertEquals(false, ThinStrips.narrow(land, OWN_STRIP_HALF_WIDTH_M))
        val arm = ThinStrips.intersection(land, ThinStrips.FACTORY.toGeometry(Envelope(163.0, 179.0, -61.0, -5.0)))
        assertEquals(true, ThinStrips.narrow(arm, OWN_STRIP_HALF_WIDTH_M))
    }

    private companion object {
        const val GOLDEN = "d6293e2b039dff48986c085340b61b21cd0feb3a76b6bc47d8d321c56d81f202"
    }
}
