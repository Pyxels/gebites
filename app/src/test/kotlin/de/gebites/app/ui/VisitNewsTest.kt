package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.MyStanding
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.VisitMark
import de.gebites.app.world.TestServer
import de.gebites.app.world.replayed
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.score.Season
import de.gebites.core.story.agingStepsSoon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val HOUR = 60 * 60_000L
private const val DAY = 24 * HOUR

class VisitNewsTest {
    private val ann = PlayerDto("p1", "Ann", 0)

    /** Ann is me. */
    private val owners = Owners(listOf(ann, PlayerDto("p2", "Bob", 1), PlayerDto("p3", "Cat", 2)), ann)
    private val start = Season(2026, 12).startMs

    private fun state(vararg claims: ClaimDto) = TestServer(replayed(claims.toList()))

    /** A claim [atMs] into the month: a square of its own per [place], with sides of [sideM]. */
    private fun claim(
        seq: Long,
        playerId: String,
        atMs: Long,
        place: Int = 0,
        sideM: Double = 200.0,
    ) = claimOf(seq, squareLoop(50.1 + place * 0.1, sideM = sideM), playerId, acceptedAtMs = start + atMs)

    private fun news(
        state: TestServer,
        mark: VisitMark?,
        nowMs: Long,
    ) = mapNewsOf(
        state.world,
        SyncData(newsTakenSeq = mark?.claimSeq, visit = mark),
        owners,
        start + nowMs,
        state.scoresAt(start + nowMs),
    )

    private fun soon(
        state: TestServer,
        atMs: Long,
    ) = agingStepsSoon(state.state.timeline, "p1", atMs)

    private val mine = claim(1, "p1", HOUR)

    /** Left a day into the month, when only my claim was known: first with 3.8 points. */
    private val mark = VisitMark(start + DAY, 1, MyStanding("2026-12", 1, 38))

    @Test
    fun aLookLongAfterTellsWhatOthersClaimedAndMyRankAndPoints() {
        // Cat's land is larger, so she passes me
        val s = state(mine, claim(2, "p3", DAY + HOUR, place = 1, sideM = 600.0))
        val visit = assertIs<MapNews.Visit>(news(s, mark, 3 * DAY).single())
        assertEquals(RankChange(1, 2), visit.rank)
        // As the strip shows them: from 3.8 to 11
        assertEquals(72L, visit.pointsTenths)
        val claimed = assertNotNull(visit.claimed)
        assertEquals(listOf("Cat"), claimed.names)
        assertEquals(0, claimed.others)
        assertEquals(360_000.0, claimed.m2, 5_000.0)
        assertNull(visit.taken)
        // Put away: nothing until something happens again
        val seen = SyncData(newsTakenSeq = 1, visit = mark).without(visit, start + 3 * DAY)
        assertEquals(VisitMark(start + 3 * DAY, 2, MyStanding("2026-12", 2, 110)), seen.visit)
        val later = start + 5 * DAY
        assertEquals(emptyList(), mapNewsOf(s.world, seen, owners, later, s.scoresAt(later)))
    }

    @Test
    fun itTakesTheLandTakenInAndPutsBothAway() {
        val s = state(mine, claim(2, "p2", DAY + HOUR), claim(3, "p3", DAY + 2 * HOUR, place = 1))
        val visit = assertIs<MapNews.Visit>(news(s, mark, 2 * DAY).single())
        assertEquals(listOf(2L), assertNotNull(visit.taken).seqs)
        // What was taken from me is told once
        assertEquals(listOf(3L), assertNotNull(visit.claimed).seqs)
        val seen = SyncData(newsTakenSeq = 1, visit = mark).without(visit, start + 2 * DAY)
        assertEquals(2L, seen.newsTakenSeq)
        assertEquals(3L, seen.visit?.claimSeq)
        // Soon after the last look land taken has its own card
        assertIs<MapNews.Taken>(news(s, mark, DAY + 3 * HOUR).single())
    }

    @Test
    fun aRunThatTookLittleFromMeStillTellsTheRestOfItsLand() {
        val s = state(mine, claim(2, "p2", DAY + HOUR, sideM = 600.0))
        val visit = assertIs<MapNews.Visit>(news(s, mark, 2 * DAY).single())
        assertEquals(listOf(2L), assertNotNull(visit.taken).seqs)
        val claimed = assertNotNull(visit.claimed)
        assertEquals(listOf(2L), claimed.seqs)
        assertEquals(320_000.0, claimed.m2, 5_000.0)
    }

