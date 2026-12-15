package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

class SeasonRecapTest {
    private val nov = Season(2026, 11)

    private fun claim(
        seq: Long,
        player: String,
        sideM: Double,
        xM: Double,
        atMs: Long,
        runId: String = "run-$seq",
        retracted: Boolean = false,
    ) = ClaimDto(seq, player, runId, atMs, GeoCodec.toCoords(land(sideM, xM)), retracted = retracted)

    /**
     * November: Ann 4 ha from its first minute and 1 ha more from the 21st, Bob 1 ha from the 11th, Cleo a run of
     * 9 ha on the 6th that she deleted, and a run of Ann's of 0.09 ha in December. Nobody's land overlaps.
     */
    private val claims =
        listOf(
            claim(1, "ann", 200.0, 0.0, nov.startMs),
            claim(2, "cleo", 300.0, 1_000.0, nov.startMs + 5 * DAY, retracted = true),
            claim(3, "bob", 100.0, 2_000.0, nov.startMs + 10 * DAY),
            claim(4, "ann", 100.0, 3_000.0, nov.startMs + 20 * DAY),
            claim(5, "ann", 30.0, 4_000.0, nov.endMs + HOUR),
        )

    private val state: ClaimState =
        World
            .replay(
                claims,
                emptyList(),
                CheckpointPolicy(),
            ).let { ClaimState.of(it, claims, emptyList(), emptySet(), 1) }

    @Test
    fun aFinalSeasonIsRecappedWithPodiumBreakdownRunsAndTheBiggestClaim() {
        assertNull(seasonRecap(state, nov, "ann", nov.finalAtMs - 1))
        val recap = assertNotNull(seasonRecap(state, nov, "ann", nov.finalAtMs))
        assertEquals(nov, recap.season)
        // Ann: 4 ha for 30 days and 1 ha for 10 (the squares are a little under their size: 129); Bob: 1 ha for 20.
        // Cleo's deleted run scores nothing
        assertEquals(listOf("ann", "bob"), recap.podium.map { it.playerId })
        assertEquals(listOf(1, 2), recap.podium.map { it.rank })
        assertEquals(listOf(1290L, 200L), recap.podium.map { it.shownTenths })
        val mine = assertNotNull(recap.mine)
        assertEquals(1290L, mine.shownTenths)
        assertEquals(129.5, mine.breakdown.land, 0.5)
        assertEquals(0.0, mine.breakdown.agingCost, 1e-9)
        assertEquals(50_000.0, mine.areaM2, 250.0)
        // Two runs in November; the December one is not counted
        assertEquals(2, recap.runsClaimed)
        // Ann's 4 ha, not Cleo's deleted 9 ha
        val biggest = assertNotNull(recap.biggest)
        assertEquals(1L, biggest.seq)
        assertEquals("ann", biggest.playerId)
        assertEquals("run-1", biggest.runId)
        assertEquals(nov.startMs, biggest.acceptedAtMs)
        assertEquals(40_000.0, biggest.m2, 200.0)
        // On Dec 3 the 1 ha of Nov 21 is next to age: to 75 % on Dec 21 (the 4 ha did on Dec 1, to 50 % on Dec 31)
        val aging = assertNotNull(recap.nextAging)
        assertEquals(75, aging.percent)
        assertEquals(nov.startMs + 50 * DAY, aging.atMs)
        assertEquals(10_000.0, aging.m2, 50.0)
        // Ann and Bob scored; Cleo's deleted run did not
        assertEquals(2, recap.scorers)
    }

    @Test
    fun aPlayerWhoDidNotScoreHasNoRowButSeesThePodium() {
        val recap = assertNotNull(seasonRecap(state, nov, "cleo", nov.finalAtMs))
        assertNull(recap.mine)
        assertEquals(0, recap.runsClaimed)
        assertEquals("ann", recap.podium.first().playerId)
        assertNull(recap.nextAging)
        val bob = assertNotNull(seasonRecap(state, nov, "bob", nov.finalAtMs))
        assertEquals(2, bob.mine?.rank)
        assertEquals(1, bob.runsClaimed)
    }

    @Test
    fun theNextAgingStepIsTheFirstWithinAMonthAndNotSlivers() {
        // Ann's land on Nov 25: the 4 ha age to 75 % on Dec 1
        val step = assertNotNull(nextAgingStep(state.timeline, "ann", nov.startMs + 24 * DAY))
        assertEquals(75, step.percent)
        assertEquals(nov.endMs, step.atMs)
        assertEquals(40_000.0, step.m2, 200.0)
        // Looking only 5 days ahead from Nov 20: nothing
        assertNull(nextAgingStep(state.timeline, "ann", nov.startMs + 19 * DAY, withinMs = 5 * DAY))
        assertNull(nextAgingStep(state.timeline, "nobody", nov.startMs))
        // Under 0.1 ha is not told: on Dec 31, 00:30 Ann's 0.09 ha of December would age first (at 01:00)
        val later = assertNotNull(nextAgingStep(state.timeline, "ann", nov.endMs + 30 * DAY + 30 * 60_000L))
        assertEquals(nov.startMs + 80 * DAY, later.atMs)
        assertEquals(50, later.percent)
        assertEquals(10_000.0, later.m2, 50.0)
    }

    @Test
    fun theLandOfAnAgingStepIsTheLandOfItsClaimsStillHeld() {
        // On Dec 3 the 1 ha of Nov 21 (claim 4, at x = 3 km) steps next: that square, not the 4 ha at x = 0
        val now = nov.endMs + 2 * DAY
        val step = assertNotNull(nextAgingStep(state.timeline, "ann", now))
        assertEquals(setOf(Math.floorDiv(nov.startMs + 20 * DAY, 60_000L)), step.fromMinutes)
        val land = agingLand(state.territory, "ann", step)
        assertEquals(10_000.0, Areas.m2(land), 100.0)
        val bounds = assertNotNull(boundsOf(listOf(land)))
        val claimed = land(100.0, 3_000.0).envelopeInternal
        assertEquals(claimed.minX, bounds[0], 1e-5)
        assertEquals(claimed.maxX, bounds[2], 1e-5)
        // Another player's land is none of it, and a step that does not say its minutes finds none
        assertTrue(agingLand(state.territory, "bob", step).isEmpty)
        assertTrue(agingLand(state.territory, "ann", step.copy(fromMinutes = emptySet())).isEmpty)
    }

    @Test
    fun theNewMonthCardShowsWhileLastMonthIsProvisional() {
        assertNull(monthStart(state.timeline, "ann", nov.endMs - 1))
        val start = assertNotNull(monthStart(state.timeline, "ann", nov.endMs + HOUR))
        assertEquals(nov, start.season)
        assertEquals(nov.finalAtMs, start.finalAtMs)
        assertEquals(1, start.mine?.rank)
        assertEquals(1290L, start.mine?.shownTenths)
        assertEquals(75, start.nextAging?.percent)
        assertTrue(start.holdsLand)
        // Cleo deleted her only run: no row and no land
        val cleos = assertNotNull(monthStart(state.timeline, "cleo", nov.endMs + HOUR))
        assertNull(cleos.mine)
        assertFalse(cleos.holdsLand)
        assertNull(monthStart(state.timeline, "ann", nov.finalAtMs))
    }
}
