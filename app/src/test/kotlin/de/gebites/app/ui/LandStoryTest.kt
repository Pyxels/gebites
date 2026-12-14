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
import de.gebites.core.geo.LocalProjection
import de.gebites.core.score.AGING_AND_BONUSES_FROM_MS
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.story.STORY_PREVIOUS_MAX
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import java.time.ZoneId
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
    atMs: Long? = null,
): LandStoryUi? {
    val state = stateOf(claims)
    val holdings = state.history.pointHistory(lon, lat)
    return buildLandStory(holdings, state, runs, owners, state.territory, lon, lat, pending, atMs)
}

private fun run(id: String) = RecordedRun(id, 0, 1_000, 3_200.0, emptyList())

/** A story of Bob's land taken from Ann, for tests elsewhere. */
fun landStory(): LandStoryUi = story(listOf(claimOf(1), claimOf(2, playerId = "p2")))!!

class LandStoryTest {
    private val texts = testScoreStrings()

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
        // Both brief holdings of Ann fold away: nobody before Ann and Bob. The land under the finger is that of
        // Bob's second run, the newest claim there: its run and since when
        assertEquals("p1+p2", s.owners.key)
        assertEquals(63 * min, s.sinceMs)
        assertEquals("Bob", s.run.claimer.name)
        assertEquals(63 * min, s.run.atMs)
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

    @Test
    fun theStoryTellsWhatTheLandEarns() {
        val berlin = ZoneId.of("Europe/Berlin")
        val start = AGING_AND_BONUSES_FROM_MS
        val step = Aging.STEP_MINUTES * MS_PER_MINUTE
        // Bob takes my square a step after I claimed it: his land is fresh, and he took it from me
        val claims = listOf(claimOf(1, acceptedAtMs = start), claimOf(2, playerId = "p2", acceptedAtMs = start + step))
        val now = start + step + MS_PER_MINUTE
        val bobs = story(claims, atMs = now)!!
        assertEquals("Aging: 100 % since Dec 31 · 75 % from Jan 30, 2027", agingText(texts, bobs.aging!!, now, berlin))
        assertNull(groupBonusText(texts, bobs.groupBonusPercent, bobs.runners))
        // Ann is me
        assertEquals(listOf(true), bobs.stealFrom.map { it.isMe })
        // 0.5 points per hectare of my 4 ha square
        assertEquals(2.0, bobs.stealPoints, 0.05)
        val steal = stealBonusText(texts, bobs.stealPoints, bobs.stealFrom)!!
        assertTrue(steal.matches(Regex("""Steal bonus \+[12]\.\d from You""")), steal)
        // My own land a step old, not taken from anybody
        val mine = story(claims.take(1), atMs = now)!!
        assertEquals("Aging: 75 % since Dec 31 · 50 % from Jan 30, 2027", agingText(texts, mine.aging!!, now, berlin))
        assertNull(stealBonusText(texts, mine.stealPoints))
        // Without a time nothing is said about its age
        assertNull(story(claims.take(1))!!.aging)
    }

    @Test
    fun theStoryIsThatOfThePieceUnderTheFinger() {
        val start = AGING_AND_BONUSES_FROM_MS
        val step = Aging.STEP_MINUTES * MS_PER_MINUTE
        val p = LocalProjection(50.1, 8.6)
        // My old square, and a fresh loop of mine in its north-east corner (from 100 m east and north)
        val claims =
            listOf(
                claimOf(1, acceptedAtMs = start),
                claimOf(2, squareLoop(p.lat(100.0), p.lon(100.0)), acceptedAtMs = start + 2 * step),
            )
        val now = start + 2 * step + MS_PER_MINUTE
        val old = story(claims, atMs = now, lon = p.lon(20.0), lat = p.lat(20.0))!!
        assertEquals(start, old.run.atMs)
        assertEquals(50, old.aging!!.percent)
        val fresh = story(claims, atMs = now, lon = p.lon(150.0), lat = p.lat(150.0))!!
        assertEquals(start + 2 * step, fresh.run.atMs)
        assertEquals(100, fresh.aging!!.percent)
    }

    @Test
    fun sharedLandEarnsTheGroupBonus() {
        val start = AGING_AND_BONUSES_FROM_MS
        val claims =
            listOf(
                claimOf(1, acceptedAtMs = start),
                claimOf(2, playerId = "p2", acceptedAtMs = start + MS_PER_MINUTE).copy(jointWith = 1),
            )
        val s = story(claims, atMs = start + 2 * MS_PER_MINUTE)!!
        assertEquals("Group bonus +5 % · 2 runners", groupBonusText(texts, s.groupBonusPercent, s.runners))
    }

    @Test
    fun beforeTheRulesApplyNoBonusIsTold() {
        // Claims of November 2026: Bob took my land and shares other land with me, before December 1
        val start = AGING_AND_BONUSES_FROM_MS
        val nov = start - 10 * Aging.STEP_MINUTES * MS_PER_MINUTE / 30
        val taken =
            story(
                listOf(claimOf(1, acceptedAtMs = nov), claimOf(2, playerId = "p2", acceptedAtMs = nov + 60_000)),
                atMs =
                    nov + 120_000,
            )!!
        assertNull(stealBonusText(texts, taken.stealPoints, taken.stealFrom))
        val shared =
            story(
                listOf(
                    claimOf(1, acceptedAtMs = nov),
                    claimOf(2, playerId = "p2", acceptedAtMs = nov + 60_000).copy(jointWith = 1),
                ),
                atMs = nov + 120_000,
            )!!
        assertNull(groupBonusText(texts, shared.groupBonusPercent, shared.runners))
        // The same land after the start earns it, but a claim from before still paid no steal bonus
        assertNull(
            stealBonusText(
                texts,
                story(
                    listOf(
                        claimOf(1, acceptedAtMs = nov),
                        claimOf(
                            2,
                            playerId = "p2",
                            acceptedAtMs =
                                nov + 60_000,
                        ),
                    ),
                    atMs = start + 60_000,
                )!!.stealPoints,
            ),
        )
    }
}
