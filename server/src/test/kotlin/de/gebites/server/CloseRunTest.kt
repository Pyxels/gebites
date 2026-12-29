package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRefusals
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RunUpload
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.joint.LinkEvents
import de.gebites.core.loop.LoopClosing
import de.gebites.core.score.Season
import de.gebites.core.territory.ReplayedLog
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

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** Closing a run's loop by hand (rule 21): `POST /runs/{id}/close`. */
class CloseRunTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()

    private fun service(): GameService =
        GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }).also { open += it }

    /** The server stopped and started again on the same database. */
    private fun restart(): GameService {
        open.forEach { it.close() }
        open.clear()
        return service()
    }

    @After
    fun close() {
        open.forEach { it.close() }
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

    /** [id]'s land a minute later (standings count claims accepted before now). */
    private fun GameService.area(id: String): Double {
        now += MINUTE
        return standings().rows.single { it.playerId == id }.areaM2
    }

    /**
     * A 100 m block (1 ha) beside the start closes on its own; then the run goes round the 300 m square and ends 91 m
     * from its start.
     */
    private fun blockThenLateStart(): List<TrackPoint> =
        trackM(
            listOf(
                91.0 to 0.0,
                91.0 to 100.0,
                191.0 to 100.0,
                191.0 to 0.0,
                130.0 to 0.0,
                300.0 to 0.0,
                300.0 to 300.0,
                0.0 to 300.0,
                0.0 to 0.0,
            ),
        )

    @Test
    fun closingABigLoopBesideASmallOneMakesOneLoop() {
        val s = service()
        val ann = s.player("Ann", 0)
        val block = listOf(91.0 to 0.0, 91.0 to -60.0, 151.0 to -60.0, 151.0 to 0.0, 91.0 to 0.0)
        val run = upload(trackM(block + listOf(300.0 to 0.0, 300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0)))
        assertEquals(1, s.upload(ann, run).loops)
        assertEquals(0, s.closeRun(ann, run.id).loops)
        val view = assertNotNull(s.runView(ann, run.id).body)
        assertEquals(1, view.loops)
        assertEquals(0, view.closed?.loops)
    }

    /** [points] five days later: never matched with runs of now. */
    private fun later(points: List<TrackPoint>) = points.map { it.copy(tMs = it.tMs + 5 * DAY) }

    @Test
    fun aRunEndingNinetyOneMetresFromItsStartIsClosed() {
        val s = service()
        val ann = s.player("Ann", 0)
        val points = lateStart()
        val run = upload(points)
        // The watch started late: the run ends 91 m from its start and claims nothing
        val uploaded = s.upload(ann, run)
        assertEquals(0, uploaded.loops)
        assertNull(uploaded.claim)
        now += 10 * MINUTE
        val result = s.closeRun(ann, run.id)
        assertEquals(run.id, result.runId)
        assertEquals(1, result.loops)
        assertEquals(91.0, result.lineM, 0.5)
        assertEquals(now, result.acceptedAtMs)
        val claim = result.claim
        assertEquals(
            ClaimDto(1, ann.id, run.id, now, claim.coordinates, closing = true, runEndedAtMs = run.endedAtMs),
            claim,
        )
        // Exactly the land the phone works out with the same function
        val predicted = LoopClosing.addedLand(LoopClosing.of(points), Geo.EMPTY)
        assertEquals(GeoCodec.toCoords(predicted), claim.coordinates)
        assertEquals(90_000.0, result.claimM2, 900.0)
        assertEquals(result.claimM2, result.gainedM2, 1.0)
        assertTrue(result.takenFrom.isEmpty())
        // On the map and in the log
        assertEquals(result.claimM2, s.area(ann.id), 1.0)
        assertEquals(listOf(claim), s.claimsAfter(0))
        assertTrue(s.linksAfter(0).isEmpty())
    }

    @Test
    fun closingDoesNotBringADetourBack() {
        // A block that closes on its own and has a detour, then on round a square only the line back closes
        val s = service()
        val ann = s.player("Ann", 0)
        val block = listOf(0.0 to 0.0, 300.0 to 0.0) + detour() + listOf(300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0)
        val points = trackM(block + listOf(0.0 to -300.0, 300.0 to -300.0, 300.0 to -100.0))
        val run = upload(points)
        val own = assertNotNull(s.upload(ann, run).claim)
        assertEquals(1, own.coordinates.size)
        val result = s.closeRun(ann, run.id)
        assertEquals(1, result.claim.coordinates.size)
        // The line back starts 100 m off the block, and closes the loop where it comes within 50 m of it
        assertEquals(78_750.0, Areas.m2(GeoCodec.fromCoords(result.claim.coordinates)), 1_000.0)
        // A street up and back 15 m apart, on a square only the line back closes: thin, but over 0.1 ha
        val look = listOf(420.0 to 165.0, 420.0 to 240.0, 420.0 to 165.0)
        val street = listOf(300.0 to 150.0, 620.0 to 150.0, 620.0 to 165.0) + look + (300.0 to 165.0)
        val around = listOf(91.0 to 0.0, 300.0 to 0.0) + street + listOf(300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0)
        val again = upload(later(trackM(around)))
        now += 5 * DAY
        val uploaded = s.upload(ann, again)
        assertEquals(0, uploaded.loops)
        assertNull(uploaded.claim)
        val closed = s.closeRun(ann, again.id)
        assertEquals(1, closed.loops)
        assertEquals(1, closed.claim.coordinates.size)
        assertEquals(90_000.0, Areas.m2(GeoCodec.fromCoords(closed.claim.coordinates)), 500.0)
    }

    @Test
    fun theLineBackOfARunThatClosedOnlyAThinLoopClosesOne() {
        val s = service()
        val ann = s.player("Ann", 0)
        // A loop of 1.4 ha, 15 m wide (with a look into a side street), then on around a square only the line closes
        val thin = listOf(0.0 to 0.0, 1_000.0 to 0.0, 1_000.0 to 15.0, 100.0 to 15.0, 100.0 to 90.0, 100.0 to 15.0)
        val points = trackM(thin + listOf(0.0 to 15.0, 0.0 to -300.0, 300.0 to -300.0, 300.0 to -91.0))
        val run = upload(points)
        val uploaded = s.upload(ann, run)
        assertEquals(0, uploaded.loops)
        assertNull(uploaded.claim)
        assertTrue(
            LoopClosing
                .of(points)
                .loops
                .single()
                .addedM2 > 10_000.0,
        )
        assertEquals(1, s.closeRun(ann, run.id).loops)
        val view = assertNotNull(s.runView(ann, run.id).body)
        // The run closed one in all
        assertEquals(1, view.loops)
        assertEquals(1, view.closed?.loops)
    }

    @Test
    fun closingIsIdempotent() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        val first = s.closeRun(ann, run.id)
        now += MINUTE
        assertEquals(first, s.closeRun(ann, run.id))
        assertEquals(1, s.claimsAfter(0).size)
        // A restart restores the closing claim of the run
        val t = restart()
        assertEquals(first, t.closeRun(ann, run.id))
        // Even after the window
        now += 30 * DAY
        assertEquals(first, t.closeRun(ann, run.id))
        assertEquals(1, t.claimsAfter(0).size)
    }

    @Test
    fun onlyOwnUndeletedRunsInTheirWindowAreClosed() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val run = upload(lateStart())
        s.upload(ann, run)
        assertApi(404, CloseRefusals.NO_RUN) { s.closeRun(bob, run.id) }
        assertApi(404, CloseRefusals.NO_RUN) { s.closeRun(ann, UUID.randomUUID().toString()) }
        now += 8 * DAY
        assertApi(409, CloseRefusals.CLOSE_CLOSED) { s.closeRun(ann, run.id) }
        val deleted = upload(lateStart(1_000.0))
        s.upload(ann, deleted)
        s.deleteRun(ann, deleted.id)
        assertApi(409, CloseRefusals.RUN_DELETED) { s.closeRun(ann, deleted.id) }
        assertTrue(s.claimsAfter(0).isEmpty())
    }

    @Test
    fun aFinishedSeasonCannotBeClosed() {
        // 2026-11-30 12:00 UTC, the last day of November
        now = 1_796_040_000_000L
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        // Within 7 days, but November is final on the 3rd of December
        now += 3 * DAY
        assertApi(409, CloseRefusals.CLOSE_CLOSED) { s.closeRun(ann, run.id) }
        now -= 2 * DAY
        assertTrue(s.closeRun(ann, run.id).claim.closing)
    }

    @Test
    fun nothingToCloseIsRefused() {
        val s = service()
        val ann = s.player("Ann", 0)
        // Ends at its start
        val square = upload(square())
        assertNotNull(s.upload(ann, square).claim)
        assertApi(422, CloseRefusals.NOTHING_TO_CLOSE) { s.closeRun(ann, square.id) }
        // 300 m out, back 2 m beside the way out, ending 60 m from the start: the line back adds a sliver only
        val sliver = upload(trackM(listOf(0.0 to 0.0, 300.0 to 0.0, 300.0 to 2.0, 60.0 to 2.0)))
        s.upload(ann, sliver)
        assertApi(422, CloseRefusals.NOTHING_TO_CLOSE) { s.closeRun(ann, sliver.id) }
        assertEquals(1, s.claimsAfter(0).size)
    }

    @Test
    fun theRunsOwnClaimStaysAndLandTakenFromItStaysTaken() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val points = blockThenLateStart()
        val run = upload(points)
        val own = assertNotNull(s.upload(ann, run).claim)
        assertEquals(10_000.0, s.area(ann.id), 200.0)
        now += 10 * MINUTE
        // Bob takes most of Ann's block (x 100 to 191) and more of the square, and the 9 m strip of it he leaves
        // (rule 33): all of it
        val bobs = s.upload(bob, upload(later(square(100.0))))
        assertNull(bobs.jointWith)
        assertEquals(10_000.0, bobs.takenFrom.getValue(ann.id), 200.0)
        now += 10 * MINUTE
        val result = s.closeRun(ann, run.id)
        // The square minus Ann's stored block: the block's land Bob took (with the strip) stays his, the rest of his he loses
        val predicted = LoopClosing.addedLand(LoopClosing.of(points), GeoCodec.fromCoords(own.coordinates))
        assertEquals(GeoCodec.toCoords(predicted), result.claim.coordinates)
        assertEquals(80_000.0, result.claimM2, 900.0)
        assertEquals(setOf(bob.id), result.takenFrom.keys)
        assertEquals(40_000.0 - 9_100.0, result.takenFrom.getValue(bob.id), 600.0)
        assertEquals(10_000.0, s.area(bob.id), 200.0)
        assertEquals(80_000.0, s.area(ann.id), 900.0)
        // Ann's own claim is as it was
        assertEquals(own, s.claimsAfter(0).first())
        assertEquals(own.seq + 2, result.claim.seq)
    }

    @Test
    fun deletingAClosedRunRetractsBothClaims() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val run = upload(blockThenLateStart())
        val own = assertNotNull(s.upload(ann, run).claim)
        now += MINUTE
        s.upload(bob, upload(later(square(100.0))))
        now += MINUTE
        val closing = s.closeRun(ann, run.id).claim
        now += MINUTE
        val result = s.deleteRun(ann, run.id)
        assertEquals(own.seq to closing.seq, result.claimSeq to result.closingSeq)
        val events = s.linksAfter(0)
        assertEquals(listOf(LinkEvents.RETRACT, LinkEvents.RETRACT), events.map { it.kind })
        assertEquals(listOf(own.seq, closing.seq), events.map { it.claimSeq })
        // The land is back with Bob, both claims served blank
        assertEquals(0.0, s.area(ann.id))
        assertEquals(40_000.0, s.area(bob.id), 400.0)
        val served = s.claimsAfter(0).filter { it.runId == run.id }
        assertEquals(listOf(true, true), served.map { it.retracted && it.coordinates.isEmpty() })
        assertEquals(listOf(false, true), served.map { it.closing })
        // Idempotent, also after a restart
        now += MINUTE
        assertEquals(result, s.deleteRun(ann, run.id))
        val standings = s.standings()
        val t = restart()
        assertEquals(standings, t.standings())
        assertEquals(result, t.deleteRun(ann, run.id))
        assertEquals(2, t.linksAfter(0).size)
        assertApi(409, CloseRefusals.RUN_DELETED) { t.closeRun(ann, run.id) }
    }

    @Test
    fun aRunWithOnlyAClosingClaimIsDeletedWithOneEvent() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        val closing = s.closeRun(ann, run.id).claim
        val result = s.deleteRun(ann, run.id)
        assertNull(result.claimSeq)
        assertEquals(closing.seq, result.closingSeq)
        assertEquals(listOf(closing.seq), s.linksAfter(0).map { it.claimSeq })
        assertEquals(0.0, s.area(ann.id))
    }

    @Test
    fun aClosingClaimIsNeverMatchedNorJoined() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val anns = upload(lateStart())
        s.upload(ann, anns)
        val closing = s.closeRun(ann, anns.id).claim
        now += MINUTE
        // Bob ran the same course at the same time: Ann's run has only its closing claim, so Bob runs solo
        val bobs = s.upload(bob, upload(lateStart()))
        assertNull(bobs.jointWith)
        assertEquals(0, bobs.loops)
        assertNull(bobs.claim)
        // A run of Bob's on Ann's closed land would be a candidate, but closing claims never are
        val square = assertNotNull(s.upload(bob, upload(later(square(50.0)))).claim)
        assertNull(square.jointWith)
        assertApi(409, "not_candidate") { s.proposeJoin(bob, square.seq, closing.seq) }
        assertApi(409, "not_candidate") { s.proposeJoin(ann, closing.seq, square.seq) }
    }

    @Test
    fun aLaterRunTogetherJoinsTheRunsOwnClaimNeverItsClosingClaim() {
        val s = service()
        val ann = s.player("Ann", 0)
        val cat = s.player("Cat", 2)
        val points = blockThenLateStart()
        val anns = upload(points)
        val own = assertNotNull(s.upload(ann, anns).claim)
        val closing = s.closeRun(ann, anns.id).claim
        now += MINUTE
        val cats = s.upload(cat, upload(points))
        assertEquals(own.seq, cats.jointWith)
        assertEquals(own.seq, assertNotNull(cats.claim).jointWith)
        assertApi(409, "not_candidate") { s.proposeJoin(cat, assertNotNull(cats.claim).seq, closing.seq) }
    }

    @Test
    fun uploadingAClosedRunAgainReturnsItsOriginalResult() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(blockThenLateStart())
        val first = s.upload(ann, run)
        s.closeRun(ann, run.id)
        now += MINUTE
        assertEquals(first, s.upload(ann, run))
        assertEquals(first, restart().upload(ann, run))
    }

    @Test
    fun aDeletionWhileClosingWins() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        // The run is deleted after the first checks, while the line is worked out
        s.betweenCloseLocks = { s.deleteRun(ann, run.id) }
        assertApi(409, CloseRefusals.RUN_DELETED) { s.closeRun(ann, run.id) }
        assertTrue(s.claimsAfter(0).isEmpty())
        assertTrue(s.linksAfter(0).isEmpty())
    }

    @Test
    fun aSecondCloseWhileClosingGetsTheFirstClaim() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        var first: CloseRunResult? = null
        // Another close of the same run comes in between the two lock sections and is stored first
        s.betweenCloseLocks = {
            s.betweenCloseLocks = {}
            first = s.closeRun(ann, run.id)
        }
        val second = s.closeRun(ann, run.id)
        assertEquals(assertNotNull(first), second)
        assertEquals(listOf(second.claim), s.claimsAfter(0))
    }

    @Test
    fun theWindowClosingWhileClosingRefuses() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        now += 7 * DAY - MINUTE
        s.betweenCloseLocks = { now += 2 * MINUTE }
        assertApi(409, CloseRefusals.CLOSE_CLOSED) { s.closeRun(ann, run.id) }
        assertTrue(s.claimsAfter(0).isEmpty())
    }

    @Test
    fun aClosingClaimThatCannotBeAppliedIsNotStored() {
        // A world that has seen a later seq already refuses the next claim
        val s =
            GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }, { c, l, m, _ ->
                ReplayedLog.of(c + ClaimDto(1_000, "x", "x", 0, emptyList(), retracted = true), l, m)
            }).also { open += it }
        val ann = s.player("Ann", 0)
        val run = upload(lateStart())
        s.upload(ann, run)
        assertApi(503, "claim_failed") { s.closeRun(ann, run.id) }
        // Neither in memory nor on disk, and the server goes on
        assertTrue(s.claimsAfter(0).isEmpty())
        Store.open(tmp.root.resolve("g.db").path).use { assertTrue(it.loadClaims().isEmpty()) }
        // A run whose own claim cannot be applied is not stored either, so it can come again
        val loop = upload(square())
        assertApi(503, "claim_failed") { s.upload(ann, loop) }
        Store.open(tmp.root.resolve("g.db").path).use { assertEquals(null, it.findRun(loop.id)) }
    }

    @Test
    fun aNovemberRunClosedOnTheFirstOfDecemberCountsInDecember() {
        // 2026-11-30 12:00 UTC, the last day of November
        now = 1_796_040_000_000L
        val november = Season.of(now)
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(blockThenLateStart())
        val own = assertNotNull(s.upload(ann, run).claim)
        // A day later December has begun; November is not final yet (48 hours)
        now += DAY
        val december = Season.of(now)
        assertTrue(december > november)
        val novemberBefore = s.standings(november)
        val result = s.closeRun(ann, run.id)
        assertEquals(december, Season.of(result.acceptedAtMs))
        assertEquals(novemberBefore, s.standings(november))
        now += MINUTE
        val inDecember =
            s
                .standings(december)
                .rows
                .single()
                .areaM2
        assertEquals(10_000.0 + result.claimM2, inDecember, 300.0)
        // Deleting is still allowed and retracts both
        val deleted = s.deleteRun(ann, run.id)
        assertEquals(own.seq to result.claim.seq, deleted.claimSeq to deleted.closingSeq)
        now += MINUTE
        assertEquals(
            0.0,
            s
                .standings(december)
                .rows
                .single()
                .areaM2,
        )
    }

    @Test
    fun afterAPauseResumedFarAwayTheLineGoesToTheLastPartsStart() {
        val s = service()
        val ann = s.player("Ann", 0)
        // 300 m out and back, a pause, then 1 km east the late started square: its line goes to where it resumed
        val first = outAndBack()
        val shift = first.last().tMs + MINUTE - first.first().tMs
        val points = first + lateStart(1_000.0).map { it.copy(tMs = it.tMs + shift) }
        val starts = listOf(first.size)
        val run = RunUpload(UUID.randomUUID().toString(), points.first().tMs, points.last().tMs, points, false, starts)
        assertNull(s.upload(ann, run).claim)
        val result = s.closeRun(ann, run.id)
        assertEquals(91.0, result.lineM, 0.5)
        assertEquals(1, result.loops)
        assertEquals(90_000.0, result.claimM2, 900.0)
        val predicted = LoopClosing.addedLand(LoopClosing.of(points, starts), Geo.EMPTY)
        assertEquals(GeoCodec.toCoords(predicted), result.claim.coordinates)
        // All of it lies in the second part, east of x = 1000 m
        val west = LocalProjection(52.5, 13.4).lon(995.0)
        assertTrue(GeoCodec.fromCoords(result.claim.coordinates).envelopeInternal.minX > west)
    }
}
