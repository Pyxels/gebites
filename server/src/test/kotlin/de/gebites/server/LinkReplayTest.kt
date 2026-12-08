package de.gebites.server

import de.gebites.core.api.JoinStatus
import de.gebites.core.api.RegisterRequest
import de.gebites.core.joint.LinkEvents
import de.gebites.core.territory.World
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A link event the replay refuses is never stored: the call fails and nothing changes, in memory or on disk. */
class LinkReplayTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private var diverged: Throwable? = null
    private var failReplay = false

    /** A replay with this claim fails. */
    private var badSeq: Long? = null

    private val path get() = tmp.root.resolve("g.db").path

    private fun service(): GameService =
        GameService(Store.open(path), "code", { now }, { diverged = it }, { c, l, m ->
            if (failReplay || c.any { it.seq == badSeq }) error("replay refused") else World.replay(c, l, landmarks = m)
        }).also { open += it }

    @After
    fun close() {
        open.forEach { it.close() }
        assertNull(diverged)
    }

    private fun restart(s: GameService): GameService {
        s.close()
        open.remove(s)
        return service()
    }

    private fun GameService.player(
        name: String,
        color: Int,
    ): PlayerRow = assertNotNull(authenticate(register(RegisterRequest(name, color, "code")).token))

    private fun storedLinks(): Int = Store.open(path).use { it.loadLinkEvents().size }

    /** Ann's square, then Bob's square 100 m east (half over it, not joint): claims 1 and 2. */
    private fun setUp(): Triple<GameService, PlayerRow, PlayerRow> {
        val s = service()
        val a = s.player("Ann", 0)
        val b = s.player("Bob", 1)
        s.upload(a, upload(square()))
        now += 60_000
        assertNull(s.upload(b, upload(square(100.0))).jointWith)
        now += 60_000
        return Triple(s, a, b)
    }

    @Test
    fun aJoinThatCannotBeAppliedIsNotStored() {
        val (s, a, b) = setUp()
        val request = s.proposeJoin(a, 1, 2)
        val standings = s.standings()
        failReplay = true
        assertFailsWith<IllegalStateException> { s.acceptJoin(b, request.id) }
        failReplay = false
        assertEquals(0, storedLinks())
        assertTrue(s.linksAfter(0).isEmpty())
        assertEquals(JoinStatus.OPEN, s.joinRequests(b).single().status)
        assertEquals(standings, s.standings())
        // A restart replays the same state, and the request can still be accepted
        val t = restart(s)
        assertEquals(JoinStatus.OPEN, t.joinRequests(b).single().status)
        assertEquals(LinkEvents.JOIN, t.acceptJoin(b, request.id).kind)
        assertEquals(1, storedLinks())
    }

    @Test
    fun aVoidThatCannotBeAppliedIsNotStored() {
        val (s, a, b) = setUp()
        s.acceptJoin(b, s.proposeJoin(a, 1, 2).id)
        val shared = s.standings()
        failReplay = true
        assertFailsWith<IllegalStateException> { s.voidLink(a, 2) }
        failReplay = false
        assertEquals(1, storedLinks())
        assertEquals(1, s.linksAfter(0).size)
        assertEquals(shared, s.standings())
        val t = restart(s)
        assertEquals(shared, t.standings())
        assertEquals(LinkEvents.VOID, t.voidLink(a, 2).kind)
        assertEquals(2, storedLinks())
    }

    @Test
    fun aDeletionThatCannotBeAppliedIsNotStored() {
        val (s, a, b) = setUp()
        val bobs = upload(square(150.0))
        val claim = assertNotNull(s.upload(b, bobs).claim)
        s.proposeJoin(a, 1, claim.seq)
        val standings = s.standings()
        failReplay = true
        assertFailsWith<IllegalStateException> { s.deleteRun(b, bobs.id) }
        failReplay = false
        assertEquals(0, storedLinks())
        assertFalse(s.claimsAfter(0).last().retracted)
        assertEquals(standings, s.standings())
        Store.open(path).use { store ->
            assertNull(store.findRunRef(bobs.id)?.deletedAtMs)
            assertTrue(store.findRun(bobs.id)!!.trackJson.length > 2)
        }
        // The open request stays open: closing it rolled back too
        assertEquals(JoinStatus.OPEN, s.joinRequests(a).single().status)
        val t = restart(s)
        assertFalse(t.upload(b, bobs).deleted)
        t.deleteRun(b, bobs.id)
        assertTrue(t.claimsAfter(0).last().retracted)
        assertEquals(1, storedLinks())
    }

    @Test
    fun anUnreadableClaimRowIsNamedAtStart() {
        val (s, _, _) = setUp()
        s.close()
        open.remove(s)
        Store.open(path).use { it.execute("UPDATE claims SET geometry_json = '{oops' WHERE seq = 2") }
        val e = assertFailsWith<UnreadableDataException> { service() }
        assertTrue("Claim seq 2 " in e.message.orEmpty(), e.message)
    }

    @Test
    fun aClaimTheReplayRefusesIsNamedAtStart() {
        val (s, a, _) = setUp()
        s.upload(a, upload(square(400.0)))
        s.close()
        open.remove(s)
        badSeq = 2
        val e = assertFailsWith<UnreadableDataException> { service() }
        assertTrue("claim seq 2 " in e.message.orEmpty(), e.message)
    }
}
