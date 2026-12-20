package de.gebites.server

import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkState
import de.gebites.core.api.PairRequest
import de.gebites.core.api.RegisterRequest
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.World
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdminTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private var diverged: Throwable? = null
    private val path get() = tmp.root.resolve("g.db").path

    private fun service(): GameService =
        GameService(Store.open(path), "code", { now }, { diverged = it }).also(open::add)

    @After
    fun close() {
        open.forEach { it.close() }
        assertNull(diverged)
    }

    /** Runs an admin command with the server stopped; its exit status and output. */
    private fun admin(vararg args: String): Pair<Int, String> {
        open.forEach { it.close() }
        open.clear()
        val bytes = ByteArrayOutputStream()
        val status =
            Store.open(path).use { store ->
                Admin(store, PrintStream(bytes, true), { now }, { c, l, m ->
                    replayedLandmarks = m
                    if (failReplay) error("replay refused") else World.replay(c, l, landmarks = m)
                }).run(args.toList())
            }
        return status to bytes.toString()
    }

    private var failReplay = false

    /** The approved landmarks the last admin replay was given. */
    private var replayedLandmarks: List<LandmarkPoint> = emptyList()

    @Test
    fun renameRevokeAndList() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, "code"))
        s.register(RegisterRequest("Bob", 1, "code"))
        s.upload(assertNotNull(s.authenticate(ann.token)), upload(square()))
        val (status, listed) = admin("players")
        assertEquals(0, status)
        assertTrue("${ann.player.id}  Ann  colour 0  tokens 1  runs 1" in listed, listed)
        assertEquals(1, admin("rename", "ann", "bob").first)
        assertEquals(1, admin("rename", "ann", " ").first)
        assertEquals(0, admin("rename", "ann", " Anna ").first)
        assertEquals("Anna", service().players().single { it.id == ann.player.id }.name)
        val t = service()
        val code = t.createPairing(assertNotNull(t.authenticateDevice(ann.token))).code
        t.pair(PairRequest(t.createPairing(assertNotNull(t.authenticateDevice(ann.token))).code, "Web"))
        val (devicesStatus, devices) = admin("devices", "Anna")
        assertEquals(0, devicesStatus, devices)
        assertEquals(2, devices.lines().count { "joined" in it }, devices)
        val web = Regex("[0-9a-f]{16}  Web  joined 2026-12-06T12:00:00Z  last seen 2026-12-06T12:00:00Z")
        assertTrue(web.containsMatchIn(devices), devices)
        assertEquals(0, admin("revoke-tokens", ann.player.id).first)
        val u = service()
        assertNull(u.authenticate(ann.token))
        // Its pairing codes went with the tokens
        assertEquals(403, assertFailsWith<ApiException> { u.pair(PairRequest(code)) }.status)
        assertTrue("has no signed-in device" in admin("devices", "Anna").second)
        assertEquals(1, admin("revoke-tokens", "Cat").first)
        assertEquals(Admin.EXIT_USAGE, admin("rename", "Ann").first)
    }

    @Test
    fun feedbackAdminsAreSetWithTheServerStoppedAndCountFromItsStart() {
        val bob = service().register(RegisterRequest("Bob", 1, "code"))
        assertEquals(0, admin("feedback-admin", "bob", "on").first)
        assertTrue("tokens 1  runs 0  feedback admin" in admin("players").second)
        assertEquals(true, assertNotNull(service().player(bob.player.id)).feedbackAdmin)
        assertEquals(0, admin("feedback-admin", bob.player.id, "off").first)
        assertEquals(false, assertNotNull(service().player(bob.player.id)).feedbackAdmin)
        assertEquals(1, admin("feedback-admin", "Cat", "on").first)
        assertEquals(Admin.EXIT_USAGE, admin("feedback-admin", "Bob", "yes").first)
    }

    @Test
    fun handoverToANewPhone() {
        val ann = service().register(RegisterRequest("Ann", 0, "code"))
        assertEquals(1, admin("handover", "Ann", "0").first)
        val (status, out) = admin("handover", "ＡＮＮ ", "2")
        assertEquals(0, status, out)
        val code = assertNotNull(Regex("code for Ann: ([a-z2-9]{10})").find(out)).groupValues[1]
        // Only the hash is stored
        Store.open(path).use { assertEquals(sha256(code), it.loadHandovers().single().codeHash) }
        val s = service()
        assertFailsWith<ApiException> { s.register(RegisterRequest("Ann", 4, "code")) }
        now += 2 * 60 * 60 * 1000L
        val moved = s.register(RegisterRequest("Ann", 4, code))
        assertEquals(ann.player, moved.player)
    }

    @Test
    fun aRemovalThatCannotBeReplayedChangesNothing() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, "code"))
        s.upload(assertNotNull(s.authenticate(ann.token)), upload(square()))
        failReplay = true
        val (status, out) = admin("remove", "Ann")
        assertEquals(1, status)
        assertTrue("nothing changed" in out, out)
        failReplay = false
        val t = service()
        assertNotNull(t.authenticate(ann.token))
        assertTrue(t.claimsAfter(0).none { it.retracted })
        assertTrue(t.linksAfter(0).isEmpty())
    }

    @Test
    fun removeGivesTheLandBackAndSignsOut() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, "code"))
        val bob = s.register(RegisterRequest("Bob", 1, "code"))
        val a = assertNotNull(s.authenticate(ann.token))
        val b = assertNotNull(s.authenticate(bob.token))
        s.upload(a, upload(square()))
        now += 60_000
        val bobs = s.upload(b, upload(square(100.0).map { it.copy(tMs = it.tMs + 5 * 24 * 3_600_000L) }))
        s.upload(b, upload(outAndBack()))
        now += 60_000
        s.proposeJoin(a, 1, assertNotNull(bobs.claim).seq)
        val code = s.createPairing(assertNotNull(s.authenticateDevice(bob.token))).code
        val (status, out) = admin("remove", "Bob")
        assertEquals(0, status, out)
        assertTrue("2 runs deleted" in out, out)
        val t = service()
        assertNull(t.authenticate(bob.token))
        // Nobody joins as Bob with a code from before
        assertEquals(403, assertFailsWith<ApiException> { t.pair(PairRequest(code)) }.status)
        now += 60_000
        val rows = t.standings().rows.associateBy { it.playerId }
        assertEquals(40_000.0, rows.getValue(ann.player.id).areaM2, 400.0)
        assertEquals(0.0, rows.getValue(bob.player.id).areaM2)
        assertTrue(t.claimsAfter(0).last().retracted)
        assertTrue(t.joinRequests(a).none { it.status == "open" })
        // Idempotent: nothing left to delete
        assertTrue("0 runs deleted" in admin("remove", bob.player.id).second)
    }

    @Test
    fun removeRetractsBothClaimsOfAClosedRun() {
        val s = service()
        val ann = s.register(RegisterRequest("Ann", 0, "code"))
        val a = assertNotNull(s.authenticate(ann.token))
        val run = upload(lateStart())
        s.upload(a, run)
        val closing = s.closeRun(a, run.id).claim
        s.upload(a, upload(square(1_000.0)))
        val (status, out) = admin("remove", "Ann")
        assertEquals(0, status, out)
        assertTrue("2 runs deleted" in out, out)
        val t = service()
        assertEquals(setOf(closing.seq, closing.seq + 1), t.linksAfter(0).map { it.claimSeq }.toSet())
        assertTrue(t.claimsAfter(0).all { it.retracted })
        now += 60_000
        val row = t.standings().rows.single()
        assertEquals(0.0, row.areaM2)
    }

    @Test
    fun removeWithdrawsPendingLandmarksAndKeepsApprovedOnes() {
        val s = service()
        val p = LocalProjection(52.5, 13.4)

        fun at(xM: Double) = LandmarkProposal(UUID.randomUUID().toString(), "Mill", "windmill", p.lon(xM), p.lat(0.0))

        val ann = assertNotNull(s.authenticate(s.register(RegisterRequest("Ann", 0, "code")).token))
        val bob = assertNotNull(s.authenticate(s.register(RegisterRequest("Bob", 1, "code")).token))
        val cat = assertNotNull(s.authenticate(s.register(RegisterRequest("Cat", 2, "code")).token))
        s.upload(bob, upload(square()))
        val approved = s.proposeLandmark(bob, at(0.0))
        s.voteLandmark(ann, approved.id, true)
        s.voteLandmark(cat, approved.id, true)
        val bobsPending = s.proposeLandmark(bob, at(1_000.0))
        s.voteLandmark(cat, bobsPending.id, true)
        val annsPending = s.proposeLandmark(ann, at(2_000.0))
        s.voteLandmark(bob, annsPending.id, true)
        s.voteLandmark(cat, annsPending.id, false)
        val (status, out) = admin("remove", "Bob")
        assertEquals(0, status, out)
        assertTrue("1 pending landmark proposals withdrawn" in out, out)
        // The check replayed with the approved landmark, as the server does at start
        assertEquals(listOf(approved.id), replayedLandmarks.map { it.id })
        val t = service()
        val left = t.landmarks().associateBy { it.id }
        assertEquals(setOf(approved.id, annsPending.id), left.keys)
        assertEquals(LandmarkState.APPROVED, left.getValue(approved.id).state)
        assertEquals(listOf(cat.id), left.getValue(annsPending.id).votes.map { it.playerId })
        // Bob's vote is gone: Cat's yes and another one approve
        val dan = assertNotNull(t.authenticate(t.register(RegisterRequest("Dan", 3, "code")).token))
        t.voteLandmark(cat, annsPending.id, true)
        assertEquals(LandmarkState.PENDING, t.landmarks().first { it.id == annsPending.id }.state)
        assertEquals(LandmarkState.APPROVED, t.voteLandmark(dan, annsPending.id, true).state)
    }
}