    @Test
    fun landTwoOthersTookFromMeTogetherIsToldOnce() {
        val s =
            state(
                mine,
                claim(2, "p2", DAY + HOUR),
                claim(3, "p3", DAY + HOUR + 60_000).copy(jointWith = 2, jointKind = "course"),
            )
        val visit = assertIs<MapNews.Visit>(news(s, mark, 2 * DAY).single())
        assertNotNull(visit.taken)
        assertNull(visit.claimed)
    }

    @Test
    fun aFormerPartnerTakingOurSharedLandStillTellsTheirNewLand() {
        // Bob and I hold 4 ha together; he runs it again alone, in a loop of 36 ha
        val ours = claim(2, "p2", HOUR + 60_000).copy(jointWith = 1, jointKind = "course")
        val s = state(mine, ours, claim(3, "p2", DAY + HOUR, sideM = 600.0))
        val visit = assertIs<MapNews.Visit>(news(s, VisitMark(start + DAY, 2), 2 * DAY).single())
        assertNotNull(visit.taken)
        assertEquals(320_000.0, assertNotNull(visit.claimed).m2, 5_000.0)
    }

    @Test
    fun aPartnersLandRunTogetherIsToldWhoeverSyncsFirst() {
        // Cat's land, run again with Bob: new to him
        val cats = claim(2, "p3", 2 * HOUR, place = 1)
        for ((first, second) in listOf("p2" to "p3", "p3" to "p2")) {
            val s =
                state(
                    mine,
                    cats,
                    claim(3, first, DAY + HOUR, place = 1),
                    claim(4, second, DAY + HOUR + 60_000, place = 1).copy(jointWith = 3, jointKind = "course"),
                )
            val visit = assertIs<MapNews.Visit>(news(s, VisitMark(start + DAY, 2), 2 * DAY).single())
            val claimed = assertNotNull(visit.claimed, "$first first")
            assertEquals(setOf("Bob", "Cat"), claimed.names.toSet())
            assertEquals(40_000.0, claimed.m2, 800.0)
        }
    }

    @Test
    fun twoFormerPartnersTakingTheLandOfAllThreeStillTellTheirNewLand() {
        val s =
            state(
                mine,
                claim(2, "p2", HOUR + 60_000).copy(jointWith = 1, jointKind = "course"),
                claim(3, "p3", HOUR + 120_000).copy(jointWith = 1, jointKind = "course"),
                claim(4, "p2", DAY + HOUR, sideM = 250.0),
                claim(5, "p3", DAY + HOUR + 60_000, sideM = 250.0).copy(jointWith = 4, jointKind = "course"),
            )
        val visit = assertIs<MapNews.Visit>(news(s, VisitMark(start + DAY, 3), 2 * DAY).single())
        assertNotNull(visit.taken)
        assertEquals(22_500.0, assertNotNull(visit.claimed).m2, 800.0)
    }

    @Test
    fun nothingChangedOrNeverClaimedTellsNothing() {
        // My points grew, that alone is no news
        assertEquals(emptyList(), news(state(mine), mark, 5 * DAY))
        assertEquals(emptyList(), news(state(mine, claim(2, "p2", DAY + HOUR, place = 1)), null, 5 * DAY))
        val others = state(claim(1, "p2", HOUR), claim(2, "p3", DAY + HOUR, place = 1))
        assertEquals(emptyList(), news(others, mark, 5 * DAY))
    }

    @Test
    fun aClaimThatCameWithALaterSyncStillChangesMyRank() {
        // Cat claimed before my last look, but this phone did not know yet
        val s = state(mine, claim(2, "p3", 2 * HOUR, place = 1, sideM = 600.0))
        val visit = assertIs<MapNews.Visit>(news(s, mark, 2 * DAY).single())
        assertEquals(RankChange(1, 2), visit.rank)
    }

    @Test
    fun rankAndPointsDoNotCompareAcrossMonths() {
        val s = state(mine, claim(2, "p3", 20 * DAY, place = 1, sideM = 600.0))
        val visit = assertIs<MapNews.Visit>(news(s, mark, 33 * DAY).single())
        assertNull(visit.rank)
        assertEquals(0L, visit.pointsTenths)
        assertNotNull(visit.claimed)
    }

