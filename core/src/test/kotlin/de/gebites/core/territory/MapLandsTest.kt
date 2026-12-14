package de.gebites.core.territory

import de.gebites.core.score.AGING_AND_BONUSES_FROM_MS
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The land as the map draws it (Look > Land): one piece per owners and aging step, small pieces merged. */
class MapLandsTest {
    private val step = Aging.STEP_MINUTES * MS_PER_MINUTE
    private val start = AGING_AND_BONUSES_FROM_MS

    @Test
    fun claimsOfOneOwnerInOneStepAreOnePiece() {
        val t = Territory()
        t.apply(1, "a", land(100.0), atMs = start)
        t.apply(2, "a", land(100.0, 100.0), atMs = start + MS_PER_MINUTE)
        val lands = mapLandsOf(t, start + 2 * MS_PER_MINUTE)
        assertEquals(1, lands.size)
        val only = lands.single()
        assertEquals(OwnerSet.solo("a"), only.owners)
        assertEquals(100, only.agingPercent)
        assertEquals(2L, only.lastGainSeq)
        assertEquals(20_000.0, only.areaM2, 100.0)
    }

    @Test
    fun claimsInDifferentStepsStayApart() {
        val t = Territory()
        t.apply(1, "a", land(200.0), atMs = start)
        // A fresh loop inside the aged land
        t.apply(2, "a", land(100.0, 50.0), atMs = start + step)
        val lands = mapLandsOf(t, start + step + MS_PER_MINUTE)
        assertEquals(listOf(75, 100), lands.map { it.agingPercent })
        assertEquals(listOf(1L, 2L), lands.map { it.lastGainSeq })
        assertEquals(30_000.0, lands[0].areaM2, 150.0)
        assertEquals(10_000.0, lands[1].areaM2, 50.0)
        // Once both are in the same step, the border goes
        assertEquals(listOf(10), mapLandsOf(t, start + 10 * step).map { it.agingPercent })
    }

    @Test
    fun aSmallPieceDrawsWithTheOwnersLandItTouches() {
        val t = Territory()
        t.apply(1, "a", land(200.0), atMs = start)
        // A bit of 10 m x 10 m next to it, claimed later: under 0.1 ha
        t.apply(2, "a", land(10.0, 200.0), atMs = start + step)
        val lands = mapLandsOf(t, start + step + MS_PER_MINUTE)
        assertEquals(1, lands.size, "the strip merges")
        assertEquals(75, lands.single().agingPercent, "in the step of the land it joins")
        assertEquals(2L, lands.single().lastGainSeq)
    }

    @Test
    fun aSmallPieceAloneOrOfOthersKeepsItsOwnStep() {
        val t = Territory()
        t.apply(1, "a", land(200.0), atMs = start)
        // Another owner's strip next to it, and a strip of a's far away
        t.apply(2, "b", land(10.0, 200.0), atMs = start + step)
        t.apply(3, "a", land(10.0, 1_000.0), atMs = start + step)
        val lands = mapLandsOf(t, start + step + MS_PER_MINUTE)
        assertEquals(listOf(75, 100, 100), lands.map { it.agingPercent })
        assertEquals(listOf("a", "b", "a"), lands.map { it.owners.key })
    }

    @Test
    fun theNextStepIsTheEarliestOfAnyPiece() {
        val t = Territory()
        assertNull(nextAgingStepMs(t, start))
        t.apply(1, "a", land(100.0), atMs = start)
        t.apply(2, "b", land(100.0, 200.0), atMs = start + 10 * MS_PER_MINUTE)
        assertEquals(start + step, nextAgingStepMs(t, start + MS_PER_MINUTE))
        assertEquals(start + 10 * MS_PER_MINUTE + step, nextAgingStepMs(t, start + step))
        // At the floor nothing changes any more
        assertNull(nextAgingStepMs(t, start + 10 * step))
    }

    @Test
    fun bonusesArePaidOnlyFromTheStart() {
        // December 1, 2026, 00:00 in German time
        assertEquals(
            java.time.ZonedDateTime
                .of(2026, 12, 1, 0, 0, 0, 0, java.time.ZoneId.of("Europe/Berlin"))
                .toInstant()
                .toEpochMilli(),
            start,
        )
        assertEquals(
            0.0,
            de.gebites.core.score.StealBonus
                .paidPoints(20_000.0, start - 1),
        )
        assertEquals(
            1.0,
            de.gebites.core.score.StealBonus
                .paidPoints(20_000.0, start),
        )
        assertEquals(
            0,
            de.gebites.core.score.GroupBonus
                .paidPercent(3, start - 1),
        )
        assertEquals(
            10,
            de.gebites.core.score.GroupBonus
                .paidPercent(3, start),
        )
    }

    @Test
    fun ownersInOneStepKeepTheirLandAsItIs() {
        val t = Territory()
        t.apply(1, "a", land(100.0), atMs = start)
        t.apply(2, "a", land(100.0, 100.0), atMs = start + MS_PER_MINUTE)
        val only = mapLandsOf(t, start + 2 * MS_PER_MINUTE).single()
        assertSame(t.byOwner.getValue(OwnerSet.solo("a")), only.land)
    }
}
