package de.gebites.server

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PolarConnectRequest
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.PolarReturn
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.PolarStatus
import de.gebites.core.api.RegisterRequest
import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.FetchRules
import de.gebites.core.imports.Imports
import de.gebites.core.territory.ReplayedLog
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.URLDecoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolarServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val path get() = tmp.root.resolve("p.db").path

    private var now = 1_765_000_000_000L + 2 * HOUR_MS
    private val fake = FakePolar()
    private val games = ArrayList<GameService>()
    private val polars = ArrayList<PolarService>()

    private val game by lazy { newGame() }
    private val polar by lazy { newPolar(game) }
    private val ann by lazy { game.register(RegisterRequest("Ann", 0, INVITE)) }
    private val annRow get() = game.authenticate(ann.token)!!
    private val bob by lazy { game.register(RegisterRequest("Bob", 1, INVITE)) }
    private val bobRow get() = game.authenticate(bob.token)!!

    private fun newGame() = GameService(Store.open(path), INVITE, { now }).also { games += it }

    private fun config(webhook: Boolean = true) =
        PolarConfig(FakePolar.CLIENT_ID, FakePolar.CLIENT_SECRET, SECRET, PUBLIC, webhook)

    private fun newPolar(
        game: GameService,
        config: PolarConfig? = config(),
    ) = PolarService(game, config, fake.api(), { now }, idleMs = 10, gapMs = 10).also { polars += it }

    @After
    fun close() {
        polars.forEach { it.close() }
        games.forEach { it.close() }
        fake.close()
    }

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    /** The state of [url] (Polar's page). */
    private fun stateOf(url: String): String =
        URLDecoder.decode(url.substringAfter("&state=").substringBefore('&'), Charsets.UTF_8)

    /** "Connect Polar" by [player] as Polar user [user], through to the callback; how it ended. */
    private fun connect(
        player: PlayerRow = annRow,
        user: Long = ANN_POLAR,
        code: String = "code-$user",
    ): String {
        val state = stateOf(polar.connect(player, PolarConnectRequest(acceptedConsent = true)).authorizationUrl)
        fake.codes[code] = user
        return polar.callback(code, state, null)
    }

    /** A run of 320 s on foot ending [agoMs] before now, listed for [user] as exercise [id]. */
    private fun walk(
        id: String,
        agoMs: Long = 30 * MINUTE_MS,
        dx: Double = 0.0,
        user: Long = ANN_POLAR,
        noFit: Boolean = false,
    ) = endingAt(square(dx), now - agoMs).also { fake.add(user, id, it, noFit = noFit) }

    private fun runIdOf(
        id: String,
        player: PlayerRow = annRow,
    ) = Imports.runId(Imports.KIND_POLAR, player.id, id)

    private fun rows() = polar.state(annRow).activities.associateBy { it.id }

    private fun sign(
        secret: String,
        body: String,
    ): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return mac.doFinal(body.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    @Test
    fun connectingLeadsToPolarsPageWithAStateOfItsOwn() {
        val url = polar.connect(annRow, PolarConnectRequest(acceptedConsent = true)).authorizationUrl
        assertTrue(url.startsWith("https://flow.polar.com/oauth2/authorization?response_type=code"))
        assertTrue("client_id=${FakePolar.CLIENT_ID}" in url)
        assertTrue("redirect_uri=https%3A%2F%2Fgebites.example%2Fapi%2Fv1%2Fpolar%2Fcallback" in url)
        assertTrue("scope=accesslink.read_all" in url)
        val state = stateOf(url)
        assertTrue(state.length >= 40)
        assertFalse(state in polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl)
        assertApi(400, PolarErrors.CONSENT) { polar.connect(annRow, PolarConnectRequest(acceptedConsent = false)) }
        // The earlier state was replaced
        fake.codes["c"] = ANN_POLAR
        assertEquals(PolarReturn.EXPIRED, polar.callback("c", state, null))
    }

    @Test
    fun aConnectionIsKeptSealedAndItsRunsImportedWithTheirSource() {
        walk("ex1")
        assertEquals(PolarReturn.CONNECTED, connect())
        assertEquals(setOf(ANN_POLAR), fake.registered)
        val connected = polar.state(annRow)
        assertTrue(connected.connected)
        assertTrue(connected.checking)
        assertEquals(now, connected.connectedAtMs)
        assertApi(409, PolarErrors.CONNECTED) { polar.connect(annRow, PolarConnectRequest(true)) }
        // Sealed in the database, never in the clear
        val row = game.withStore { it.loadPolarLinks() }.single()
        assertFalse("polar-token" in row.sealedToken)
        assertEquals(
            "polar-token-1",
            SecretVault(SECRET, PolarService.SALT, PolarService.INFO).open(annRow.id, row.sealedToken),
        )
        assertEquals(ANN_POLAR.toString(), row.polarUserId)
        assertTrue(polar.runDue())
        val state = polar.state(annRow)
        assertEquals(PolarStatus.OK, state.status)
        assertEquals(now + HOUR_MS, state.nextCheckMs)
        val ex = state.activities.single()
        assertEquals(FetchOutcomes.IMPORTED, ex.outcome)
        assertEquals("RUNNING", ex.sport)
        assertEquals(runIdOf("ex1"), ex.runId)
        assertEquals(Imports.SOURCE_POLAR, game.withStore { it.findRun(runIdOf("ex1")) }?.source)
        assertEquals(Imports.SOURCE_POLAR, game.liveRuns(annRow.id).single().source)
        // An hour later nothing is downloaded again
        now += HOUR_MS
        assertTrue(polar.runDue())
        assertEquals(1, fake.calls.count { it == "GET /v3/exercises/ex1/fit" })
        // A restart reads the link back
        polars.forEach { it.close() }
        game.close()
        val again = newPolar(newGame())
        val restarted = games.last().authenticate(ann.token)!!
        assertEquals(
            FetchOutcomes.IMPORTED,
            again
                .state(restarted)
                .activities
                .single()
                .outcome,
        )
    }

    @Test
    fun aRunWhoseLandCannotBeWorkedOutNowHoldsUpNoOther() {
        // A world that has seen a later seq refuses every claim
        var failing = true
        val broken =
            GameService(Store.open(path), INVITE, { now }, { c, l, m, _ ->
                val later = ClaimDto(1_000, "x", "x", 0, emptyList(), retracted = true)
                ReplayedLog.of(if (failing) c + later else c, l, m)
            }).also { games += it }
        val player = broken.authenticate(broken.register(RegisterRequest("Ann", 0, INVITE)).token)!!
        val service = newPolar(broken)
        val state = stateOf(service.connect(player, PolarConnectRequest(acceptedConsent = true)).authorizationUrl)
        walk("loop")
        val open = square().let { it.take(it.size * 3 / 4) }
        fake.add(ANN_POLAR, "open", endingAt(open, now - 20 * MINUTE_MS))
        fake.codes["c"] = ANN_POLAR
        assertEquals(PolarReturn.CONNECTED, service.callback("c", state, null))
        assertTrue(service.runDue())
        val done = service.state(player)
        assertEquals(PolarStatus.OK, done.status)
        assertEquals(listOf("open" to FetchOutcomes.IMPORTED), done.activities.map { it.id to it.outcome })
        // Tried less and less often: after 1, 2, 4, then every 6 hours
        val tries = { fake.calls.count { it == "GET /v3/exercises/loop/fit" } }
        assertEquals(1, tries())
        repeat(13) {
            now += HOUR_MS
            assertTrue(service.runDue())
        }
        assertEquals(5, tries())
        // Once it can be, the next try brings it
        failing = false
        broken.replayFromStart()
        repeat(6) {
            now += HOUR_MS
            assertTrue(service.runDue())
        }
        assertEquals(
            FetchOutcomes.IMPORTED,
            service
                .state(player)
                .activities
                .first { it.id == "loop" }
                .outcome,
        )
    }

    @Test
    fun aStateIsUsedOnceAndOnlyInTime() {
        val state = stateOf(polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl)
        fake.codes["c1"] = ANN_POLAR
        now += 11 * MINUTE_MS
        assertEquals(PolarReturn.EXPIRED, polar.callback("c1", state, null))
        val fresh = stateOf(polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl)
        assertEquals(PolarReturn.CONNECTED, polar.callback("c1", fresh, null))
        assertEquals(PolarReturn.EXPIRED, polar.callback("c1", fresh, null))
        assertEquals(PolarReturn.EXPIRED, polar.callback("c1", "made-up", null))
        assertEquals(PolarReturn.EXPIRED, polar.callback("c1", null, null))
    }

    @Test
    fun aDeniedOrFailedConnectionKeepsNothing() {
        val state = stateOf(polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl)
        assertEquals(PolarReturn.DENIED, polar.callback(null, state, "access_denied"))
        // The state is used up by the answer
        assertEquals(PolarReturn.EXPIRED, polar.callback(null, state, "access_denied"))
        // A code Polar does not know
        val other = stateOf(polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl)
        assertEquals(PolarReturn.FAILED, polar.callback("wrong", other, null))
        assertEquals(PolarStateDto(offered = true), polar.state(annRow))
        assertEquals(emptyList(), game.withStore { it.loadPolarLinks() })
    }

    @Test
    fun registrationConflictsAndConsents() {
        // Registered before (an earlier connection): Polar's user id from the exchange
        fake.registered += ANN_POLAR
        assertEquals(PolarReturn.CONNECTED, connect())
        assertTrue(polar.state(annRow).connected)
        // Consents not accepted
        fake.registerStatus = 403
        assertEquals(PolarReturn.CONSENTS, connect(bobRow, BOB_POLAR))
        assertFalse(polar.state(bobRow).connected)
        // Bob with Ann's Polar account
        fake.registerStatus = null
        assertEquals(PolarReturn.FAILED, connect(bobRow, ANN_POLAR, "code-again"))
        assertFalse(polar.state(bobRow).connected)
        assertTrue(polar.state(annRow).connected)
    }

    @Test
    fun ridesAndDuplicatesAreSkippedAndCanBeImportedAnyway() {
        connect()
        // The same run another device uploaded already, and a ride: 10 m a second
        val twice = walk("b")
        val mine = game.upload(annRow, upload(endingAt(square(), twice.last().tMs + 60_000)))
        val ride =
            trackM(listOf(0.0 to 0.0, 2000.0 to 0.0))
                .filterIndexed { i, _ -> i % 2 == 0 }
                .mapIndexed { i, p -> p.copy(tMs = i * 1_000L) }
        fake.add(ANN_POLAR, "c", endingAt(ride, now - 20 * MINUTE_MS))
        assertTrue(polar.runDue())
        val rows = rows()
        assertEquals(FetchOutcomes.SKIPPED_DUPLICATE, rows.getValue("b").outcome)
        assertEquals(mine.runId, rows.getValue("b").overlapRunId)
        assertNotNull(rows.getValue("b").importUntilMs)
        assertEquals(FetchOutcomes.SKIPPED_FAST, rows.getValue("c").outcome)
        assertTrue((rows.getValue("c").kmh ?: 0) > 20)
        assertNull(game.withStore { it.findRunRef(runIdOf("c")) })
        val anyway = polar.importExercise(annRow, "b", again = false)
        assertEquals(runIdOf("b"), anyway.runId)
        assertEquals(FetchOutcomes.IMPORTED, rows().getValue("b").outcome)
        assertApi(404, PolarErrors.NO_ACTIVITY) { polar.importExercise(annRow, "b", again = false) }
        assertApi(404, PolarErrors.NO_ACTIVITY) { polar.importExercise(annRow, "nope", again = false) }
    }

    @Test
    fun aDeletedRunComesBackOnlyByHand() {
        connect()
        walk("a")
        assertTrue(polar.runDue())
        game.deleteRun(annRow, runIdOf("a"))
        assertEquals(FetchOutcomes.DELETED, rows().getValue("a").outcome)
        assertApi(404, PolarErrors.NO_ACTIVITY) { polar.importExercise(annRow, "a", again = false) }
        val again = polar.importExercise(annRow, "a", again = true)
        assertEquals(Imports.runId(Imports.KIND_POLAR, annRow.id, "a#1"), again.runId)
        assertEquals(FetchOutcomes.IMPORTED, rows().getValue("a").outcome)
        // Too late
        game.deleteRun(annRow, again.runId)
        now += Imports.MAX_AGE_MS
        assertApi(409, PolarErrors.TOO_OLD) { polar.importExercise(annRow, "a", again = true) }
    }

    @Test
    fun withoutARouteNothingIsDownloadedAndGpxStandsInForFit() {
        connect()
        fake.add(ANN_POLAR, "tread", endingAt(square(), now - HOUR_MS), sport = "TREADMILL_RUNNING")
        fake.add(ANN_POLAR, "noroute", endingAt(square(400.0), now - HOUR_MS), noRoute = true)
        fake.add(ANN_POLAR, "bike", endingAt(square(800.0), now - HOUR_MS), sport = "ROAD_BIKING")
        val gpx = walk("gpx", dx = 1_200.0, noFit = true)
        fake.gpxs["gpx"] = gpxOf(gpx)
        assertTrue(polar.runDue())
        val rows = rows()
        assertEquals(FetchOutcomes.NO_GPS, rows.getValue("tread").outcome)
        assertEquals(FetchOutcomes.NO_GPS, rows.getValue("noroute").outcome)
        assertNull(rows["bike"])
        assertEquals(FetchOutcomes.IMPORTED, rows.getValue("gpx").outcome)
        assertFalse(fake.calls.any { "tread/" in it || "noroute/" in it || "bike/" in it })
    }

    @Test
    fun aFileNotThereYetIsTriedAgainAFewTimes() {
        connect()
        walk("late", noFit = true)
        assertTrue(polar.runDue())
        assertNull(rows()["late"])
        assertEquals(PolarStatus.OK, polar.state(annRow).status)
        // Asked for again in a few minutes, not at once
        assertFalse(polar.runDue())
        now += PolarService.FILE_RETRY_MS
        assertTrue(polar.runDue())
        assertNull(rows()["late"])
        now += PolarService.FILE_RETRY_MS
        assertTrue(polar.runDue())
        assertEquals(FetchOutcomes.UNREADABLE, rows().getValue("late").outcome)
        assertEquals(FetchRules.FILE_TRIES * 2, fake.calls.count { it.startsWith("GET /v3/exercises/late/") })
    }

    @Test
    fun aWithdrawnAccessStopsTheChecksUntilConnectedAgain() {
        connect()
        assertTrue(polar.runDue())
        fake.listStatus = 401
        now += HOUR_MS
        assertTrue(polar.runDue())
        val state = polar.state(annRow)
        assertEquals(PolarStatus.REVOKED, state.status)
        assertTrue(state.connected)
        assertNull(state.nextCheckMs)
        now += 5 * HOUR_MS
        assertFalse(polar.runDue())
        assertEquals(polar.state(annRow), polar.checkNow(annRow))
        // Connecting again replaces the link
        fake.listStatus = null
        assertEquals(PolarReturn.CONNECTED, connect(code = "again"))
        assertEquals(PolarStatus.NOT_CHECKED, polar.state(annRow).status)
        assertTrue(polar.runDue())
        assertEquals(PolarStatus.OK, polar.state(annRow).status)
        // Consents
        fake.listStatus = 403
        now += HOUR_MS
        assertTrue(polar.runDue())
        assertEquals(PolarStatus.CONSENTS, polar.state(annRow).status)
    }

    @Test
    fun anotherPolarAccountReplacesTheWithdrawnOneWhichIsDeregistered() {
        connect()
        fake.listStatus = 401
        assertTrue(polar.runDue())
        fake.listStatus = null
        assertEquals(PolarReturn.CONNECTED, connect(user = 99))
        assertEquals(listOf(ANN_POLAR), fake.deregistered.toList())
        assertEquals("99", game.withStore { it.loadPolarLinks() }.single().polarUserId)
    }

    @Test
    fun aRateLimitHoldsEveryCheck() {
        connect()
        connect(bobRow, BOB_POLAR)
        fake.listStatus = 429
        fake.rateHeaders =
            mapOf("RateLimit-Usage" to "600,10", "RateLimit-Limit" to "540,5200", "RateLimit-Reset" to "600,80000")
        assertTrue(polar.runDue())
        fake.listStatus = null
        val limited = listOf(polar.state(annRow), polar.state(bobRow)).single { it.status == PolarStatus.RATE_LIMITED }
        assertNotNull(limited)
        // Nobody is checked until the reset, not even the other player
        assertFalse(polar.runDue())
        now += 10 * MINUTE_MS
        // The other one, whose check was asked for; the limited one at its hourly check
        assertTrue(polar.runDue())
        assertFalse(polar.runDue())
        now += HOUR_MS
        assertTrue(polar.runDue())
        assertEquals(PolarStatus.OK, polar.state(annRow).status)
        assertEquals(PolarStatus.OK, polar.state(bobRow).status)
    }

    @Test
    fun checkNowIsThrottled() {
        assertApi(409, PolarErrors.NOT_CONNECTED) { polar.checkNow(annRow) }
        connect()
        assertTrue(polar.runDue())
        assertApi(429, PolarErrors.TOO_SOON) { polar.checkNow(annRow) }
        now += PolarService.FILE_RETRY_MS
        assertTrue(polar.checkNow(annRow).checking)
        assertTrue(polar.runDue())
    }

    @Test
    fun disconnectingDeletesTheLinkEvenWhenPolarFails() {
        connect()
        assertEquals(PolarStateDto(offered = true), polar.disconnect(annRow))
        assertEquals(listOf(ANN_POLAR), fake.deregistered.toList())
        assertEquals(emptyList(), game.withStore { it.loadPolarLinks() })
        assertEquals(PolarStateDto(offered = true), polar.disconnect(annRow))
        // Polar failing
        connect(code = "c2")
        fake.deregisterStatus = 500
        assertEquals(PolarStateDto(offered = true), polar.disconnect(annRow))
        assertEquals(emptyList(), game.withStore { it.loadPolarLinks() })
        // Polar unreachable
        fake.deregisterStatus = null
        connect(code = "c3")
        fake.close()
        assertEquals(PolarStateDto(offered = true), polar.disconnect(annRow))
        assertEquals(emptyList(), game.withStore { it.loadPolarLinks() })
        assertFalse(polar.runDue())
    }

    @Test
    fun aRemovedPlayersAccessIsWithdrawnOnceTheServerRuns() {
        connect()
        val name = annRow.name
        polars.forEach { it.close() }
        game.close()
        Store.open(path).use { store ->
            assertEquals(0, Admin(store, PrintStream(ByteArrayOutputStream()), { now }).run(listOf("remove", name)))
            assertEquals(emptyList(), store.loadPolarLinks())
            assertEquals(ANN_POLAR.toString(), store.polarRevocations().single().polarUserId)
        }
        val next = newGame()
        val again = newPolar(next)
        again.drainRevocations()
        assertEquals(listOf(ANN_POLAR), fake.deregistered.toList())
        assertEquals(emptyList(), next.withStore { it.polarRevocations() })
    }

    @Test
    fun aRemovedAccessConnectedAgainByAnotherPlayerIsNotWithdrawn() {
        connect()
        val name = annRow.name
        bob
        polars.forEach { it.close() }
        game.close()
        Store.open(path).use { store ->
            assertEquals(0, Admin(store, PrintStream(ByteArrayOutputStream()), { now }).run(listOf("remove", name)))
        }
        val next = newGame()
        val again = newPolar(next)
        val state = stateOf(again.connect(next.authenticate(bob.token)!!, PolarConnectRequest(true)).authorizationUrl)
        fake.codes["bob-code"] = ANN_POLAR
        assertEquals(PolarReturn.CONNECTED, again.callback("bob-code", state, null))
        again.drainRevocations()
        assertEquals(emptyList(), fake.deregistered.toList())
        assertEquals(emptyList(), next.withStore { it.polarRevocations() })
        assertTrue(again.state(next.authenticate(bob.token)!!).connected)
    }

    @Test
    fun polarsNoticesAskForAChecks() {
        polar.setUpWebhook()
        val secret = fake.hooks.single().secret
        connect()
        assertTrue(polar.runDue())
        walk("n1")
        val body = """{"event":"EXERCISE","user_id":$ANN_POLAR,"entity_id":"n1","timestamp":"x","url":"u"}"""
        // Not signed, or signed wrong
        assertEquals(401, polar.webhook(null, null, body.toByteArray()))
        assertEquals(401, polar.webhook("EXERCISE", sign("whsec-x", body), body.toByteArray()))
        assertFalse(polar.state(annRow).checking)
        // A PING needs no signature and does nothing
        assertEquals(200, polar.webhook("PING", null, """{"timestamp":"x","event":"PING"}""".toByteArray()))
        // Signed: a check a minute after the last one
        assertEquals(200, polar.webhook("EXERCISE", sign(secret, body), body.toByteArray()))
        assertTrue(polar.state(annRow).checking)
        assertFalse(polar.runDue())
        now += PolarService.NOTICE_GAP_MS
        assertTrue(polar.runDue())
        assertEquals(FetchOutcomes.IMPORTED, rows().getValue("n1").outcome)
        // A user nobody connected
        val unknown = body.replace("$ANN_POLAR", "12345")
        assertEquals(200, polar.webhook("EXERCISE", sign(secret, unknown), unknown.toByteArray()))
    }

    @Test
    fun withoutAWebhookSecretNoticesAreIgnored() {
        connect()
        val body = """{"event":"EXERCISE","user_id":$ANN_POLAR,"entity_id":"n1"}"""
        assertEquals(200, polar.webhook("EXERCISE", "00", body.toByteArray()))
    }

    @Test
    fun theWebhookIsSetUp() {
        val url = "$PUBLIC/api/v1/polar/webhook"
        polar.setUpWebhook()
        val hook = fake.hooks.single()
        assertEquals(url, hook.url)
        val stored = game.withStore { it.polarWebhook() }!!
        assertEquals(hook.id, stored.webhookId)
        assertFalse(hook.secret in stored.sealedSecret)
        // Nothing to do
        polar.setUpWebhook()
        assertEquals(listOf(hook), fake.hooks.toList())
        // Deactivated by Polar
        fake.hooks[0] = hook.copy(active = false)
        polar.setUpWebhook()
        assertTrue(fake.hooks.single().active)
        assertTrue("POST /v3/webhooks/activate" in fake.calls)
        // At another address: made anew
        fake.hooks[0] = hook.copy(url = "https://old.example/api/v1/polar/webhook")
        polar.setUpWebhook()
        assertEquals(url, fake.hooks.single().url)
        assertEquals("hook-2", fake.hooks.single().id)
        // One of another server (or whose secret is lost): replaced
        game.withStore { it.deletePolarWebhook() }
        polar.setUpWebhook()
        assertEquals("hook-3", fake.hooks.single().id)
        assertEquals("hook-3", game.withStore { it.polarWebhook() }?.webhookId)
    }

    @Test
    fun theBackgroundSetsUpTheWebhookAndChecks() {
        connect()
        walk("bg")
        polar.start()
        val until = System.currentTimeMillis() + 10_000
        while (rows()["bg"] == null && System.currentTimeMillis() < until) Thread.sleep(10)
        polar.close()
        assertEquals(FetchOutcomes.IMPORTED, rows().getValue("bg").outcome)
        assertEquals(1, fake.hooks.size)
    }

    @Test
    fun withoutConfigNothingIsOffered() {
        val off = newPolar(game, config = null)
        assertEquals(PolarStateDto(offered = false), off.state(annRow))
        assertApi(403, PolarErrors.OFF) { off.connect(annRow, PolarConnectRequest(true)) }
        assertApi(403, PolarErrors.OFF) { off.checkNow(annRow) }
        assertApi(403, PolarErrors.OFF) { off.importExercise(annRow, "a", again = false) }
        assertEquals(PolarStateDto(offered = false), off.disconnect(annRow))
        assertFalse(off.runDue())
        off.start()
        assertTrue(fake.calls.isEmpty())
    }

    @Test
    fun noSecretShowsInLogsOrAnswers() {
        val err = ByteArrayOutputStream()
        val before = System.err
        System.setErr(PrintStream(err, true))
        try {
            val answers = ArrayList<String>()
            val url = polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl
            val state = stateOf(url)
            fake.codes["secret-code"] = ANN_POLAR
            answers += polar.callback("secret-code", state, null)
            walk("x")
            fake.fitStatus["x"] = 500
            polar.runDue()
            answers += polar.state(annRow).toString()
            fake.listStatus = 500
            now += HOUR_MS
            polar.runDue()
            fake.listStatus = 401
            now += 2 * HOUR_MS
            polar.runDue()
            answers += polar.state(annRow).toString()
            answers += polar.callback("secret-code", "made-up", null)
            answers +=
                polar.callback(
                    "other-code",
                    stateOf(polar.connect(annRow, PolarConnectRequest(true)).authorizationUrl),
                    null,
                )
            fake.deregisterStatus = 500
            answers += polar.disconnect(annRow).toString()
            answers += game.withStore { it.loadPolarLinks() }.toString()
            answers += config().toString()
            for (text in answers + err.toString()) {
                for (secret in listOf(
                    "polar-token-",
                    "secret-code",
                    "other-code",
                    state,
                    FakePolar.CLIENT_SECRET,
                    SECRET,
                )) {
                    assertFalse(secret in text, "$secret in $text")
                }
            }
            assertTrue("Polar" in err.toString(), "nothing logged at all?")
        } finally {
            System.setErr(before)
        }
    }

    companion object {
        const val INVITE = "secret code"
        const val SECRET = "a polar secret of at least 32 characters"
        const val PUBLIC = "https://gebites.example"
        const val ANN_POLAR = 475L
        const val BOB_POLAR = 476L
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60 * MINUTE_MS
    }
}
