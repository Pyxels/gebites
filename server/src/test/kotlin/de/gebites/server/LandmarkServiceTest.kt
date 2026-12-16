package de.gebites.server

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.landmark.Landmarks
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 24 * 60 * 60 * 1000L

/** Proposing landmarks, voting on them, and the bonus their approval adds to the standings. */
class LandmarkServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private var diverged: Throwable? = null
    private var failReplayWithLandmarks = false

    /** Metres east and north of the test tracks' origin. */
    private val proj = LocalProjection(52.5, 13.4)

    private fun service(): GameService =
        GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }, { diverged = it }, { c, l, m ->
            if (failReplayWithLandmarks &&
                m.isNotEmpty()
            ) {
                error("replay refused")
            } else {
                World.replay(c, l, landmarks = m)
            }
        }).also { open += it }

    @After
    fun close() {
        open.forEach { it.close() }
        assertNull(diverged)
    }

    private fun GameService.player(
        name: String,
        color: Int,
    ): PlayerRow = assertNotNull(authenticate(register(RegisterRequest(name, color, "code")).token))

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    private fun proposal(
        xM: Double,
        yM: Double = 100.0,
        name: String = "Old Mill",
        icon: String = "windmill",
        id: String = UUID.randomUUID().toString(),
    ) = LandmarkProposal(id, name, icon, proj.lon(xM), proj.lat(yM))

    @Test
    fun proposingChecksTheRules() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        assertApi(400, "bad_json") { s.proposeLandmark(ann, proposal(0.0, id = "not-a-uuid")) }
        assertApi(400, "bad_name") { s.proposeLandmark(ann, proposal(0.0, name = "  ")) }
        assertApi(400, "bad_name") { s.proposeLandmark(ann, proposal(0.0, name = "a".repeat(41))) }
        assertApi(400, "bad_icon") { s.proposeLandmark(ann, proposal(0.0, icon = "spaceport")) }
        assertApi(400, "bad_position") {
            s.proposeLandmark(ann, LandmarkProposal(UUID.randomUUID().toString(), "Pole", "flag", 0.0, 89.0))
        }
        val first = proposal(0.0, name = "  Old   Mill ")
        val stored = s.proposeLandmark(ann, first)
        assertEquals(
            LandmarkDto(first.id, "Old Mill", "windmill", first.lon, first.lat, ann.id, now, state = "pending"),
            stored,
        )
        // A retry returns the stored proposal; another player's proposal with that id is a conflict
        now += 1_000
        assertEquals(stored, s.proposeLandmark(ann, first))
        assertApi(409, "landmark_conflict") { s.proposeLandmark(bob, first) }
        // 300 m from a pending proposal, whoever proposes
        assertApi(409, "too_close") { s.proposeLandmark(bob, proposal(299.0)) }
        s.proposeLandmark(bob, proposal(301.0))
        // At most three pending proposals per player
        s.proposeLandmark(ann, proposal(1_000.0))
        s.proposeLandmark(ann, proposal(2_000.0))
        assertApi(429, "too_many_pending") { s.proposeLandmark(ann, proposal(3_000.0)) }
        s.proposeLandmark(bob, proposal(3_000.0))
        assertEquals(5, s.landmarks().size)
    }

    @Test
    fun twoYesVotesApproveAndTheHolderEarnsTheBonus() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val dan = s.player("Dan", 3)
        // Ann holds the 200 m square; the landmark lies in its middle
        s.upload(ann, upload(square()))
        val l = s.proposeLandmark(ann, proposal(100.0))
        assertApi(403, "own_proposal") { s.voteLandmark(ann, l.id, true) }
        assertApi(404, "no_landmark") { s.voteLandmark(bob, "nope", true) }
        now += 1_000
        assertEquals(LandmarkState.PENDING, s.voteLandmark(bob, l.id, true).state)
        // Bob changes his mind; one no vote does not end the proposal
        now += 1_000
        s.voteLandmark(bob, l.id, false)
        now += 1_000
        assertEquals(LandmarkState.PENDING, s.voteLandmark(cat, l.id, true).state)
        now += 1_000
        val approvedAt = now
        val approved = s.voteLandmark(bob, l.id, true)
        assertEquals(LandmarkState.APPROVED to approvedAt, approved.state to approved.approvedAtMs)
        assertEquals(
            listOf(LandmarkVoteDto(bob.id, true, approvedAt), LandmarkVoteDto(cat.id, true, approvedAt - 1_000)),
            approved.votes,
        )
        assertApi(409, "not_pending") { s.voteLandmark(dan, l.id, true) }
        // A day later Ann has 20 points more than her land alone gives
        now += DAY
        val ann1 = s.standings().rows.single { it.playerId == ann.id }
        val withoutBonus =
            Scoring
                .standings(World.replay(s.claimsAfter(0)).timeline, Season.of(now), now)
                .rows
                .single { it.playerId == ann.id }
        assertEquals(withoutBonus.points + 20, ann1.points)
        assertEquals(withoutBonus.areaM2, ann1.areaM2)
        // The row carries the bonus as land and the score in tenths, for the web app
        assertEquals(200_000.0, ann1.bonusM2)
        assertEquals(ann1.points * 10, ann1.shownTenths)
        // The same after a restart: approval and votes are stored
        s.close()
        open.clear()
        val again = service()
        assertEquals(s.standings(), again.standings())
        assertEquals(listOf(approved), again.landmarks())
    }

    @Test
    fun theLandmarkChangesHandsWithTheLand() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        s.upload(ann, upload(square()))
        val l = s.proposeLandmark(cat, proposal(150.0))
        s.voteLandmark(ann, l.id, true)
        s.voteLandmark(bob, l.id, true)
        // Half a day for Ann, then Bob's square from 100 m east takes the point
        now += DAY / 2
        val bobRun = upload(square(100.0))
        s.upload(bob, bobRun)
        now += DAY / 2
        val rows = s.standings().rows.associateBy { it.playerId }
        val plain =
            Scoring
                .standings(World.replay(s.claimsAfter(0)).timeline, Season.of(now), now)
                .rows
                .associate { it.playerId to it.exactPoints }
        assertEquals(plain.getValue(ann.id) + 10, rows.getValue(ann.id).points.toDouble(), 1.0)
        assertEquals(plain.getValue(bob.id) + 10, rows.getValue(bob.id).points.toDouble(), 1.0)
        // Bob deletes his run: the landmark was Ann's all along
        s.deleteRun(bob, bobRun.id)
        val after = s.standings().rows.associateBy { it.playerId }
        assertTrue(after.getValue(ann.id).points > rows.getValue(ann.id).points + 9)
        assertEquals(0L, after.getValue(bob.id).points)
    }

    @Test
    fun aProposalExpiresAfterSevenDays() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val l = s.proposeLandmark(ann, proposal(0.0))
        s.voteLandmark(bob, l.id, true)
        now += Landmarks.EXPIRES_AFTER_MS - 1
        assertEquals(LandmarkState.PENDING, s.landmarks().single().state)
        now += 1
        assertApi(409, "not_pending") { s.voteLandmark(cat, l.id, true) }
        // Gone from the sync, and the place is free again
        assertEquals(emptyList(), s.landmarks())
        // But Ann's own sync still has it for 30 days: it keeps her new ones away
        assertEquals(LandmarkState.EXPIRED, s.landmarks(ann.id).single().state)
        assertEquals(emptyList(), s.landmarks(bob.id))
        s.proposeLandmark(cat, proposal(10.0))
        // The expired one no longer counts toward Ann's pending proposals
        repeat(3) { s.proposeLandmark(ann, proposal(1_000.0 * (it + 1))) }
        now += Landmarks.REPROPOSE_AFTER_MS
        assertTrue(s.landmarks(ann.id).none { it.id == l.id })
    }

    @Test
    fun twoNoVotesRejectAndFreeTheSlotAndTheSpot() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cleo", 2)
        val dan = s.player("Dan", 3)
        s.upload(ann, upload(square()))
        val l = s.proposeLandmark(ann, proposal(100.0))
        repeat(2) { s.proposeLandmark(ann, proposal(1_000.0 * (it + 1))) }
        assertApi(429, "too_many_pending") { s.proposeLandmark(ann, proposal(5_000.0)) }
        now += 1_000
        assertEquals(LandmarkState.PENDING, s.voteLandmark(bob, l.id, false).state)
        now += 1_000
        // One no, one yes: still open; the second no rejects it
        assertEquals(LandmarkState.PENDING, s.voteLandmark(dan, l.id, true).state)
        now += 1_000
        val rejectedAt = now
        val rejected = s.voteLandmark(cat, l.id, false)
        assertEquals(LandmarkState.REJECTED to rejectedAt, rejected.state to rejected.rejectedAtMs)
        assertNull(rejected.approvedAtMs)
        // Decided: no vote changes it, not even a change of mind
        assertApi(409, "not_pending") { s.voteLandmark(bob, l.id, true) }
        assertApi(409, "not_pending") { s.voteLandmark(dan, l.id, true) }
        // It never counts
        now += DAY
        val ann1 = s.standings().rows.single { it.playerId == ann.id }
        val plain =
            Scoring
                .standings(World.replay(s.claimsAfter(0)).timeline, Season.of(now), now)
                .rows
                .single { it.playerId == ann.id }
        assertEquals(plain.points, ann1.points)
        assertEquals(0.0, ann1.bonusM2)
        // Ann's slot is free at once, and the spot keeps nobody away, Ann neither
        s.proposeLandmark(ann, proposal(110.0))
        assertApi(429, "too_many_pending") { s.proposeLandmark(ann, proposal(5_000.0)) }
        s.proposeLandmark(bob, proposal(5_000.0, yM = 500.0))
        // Only Ann sees it, for 30 days, and only when she asks for rejected ones (an older app does not)
        assertTrue(s.landmarks().none { it.id == l.id })
        assertTrue(s.landmarks(bob.id).none { it.id == l.id })
        assertTrue(s.landmarks(ann.id, withRejected = false).none { it.id == l.id })
        assertEquals(LandmarkState.REJECTED, s.landmarks(ann.id).single { it.id == l.id }.state)
        // Stored: the same after a restart
        s.close()
        open.clear()
        val again = service()
        assertEquals(rejected, again.landmarks(ann.id).single { it.id == l.id })
        now = rejectedAt + Landmarks.ENDED_SHOWN_MS
        assertTrue(again.landmarks(ann.id).none { it.id == l.id })
    }

    @Test
    fun ofTwoDecidingVotesAtOnceOnlyOneDecides() {
        repeat(20) {
            val s = service()
            val ann = s.player("Ann$it", 0)
            val bob = s.player("Bob$it", 1)
            val cat = s.player("Cleo$it", 2)
            val dan = s.player("Dan$it", 3)
            val eve = s.player("Eve$it", 4)
            val l = s.proposeLandmark(ann, proposal(100.0 + it * 1_000.0))
            s.voteLandmark(bob, l.id, true)
            s.voteLandmark(cat, l.id, false)
            val start = java.util.concurrent.CountDownLatch(1)
            val answers = java.util.concurrent.ConcurrentLinkedQueue<String>()
            val threads =
                listOf(dan to true, eve to false).map { (p, yes) ->
                    Thread {
                        start.await()
                        try {
                            answers += s.voteLandmark(p, l.id, yes).state
                        } catch (e: ApiException) {
                            answers += e.code
                        }
                    }.also { t -> t.start() }
                }
            start.countDown()
            threads.forEach { t -> t.join() }
            val decided = answers.filter { a -> a != "not_pending" }
            assertEquals(1, decided.size, "$answers")
            assertTrue("not_pending" in answers)
            val stored = s.landmarks(ann.id).single { x -> x.id == l.id }
            assertEquals(decided.single(), stored.state)
            assertTrue((stored.approvedAtMs == null) != (stored.rejectedAtMs == null))
            s.close()
            open.clear()
            // A fresh database for the next round
            tmp.root
                .listFiles()
                ?.filter { f -> f.name.startsWith("g.db") }
                ?.forEach { f -> f.delete() }
        }
    }

    @Test
    fun anApprovalTheWorldCannotReplayIsNotStored() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val l = s.proposeLandmark(ann, proposal(0.0))
        s.voteLandmark(bob, l.id, true)
        failReplayWithLandmarks = true
        assertFailsWith<IllegalStateException> { s.voteLandmark(cat, l.id, true) }
        assertEquals(LandmarkState.PENDING, s.landmarks().single().state)
        assertEquals(
            listOf(bob.id),
            s
                .landmarks()
                .single()
                .votes
                .map { it.playerId },
        )
        failReplayWithLandmarks = false
        s.close()
        open.clear()
        val again = service()
        assertEquals(
            listOf(bob.id),
            again
                .landmarks()
                .single()
                .votes
                .map { it.playerId },
        )
        assertEquals(LandmarkState.APPROVED, again.voteLandmark(cat, l.id, true).state)
    }

    @Test
    fun theSyncListsApprovedAndPendingWithTheirVotes() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val expired = s.proposeLandmark(cat, proposal(2_000.0))
        now += 1_000
        val approved = s.proposeLandmark(ann, proposal(0.0))
        s.voteLandmark(bob, approved.id, true)
        s.voteLandmark(cat, approved.id, true)
        val pending = s.proposeLandmark(bob, proposal(1_000.0))
        s.voteLandmark(cat, pending.id, false)
        assertEquals(3, s.landmarks().size)
        now = expired.proposedAtMs + Landmarks.EXPIRES_AFTER_MS
        val list = s.landmarks()
        assertEquals(
            listOf(approved.id to LandmarkState.APPROVED, pending.id to LandmarkState.PENDING),
            list.map { it.id to it.state },
        )
        assertEquals(listOf(bob.id, cat.id), list[0].votes.map { it.playerId })
        assertEquals(listOf(LandmarkVoteDto(cat.id, false, pending.proposedAtMs)), list[1].votes)
    }

    @Test
    fun aClockThatSteppedBackNeverApprovesIntoThePast() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val l = s.proposeLandmark(cat, proposal(100.0))
        s.voteLandmark(bob, l.id, true)
        now += 60 * 60_000
        val claimAt = assertNotNull(s.upload(ann, upload(square())).claim).acceptedAtMs
        // The server's clock steps back an hour
        now -= 60 * 60_000
        val approved = s.voteLandmark(ann, l.id, true)
        assertEquals(claimAt, approved.approvedAtMs)
        assertEquals(now, approved.votes.last().atMs)
    }

    /**
     * The phone as `ClaimLog` keeps it: claims applied one by one as they arrive, a full replay (with the approved
     * landmarks) when link events or the approved landmarks change.
     */
    private class Phone(
        private val s: GameService,
    ) {
        private var claims = emptyList<ClaimDto>()
        private var links = emptyList<LinkEventDto>()
        private var scored = emptyList<LandmarkPoint>()
        private var world = World(checkpoints = CheckpointPolicy())

        fun sync() {
            val fresh = s.claimsAfter(claims.lastOrNull()?.seq ?: 0)
            claims = claims + fresh
            fresh.forEach(world::apply)
            val newLinks = s.linksAfter(0)
            val newScored = Landmarks.scored(s.landmarks())
            if (newLinks != links || newScored.toSet() != scored.toSet()) {
                links = newLinks
                scored = newScored
                world = World.replay(claims, links, CheckpointPolicy(), scored)
            }
        }

        fun holder(id: String): String? = world.landmarkHolders()[id]?.owners?.key

        fun points(now: Long): Map<String, Long> =
            Scoring.standings(world.timeline, Season.of(now), now).rows.associate { it.playerId to it.points }
    }

    @Test
    fun serverAndPhoneAgreeOnTheStandings() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val dan = s.player("Dan", 3)
        val phone = Phone(s)

        fun agree(why: String) {
            phone.sync()
            now += 3 * 60 * 60_000
            val server =
                s
                    .standings()
                    .rows
                    .filter { it.points > 0 }
                    .associate { it.playerId to it.points }
            assertEquals(server, phone.points(now).filterValues { it > 0 }, why)
        }
        s.upload(ann, upload(square()))
        // A landmark in the middle of Ann's square
        val l = s.proposeLandmark(cat, proposal(100.0))
        s.voteLandmark(bob, l.id, true)
        agree("pending")
        s.voteLandmark(dan, l.id, true)
        agree("approved, Ann holds it")
        // Bob ran with Ann: the point is shared
        val bobs = assertNotNull(s.upload(bob, upload(square(10.0))).claim)
        assertEquals(1L, bobs.jointWith)
        agree("shared")
        // Ann says they did not run together: Bob's later run takes the point alone, from the start
        s.voteLandmark(ann, s.proposeLandmark(dan, proposal(2_000.0)).id, true)
        s.voidLink(ann, bobs.seq)
        agree("disputed")
        // Bob deletes his run: Ann held it all along
        s.deleteRun(bob, bobs.runId)
        agree("deleted")
        assertTrue(phone.points(now).getValue(ann.id) > 0)
        // Cat's and Dan's land 30 m apart, and a landmark half way: equally near, Dan's land newer
        val cats = assertNotNull(s.upload(cat, upload(square(1_000.0))).claim)
        now += 60_000
        val dans = assertNotNull(s.upload(dan, upload(square(1_230.0))).claim)
        val catEast = GeoCodec.fromCoords(cats.coordinates).envelopeInternal.maxX
        val danWest = GeoCodec.fromCoords(dans.coordinates).envelopeInternal.minX
        val between =
            LandmarkProposal(UUID.randomUUID().toString(), "Gap", "gate", (catEast + danWest) / 2, proj.lat(100.0))
        val near = s.proposeLandmark(ann, between)
        s.voteLandmark(bob, near.id, true)
        s.voteLandmark(dan, near.id, true)
        agree("equally near")
        assertEquals(dan.id, phone.holder(near.id))
        // Dan deletes his run: Cat's land is the nearest left
        s.deleteRun(dan, dans.runId)
        agree("the next nearest")
        assertEquals(cat.id, phone.holder(near.id))
    }
}
