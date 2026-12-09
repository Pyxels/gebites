package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.Holding
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ann = PlayerDto("p1", "Ann", 0)
private val bob = PlayerDto("p2", "Bob", 1)
private val owners = Owners(listOf(ann, bob), ann)

/** A point inside the test square (200 m at 50.1, 8.6). */
private const val LON = 8.601
private const val LAT = 50.1009

private fun stateOf(claims: List<ClaimDto>): ClaimState {
    val w = World.replay(claims, checkpoints = CheckpointPolicy())
    return ClaimState(claims, w.territory.snapshot(), w.effects, w.timeline, 1, history = w.history())
}

private fun story(
    claims: List<ClaimDto>,
    runs: List<RecordedRun> = emptyList(),
    lon: Double = LON,
    lat: Double = LAT,
    pending: List<Pair<RecordedRun, MultiPolygon>> = emptyList(),
): LandStoryUi? {
    val state = stateOf(claims)
    return buildLandStory(state.history.pointHistory(lon, lat), state, runs, owners, state.territory, lon, lat, pending)
}

private fun run(id: String) = RecordedRun(id, 0, 1_000, 3_200.0, emptyList())

/** A story of Bob's land taken from Ann, for tests elsewhere. */
fun landStory(): LandStoryUi = story(listOf(claimOf(1), claimOf(2, playerId = "p2")))!!

class LandStoryTest {
    @Test
    fun myLandIsMineWithTheRunOnThisPhone() {
        val s = story(listOf(claimOf(1, runId = "r1", acceptedAtMs = 60_000)), listOf(run("r1")))!!
        assertEquals(listOf(true), s.owners.members.map { it.isMe })
        assertNull(
            s.owners.members
                .single()
                .name,
        )
        assertEquals(60_000, s.sinceMs)
        assertTrue(s.run.claimer.isMe)
        assertEquals("r1", s.run.myRunId)
        assertEquals(40_000.0, s.run.claimM2!!, 400.0)
        assertTrue(s.previous.isEmpty())
        assertEquals(0, s.moreEarlier)
        // The tapped component, alone
        assertEquals(1, s.selection.numGeometries)
        assertTrue(s.selection.covers(Geo.FACTORY.createPoint(Coordinate(LON, LAT))))
    }

    @Test
    fun landFromClosingALoopByHandSaysSo() {
        val closing = claimOf(2, playerId = "p2", runId = "b").copy(closing = true)
        assertTrue(story(listOf(claimOf(1), closing))!!.run.closedByHand)
        assertFalse(story(listOf(claimOf(1), claimOf(2, playerId = "p2")))!!.run.closedByHand)
        // My own closed run still opens: same run id
        val mine = story(listOf(claimOf(1, runId = "r1").copy(closing = true)), listOf(run("r1")))!!
        assertTrue(mine.run.closedByHand)
        assertEquals("r1", mine.run.myRunId)
    }

    @Test
    fun theRunLinksOnlyToRunsOnThisPhone() {
        // Mine, but from another phone: no link
        val mine = story(listOf(claimOf(1, runId = "elsewhere")), listOf(run("r1")))!!
        assertNull(mine.run.myRunId)
        // Bob's run never links, even with an equal run id here
        val bobs = story(listOf(claimOf(1), claimOf(2, playerId = "p2", runId = "r1")), listOf(run("r1")))!!
        assertEquals("Bob", bobs.run.claimer.name)
        assertNull(bobs.run.myRunId)
        assertEquals(listOf("Bob"), bobs.owners.members.map { it.name })
        val annHeld = StoryHolderUi(owners.resolveGroup(OwnerSet.solo("p1")), 1_000, 2_000)
        assertEquals(listOf(annHeld), bobs.previous)
    }

