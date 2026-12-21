package de.gebites.core.territory

import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The land the map stamps in (Look > Motion): the claims after the last one it showed, as they survive. */
class FreshLandTest {
    private val start = 1_800_000_000_000L

    @Test
    fun onlyClaimsAfterTheMarkOldestFirst() {
        val t = Territory()
        t.apply(1, "a", land(100.0), atMs = start)
        t.apply(2, "b", land(100.0, 200.0), atMs = start)
        t.apply(3, "a", land(100.0, 400.0), atMs = start)
        val fresh = freshLandOf(t, afterSeq = 1, atMs = start)
        assertEquals(listOf(2L, 3L), fresh.map { it.seq })
        assertEquals(listOf("b", "a"), fresh.map { it.owners.key })
        assertEquals(10_000.0, fresh[0].areaM2, 50.0)
        assertEquals(100, fresh[0].agingPercent)
        assertEquals(3L, newestPieceSeq(t))
    }

    @Test
    fun theLandAsItSurvivesNotAsClaimed() {
        val t = Territory()
        t.apply(1, "a", land(100.0), atMs = start)
        // Half of a's fresh land is taken right after
        t.apply(2, "b", land(100.0, 50.0), atMs = start)
        val fresh = freshLandOf(t, afterSeq = 0, atMs = start)
        assertEquals(listOf(1L, 2L), fresh.map { it.seq })
        assertEquals(5_000.0, fresh[0].areaM2, 50.0)
    }

    @Test
    fun aClaimTakenWhollyOrAStripIsLeftOut() {
        val t = Territory()
        t.apply(1, "a", land(100.0), atMs = start)
        t.apply(2, "b", land(120.0, -10.0, -10.0), atMs = start)
        // A strip of 10 m x 10 m: under 0.1 ha
        t.apply(3, "c", land(10.0, 500.0), atMs = start)
        assertEquals(listOf(2L), freshLandOf(t, afterSeq = 0, atMs = start).map { it.seq })
    }

    @Test
    fun theNewestUpToTheLimitAndTheirAge() {
        val t = Territory()
        val n = MAX_STAMPS + 3L
        for (seq in 1L..n) t.apply(seq, "a", land(50.0, seq * 100.0), atMs = start)
        val at = start + Aging.STEP_MINUTES * MS_PER_MINUTE + MS_PER_MINUTE
        val fresh = freshLandOf(t, afterSeq = 0, atMs = at, limit = MAX_STAMPS)
        assertEquals((4L..n).toList(), fresh.map { it.seq })
        assertTrue(fresh.all { it.agingPercent == 75 })
    }

    @Test
    fun noLandNoNewestClaim() {
        assertEquals(-1L, newestPieceSeq(Territory()))
        assertTrue(freshLandOf(Territory(), afterSeq = -1, atMs = start).isEmpty())
    }
}
