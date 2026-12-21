package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.joint.LinkEvents
import de.gebites.core.score.GraphKind
import de.gebites.core.score.Season
import de.gebites.core.score.graphTicks
import de.gebites.core.score.seasonGraph
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.Holding
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import de.gebites.core.territory.land
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L

/** The origin of [land]. */
private val projection = LocalProjection(50.1, 8.6)

private fun claim(
    seq: Long,
    player: String,
    sideM: Double,
    xM: Double = 0.0,
    jointWith: Long? = null,
    atMs: Long = seq * MINUTE * 60,
    runId: String = "run-$seq",
    closing: Boolean = false,
) = ClaimDto(seq, player, runId, atMs, GeoCodec.toCoords(land(sideM, xM)), jointWith, closing = closing)

private fun stateOf(
    claims: List<ClaimDto>,
    links: List<LinkEventDto> = emptyList(),
): ClaimState {
    val world = World.replay(claims, links, CheckpointPolicy())
    return ClaimState.of(world, claims, links, emptySet(), 1)
}

class StoriesTest {
    @Test
    fun briefHoldingsFoldIntoTheNext() {
        val min = 60_000L
        val a = OwnerSet.solo("a")
        val b = OwnerSet.solo("b")
        val ab = OwnerSet.of("a", "b")

        fun h(
            owners: OwnerSet,
            from: Long,
            until: Long?,
        ) = Holding(owners, from, from, from, until, until)
        // Two uploads two minutes apart that made a joint group: Ann alone was no real holding
        assertEquals(listOf(h(ab, 2 * min, null)), foldBriefHoldings(listOf(h(a, 0, 2 * min), h(ab, 2 * min, null))))
        // Taken by someone else, or held for longer: kept
        val takenSoon = listOf(h(a, 0, 2 * min), h(b, 2 * min, null))
        assertEquals(takenSoon, foldBriefHoldings(takenSoon))
        val heldLonger = listOf(h(a, 0, 20 * min), h(ab, 20 * min, null))
        assertEquals(heldLonger, foldBriefHoldings(heldLonger))
        // The neighbours of a folded holding become one when they are the same holders
        val folded = foldBriefHoldings(listOf(h(ab, 0, 60 * min), h(a, 60 * min, 63 * min), h(ab, 63 * min, null)))
        assertEquals(listOf(Holding(ab, 0, 0, 63 * min, null, null)), folded)
    }

    @Test
    fun landTakenFromMeByAnotherPlayerCountsButNotSliversOrMyOwnClaims() {
        fun effect(
            by: String,
            takenFrom: Map<String, Double>,
            owners: List<String> = listOf(by),
        ) = ClaimEffect(1, by, 50_000.0, 50_000.0, takenFrom, owners)
        assertTrue(takesFromMe(effect("p2", mapOf("p1" to 5_000.0)), "p1"))
        assertFalse(takesFromMe(effect("p2", mapOf("p3" to 5_000.0)), "p1"))
        // A sliver along a border, as for the notifications
        assertFalse(takesFromMe(effect("p2", mapOf("p1" to 20.0)), "p1"))
        // A joint run I am in takes nothing from me
        assertFalse(takesFromMe(effect("p2", mapOf("p1" to 5_000.0), listOf("p1", "p2")), "p1"))
        assertFalse(takesFromMe(effect("p1", mapOf("p2" to 5_000.0)), "p1"))
        assertFalse(takesFromMe(null, "p1"))
        assertFalse(takesFromMe(effect("p2", mapOf("p1" to 5_000.0)), null))
    }

    @Test
    fun ticksAreRoundSteps() {
        assertEquals(listOf(0.0, 50.0, 100.0), graphTicks(100.0))
        assertEquals(listOf(0.0, 50.0, 100.0, 150.0), graphTicks(101.0))
        assertEquals(listOf(0.0, 2.0, 4.0, 6.0), graphTicks(5.5))
        assertEquals(listOf(0.0, 500.0, 1_000.0, 1_500.0), graphTicks(1_284.0))
        // Never finer than one decimal
        assertEquals(listOf(0.0, 0.1), graphTicks(0.04))
    }

    @Test
    fun theLandStoryNamesTheTakerAndTheEarlierHolder() {
        val claims = listOf(claim(1, "ann", 200.0), claim(2, "bob", 100.0, closing = true))
        val state = stateOf(claims)
        val (lon, lat) = projection.lon(50.0) to projection.lat(50.0)
        val story = assertNotNull(landStoryOf(state.history.pointHistory(lon, lat), state, state.territory, lon, lat))
        assertEquals(OwnerSet.solo("bob"), story.owners)
        assertEquals(2, story.claim?.seq)
        assertTrue(story.closedByHand)
        assertEquals(listOf(StoryHolder(OwnerSet.solo("ann"), 60 * MINUTE, 120 * MINUTE)), story.previous)
        // Nobody's land has no story
        assertNull(landStoryOf(state.history.pointHistory(9.0, 51.0), state, state.territory, 9.0, 51.0))
    }

