package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.JointKind
import de.gebites.core.api.RegisterRequest
import de.gebites.core.joint.LinkEvents
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 60 * 60 * 1000L

class JointServiceTest {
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

    private fun later(
        points: List<TrackPoint>,
        ms: Long,
    ) = points.map { it.copy(tMs = it.tMs + ms) }

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    private fun GameService.area(id: String) = standings().rows.single { it.playerId == id }.areaM2

    @Test
    fun runsRunTogetherShareTheLand() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        val first = s.upload(a, upload(square()))
        assertNull(first.jointWith)
        now += 60_000
        val second = s.upload(b, upload(square(10.0)))
        val claim = assertNotNull(second.claim)
        assertEquals(1L, claim.jointWith)
        assertEquals(JointKind.TOGETHER, claim.jointKind)
        assertEquals(1L, second.jointWith)
        assertEquals(listOf(a.id), second.sharedWith)
        assertTrue(second.sharedM2 > 30_000, "${second.sharedM2}")
        assertTrue(second.takenFrom.isEmpty(), "${second.takenFrom}")
        // Standings show the land of the last whole minute
        now += 120_000
        assertEquals(s.area(a.id), s.area(b.id), 2_000.0)
        assertEquals(claim, s.claimsAfter(1).single())
    }

    @Test
    fun theSameCourseAnHourLaterIsShared() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        now += HOUR
        val claim = assertNotNull(s.upload(b, upload(later(square(5.0), HOUR))).claim)
        assertEquals(1L, claim.jointWith)
        assertEquals(JointKind.COURSE, claim.jointKind)
    }

    @Test
    fun onlyOtherPlayersOfTheLastDayMatch() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        // The same player twice (say an import of a recorded run) is no joint run
        assertNull(s.upload(a, upload(square(5.0))).claim?.jointWith)
        now += 25 * HOUR
        assertNull(s.upload(b, upload(square(10.0))).claim?.jointWith)
    }

    @Test
    fun aThirdRunnerJoinsTheGroup() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        val c = s.player("Cat", 2)
        s.upload(a, upload(square()))
        s.upload(b, upload(square(10.0)))
        val third = s.upload(c, upload(square(5.0)))
        assertEquals(1L, third.jointWith)
        assertEquals(listOf(a.id, b.id).sorted(), third.sharedWith.sorted())
        // A later run of a member does not join the group again
        assertNull(s.upload(b, upload(square(15.0))).jointWith)
    }

    @Test
    fun aDisputeMakesBothRunsSolo() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        val c = s.player("Cat", 2)
        s.upload(a, upload(square()))
        val runB = upload(square(10.0))
        assertEquals(1L, s.upload(b, runB).jointWith)
        assertApi(404, "no_claim") { s.voidLink(a, 99) }
        // The root has no link of its own
        assertApi(409, "not_joint") { s.voidLink(a, 1) }
        assertApi(403, "not_member") { s.voidLink(c, 2) }
        now += HOUR
        val event = s.voidLink(a, 2)
        assertEquals(LinkEvents.VOID, event.kind)
        assertEquals(2L, event.claimSeq)
        assertEquals(a.id, event.playerId)
        assertEquals(now, event.atMs)
        // Idempotent
        assertEquals(event, s.voidLink(b, 2))
        assertEquals(listOf(event), s.linksAfter(0))
        assertEquals(emptyList(), s.linksAfter(event.seq))
        // The later run wins the overlap again
        assertTrue(s.area(a.id) < 10_000, "${s.area(a.id)}")
        // A re-upload of the run gets its result as it stands now: solo
        val again = s.upload(b, runB)
        assertNull(again.jointWith)
        assertEquals(emptyList(), again.sharedWith)
        assertTrue(again.takenFrom.getValue(a.id) > 30_000)
        val areas = s.standings().rows.associate { it.playerId to it.areaM2 }
        val links = s.linksAfter(0)
        s.close()
        open.clear()
        // A restart replays claims and link events to the same state
        val restarted = service()
        assertEquals(links, restarted.linksAfter(0))
        assertEquals(areas, restarted.standings().rows.associate { it.playerId to it.areaM2 })
    }

    @Test
    fun theDisputeWindowCloses() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        s.upload(b, upload(square(10.0)))
        now += 24 * HOUR + 1
        assertApi(409, "dispute_closed") { s.voidLink(b, 2) }
    }
}
