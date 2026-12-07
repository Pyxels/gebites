package de.gebites.server

import de.gebites.core.api.JoinStatus
import de.gebites.core.api.RegisterRequest
import de.gebites.core.joint.LinkEvents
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

class DeleteRunTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private var diverged: Throwable? = null

    private fun service(): GameService =
        GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }, { diverged = it }).also { open += it }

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

    private fun GameService.row(id: String) = standings().rows.single { it.playerId == id }

    @Test
    fun deletingOwnRunGivesTheLandBack() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        s.upload(ann, upload(square()))
        now += 10 * MINUTE
        // Bob takes the east half of Ann's square, 150 m apart in time: no joint run
        val bobs = upload(square(100.0).map { it.copy(tMs = it.tMs + 5 * DAY) })
        val taken = s.upload(bob, bobs)
        assertEquals(setOf(ann.id), taken.takenFrom.keys)
        now += 60 * MINUTE
        val before = s.row(ann.id)
        assertEquals(20_000.0, before.areaM2, 400.0)
        val result = s.deleteRun(bob, bobs.id)
        assertEquals(bobs.id, result.runId)
        assertEquals(2L, result.claimSeq)
        assertEquals(now, result.deletedAtMs)
        val event = s.linksAfter(0).single()
        assertEquals(LinkEvents.RETRACT, event.kind)
        assertEquals(2L, event.claimSeq)
        assertNull(event.withSeq)
        assertEquals(bob.id, event.playerId)
        // The claim stays in the log, served without its land; replay skips it. The track is gone too
        assertEquals(2, s.claimsAfter(0).size)
        val served = s.claimsAfter(1).single()
        assertTrue(served.retracted)
        assertTrue(served.coordinates.isEmpty())
        Store.open(tmp.root.resolve("g.db").path).use { store ->
            assertEquals("[]", store.findRun(bobs.id)?.trackJson)
            assertEquals("[]", store.scalar("SELECT geometry_json FROM claims WHERE seq = 2"))
        }
        now += 2 * MINUTE
        val after = s.row(ann.id)
        assertEquals(40_000.0, after.areaM2, 400.0)
        assertEquals(0.0, s.row(bob.id).areaM2)
        assertEquals(0L, s.row(bob.id).points)
        // Ann held all of her land all along
        assertTrue(after.points >= before.points, "${after.points} < ${before.points}")
        // Uploading it again brings nothing back
        val again = s.upload(bob, bobs)
        assertTrue(again.deleted)
        assertNull(again.claim)
        assertEquals(2, s.claimsAfter(0).size)
        // A restart replays to the same state
        val standings = s.standings()
        s.close()
        open.clear()
        val t = service()
        assertEquals(standings, t.standings())
        assertEquals(served, t.claimsAfter(1).single())
        assertTrue(t.upload(bob, bobs).deleted)
        assertEquals(result, t.deleteRun(bob, bobs.id))
        assertEquals(1, t.linksAfter(0).size)
    }

    @Test
    fun onlyOwnRunsCanBeDeleted() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val run = upload(square())
        s.upload(ann, run)
        assertApi(404, "no_run") { s.deleteRun(bob, run.id) }
        assertApi(404, "no_run") { s.deleteRun(ann, UUID.randomUUID().toString()) }
        assertTrue(s.linksAfter(0).isEmpty())
    }

    @Test
    fun theWindowClosesAfterSevenDays() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(square())
        s.upload(ann, run)
        now += 8 * DAY
        assertApi(409, "delete_closed") { s.deleteRun(ann, run.id) }
        now -= DAY
        assertEquals(1L, s.deleteRun(ann, run.id).claimSeq)
    }

    @Test
    fun aFinishedSeasonStaysFrozen() {
        // 2026-11-30 12:00 UTC, the last day of November
        now = 1_796_040_000_000L
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(square())
        s.upload(ann, run)
        // Three days later December has begun: within 7 days, but November is final (48 hours after its end)
        now += 3 * DAY
        assertApi(409, "delete_closed") { s.deleteRun(ann, run.id) }
        // A day earlier November was still provisional
        now -= 2 * DAY
        assertEquals(1L, s.deleteRun(ann, run.id).claimSeq)
    }

    @Test
    fun deletingIsIdempotent() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(square())
        s.upload(ann, run)
        val first = s.deleteRun(ann, run.id)
        now += MINUTE
        assertEquals(first, s.deleteRun(ann, run.id))
        assertEquals(1, s.linksAfter(0).size)
        // Even after the window
        now += 30 * DAY
        assertEquals(first, s.deleteRun(ann, run.id))
    }

    @Test
    fun aRunWithoutLoopIsDeletedWithoutEvent() {
        val s = service()
        val ann = s.player("Ann", 0)
        val run = upload(outAndBack())
        assertEquals(0, s.upload(ann, run).loops)
        val result = s.deleteRun(ann, run.id)
        assertNull(result.claimSeq)
        assertTrue(s.linksAfter(0).isEmpty())
        assertTrue(s.upload(ann, run).deleted)
    }

    @Test
    fun aDeletedRootDissolvesItsGroup() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val anns = upload(square())
        s.upload(ann, anns)
        now += MINUTE
        val bobs = s.upload(bob, upload(square(10.0)))
        assertEquals(1L, bobs.jointWith)
        s.deleteRun(ann, anns.id)
        now += 2 * MINUTE
        assertEquals(0.0, s.row(ann.id).areaM2)
        assertEquals(40_000.0, s.row(bob.id).areaM2, 400.0)
        // Bob's run is solo now; Ann's claim is gone and cannot be disputed or joined
        assertApi(409, "not_joint") { s.voidLink(bob, 2) }
        assertApi(404, "no_claim") { s.voidLink(ann, 1) }
        assertApi(404, "no_claim") { s.proposeJoin(bob, 2, 1) }
        // After a restart the blanked claim replays the same
        val standings = s.standings()
        s.close()
        open.clear()
        val t = service()
        assertEquals(standings, t.standings())
        assertApi(409, "not_joint") { t.voidLink(bob, 2) }
        // A later run of Carol's together with Bob's is matched with his alone
        val cat = t.player("Cat", 2)
        now += MINUTE
        val cats = t.upload(cat, upload(square(5.0)))
        assertEquals(2L, cats.jointWith)
    }

    @Test
    fun deletedClaimsAreNeverMatched() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val anns = upload(square())
        s.upload(ann, anns)
        s.deleteRun(ann, anns.id)
        now += MINUTE
        // Run together with Ann's deleted run: solo
        val result = s.upload(bob, upload(square(10.0)))
        assertNull(result.jointWith)
        assertNull(assertNotNull(result.claim).jointWith)
    }

    @Test
    fun openJoinRequestsOfADeletedRunAreClosed() {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        s.upload(ann, upload(square()))
        now += MINUTE
        // Bob ran the same square later, out of the matching windows: no automatic match
        val bobs = upload(square().map { it.copy(tMs = it.tMs + 5 * DAY) })
        assertNull(s.upload(bob, bobs).jointWith)
        val request = s.proposeJoin(bob, 2, 1)
        s.deleteRun(bob, bobs.id)
        assertEquals(JoinStatus.EXPIRED, s.joinRequests(ann).single { it.id == request.id }.status)
        assertApi(409, "request_closed") { s.acceptJoin(ann, request.id) }
    }
}