    @Test
    fun theEarlierHoldersAreCappedNewestFirst() {
        // Ann and Bob take turns eight times: seven earlier holdings
        val claims = (1L..8L).map { claimOf(it, playerId = if (it % 2 == 1L) "p1" else "p2") }
        val s = story(claims)!!
        assertEquals("p2", s.owners.key)
        assertEquals(7_000, s.previous.first().fromMs)
        assertEquals(8_000, s.previous.first().untilMs)
        assertEquals(STORY_PREVIOUS_MAX, s.previous.size)
        assertEquals(2, s.moreEarlier)
        assertEquals(listOf("p1", "p2", "p1", "p2", "p1"), s.previous.map { it.owners.key })
    }

    @Test
    fun nobodysLandHasNoStory() {
        assertNull(story(listOf(claimOf(1)), lon = 8.7, lat = 50.2))
        assertNull(story(emptyList()))
    }

    @Test
    fun myPendingRunComesFirst() {
        val land = GeoCodec.fromCoords(claimOf(9).coordinates)
        val pending = listOf(run("r9") to land)
        // Bob holds it on the map; my run not uploaded yet retakes it
        val s = story(listOf(claimOf(1), claimOf(2, playerId = "p2")), pending = pending)!!
        assertTrue(s.pending)
        assertEquals("p1", s.owners.key)
        assertEquals("r9", s.run.myRunId)
        assertEquals(40_000.0, s.run.claimM2!!, 400.0)
        assertEquals(listOf("p2", "p1"), s.previous.map { it.owners.key })
        assertNull(s.previous.first().untilMs)
        assertEquals(1, s.selection.numGeometries)
        // On nobody's land too
        assertTrue(story(emptyList(), pending = pending)!!.pending)
        // Outside it: the map's story
        assertNull(story(emptyList(), lon = 8.7, lat = 50.2, pending = pending))
    }

    @Test
    fun theSelectionIsTheRunsPartStillHeld() {
        // My second square overlaps the east half of the first: one piece of my land, 6 ha
        val claims = listOf(claimOf(1), claimOf(2, squareLoop(50.1, 8.6014)))
        val state = stateOf(claims)
        assertEquals(60_000.0, Areas.m2(state.territory.byOwner.getValue(OwnerSet.solo("p1"))), 1_500.0)
        // Tapped where only the first run went: its 4 ha, as "Since" and the run line say
        val s = story(claims)!!
        assertEquals(1_000, s.sinceMs)
        assertEquals(40_000.0, Areas.m2(s.selection), 1_000.0)
        // Bob takes the second square: the first run's part I still hold is what is left of it
        val taken = story(listOf(claimOf(1), claimOf(2, squareLoop(50.1, 8.6014), playerId = "p2")))!!
        assertEquals(20_000.0, Areas.m2(taken.selection), 1_000.0)
    }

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
    fun theStoryFollowsTheFoldedHoldings() {
        val min = 60_000L
        // Ann, Bob joint with her 2 minutes later; an hour on Ann alone again, Bob joint with that 3 minutes later
        val claims =
            listOf(
                claimOf(1, acceptedAtMs = 0),
                claimOf(2, playerId = "p2", acceptedAtMs = 2 * min).copy(jointWith = 1, jointKind = "course"),
                claimOf(3, acceptedAtMs = 60 * min),
                claimOf(4, playerId = "p2", acceptedAtMs = 63 * min).copy(jointWith = 3, jointKind = "course"),
            )
        val s = story(claims)!!
        // Both brief holdings of Ann fold away: Ann and Bob since Bob's first run, with nobody before
        assertEquals("p1+p2", s.owners.key)
        assertEquals(2 * min, s.sinceMs)
        assertEquals("Bob", s.run.claimer.name)
        assertEquals(2 * min, s.run.atMs)
        assertTrue(s.previous.isEmpty())
    }

    @Test
    fun anUnknownEffectShowsNoArea() {
        val claims = listOf(claimOf(1))
        val state = stateOf(claims)
        val bare = ClaimState(claims, state.territory, emptyMap(), state.timeline, 1, history = state.history)
        val s =
            buildLandStory(
                state.history.pointHistory(LON, LAT),
                bare,
                emptyList(),
                owners,
                state.territory,
                LON,
                LAT,
            )!!
        assertNull(s.run.claimM2)
    }
}
