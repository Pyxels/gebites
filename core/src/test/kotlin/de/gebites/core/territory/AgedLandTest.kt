package de.gebites.core.territory

import de.gebites.core.geo.Areas
import de.gebites.core.score.MS_PER_MINUTE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The land the map fades to its lighter fill (Look > Motion): what reached another aging step since it showed it. */
class AgedLandTest {
    private val start = 1_800_000_000_000L
    private val day = 1_440 * MS_PER_MINUTE

    /** 100 m of latitude in degrees: the side the two squares below share. */
    private val sideDegrees = 100.0 / 111_320

    @Test
    fun landThatSteppedDownSinceTheMark() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        val aged = agedLandOf(t, sinceMs = start + 29 * day, atMs = start + 31 * day)
        assertEquals(1, aged.size)
        assertEquals("ann", aged[0].owners.key)
        assertEquals(100, aged[0].fromPercent)
        assertEquals(75, aged[0].toPercent)
        assertTrue(aged[0].edge.isEmpty)
        // Nothing stepped down within the step, nor going back
        assertTrue(agedLandOf(t, sinceMs = start + 31 * day, atMs = start + 40 * day).isEmpty())
        assertTrue(agedLandOf(t, sinceMs = start + 31 * day, atMs = start + 29 * day).isEmpty())
    }

    @Test
    fun skippedStepsFadeAtOnce() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        val aged = agedLandOf(t, sinceMs = start + day, atMs = start + 65 * day).single()
        assertEquals(100, aged.fromPercent)
        assertEquals(50, aged.toPercent)
    }

    @Test
    fun theBorderToFresherLandOfTheSameOwnersDrawsIn() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        // Overlapping a little, so both share their border exactly
        t.apply(2, "ann", land(100.0, 95.0), atMs = start + 10 * day)
        val aged = agedLandOf(t, sinceMs = start + 29 * day, atMs = start + 31 * day).single()
        assertEquals(1L, aged.land.numGeometries.toLong())
        assertEquals(1, aged.edge.numGeometries)
        assertEquals(sideDegrees, aged.edge.length, sideDegrees * 0.05)
    }

    @Test
    fun noBorderToOtherOwnersOrToOneThatShowedBefore() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        t.apply(2, "bob", land(100.0, 95.0), atMs = start + 10 * day)
        assertTrue(agedLandOf(t, start + 29 * day, start + 31 * day).single().edge.isEmpty)
        val u = Territory()
        u.apply(1, "ann", land(100.0), atMs = start)
        u.apply(2, "ann", land(100.0, 95.0), atMs = start + 40 * day)
        // 75 % next to fresh land already had its border; at 50 % it keeps it
        val aged = agedLandOf(u, start + 59 * day, start + 61 * day).single()
        assertEquals(75, aged.fromPercent)
        assertTrue(aged.edge.isEmpty)
    }

    @Test
    fun landTheMapDidNotShowYetStaysOutAndAStripAloneFadesByItself() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        // Claimed after the mark: it stamps in
        t.apply(2, "cleo", land(100.0, 500.0), atMs = start + 2 * day)
        // Under 0.1 ha, touching no land of Bob's: the map draws it in its own step
        t.apply(3, "bob", land(10.0, 1_000.0), atMs = start)
        val aged = agedLandOf(t, sinceMs = start + day, atMs = start + 33 * day)
        assertEquals(listOf("ann", "bob"), aged.map { it.owners.key })
    }

    @Test
    fun aStripFadesWithTheLandItDrawsWith() {
        val t = Territory()
        t.apply(1, "ann", land(200.0), atMs = start)
        // 10 m x 10 m next to it, claimed later: drawn in the step of Ann's square, so it fades with it
        t.apply(2, "ann", land(10.0, 200.0), atMs = start + 10 * day)
        val aged = agedLandOf(t, sinceMs = start + 29 * day, atMs = start + 31 * day).single()
        assertEquals(100 to 75, aged.fromPercent to aged.toPercent)
        assertEquals(40_100.0, Areas.m2(aged.land), 200.0)
        assertEquals(1, aged.land.numGeometries)
        // Not fresher land: no border to it
        assertTrue(aged.edge.isEmpty)
        // Once its own claim would step down, it still goes with the square, which did already
        assertTrue(agedLandOf(t, sinceMs = start + 39 * day, atMs = start + 41 * day).isEmpty())
    }

    @Test
    fun nothingSteppedSkipsTheGeometry() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        t.apply(2, "bob", land(100.0, 5_000.0), atMs = start + 10 * day)
        // Within the first step of both: nothing to fade, found from the claim times alone
        assertFalse(anyStepsBetween(t.pieces, start + day, start + 9 * day))
        assertTrue(agedLandOf(t, sinceMs = start + day, atMs = start + 9 * day).isEmpty())
        // Ann's square steps down, Bob's does not: worked out as before
        assertTrue(anyStepsBetween(t.pieces, start + 29 * day, start + 31 * day))
        assertEquals(listOf("ann"), agedLandOf(t, start + 29 * day, start + 31 * day).map { it.owners.key })
        // A strip whose own claim does not step still counts by its host's, which is a piece too
        val u = Territory()
        u.apply(1, "ann", land(200.0), atMs = start)
        u.apply(2, "ann", land(10.0, 200.0), atMs = start + 10 * day)
        assertTrue(anyStepsBetween(u.pieces, start + 29 * day, start + 31 * day))
        assertFalse(anyStepsBetween(emptyList(), start, start + 200 * day))
    }

    @Test
    fun anOldMarkFadesAsOneOfFourStepsBack() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        val at = start + 200 * day
        val back = at - AGED_BACK_MS
        assertEquals(back, agedSinceOf(start, at))
        assertEquals(start + 100 * day, agedSinceOf(start + 100 * day, at))
        // Shown 200 days ago it was fresh; as of 120 days ago at 50 %: it fades from there to the floor
        val aged = agedLandOf(t, sinceMs = start, atMs = at).single()
        assertEquals(50 to 10, aged.fromPercent to aged.toPercent)
        val same = agedLandOf(t, sinceMs = back, atMs = at).single()
        assertEquals(same.fromPercent to same.toPercent, aged.fromPercent to aged.toPercent)
    }

    @Test
    fun onlyLandInTheBounds() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        t.apply(2, "bob", land(100.0, 5_000.0), atMs = start)
        val all = agedLandOf(t, sinceMs = start + 29 * day, atMs = start + 31 * day)
        assertEquals(listOf("ann", "bob"), all.map { it.owners.key })
        val bounds = land(100.0).envelopeInternal
        val inView = agedLandOf(t, sinceMs = start + 29 * day, atMs = start + 31 * day, bounds = bounds)
        assertEquals(listOf("ann"), inView.map { it.owners.key })
    }

    @Test
    fun aBorderOnlyToTheFresherPiecesTheGroupTouches() {
        val t = Territory()
        // Two of Ann's squares far apart that age together, and fresher land next to the first only
        t.apply(1, "ann", land(100.0), atMs = start)
        t.apply(2, "ann", land(100.0, 3_000.0), atMs = start)
        t.apply(3, "ann", land(100.0, 95.0), atMs = start + 10 * day)
        t.apply(4, "ann", land(100.0, 1_500.0), atMs = start + 10 * day)
        val aged = agedLandOf(t, sinceMs = start + 29 * day, atMs = start + 31 * day).single()
        assertEquals(2, aged.land.numGeometries)
        assertEquals(1, aged.edge.numGeometries)
        assertEquals(sideDegrees, aged.edge.length, sideDegrees * 0.05)
    }
}
