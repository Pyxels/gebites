package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.RegisterRequest
import de.gebites.core.joint.LinkEvents
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOUR = 60 * 60 * 1000L

class JoinRequestsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()

    private fun service(): GameService =
        GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }).also { open += it }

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

    private fun GameService.claim(
        p: PlayerRow,
        points: List<TrackPoint>,
    ): Long = assertNotNull(upload(p, upload(points)).claim).seq

    private fun GameService.area(id: String) = standings().rows.single { it.playerId == id }.areaM2

    /** Ann's square, then Bob's square 100 m east (half over it, not matched as joint): claims 1 and 2. */
    private fun setUp(): Triple<GameService, PlayerRow, PlayerRow> {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        assertEquals(1L, s.claim(a, square()))
        now += 60_000
        val second = s.upload(b, upload(square(100.0)))
        assertEquals(2L, second.claim?.seq)
        assertNull(second.jointWith)
        return Triple(s, a, b)
    }

    @Test
    fun proposeAcceptAndTheLandIsShared() {
        val (s, a, b) = setUp()
        now += 120_000
        assertTrue(s.area(a.id) < 25_000)
        val request = s.proposeJoin(a, 1, 2)
        assertEquals(JoinStatus.OPEN, request.status)
        assertEquals(b.id, request.toPlayerId)
        assertEquals(request.createdAtMs + 24 * HOUR, request.expiresAtMs)
        assertEquals(listOf(request), s.joinRequests(b))
        assertEquals(listOf(request), s.joinRequests(a))
        assertApi(403, "not_recipient") { s.acceptJoin(a, request.id) }
        now += HOUR
        val event = s.acceptJoin(b, request.id)
        assertEquals(LinkEvents.JOIN, event.kind)
        assertEquals(2L to 1L, event.claimSeq to event.withSeq)
        assertEquals(listOf(event), s.linksAfter(0))
        // Retroactive: Ann holds her whole square again, shared where Bob's overlaps
        assertTrue(s.area(a.id) > 38_000, "${s.area(a.id)}")
        assertEquals(JoinStatus.ACCEPTED, s.joinRequests(a).single().status)
        assertApi(409, "request_closed") { s.acceptJoin(b, request.id) }
        // Already one group: no new request
        assertApi(409, "not_candidate") { s.proposeJoin(b, 2, 1) }
        // A restart keeps requests and the shared land
        val areas = s.standings().rows.associate { it.playerId to it.areaM2 }
        s.close()
        open.clear()
        val again = service()
        assertEquals(JoinStatus.ACCEPTED, again.joinRequests(a).single().status)
        assertEquals(areas, again.standings().rows.associate { it.playerId to it.areaM2 })
    }

    @Test
    fun onlyTheOwnerProposesOncePerPair() {
        val (s, a, b) = setUp()
        val c = s.player("Cat", 2)
        assertApi(404, "no_claim") { s.proposeJoin(a, 1, 99) }
        assertApi(403, "not_owner") { s.proposeJoin(c, 1, 2) }
        assertApi(403, "not_owner") { s.proposeJoin(b, 1, 2) }
        s.proposeJoin(a, 1, 2)
        assertApi(409, "request_open") { s.proposeJoin(a, 1, 2) }
        assertApi(409, "request_open") { s.proposeJoin(b, 2, 1) }
        assertTrue(s.joinRequests(c).isEmpty())
    }

    @Test
    fun declineIsFinalAndANewRequestMayFollow() {
        val (s, a, b) = setUp()
        val request = s.proposeJoin(a, 1, 2)
        assertApi(403, "not_recipient") { s.declineJoin(a, request.id) }
        val declined = s.declineJoin(b, request.id)
        assertEquals(JoinStatus.DECLINED, declined.status)
        assertEquals(declined, s.declineJoin(b, request.id))
        assertApi(409, "request_closed") { s.acceptJoin(b, request.id) }
        assertTrue(s.linksAfter(0).isEmpty())
        // Ann may not ask again; Bob may (say he tapped Decline by mistake)
        assertApi(409, "request_declined") { s.proposeJoin(a, 1, 2) }
        assertEquals(JoinStatus.OPEN, s.proposeJoin(b, 2, 1).status)
    }

    @Test
    fun aRequestExpiresAlsoWhenThatCannotBeStored() {
        val (s, a, b) = setUp()
        s.proposeJoin(a, 1, 2)
        val db = "jdbc:sqlite:${tmp.root.resolve("g.db").path}"
        DriverManager.getConnection(db).use { c ->
            c.createStatement().use {
                it.execute(
                    "CREATE TRIGGER full BEFORE UPDATE ON join_requests BEGIN SELECT RAISE(ABORT, 'disk full'); END",
                )
            }
        }
        now += 24 * HOUR
        assertEquals(JoinStatus.EXPIRED, s.joinRequests(a).single().status)
        assertEquals(JoinStatus.EXPIRED, s.joinRequests(b).single().status)
        // And at the next start too
        assertEquals(JoinStatus.EXPIRED, service().joinRequests(a).single().status)
    }

    @Test
    fun requestsExpireAfterADay() {
        val (s, a, b) = setUp()
        val request = s.proposeJoin(a, 1, 2)
        now += 24 * HOUR
        assertApi(409, "request_closed") { s.acceptJoin(b, request.id) }
        assertEquals(JoinStatus.EXPIRED, s.joinRequests(a).single().status)
        // Decided over a day ago: no longer listed
        now += 24 * HOUR + 1
        assertTrue(s.joinRequests(a).isEmpty())
    }

    @Test
    fun pairsWithoutOverlapOrTooFarApartAreRefused() {
        val (s, a, b) = setUp()
        now += 60_000
        val far = s.claim(b, square(1_000.0))
        assertApi(409, "not_candidate") { s.proposeJoin(a, 1, far) }
        now += 25 * HOUR
        val late = s.claim(b, square(50.0))
        assertApi(409, "not_candidate") { s.proposeJoin(a, 1, late) }
    }

    @Test
    fun aDisputedPairCanBeJoinedAgainAndDisputedWithinADayOfTheJoin() {
        val (s, a, b) = setUp()
        s.acceptJoin(b, s.proposeJoin(a, 1, 2).id)
        s.voidLink(a, 2)
        assertTrue(s.linksAfter(0).last().kind == LinkEvents.VOID)
        now += 10 * HOUR
        val event = s.acceptJoin(a, s.proposeJoin(b, 2, 1).id)
        assertEquals(LinkEvents.JOIN, event.kind)
        // 33 hours after the claims, 23 after the join: still open
        now += 23 * HOUR
        assertEquals(LinkEvents.VOID, s.voidLink(b, 2).kind)
        // Bob's claim is over a day old now: no joins any more
        assertApi(409, "not_candidate") { s.proposeJoin(a, 1, 2) }
    }

    @Test
    fun aJoinCanBeDisputedForADay() {
        val (s, a, b) = setUp()
        s.acceptJoin(b, s.proposeJoin(a, 1, 2).id)
        now += 24 * HOUR + 1
        assertApi(409, "dispute_closed") { s.voidLink(a, 2) }
    }

    @Test
    fun aRequestOfAClaimOverADayOldCannotBeAccepted() {
        val (s, a, b) = setUp()
        now += 23 * HOUR
        val request = s.proposeJoin(a, 1, 2)
        now += 2 * HOUR
        assertApi(409, "not_candidate") { s.acceptJoin(b, request.id) }
        assertEquals(JoinStatus.DECLINED, s.joinRequests(a).single().status)
        assertTrue(s.linksAfter(0).isEmpty())
    }

    @Test
    fun aMemberOfAnotherGroupIsNoCandidate() {
        val (s, a, _) = setUp()
        // Cat ran with Bob: her claim 3 is in his group
        val c = s.player("Cat", 2)
        assertEquals(2L, s.upload(c, upload(square(105.0))).jointWith)
        assertApi(409, "not_candidate") { s.proposeJoin(a, 1, 3) }
    }

    @Test
    fun onlyOneOfTwoJoinsOfTheSameLaterClaimApplies() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        val c = s.player("Cat", 2)
        assertEquals(1L, s.claim(a, square()))
        now += 60_000
        assertEquals(2L, s.claim(c, square(-100.0)))
        now += 60_000
        val late = s.upload(b, upload(square(50.0)))
        assertEquals(3L, late.claim?.seq)
        assertNull(late.jointWith)
        val toAnn = s.proposeJoin(b, 3, 1)
        val toCat = s.proposeJoin(b, 3, 2)
        s.acceptJoin(a, toAnn.id)
        // Claim 3 is in Ann's group now: Cat's join would pull it out
        assertApi(409, "not_candidate") { s.acceptJoin(c, toCat.id) }
        assertEquals(JoinStatus.DECLINED, s.joinRequests(c).single().status)
        assertEquals(1, s.linksAfter(0).size)
    }

    @Test
    fun atMostTwentyOpenRequests() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.claim(a, square())
        val bobs = (0..GameService.MAX_OPEN_REQUESTS).map { k -> s.claim(b, square(100.0 + k)) }
        bobs.dropLast(1).forEach { s.proposeJoin(a, 1, it) }
        assertApi(429, "rate_limited") { s.proposeJoin(a, 1, bobs.last()) }
    }
}
