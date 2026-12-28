package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.LandDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.geo.Areas
import de.gebites.core.geo.GeoCodec
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.SharedNotices
import de.gebites.core.notify.TakenNotices
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.story.ClaimFacts
import de.gebites.core.story.historyMarksOf
import de.gebites.core.story.playerEntriesOf
import de.gebites.core.story.playerStoryOf
import de.gebites.core.story.recentRunsOf
import de.gebites.core.story.runStoryOf
import de.gebites.core.sync.SyncParts
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/**
 * What the phone works out from the facts it is sent must be what the replayed log says: its lists and notices used to
 * come from its own replay.
 */
class FactsViewTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }

    @After
    fun close() = service.close()

    private fun player(
        name: String,
        color: Int = 0,
    ): PlayerRow {
        // Not in the same moment, which leaves their order open
        now++
        return assertNotNull(service.authenticate(service.register(RegisterRequest(name, color, "code")).token))
    }

    private fun factsOf(player: PlayerRow): Pair<ClaimFactsDto, ClaimFacts> {
        val dto = service.synced(player).facts
        // Through JSON, as the phone reads them
        val read =
            GebitesJson.decodeFromString(
                ClaimFactsDto.serializer(),
                GebitesJson.encodeToString(ClaimFactsDto.serializer(), dto),
            )
        assertEquals(dto, read)
        return read to ClaimFacts.of(read)
    }

    /** Runs taken from each other, run together, disputed, joined, deleted and closed by hand. */
    private fun aBusyLog(): List<PlayerRow> {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        val cleo = player("Cleo", 2)
        service.upload(ann, upload(square()))
        now += MINUTE
        // Run together with Ann, both of them, and Bob's link disputed
        assertEquals(1L, service.upload(bob, upload(square(10.0))).jointWith)
        now += MINUTE
        assertEquals(1L, service.upload(cleo, upload(square(5.0))).jointWith)
        now += HOUR
        service.voidLink(ann, 2)
        // Bob and Cleo take from each other; one of these runs is deleted
        now += DAY
        service.upload(bob, upload(square(100.0)))
        now += 2 * HOUR
        val gone = upload(square(120.0))
        service.upload(cleo, gone)
        service.deleteRun(cleo, gone.id)
        now += DAY
        service.upload(cleo, upload(square(150.0)))
        // Closed by hand
        val late = upload(lateStart(dx = 2_000.0))
        service.upload(ann, late)
        service.closeRun(ann, late.id)
        now += HOUR
        return listOf(ann, bob, cleo)
    }

    @Test
    fun theFactsTellWhatTheReplayTells() {
        val players = aBusyLog()
        val state = service.claimState()
        assertTrue(state.groups.isNotEmpty() && state.retracted.isNotEmpty() && state.closingByRun.isNotEmpty())
        for (me in players) {
            val (dto, facts) = factsOf(me)
            assertTrue(dto.claims.all { it.coordinates.isEmpty() })
            assertEquals(state.claims.map { it.seq to it.playerId }, facts.claims.map { it.seq to it.playerId })
            assertEquals(state.retracted, facts.retracted)
            assertEquals(state.effects.keys, facts.effects.keys)
            for (p in players) {
                assertEquals(playerStoryOf(p.id, state).entries, playerEntriesOf(p.id, facts))
            }
            for (run in state.claims.map { it.runId }.distinct()) {
                val told = runStoryOf(run, facts, me.id, now) { it }
                val replayed = runStoryOf(run, state, me.id, now) { it }
                assertEquals(replayed?.copy(claims = emptyList()), told?.copy(claims = emptyList()))
            }
            assertEquals(historyMarksOf(state, me.id), historyMarksOf(facts, me.id))
            assertEquals(recentRunsOf(state, me.id), recentRunsOf(facts, me.id))
            for (after in 0L..state.claims.last().seq) {
                assertEquals(
                    TakenNotices.collect(state.effects.values, me.id, after),
                    TakenNotices.collect(facts.effects.values, me.id, after),
                )
                assertEquals(
                    SharedNotices.collect(state, me.id, after, now),
                    SharedNotices.collect(facts, me.id, after, now),
                )
                assertEquals(
                    SharedNotices.matched(state, me.id, after, now),
                    SharedNotices.matched(facts, me.id, after, now),
                )
            }
        }
    }

    @Test
    fun theHistoryIndexCountsAsTheReplayedHistory() {
        val (ann) = aBusyLog()
        val replayed = service.claimState().history
        val index = factsOf(ann).second.historyIndex
        assertEquals(List(replayed.size, replayed::seqAt), List(index.size, index::seqAt))
        assertEquals(List(replayed.size, replayed::shownFrom), List(index.size, index::shownFrom))
        for (i in 0 until index.size) {
            val at = index.shownFrom(i)
            assertEquals(replayed.indexOf(index.seqAt(i)), index.indexOf(index.seqAt(i)))
            for (t in listOf(at - 1, at, at + MINUTE - 1, at + MINUTE)) {
                assertEquals(replayed.indexAt(t), index.indexAt(t))
            }
        }
        assertEquals(-1, index.indexOf(99))
    }

    @Test
    fun joinRequestsAndWhomIRanWithComeAlong() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        service.upload(ann, upload(square()))
        now += MINUTE
        assertEquals(1L, service.upload(bob, upload(square(10.0))).jointWith)
        // Alone after the dispute; Bob, who did not say so, may still ask Ann
        service.voidLink(ann, 2)
        val (mine, _) = factsOf(ann)
        assertTrue(mine.askJoin.isEmpty())
        val (theirs, _) = factsOf(bob)
        assertEquals(
            listOf(1L),
            theirs.askJoin
                .single()
                .candidates
                .map { it.seq },
        )
        val request = service.proposeJoin(bob, 2, 1)
        val (dto, facts) = factsOf(ann)
        assertEquals(listOf(request), dto.joinRequests)
        val state = service.claimState()
        assertTrue(JoinNotices.overlapM2(facts, request) > 10_000)
        assertEquals(JoinNotices.overlapM2(state, request), JoinNotices.overlapM2(facts, request))
        service.acceptJoin(ann, request.id)
        val (_, after) = factsOf(bob)
        assertEquals(JoinNotices.accepted(service.claimState(), bob.id, 0), JoinNotices.accepted(after, bob.id, 0))
        assertEquals(1, JoinNotices.acceptedStanding(after, bob.id, 0).size)
        assertTrue(after.askJoin.isEmpty())
    }

    @Test
    fun theTagChangesWhenRanWithSomeoneEndsByTheOthersLaterClaim() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        service.upload(ann, upload(square()))
        now += 10 * 60 * MINUTE
        service.upload(bob, upload(square(100.0)))
        now += 20 * 60 * MINUTE
        assertEquals(
            1,
            service
                .synced(ann)
                .facts.askJoin.size,
        )
        now += 5 * 60 * MINUTE
        assertTrue(
            service
                .synced(ann)
                .facts.askJoin
                .isEmpty(),
        )
    }

    @Test
    fun theTagStaysUntilSomethingChanges() {
        val (ann, _, cleo) = aBusyLog()
        val first = service.sync(ann, SyncRequest(lost = true)).parts
        val have = SyncRequest(first.mapValues { it.value.tag }, lost = true)

        fun changed() =
            service.sync(ann, have).parts.filter { (name, part) ->
                part !=
                    SyncPartDto(have.have[name].orEmpty())
            }
        assertTrue(changed().isEmpty())
        now += MINUTE
        assertEquals(setOf(SyncParts.SCORES), changed().keys)
        service.upload(cleo, upload(square(4_000.0)))
        // Cleo's land and the claims since, nothing of the others' land; no matter what a restart forgot
        val after = changed()
        assertEquals(1, after.values.count { it.lands != null })
        assertTrue(SyncParts.PAST !in after && SyncParts.LOST !in after)
        val merged = assertNotNull(SyncParts.merge(first, have, service.sync(ann, have)))
        assertEquals(service.synced(ann), SyncParts.world(merged))
        GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }).use { again ->
            assertEquals(
                after.keys,
                again
                    .sync(ann, have)
                    .parts
                    .filter { it.value.tag != have.have[it.key] }
                    .keys,
            )
        }
    }

    @Test
    fun theNewsOfAClaimLastADay() {
        val (ann, _, cleo) = aBusyLog()
        val seq =
            service
                .claimState()
                .claims
                .last { it.playerId == cleo.id }
                .seq
        assertNotNull(factsOf(cleo).first.news[seq]?.takenFrom)
        assertNull(factsOf(ann).first.news[seq])
        val tag = service.tagOf(cleo, SyncParts.MINE)
        now += DAY + HOUR
        assertNotEquals(tag, service.tagOf(cleo, SyncParts.MINE))
        assertTrue(factsOf(cleo).first.news.isEmpty())
    }

    @Test
    fun theScoresAreThoseOfTheTimelineWithEveryPastSeason() {
        val (ann) = aBusyLog()
        // Into the second month after
        now += 45 * DAY
        val scores = service.synced(ann).scores
        val timeline = service.claimState().timeline
        assertEquals(now, scores.atMs)
        assertEquals(service.standings(), scores.current)
        assertEquals(3, scores.current.rows.size)
        val past = Scoring.history(timeline, now)
        assertEquals(past.map { it.season.key }, scores.past.map { it.season })
        assertEquals(
            past.map { s -> s.rows.filter { it.shownTenths > 0 }.map { it.playerId to it.points } },
            scores.past.map { s -> s.rows.map { it.playerId to it.points } },
        )
        assertEquals(Season.of(now).previous().key, scores.past.first().season)
        val step = assertNotNull(scores.nextAging)
        assertTrue(step.m2 > 0 && step.polygons.isNotEmpty())
    }

    @Test
    fun theLostLandShowsForAWeek() {
        val ann = player("Ann")
        val bob = player("Bob", 1)
        service.upload(ann, upload(square()))
        assertTrue(assertNotNull(service.synced(ann).lost).polygons.isEmpty())
        now += DAY
        service.upload(bob, upload(square(100.0)))
        val lost = assertNotNull(service.synced(ann).lost).polygons
        val state = service.claimState()
        val expected = state.history.lostLand(ann.id, now - LOST_MS, state.territory)
        assertEquals(Areas.m2(expected), Areas.m2(GeoCodec.fromCoords(lost)), 100.0)
        assertTrue(assertNotNull(service.synced(bob).lost).polygons.isEmpty())
        val tag = service.tagOf(ann, SyncParts.LOST)
        // Another color takes no land
        service.changeColor(bob, 5)
        assertEquals(tag, service.tagOf(ann, SyncParts.LOST))
        now += 8 * DAY
        assertNotEquals(tag, service.tagOf(ann, SyncParts.LOST))
        assertTrue(assertNotNull(service.synced(ann).lost).polygons.isEmpty())
    }

    @Test
    fun theMapOfASyncIsTheMapWithoutTracks() {
        val (ann) = aBusyLog()
        val map = assertNotNull(service.mapView(ann).second)
        assertTrue(map.tracks.isNotEmpty())
        val synced = service.synced(ann).map

        fun List<LandDto>.byOwner() = associateBy { it.owners to it.agingPercent }
        assertEquals(map.lands.byOwner(), synced.lands.byOwner())
        assertEquals(map.copy(lands = emptyList(), tracks = emptyMap()), synced.copy(lands = emptyList()))
    }

    @Test
    fun gzipOnlyForWhoTakesIt() {
        assertTrue(takesGzip(listOf("gzip, deflate")))
        assertTrue(takesGzip(listOf("br;q=1.0, GZIP;q=0.5")))
        assertTrue(!takesGzip(listOf("gzip;q=0")))
        assertTrue(!takesGzip(listOf("identity")))
        assertTrue(!takesGzip(emptyList()))
    }
}