    @Test
    fun thePlayerStoryListsRunsAndLosses() {
        val claims = listOf(claim(1, "ann", 200.0), claim(2, "bob", 100.0))
        val state = stateOf(claims)
        val ann = playerStoryOf("ann", state, selectedSeq = 2)
        assertEquals(listOf(2L, 1L), ann.entries.map { it.seq })
        val loss = ann.entries.first() as PlayerLoss
        assertEquals(listOf("bob"), loss.takers)
        assertTrue(ann.frameSelected)
        assertFalse(ann.selection.isEmpty)
        val bob = playerStoryOf("bob", state)
        assertEquals(listOf("ann"), (bob.entries.single() as PlayerRun).takenFrom)
        assertFalse(bob.frameSelected)
        assertNotNull(bob.frame)
    }

    @Test
    fun aRunRunTogetherIsSharedAndDisputable() {
        val claims = listOf(claim(1, "ann", 200.0), claim(2, "bob", 200.0, jointWith = 1))
        val state = stateOf(claims)
        val now = 2 * 60 * MINUTE
        val story = assertNotNull(runStoryOf("run-1", state, "ann", now) { it })
        assertEquals(listOf("bob"), story.sharedWith)
        assertEquals(listOf(Dispute(2, listOf("bob"), "bob", true)), story.disputes)
        // Bob's run seen by Cleo offers nothing to dispute
        assertTrue(assertNotNull(runStoryOf("run-2", state, "cleo", now) { it }).disputes.isEmpty())
        // Voided: solo again, Bob keeps the overlap
        val voided = stateOf(claims, listOf(LinkEventDto(1, LinkEvents.VOID, 2, null, "ann", now)))
        val alone = assertNotNull(runStoryOf("run-1", voided, "ann", now) { it })
        assertTrue(alone.sharedWith.isEmpty())
        assertEquals("bob", alone.disputedKeeper)
        assertEquals(setOf("bob"), disputedPartners(voided, 1, "ann"))
    }

    @Test
    fun recentRunsListEveryRunNewestFirst() {
        val claims =
            listOf(
                claim(1, "ann", 200.0),
                claim(2, "bob", 200.0, jointWith = 1),
                claim(3, "cleo", 100.0),
                claim(4, "cleo", 50.0, xM = 500.0, runId = "run-3", closing = true),
                claim(5, "dan", 50.0, xM = 1000.0),
            )
        val deleted = LinkEventDto(1, LinkEvents.RETRACT, 5, null, "dan", 5 * 60 * MINUTE)
        val state = stateOf(claims, listOf(deleted))
        val runs = recentRunsOf(state, "ann")
        // Dan's deleted run is left out; Cleo's closing by hand is its own row; Ann and Bob ran together
        assertEquals(listOf(4L, 3L, 1L), runs.map { it.seq })
        val (closing, cleo, joint) = runs
        assertTrue(closing.closedByHand)
        assertEquals(listOf("cleo"), closing.runners)
        assertEquals(listOf("ann", "bob"), cleo.takenFrom)
        assertTrue(cleo.takenFromMe)
        assertEquals(state.history.shownFrom(state.history.indexOf(3)), cleo.ms)
        assertEquals(listOf("ann", "bob"), joint.runners)
        assertTrue(joint.takenFrom.isEmpty())
        assertEquals(40_000.0, joint.claimM2, 400.0)
        // Bob sees his own run together as no loss
        assertFalse(recentRunsOf(state, "bob").last().takenFromMe)
    }

    @Test
    fun theCoreGraphFollowsTheTimeline() {
        val dec = Season(2026, 12)
        val start = dec.startMs
        val timeline = listOf(TimelineEntry(start, mapOf("a" to 10_000.0)))
        val graph = assertNotNull(seasonGraph(timeline, dec, start + 24 * 60 * MINUTE, listOf("a", "b"), "b"))
        assertEquals(listOf("a", "b"), graph.lines.map { it.playerId })
        assertEquals(1.0, graph.lines[0].values.last(), 1e-9)
        val land =
            assertNotNull(seasonGraph(timeline, dec, start + 24 * 60 * MINUTE, listOf("a"), null, GraphKind.LAND))
        assertEquals(
            1.0,
            land.lines
                .single()
                .values
                .first(),
            1e-9,
        )
    }
}