    @Test
    fun standingsFromBeforeTheNewMonthTellNeitherRankNorPoints() {
        val s = state(mine, claim(2, "p3", 20 * DAY, place = 1, sideM = 600.0))
        // Not synced since December: its points are not this season's
        val old = s.scoresAt(start + 30 * DAY)
        val january = start + 32 * DAY
        val visit =
            assertIs<MapNews.Visit>(
                mapNewsOf(s.world, SyncData(newsTakenSeq = 1, visit = mark), owners, january, old).single(),
            )
        assertNull(visit.rank)
        assertEquals(0L, visit.pointsTenths)
        // Nor does the card after it take December's row for January's
        val seen = SyncData(newsTakenSeq = 1).without(visit, january)
        val later = january + DAY
        assertEquals(emptyList(), mapNewsOf(s.world, seen, owners, later, s.scoresAt(later)))
    }

    @Test
    fun severalPlayersNameTheOneWhoClaimedMost() {
        val s =
            state(mine, claim(2, "p2", DAY + HOUR, place = 1), claim(3, "p3", DAY + HOUR, place = 2, sideM = 600.0))
        val claimed = assertNotNull(assertIs<MapNews.Visit>(news(s, mark, 2 * DAY).single()).claimed)
        assertEquals(listOf("Cat"), claimed.names)
        assertEquals(1, claimed.others)
    }

    @Test
    fun leavingMovesTheMarkOnlyWhenNothingWaitsToBeTold() {
        val s = state(mine).world
        val now = start + 3 * DAY
        val moved = VisitMark(now, 1)
        val taken = MapNews.Taken(UiMessage.LandTaken(listOf("Bob"), 12_000.0, 1), listOf(1L))
        assertEquals(moved, visitMarkLeaving(null, s, news = emptyList(), syncedAtMs = now, nowMs = now))
        assertEquals(moved, visitMarkLeaving(mark, s, news = emptyList(), syncedAtMs = now, nowMs = now))
        assertEquals(mark, visitMarkLeaving(mark, s, news = listOf(taken), syncedAtMs = now, nowMs = now))
        // Land taken that waits is older than now: no mark that would date it wrongly
        assertNull(visitMarkLeaving(null, s, news = listOf(taken), syncedAtMs = now, nowMs = now))
        // Looks in short succession add up; offline nobody knows; an empty log says nothing
        val young = VisitMark(now - HOUR, 1)
        assertEquals(young, visitMarkLeaving(young, s, news = emptyList(), syncedAtMs = now, nowMs = now))
        assertEquals(mark, visitMarkLeaving(mark, s, news = emptyList(), syncedAtMs = null, nowMs = now))
        assertEquals(mark, visitMarkLeaving(mark, s, news = emptyList(), syncedAtMs = now - HOUR, nowMs = now))
        assertNull(visitMarkLeaving(null, state().world, news = emptyList(), syncedAtMs = now, nowMs = now))
        // The clock was set back
        assertEquals(
            moved,
            visitMarkLeaving(VisitMark(now + DAY, 1), s, news = emptyList(), syncedAtMs = now, nowMs = now),
        )
        // My row then goes along, for the next card to compare with
        val scores = state(mine).scoresAt(now)
        val kept = visitMarkLeaving(mark, s, emptyList(), syncedAtMs = now, nowMs = now, scores = scores, meId = "p1")
        assertEquals(MyStanding("2026-12", 1, 110), kept?.standing)
    }

    @Test
    fun landThatAgesWithinThreeDaysIsToldFromOneHectareOn() {
        val s = state(mine, claim(2, "p1", 2 * DAY, place = 1, sideM = 1_000.0))
        // The 4 ha of the first claim age on day 30, of 104 ha in all
        assertEquals(emptyList(), soon(s, start + 26 * DAY))
        val step = soon(s, start + 28 * DAY).single()
        assertEquals(75, step.percent)
        assertEquals(40_000.0, step.m2, 800.0)
        // Both claims age within three days: the soonest first
        val both = soon(s, start + 30 * DAY)
        assertEquals(listOf(30, 32), both.map { ((it.atMs - start) / DAY).toInt() })
        // 0.36 ha is not told, even when it is all I have
        assertEquals(emptyList(), soon(state(claim(1, "p1", HOUR, sideM = 60.0)), start + 28 * DAY))
    }
}
