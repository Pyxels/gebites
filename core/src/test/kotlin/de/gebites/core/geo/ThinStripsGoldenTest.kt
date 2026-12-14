package de.gebites.core.geo

import org.locationtech.jts.geom.Envelope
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
    fun oneCrumbLiesWithinTheGapAndTheThinPartsAreNarrow() {
        assertEquals(listOf(true, false), ThinStripsGolden.crumbsWithinGap())
        val land = ThinStripsGolden.land()
        assertEquals(false, ThinStrips.narrow(land, OWN_STRIP_HALF_WIDTH_M))
        val arm = ThinStrips.intersection(land, ThinStrips.FACTORY.toGeometry(Envelope(163.0, 179.0, -61.0, -5.0)))
        assertEquals(true, ThinStrips.narrow(arm, OWN_STRIP_HALF_WIDTH_M))
    }

    private companion object {
        const val GOLDEN = "1f1de4851e7c30f39abcb922eae8f4c17de5e0b91d87b7b71d674aa3c5332a7d"
    }
}
