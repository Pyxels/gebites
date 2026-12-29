package de.gebites.server

import de.gebites.core.PlayerPalette
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RunUpload
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.imports.Imports
import de.gebites.core.loop.LoopDetector
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.territory.World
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

class GameServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()

    private fun service(): GameService =
        GameService(Store.open(tmp.root.resolve("g.db").path), INVITE, { now }).also { open += it }

    @After
    fun close() {
        open.forEach { it.close() }
    }

    private fun GameService.join(
        name: String,
        color: Int,
    ) = register(RegisterRequest(name, color, INVITE))

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    @Test
    fun register() {
        val s = service()
        val ann = s.join("Ann", 0)
        assertEquals("Ann", ann.player.name)
        assertTrue(ann.token.length >= 43)
        val stored = Store.open(tmp.root.resolve("g.db").path).use { it.scalar("SELECT token_hash FROM tokens") }
        assertNotEquals(ann.token, stored)
        assertEquals(sha256(ann.token), stored)
        assertApi(403, "bad_invite") { s.register(RegisterRequest("Bob", 1, "nope")) }
        assertApi(409, "name_taken") { s.join("ann", 1) }
        assertApi(409, "name_taken") { s.join("  ANN ", 1) }
        assertApi(400, "bad_name") { s.join("   ", 1) }
        assertApi(400, "bad_name") { s.join("a".repeat(17), 1) }
        assertApi(400, "bad_color") { s.join("Bob", PlayerPalette.size) }
        assertApi(400, "bad_color") { s.join("Bob", -1) }
        val bob = s.join("Bob", 1)
        // Colours may repeat
        val cat = s.join("Cat", 0)
        assertEquals(0, cat.player.colorIndex)
        assertEquals(listOf(ann.player, bob.player, cat.player), s.players())
    }

    @Test
    fun noPlayerLimit() {
        val s = service()
        val joined = (0 until 20).map { s.join("P$it", it % PlayerPalette.size).player }
        assertEquals(joined, s.players())
        assertEquals((0 until 20).map { it % PlayerPalette.size }, s.players().map { it.colorIndex })
    }

    @Test
    fun changeColor() {
        val s = service()
        val annToken = s.join("Ann", 0).token
        val ann = assertNotNull(s.authenticate(annToken))
        s.join("Bob", 1)
        val changed = s.changeColor(ann, 1)
        assertEquals(1, changed.colorIndex)
        assertEquals(listOf(1, 1), s.players().map { it.colorIndex })
        assertEquals(
            1,
            s
                .standings()
                .rows
                .single { it.playerId == ann.id }
                .colorIndex,
        )
        assertEquals(1, s.authenticate(annToken)?.colorIndex)
        // The same colour again is a no-op, from a stale row too
        assertEquals(changed, s.changeColor(ann, 1))
        assertApi(400, "bad_color") { s.changeColor(ann, PlayerPalette.size) }
        assertApi(400, "bad_color") { s.changeColor(ann, -1) }
        s.close()
        val again = service()
        assertEquals(listOf(1, 1), again.players().map { it.colorIndex })
        assertEquals(1, again.authenticate(annToken)?.colorIndex)
    }

    @Test
    fun unicodeNamesShareAKey() {
        val s = service()
        s.join("Ann", 0)
        assertApi(409, "name_taken") { s.join("\uFF21\uFF4E\uFF4E", 1) }
        assertApi(400, "bad_name") { s.join("An\u200Bn", 1) }
        assertEquals("Ära", s.join("A\u0308ra", 1).player.name)
        assertApi(409, "name_taken") { s.join("ÄRA", 2) }
    }

    @Test
    fun retriedRegistrationReturnsTheSamePlayer() {
        val s = service()
        val first = s.register(RegisterRequest("Ann", 0, INVITE, REG))
        // The response got lost: the phone retries with the same id
        now += 60_000
        val again = s.register(RegisterRequest("ann ", 0, INVITE, REG))
        assertEquals(first.player, again.player)
        assertNotEquals(first.token, again.token)
        // Both tokens work: a late original must not lock out the token the phone saved
        assertEquals(first.player.id, s.authenticate(first.token)?.id)
        assertEquals(first.player.id, s.authenticate(again.token)?.id)
        assertEquals(1, s.players().size)
        assertApi(409, "registration_conflict") { s.register(RegisterRequest("Bob", 1, INVITE, REG)) }
        assertApi(403, "bad_invite") { s.register(RegisterRequest("Ann", 0, "nope", REG)) }
        assertApi(400, "bad_json") { s.register(RegisterRequest("Bob", 1, INVITE, "reg-1")) }
        assertApi(400, "bad_json") { s.register(RegisterRequest("Bob", 1, INVITE, REG.uppercase())) }
        // The id is stored hashed
        val stored =
            Store
                .open(
                    tmp.root.resolve("g.db").path,
                ).use { it.scalar("SELECT registration_hash FROM players") }
        assertEquals(sha256(REG), stored)
        // After a restart too, and all tokens survive it
        s.close()
        open.clear()
        val restarted = service()
        val third = restarted.register(RegisterRequest("Ann", 0, INVITE, REG))
        assertEquals(first.player, third.player)
        listOf(first, again, third).forEach { assertEquals(first.player.id, restarted.authenticate(it.token)?.id) }
    }

    @Test
    fun registrationRepeatsOnlyWithinAnHour() {
        val s = service()
        s.register(RegisterRequest("Ann", 0, INVITE, REG))
        now += GameService.REGISTRATION_REPEAT_MS + 1
        assertApi(409, "name_taken") { s.register(RegisterRequest("Ann", 0, INVITE, REG)) }
        assertEquals(1, s.players().size)
    }

    @Test
    fun limiterSweepsIdleKeys() {
        val limiter = FailureLimiter({ now }, max = 2, sweepAbove = 3)
        repeat(3) { assertTrue(limiter.attempt("k$it", failed = true)) }
        assertEquals(3, limiter.size)
        now += 60_001
        assertTrue(limiter.attempt("new", failed = true))
        assertEquals(1, limiter.size)
        assertTrue(limiter.attempt("new", failed = true))
        assertFalse(limiter.attempt("new", failed = false))
    }

    @Test
    fun wrongInviteCodesAreRateLimited() {
        val s = service()
        repeat(10) { assertApi(403, "bad_invite") { s.register(RegisterRequest("Ann", 0, "nope"), "1.2.3.4") } }
        assertApi(429, "rate_limited") { s.register(RegisterRequest("Ann", 0, INVITE), "1.2.3.4") }
        // Another address is not affected
        s.register(RegisterRequest("Bob", 1, INVITE), "5.6.7.8")
        now += 10 * 60_000L + 1
        assertEquals("Ann", s.register(RegisterRequest("Ann", 0, INVITE), "1.2.3.4").player.name)
    }

    @Test
    fun wrongInviteCodesCountPerIpv6Prefix() {
        val s = service()
        // Ten addresses of one /64, written differently
        repeat(10) {
            assertApi(403, "bad_invite") { s.register(RegisterRequest("Ann", 0, "nope"), "2001:db8:1:2::${it + 1}") }
        }
        assertApi(429, "rate_limited") { s.register(RegisterRequest("Ann", 0, INVITE), "2001:0db8:1:2:ffff::9") }
        // The next /64 is another client
        assertEquals("Ann", s.register(RegisterRequest("Ann", 0, INVITE), "2001:db8:1:3::1").player.name)
    }

    @Test
    fun wrongInviteCodesHaveAnOverallCap() {
        val limits = InviteLimits({ now }, perClient = 2, overall = 5)
        repeat(5) { assertTrue(limits.attempt("10.0.0.$it", failed = true)) }
        // Nobody gets through now, not even with the right code
        assertFalse(limits.attempt("10.0.1.1", failed = false))
        now += 60 * 60_000L + 1
        assertTrue(limits.attempt("10.0.1.1", failed = false))
    }

    @Test
    fun inviteKeys() {
        assertEquals("1.2.3.4", inviteKey("1.2.3.4"))
        assertEquals("1.2.3.4", inviteKey("::ffff:1.2.3.4"))
        assertEquals("2001:db8:1:2::/64", inviteKey("2001:db8:1:2:aaaa:bbbb:cccc:dddd"))
        assertEquals("2001:db8:0:0::/64", inviteKey("[2001:db8::1]"))
        assertEquals("not-an-ip", inviteKey("not-an-ip"))
    }

    @Test
    fun aHandoverCodeWithThePlayersNameRegistersOnceInTime() {
        val s = service()
        val ann = s.join("Ann", 0)
        s.join("Bob", 1)
        val path = tmp.root.resolve("g.db").path
        Store.open(path).use { it.putHandover(Handover(ann.player.id, sha256("handover42"), now + 60_000)) }
        // Read at start
        s.close()
        open.clear()
        val t = service()
        // The invite code with the name is no handover
        assertApi(409, "name_taken") { t.register(RegisterRequest("Ann", 0, INVITE)) }
        // The code with another player's name is a wrong code
        assertApi(403, "bad_invite") { t.register(RegisterRequest("Bob", 1, "handover42"), "1.2.3.4") }
        now += 1_000
        val again = t.register(RegisterRequest(" ann", 3, " handover42\n", REG))
        assertEquals(ann.player, again.player)
        // When Ann joined, not now: the phone tells a new player from another phone of one by it
        assertEquals(ann.createdAtMs, again.createdAtMs)
        assertTrue(again.createdAtMs != null)
        assertEquals(ann.player.id, t.authenticate(again.token)?.id)
        assertEquals(ann.player.id, t.authenticate(ann.token)?.id)
        // Once only
        assertApi(403, "bad_invite") { t.register(RegisterRequest("Ann", 0, "handover42")) }
        Store.open(path).use { store ->
            assertTrue(store.loadHandovers().isEmpty())
            store.putHandover(Handover(ann.player.id, sha256("handover43"), now + 60_000))
        }
        t.close()
        open.clear()
        val u = service()
        now += 60_001
        assertApi(403, "bad_invite") { u.register(RegisterRequest("Ann", 0, "handover43")) }
        assertEquals(2, u.players().size)
    }

    @Test
    fun wrongHandoverCodesCountAsWrongCodes() {
        val s = service()
        val ann = s.join("Ann", 0)
        Store.open(tmp.root.resolve("g.db").path).use {
            it.putHandover(Handover(ann.player.id, sha256("handover42"), now + 60 * 60_000L))
        }
        s.close()
        open.clear()
        val t = service()
        repeat(10) { assertApi(403, "bad_invite") { t.register(RegisterRequest("Ann", 0, "guess$it"), "1.2.3.4") } }
        assertApi(429, "rate_limited") { t.register(RegisterRequest("Ann", 0, "handover42"), "1.2.3.4") }
        assertEquals(ann.player, t.register(RegisterRequest("Ann", 0, "handover42"), "5.6.7.8").player)
    }

    @Test
    fun authenticate() {
        val s = service()
        val ann = s.join("Ann", 0)
        assertEquals(ann.player.id, s.authenticate(ann.token)?.id)
        assertNull(s.authenticate("garbage"))
        assertNull(s.authenticate(sha256(ann.token)))
    }

    @Test
    fun aSmallLoopClaimsButIsNotCounted() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        // Once around a 60 m block on the way round a 400 m square
        val small = listOf(150.0 to 0.0, 150.0 to -60.0, 210.0 to -60.0, 210.0 to 0.0, 150.0 to 0.0)
        val square = listOf(400.0 to 0.0, 400.0 to 400.0, 0.0 to 400.0, 0.0 to 0.0)
        val run = upload(trackM(listOf(0.0 to 0.0) + small + square))
        val result = s.upload(a, run)
        assertEquals(1, result.loops)
        assertEquals(163_600.0, result.claimM2, 2_000.0)
        // Asked again: from the stored run
        assertEquals(1, s.upload(a, run).loops)
        assertEquals(1, s.runView(a, run.id).body?.loops)
    }

    @Test
    fun aDetourOutAndBackIsNotClaimed() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val points = squareWithDetour()
        val loops = LoopDetector.detect(points)
        assertTrue(Geo.unionAll(loops.map { it.geometry }).numGeometries > 1)
        val result = s.upload(a, upload(points))
        assertEquals(1, result.loops)
        // Stored as the phone works it out: the square, in one piece
        val claim = assertNotNull(result.claim)
        assertEquals(GeoCodec.toCoords(LoopDetector.claimGeometry(loops)), claim.coordinates)
        assertEquals(1, claim.coordinates.size)
        assertEquals(90_000.0, result.claimM2, 500.0)
        assertEquals(listOf(claim), s.claimsAfter(0))
    }

    @Test
    fun aLoopTooThinToClaimIsNone() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val run = upload(thinLoop())
        assertEquals(1, LoopDetector.detect(run.points).size)
        val result = s.upload(a, run)
        assertEquals(0, result.loops)
        assertNull(result.claim)
        assertTrue(s.claimsAfter(0).isEmpty())
        assertEquals(result, s.upload(a, run))
    }

    @Test
    fun upload() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val b = assertNotNull(s.authenticate(s.join("Bob", 1).token))
        val run = upload(square())
        val first = s.upload(a, run)
        assertEquals(1, first.loops)
        assertEquals(1L, first.claim?.seq)
        assertEquals(a.id, first.claim?.playerId)
        assertEquals(now, first.claim?.acceptedAtMs)
        assertEquals(40_000.0, first.claimM2, 1_200.0)
        assertEquals(first.claimM2, first.gainedM2, 1e-6)
        // Idempotent
        now += 1_000
        assertEquals(first, s.upload(a, run))
        assertEquals(1, s.claimsAfter(0).size)
        assertApi(409, "run_conflict") { s.upload(b, run) }
        // No loop: stored without a claim
        val line = s.upload(a, upload(outAndBack()))
        assertEquals(0, line.loops)
        assertNull(line.claim)
        assertEquals(1, s.claimsAfter(0).size)
        // B's square half over A's
        val shifted = s.upload(b, upload(square(100.0)))
        assertEquals(2L, shifted.claim?.seq)
        assertEquals(20_000.0, assertNotNull(shifted.takenFrom[a.id]), 1_000.0)
        assertEquals(listOf(1L, 2L), s.claimsAfter(0).map { it.seq })
        assertEquals(listOf(2L), s.claimsAfter(1).map { it.seq })
        assertEquals(listOf(1L), s.claimsAfter(0).take(1).map { it.seq })
        assertEquals(listOf(2L), s.claimsAfter(1).map { it.seq })
        assertEquals(emptyList(), s.claimsAfter(2))
    }

    @Test
    fun importsMustBeFresh() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))

        // The square's points end at T0 (Dec 2025); shift them to end [endedAgoMs] before now
        fun imported(
            endedAgoMs: Long,
            dx: Double = 0.0,
        ): RunUpload {
            val points = square(dx)
            val shift = now - endedAgoMs - points.last().tMs
            return upload(points.map { it.copy(tMs = it.tMs + shift) }).copy(imported = true)
        }
        val fresh = imported(60_000)
        val accepted = s.upload(a, fresh)
        assertEquals(1L, accepted.claim?.seq)
        // Up to 7 days late: three days is fresh, 7 days and a minute is not
        val day = 24 * 60 * 60 * 1000L
        assertEquals(7 * day, Imports.MAX_AGE_MS)
        assertEquals(2L, s.upload(a, imported(3 * day, dx = 900.0)).claim?.seq)
        assertApi(422, "stale_import") { s.upload(a, imported(7 * day + 60_000L, dx = 300.0)) }
        assertApi(422, "stale_import") { s.upload(a, imported(Imports.MAX_AGE_MS, dx = 300.0)) }
        assertApi(422, "stale_import") { s.upload(a, imported(-10 * 60_000L, dx = 300.0)) }
        // A retry long after the accepted import still gets the stored result
        now += Imports.MAX_AGE_MS + 60 * 60 * 1000L
        assertEquals(accepted, s.upload(a, fresh))
        // A recorded (not imported) run may be old
        val old = upload(square(600.0))
        assertTrue(now - old.endedAtMs > Imports.MAX_AGE_MS)
        assertEquals(3L, s.upload(a, old).claim?.seq)
        assertEquals(3, s.claimsAfter(0).size)
    }

    @Test
    fun runWithoutLoopIsStored() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val run = upload(outAndBack())
        s.upload(a, run)
        val stored = Store.open(tmp.root.resolve("g.db").path).use { it.findRun(run.id) }
        assertEquals(0, stored?.loops)
        assertEquals(a.id, stored?.playerId)
    }

    @Test
    fun replayAfterRestart() {
        val s = service()
        val annToken = s.join("Ann", 0).token
        val a = assertNotNull(s.authenticate(annToken))
        val bobToken = s.join("Bob", 1).token
        val b = assertNotNull(s.authenticate(bobToken))
        val runA = upload(square())
        s.upload(a, runA)
        val runB = upload(square(100.0))
        val resultB = s.upload(b, runB)
        val claims = s.claimsAfter(0)
        val areas = World.replay(claims).territory.areasM2
        s.close()
        open.clear()

        val again = service()
        assertEquals(claims, again.claimsAfter(0))
        val replayed = World.replay(again.claimsAfter(0)).territory.areasM2
        assertEquals(areas.keys, replayed.keys)
        areas.forEach { (id, m2) -> assertEquals(m2, replayed.getValue(id), m2 * 1e-6) }
        val a2 = assertNotNull(again.authenticate(annToken))
        assertEquals(a.id, a2.id)
        val b2 = assertNotNull(again.authenticate(bobToken))
        assertEquals(b.id, b2.id)
        assertEquals(resultB, again.upload(b2, runB))
        // A new claim goes on after the replayed seqs
        assertEquals(3L, again.upload(a2, upload(square(300.0))).claim?.seq)
    }

    @Test
    fun standings() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val bob = s.join("Bob", 1).player
        val before = s.standings()
        assertEquals("2026-12", before.season)
        assertEquals(setOf(a.id, bob.id), before.rows.map { it.playerId }.toSet())
        assertTrue(before.rows.all { it.points == 0L })
        val claimM2 = s.upload(a, upload(square())).claimM2
        now += 86_400_000L
        val after = s.standings()
        val expected =
            Scoring.standings(World.replay(s.claimsAfter(0)).timeline, Season.of(now), now, listOf(a.id, bob.id))
        assertEquals(expected.rows.map { it.playerId to it.points }, after.rows.map { it.playerId to it.points })
        assertEquals(a.id, after.rows.first().playerId)
        // One day: 1 point per hectare held
        assertEquals(kotlin.math.floor(claimM2 / 10_000 + 1e-6).toLong(), after.rows.first().points)
        val bobRow = after.rows.single { it.playerId == bob.id }
        assertEquals(0L, bobRow.points)
        assertEquals("Bob", bobRow.name)
        assertEquals(1, bobRow.colorIndex)
        val november = s.standings(Season(2026, 11))
        assertTrue(november.final)
        assertTrue(november.rows.all { it.points == 0L })
    }

    @Test
    fun validation() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val points = square()
        assertApi(400, "bad_run") { s.upload(a, upload(points.take(1))) }
        assertApi(400, "bad_run") { s.upload(a, upload(List(ApiLimits.MAX_POINTS + 1) { points[it % points.size] })) }
        assertApi(400, "bad_run") { s.upload(a, upload(points, id = "not-a-uuid")) }
        assertApi(400, "bad_run") { s.upload(a, upload(points).copy(endedAtMs = 0)) }
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(lat = 91.0))) }
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(lon = Double.NaN))) }
        // Spans above a degree, the antimeridian, near the pole
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(lat = 53.6))) }
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(lon = 14.5))) }
        val t = points[0].tMs
        val antimeridian =
            listOf(TrackPoint(10.0, 179.9, t), TrackPoint(10.1, -179.9, t + 1), TrackPoint(10.0, 179.9, t + 2))
        assertApi(400, "bad_run") { s.upload(a, upload(antimeridian)) }
        val polar = points.map { it.copy(lat = it.lat + 33.0) }
        assertApi(400, "bad_run") { s.upload(a, upload(polar)) }
        // Implausible import times: before 2020, over a day ahead, longer than 7 days; wild point times for any run
        val day = 24 * 60 * 60 * 1000L
        val imp = upload(points).copy(imported = true)
        assertApi(400, "bad_run") { s.upload(a, imp.copy(startedAtMs = ApiLimits.EARLIEST_RUN_MS - 1)) }
        assertApi(400, "bad_run") { s.upload(a, imp.copy(endedAtMs = now + day + 1)) }
        assertApi(400, "bad_run") { s.upload(a, imp.copy(startedAtMs = points.last().tMs - 8 * day)) }
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(tMs = Long.MIN_VALUE + 1))) }
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(tMs = Long.MAX_VALUE))) }
        // An import claiming to end near Long.MIN_VALUE is neither fresh nor plausible
        val wrap =
            upload(
                points,
            ).copy(startedAtMs = Long.MIN_VALUE + 1, endedAtMs = Long.MIN_VALUE + 1, imported = true)
        assertApi(400, "bad_run") { s.upload(a, wrap) }
        assertEquals(emptyList(), s.claimsAfter(0))
    }

    @Test
    fun noClaimAcrossAPause() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        // The square paused at its last corner and resumed 60 m west of it (beyond the closing distance): the way back
        // and the closing side are a segment of their own
        val sides = trackM(listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0))
        val back = trackM(listOf(-60.0 to 200.0, 0.0 to 200.0, 0.0 to 0.0))
        val corner = sides.size
        val points = sides + back.map { it.copy(tMs = it.tMs - back[0].tMs + sides.last().tMs + 60_000) }
        val paused = upload(points).copy(segmentStarts = listOf(corner))
        val result = s.upload(a, paused)
        assertEquals(0, result.loops)
        assertNull(result.claim)
        val stored = Store.open(tmp.root.resolve("g.db").path).use { it.findRun(paused.id) }
        assertEquals(listOf(corner), stored?.segmentStarts)
        // Bad segment starts
        val run = upload(square(300.0))
        val n = run.points.size
        for (starts in listOf(
            listOf(0),
            listOf(n),
            listOf(5, 5),
            listOf(9, 4),
            List(ApiLimits.MAX_SEGMENTS + 1) {
                it +
                    1
            },
        )) {
            assertApi(400, "bad_run") { s.upload(a, run.copy(segmentStarts = starts)) }
        }
        assertEquals(1, s.upload(a, run.copy(segmentStarts = listOf(1, n - 1))).loops)
    }

    @Test
    fun recordedRunsKeepLenientTimes() {
        val s = service()
        val a = assertNotNull(s.authenticate(s.join("Ann", 0).token))
        val day = 24 * 60 * 60 * 1000L
        val points = square()
        // Resumed after process death and stopped 8 days later
        assertEquals(1, s.upload(a, upload(points).copy(endedAtMs = points.last().tMs + 8 * day)).loops)
        // A phone clock reset before 2020, or 2 days ahead
        assertEquals(1, s.upload(a, upload(square(300.0)).copy(startedAtMs = 1_000)).loops)
        assertEquals(1, s.upload(a, upload(square(600.0)).copy(endedAtMs = now + 2 * day)).loops)
        // Point times outside the loose window still are bad_run
        assertApi(400, "bad_run") { s.upload(a, upload(points + points.last().copy(tMs = 1))) }
    }

    private companion object {
        const val INVITE = "secret code"
        const val REG = "2f1c8f8e-5d6a-4b8e-9f3a-0c1d2e3f4a5b"
    }
}
