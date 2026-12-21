package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
    fun landTakenChangesHandsAndFreeLandStampsInOneClaim() {
        val t = Territory()
        t.apply(1, "bob", land(100.0), atMs = start)
        val before = t.snapshot()
        // Ann takes 70 m of Bob's 100 m and claims 30 m nobody held
        t.apply(2, "ann", land(100.0, 30.0), atMs = start)
        val fresh = freshLandOf(t, afterSeq = 1, atMs = start, before = before)
        assertEquals(listOf(2L, 2L), fresh.map { it.seq })
        val taken = fresh.single { it.from != null }
        assertEquals("bob", taken.from?.key)
        assertEquals("ann", taken.owners.key)
        assertEquals(7_000.0, taken.areaM2, 70.0)
        assertEquals(100, taken.fromAgingPercent)
        // Bob's badge was in the middle of his land, now Ann's
        assertEquals(listOf("bob"), taken.fromBadges.map { it.owners.key })
        val free = fresh.single { it.from == null }
        assertEquals(3_000.0, free.areaM2, 70.0)
        assertTrue(free.fromBadges.isEmpty())
        // Without the land as shown before, all of it stamps
        assertNull(freshLandOf(t, afterSeq = 1, atMs = start).single().from)
    }

    @Test
    fun landIRunAgainKeepsStamping() {
        val t = Territory()
        t.apply(1, "ann", land(100.0), atMs = start)
        val before = t.snapshot()
        t.apply(2, "ann", land(100.0, 20.0), atMs = start)
        val fresh = freshLandOf(t, afterSeq = 1, atMs = start, before = before)
        assertTrue(fresh.isNotEmpty())
        assertTrue(fresh.all { it.from == null })
    }

    @Test
    fun theOldLookAgesAsTheMapShowsIt() {
        val t = Territory()
        t.apply(1, "bob", land(100.0), atMs = start)
        val before = t.snapshot()
        val later = start + Aging.STEP_MINUTES * MS_PER_MINUTE + MS_PER_MINUTE
        t.apply(2, "ann", land(100.0), atMs = later)
        val taken = freshLandOf(t, afterSeq = 1, atMs = later, before = before).single()
        assertEquals(75, taken.fromAgingPercent)
        assertEquals(100, taken.agingPercent)
    }

    @Test
    fun landBecomingCoOwnedFadesFromItsOwnerToTheGroup() {
        val claims =
            listOf(
                ClaimDto(1, "bob", "run-1", start, GeoCodec.toCoords(land(100.0))),
                ClaimDto(2, "ann", "run-2", start, GeoCodec.toCoords(land(100.0)), jointWith = 1),
            )
        val w = World.replay(claims, checkpoints = CheckpointPolicy())
        val before = assertNotNull(freshBefore(w.history(), w.territory, since = 1))
        val fresh = freshLandOf(w.territory, afterSeq = 1, atMs = start, before = before)
        val shared = fresh.single { it.owners.key == "ann+bob" }
        assertEquals("bob", shared.from?.key)
    }

    @Test
    fun allPartsOfAClaimCountAsOneAgainstTheLimit() {
        val t = Territory()
        t.apply(1, "bob", land(100.0), atMs = start)
        val before = t.snapshot()
        t.apply(2, "cleo", land(50.0, 500.0), atMs = start)
        t.apply(3, "ann", land(100.0, 30.0), atMs = start)
        val fresh = freshLandOf(t, afterSeq = 1, atMs = start, limit = 1, before = before)
        assertEquals(listOf(3L, 3L), fresh.map { it.seq })
    }

    @Test
    fun withoutHistoryReachingTheLandNothingChangesHands() {
        val t = Territory()
        t.apply(1, "bob", land(100.0), atMs = start)
        assertNull(freshBefore(WorldHistory.EMPTY, t, since = 0))
        val claims = listOf(ClaimDto(1, "bob", "run-1", start, GeoCodec.toCoords(land(100.0))))
        val w = World.replay(claims, checkpoints = CheckpointPolicy())
        t.apply(2, "ann", land(100.0, 30.0), atMs = start)
        // The history knows claim 1 only: the land of claim 2 cannot be told apart
        assertNull(freshBefore(w.history(), t, since = 1))
        assertEquals(0, assertNotNull(freshBefore(w.history(), w.territory, since = 0)).pieces.size)
    }

    @Test
    fun withNothingToStampTheLandBeforeIsNotReplayed() {
        val claims =
            listOf(
                ClaimDto(1, "bob", "run-1", start, GeoCodec.toCoords(land(100.0))),
                // A strip of 10 m x 10 m: it stamps in no land
                ClaimDto(2, "ann", "run-2", start, GeoCodec.toCoords(land(10.0, 500.0))),
            )
        val w = World.replay(claims, checkpoints = CheckpointPolicy())
        assertNull(freshBefore(w.history(), w.territory, since = 2))
        assertNull(freshBefore(w.history(), w.territory, since = 1))
        assertNotNull(freshBefore(w.history(), w.territory, since = 0))
    }

    @Test
    fun noLandNoNewestClaim() {
        assertEquals(-1L, newestPieceSeq(Territory()))
        assertTrue(freshLandOf(Territory(), afterSeq = -1, atMs = start).isEmpty())
    }
}
