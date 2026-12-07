package de.gebites.server

import de.gebites.core.api.JoinStatus
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.StandingsDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.score.Season
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** A season stays open 48 hours after its end (disputes, joins, deletions change it), then it is final. */
class SeasonFinalityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = Season(2026, 11)

    /** 22:00 Berlin on Nov 30: the claims of these tests land in November's last hours. */
    private var now = nov.endMs - 2 * HOUR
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

    /** Each player's land at the season's end (its points of a few hours are below one). */
    private fun StandingsDto.land() = rows.associate { it.playerId to it.areaM2 }

    @Test
    fun theStandingsAreProvisionalForTwoDays() {
        val s = service()
        val a = s.player("Ann", 0)
        s.upload(a, upload(square()))
        assertFalse(s.standings(nov).ended)
        now = nov.endMs + HOUR
        assertTrue(s.standings(nov).ended)
        assertFalse(s.standings(nov).final)
        now = nov.finalAtMs
        assertTrue(s.standings(nov).ended)
        assertTrue(s.standings(nov).final)
    }

    @Test
    fun deletingInTheGraceChangesLastMonthThenItIsFinal() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        val first = upload(square())
        val second = upload(square(100.0))
        s.upload(a, first)
        s.upload(b, second)
        now = nov.finalAtMs - MINUTE
        val before = s.standings(nov).land()
        assertNotNull(s.deleteRun(b, second.id).claimSeq)
        val after = s.standings(nov).land()
        assertNotEquals(before, after)
        assertEquals(0.0, after.getValue(b.id))
        // Final: Ann's run stays, and November with it
        now = nov.finalAtMs
        assertApi(409, "delete_closed") { s.deleteRun(a, first.id) }
        assertEquals(after, s.standings(nov).land())
        assertEquals(1, s.linksAfter(0).size)
    }

    @Test
    fun aDisputeInTheGraceChangesLastMonth() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        assertEquals(1L, s.upload(b, upload(square(10.0))).jointWith)
        now = nov.endMs + 12 * HOUR
        val shared = s.standings(nov).land()
        assertEquals(LinkEvents.VOID, s.voidLink(a, 2).kind)
        // Bob's later run wins the overlap again: Ann scores less for November
        val solo = s.standings(nov).land()
        assertTrue(solo.getValue(a.id) < shared.getValue(a.id), "$solo vs $shared")
        assertFalse(s.standings(nov).final)
    }

    @Test
    fun aJoinInTheGraceChangesLastMonthAndIsFinalAfterIt() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        now += MINUTE
        assertNull(s.upload(b, upload(square(100.0))).jointWith)
        // Asked and accepted the next day, within the 24 hours of the later claim
        now = nov.endMs + 20 * HOUR
        val solo = s.standings(nov).land()
        val request = s.proposeJoin(a, 1, 2)
        now += HOUR
        assertEquals(LinkEvents.JOIN, s.acceptJoin(b, request.id).kind)
        assertEquals(JoinStatus.ACCEPTED, s.joinRequests(a).single().status)
        val joint = s.standings(nov).land()
        assertTrue(joint.getValue(a.id) > solo.getValue(a.id), "$joint vs $solo")
        // Once November is final the join stays (its 24 hours are over by then too)
        now = nov.finalAtMs
        assertApi(409, "dispute_closed") { s.voidLink(a, 2) }
        assertEquals(joint, s.standings(nov).land())
        assertTrue(s.standings(nov).final)
        assertEquals(1, s.linksAfter(0).size)
    }

    /**
     * The latest dispute real data allows: Bob's claim in the last millisecond of November, joined at the end of its
     * 24 hours, disputed at the end of the join's 24 hours. Still within the grace: accepted.
     */
    @Test
    fun theLatestPossibleDisputeIsAccepted() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        now = nov.endMs - 2 * MINUTE
        s.upload(a, upload(square()))
        now = nov.endMs - 1
        assertNull(s.upload(b, upload(square(100.0))).jointWith)
        now += 23 * HOUR
        val request = s.proposeJoin(a, 1, 2)
        now = nov.endMs - 1 + 24 * HOUR
        val join = s.acceptJoin(b, request.id)
        now = join.atMs + 24 * HOUR
        assertTrue(now < nov.finalAtMs)
        assertEquals(LinkEvents.VOID, s.voidLink(a, 2).kind)
    }

    @Test
    fun aFinalSeasonSurvivesARestart() {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        s.upload(b, upload(square(10.0)))
        now = nov.finalAtMs + HOUR
        assertApi(409, "dispute_closed") { s.voidLink(b, 2) }
        val standings = s.standings(nov)
        s.close()
        open.clear()
        assertEquals(standings, service().standings(nov))
    }
}
