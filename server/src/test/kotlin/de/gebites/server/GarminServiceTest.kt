package de.gebites.server

import de.gebites.core.api.GarminCheckStatus
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminIntervalRequest
import de.gebites.core.api.GarminIntervals
import de.gebites.core.api.GarminKeyRequest
import de.gebites.core.api.GarminOutcomes
import de.gebites.core.api.GarminPhoneRequest
import de.gebites.core.api.GarminPlace
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.garmin.GarminKey
import de.gebites.core.garmin.GarminRules
import de.gebites.core.imports.Imports
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarminServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val path get() = tmp.root.resolve("g.db").path

    /** Two hours after the test tracks' start. */
    private var now = 1_765_000_000_000L + 2 * HOUR_MS
    private val fake = FakeGarmin()
    private val games = ArrayList<GameService>()
    private val garmins = ArrayList<GarminService>()

    private val game by lazy { newGame() }
    private val garmin by lazy { newGarmin(game) }
    private val ann by lazy { game.register(RegisterRequest("Ann", 0, INVITE)) }
    private val annRow get() = game.authenticate(ann.token)!!
    private val annDevice get() = game.authenticateDevice(ann.token)!!

    private fun newGame() = GameService(Store.open(path), INVITE, { now }).also { games += it }

    private fun newGarmin(
        game: GameService,
        secret: String? = SECRET,
    ) = GarminService(game, secret, fake.api { now }, { now }, idleMs = 10, gapMs = 10).also { garmins += it }

    @After
    fun close() {
        garmins.forEach { it.close() }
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

    private fun addKey(
        key: String = KEY,
        interval: Int = GarminIntervals.DEFAULT,
    ): GarminStateDto = garmin.addKey(annRow, GarminKeyRequest(key, acceptedTerms = true, intervalMinutes = interval))

    /** [addKey], then its first check (in the background in the server). */
    private fun addKeyAndCheck(interval: Int = GarminIntervals.DEFAULT): GarminStateDto {
        addKey(interval = interval)
        assertTrue(garmin.runDue())
        return garmin.state(annRow)
    }

    /** A run of 320 s on foot ending [agoMs] before now, listed as activity [id]. */
    private fun walk(
        id: Long,
        agoMs: Long = 30 * MINUTE_MS,
        dx: Double = 0.0,
    ) = endingAt(square(dx), now - agoMs).also { fake.add(id, it) }

    private fun runIdOf(id: Long) = Imports.runId(Imports.KIND_GARMIN, annRow.id, id.toString())

    @Test
    fun aKeyIsCheckedKeptSealedAndItsRunsImportedOnceUnderTheAppsId() {
        fake.keys += KEY
        walk(1)
        // The answer comes after the key check, the first check runs in the background
        val added = addKey()
        assertTrue(added.checking)
        assertEquals(GarminCheckStatus.NOT_CHECKED, added.status)
        assertEquals(now, added.nextCheckMs)
        assertEquals(0, fake.listCalls)
        assertTrue(garmin.runDue())
        val state = garmin.state(annRow)
        assertFalse(state.checking)
        assertEquals(GarminPlace.SERVER, state.place)
        assertEquals(GarminCheckStatus.OK, state.status)
        assertEquals(now, state.lastCheckedMs)
        assertEquals(now + HOUR_MS, state.nextCheckMs)
        val row = state.activities.single()
        assertEquals(GarminOutcomes.IMPORTED, row.outcome)
        // The id the app gives the same activity: on two devices it is one run
        assertEquals(runIdOf(1), row.runId)
        assertNull(row.importUntilMs)
        assertEquals(annRow.id, game.withStore { it.findRunRef(runIdOf(1)) }?.playerId)
        // Kept with where the server fetched it from, as are runs imported by hand
        assertEquals(Imports.SOURCE_GARMIN, game.withStore { it.findRun(runIdOf(1)) }?.source)
        // Sealed in the database, never in the clear
        val stored = game.withStore { it.loadGarminKeys() }.single()
        assertFalse(KEY in stored.sealedKey)
        assertFalse(KEY in stored.stateJson)
        assertEquals(KEY, GarminVault(SECRET).open(annRow.id, stored.sealedKey)?.value)
        // An hour later: listed again, nothing downloaded again; the token in memory is used
        assertFalse(garmin.runDue())
        now += HOUR_MS
        assertTrue(garmin.runDue())
        assertEquals(2, fake.listCalls)
        assertEquals(listOf(1L), fake.fitCalls)
        assertEquals(1, fake.tokenCalls)
        // A restart: the state is read back, the token exchanged again
        val again = newGarmin(newGameAfterClose())
        val restartedAnn = games.last().authenticate(ann.token)!!
        assertEquals(
            GarminOutcomes.IMPORTED,
            again
                .state(restartedAnn)
                .activities
                .single()
                .outcome,
        )
        now += HOUR_MS
        assertTrue(again.runDue())
        assertEquals(2, fake.tokenCalls)
        assertEquals(listOf(1L), fake.fitCalls)
    }

    /** Closes [game] and its Garmin service, and opens the database again. */
    private fun newGameAfterClose(): GameService {
        garmin.close()
        game.close()
        return newGame()
    }

    @Test
    fun aRejectedKeyKeepsNothing() {
        assertApi(422, GarminErrors.KEY_REJECTED) { addKey() }
        assertEquals(GarminStateDto(offered = true), garmin.state(annRow))
        assertEquals(emptyList(), game.withStore { it.loadGarminKeys() })
        assertApi(400, GarminErrors.BAD_KEY) { addKey("  ") }
        assertApi(400, GarminErrors.BAD_KEY) { addKey("kéy") }
        assertApi(400, GarminErrors.BAD_KEY) { addKey("k".repeat(GarminRules.MAX_KEY_CHARS + 1)) }
        assertApi(400, GarminErrors.TERMS) {
            garmin.addKey(annRow, GarminKeyRequest(KEY, acceptedTerms = false))
        }
        assertEquals(1, fake.tokenCalls)
    }

    @Test
    fun aKeyGarminCannotCheckNowIsKeptUnchecked() {
        fake.tokenStatus = 503
        val state = addKey()
        assertEquals(GarminPlace.SERVER, state.place)
        assertEquals(GarminCheckStatus.NOT_CHECKED, state.status)
        assertEquals(now, state.nextCheckMs)
        fake.tokenStatus = null
        fake.keys += KEY
        walk(1)
        assertTrue(garmin.runDue())
        assertEquals(
            GarminOutcomes.IMPORTED,
            garmin
                .state(annRow)
                .activities
                .single()
                .outcome,
        )
    }

    @Test
    fun theKeyIsInOnePlaceOnly() {
        fake.keys += KEY
        assertEquals(GarminPlace.PHONE, garmin.phone(annDevice, GarminPhoneRequest(holds = true)).place)
        assertApi(409, GarminErrors.ON_PHONE) { addKey() }
        assertEquals(0, fake.tokenCalls)
        assertEquals(GarminPlace.NONE, garmin.phone(annDevice, GarminPhoneRequest(holds = false)).place)
        assertEquals(GarminPlace.SERVER, addKey().place)
        assertApi(409, GarminErrors.ON_SERVER) { garmin.phone(annDevice, GarminPhoneRequest(holds = true)) }
        // Saying it holds none is fine
        assertEquals(GarminPlace.SERVER, garmin.phone(annDevice, GarminPhoneRequest(holds = false)).place)
        assertEquals(GarminPlace.NONE, garmin.remove(annRow).place)
        assertEquals(GarminPlace.PHONE, garmin.phone(annDevice, GarminPhoneRequest(holds = true)).place)
    }

    @Test
    fun intervals() {
        fake.keys += KEY
        assertApi(400, GarminErrors.BAD_INTERVAL) { addKey(interval = 45) }
        assertApi(409, GarminErrors.NO_KEY) { garmin.setInterval(annRow, GarminIntervalRequest(30)) }
        assertEquals(30, addKey(interval = 30).intervalMinutes)
        assertTrue(garmin.runDue())
        assertApi(400, GarminErrors.BAD_INTERVAL) { garmin.setInterval(annRow, GarminIntervalRequest(0)) }
        val state = garmin.setInterval(annRow, GarminIntervalRequest(180))
        assertEquals(180, state.intervalMinutes)
        assertEquals(now + 180 * MINUTE_MS, state.nextCheckMs)
        now += 179 * MINUTE_MS
        assertFalse(garmin.runDue())
        now += MINUTE_MS
        assertTrue(garmin.runDue())
    }

    @Test
    fun checkNowIsTakenEveryFewMinutes() {
        fake.keys += KEY
        assertApi(409, GarminErrors.NO_KEY) { garmin.checkNow(annRow) }
        addKeyAndCheck()
        assertApi(429, GarminErrors.TOO_SOON) { garmin.checkNow(annRow) }
        now += GarminIntervals.CHECK_NOW_MIN_GAP_MS
        walk(1)
        // Asked for, made in the background
        val asked = garmin.checkNow(annRow)
        assertTrue(asked.checking)
        assertEquals(now, asked.nextCheckMs)
        assertEquals(1, fake.listCalls)
        assertTrue(garmin.runDue())
        val state = garmin.state(annRow)
        assertEquals(now, state.lastCheckedMs)
        assertEquals(GarminOutcomes.IMPORTED, state.activities.single().outcome)
        assertEquals(2, fake.listCalls)
    }

    @Test
    fun ridesAndRunsRecordedElsewhereAreSkippedAndCanBeImportedAnyway() {
        fake.keys += KEY
        // A ride: 10 m a second
        val ride =
            trackM(listOf(0.0 to 0.0, 2000.0 to 0.0))
                .filterIndexed { i, _ -> i % 2 == 0 }
                .mapIndexed { i, p -> p.copy(tMs = i * 1_000L) }
        fake.add(1, endingAt(ride, now - 3 * HOUR_MS))
        // The same run the phone uploaded already
        val twice = walk(2, dx = 400.0)
        val mine = game.upload(annRow, upload(endingAt(square(400.0), twice.last().tMs + 60_000)))
        val rows = addKeyAndCheck().activities.associateBy { it.id }
        val fast = rows.getValue(1)
        assertEquals(GarminOutcomes.SKIPPED_FAST, fast.outcome)
        assertTrue((fast.kmh ?: 0) > 20, "$fast")
        assertEquals(fast.endMs + Imports.MAX_AGE_MS, fast.importUntilMs)
        val duplicate = rows.getValue(2)
        assertEquals(GarminOutcomes.SKIPPED_DUPLICATE, duplicate.outcome)
        assertEquals(mine.runId, duplicate.overlapRunId)
        assertNull(game.withStore { it.findRunRef(runIdOf(1)) })
        // Import anyway
        val result = garmin.importActivity(annRow, 2, again = false)
        assertEquals(runIdOf(2), result.runId)
        assertEquals(Imports.SOURCE_GARMIN, game.withStore { it.findRun(runIdOf(2)) }?.source)
        val after = garmin.state(annRow).activities.associateBy { it.id }
        assertEquals(GarminOutcomes.IMPORTED, after.getValue(2).outcome)
        assertEquals(runIdOf(2), after.getValue(2).runId)
        assertEquals(GarminOutcomes.SKIPPED_FAST, after.getValue(1).outcome)
        assertApi(404, GarminErrors.NO_ACTIVITY) { garmin.importActivity(annRow, 2, again = false) }
        assertApi(404, GarminErrors.NO_ACTIVITY) { garmin.importActivity(annRow, 99, again = false) }
        // 7 days after its end the skip is stale
        now = fast.endMs + Imports.MAX_AGE_MS
        val stale = garmin.state(annRow).activities.single { it.id == 1L }
        assertEquals(GarminOutcomes.STALE, stale.outcome)
        assertNull(stale.importUntilMs)
        assertApi(409, GarminErrors.TOO_OLD) { garmin.importActivity(annRow, 1, again = false) }
    }

    @Test
    fun aDeletedRunComesBackOnlyWhenImportedAgain() {
        fake.keys += KEY
        walk(1)
        addKeyAndCheck()
        game.deleteRun(annRow, runIdOf(1))
        val row = garmin.state(annRow).activities.single()
        assertEquals(GarminOutcomes.DELETED, row.outcome)
        assertNull(row.runId)
        assertEquals(row.endMs + Imports.MAX_AGE_MS, row.importUntilMs)
        // A key added anew forgets what was seen: the deletion is found on the server, nothing is downloaded
        garmin.remove(annRow)
        now += 10 * MINUTE_MS
        assertEquals(GarminOutcomes.DELETED, addKeyAndCheck().activities.single().outcome)
        assertEquals(listOf(1L), fake.fitCalls)
        assertApi(404, GarminErrors.NO_ACTIVITY) { garmin.importActivity(annRow, 1, again = false) }
        val result = garmin.importActivity(annRow, 1, again = true)
        assertEquals(Imports.runId(Imports.KIND_GARMIN, annRow.id, "1#1"), result.runId)
        assertFalse(result.deleted)
        val imported = garmin.state(annRow).activities.single()
        assertEquals(GarminOutcomes.IMPORTED, imported.outcome)
        assertEquals(result.runId, imported.runId)
        assertApi(404, GarminErrors.NO_ACTIVITY) { garmin.importActivity(annRow, 1, again = true) }
    }

    @Test
    fun staleNoGpsAndOtherKindsAreNotDownloaded() {
        fake.keys += KEY
        walk(1, agoMs = Imports.MAX_AGE_MS + HOUR_MS)
        fake.add(2, endingAt(square(), now - HOUR_MS), noGps = true)
        fake.add(3, endingAt(square(), now - HOUR_MS), type = "cycling")
        fake.add(4, endingAt(square(), now - GarminRules.LIST_WINDOW_MS - HOUR_MS))
        val rows = addKeyAndCheck().activities.associateBy { it.id }
        assertEquals(setOf(1L, 2L), rows.keys)
        assertEquals(GarminOutcomes.STALE, rows.getValue(1).outcome)
        assertEquals(GarminOutcomes.NO_GPS, rows.getValue(2).outcome)
        assertEquals(emptyList(), fake.fitCalls)
    }

    @Test
    fun anUnreadableFileIsListedAndTheRestGoesOn() {
        fake.keys += KEY
        walk(1)
        fake.fits[1] = "not a fit file".toByteArray()
        walk(2, agoMs = 2 * HOUR_MS, dx = 400.0)
        val rows = addKeyAndCheck().activities.associateBy { it.id }
        assertEquals(GarminOutcomes.UNREADABLE, rows.getValue(1).outcome)
        assertEquals(GarminOutcomes.IMPORTED, rows.getValue(2).outcome)
    }

    @Test
    fun rateLimitsAndFailuresWait() {
        fake.keys += KEY
        addKeyAndCheck(interval = 30)
        fake.listStatus = 429
        fake.retryAfter = "7200"
        now += 30 * MINUTE_MS
        assertTrue(garmin.runDue())
        val limited = garmin.state(annRow)
        assertEquals(GarminCheckStatus.RATE_LIMITED, limited.status)
        assertEquals(now + 2 * HOUR_MS, limited.nextCheckMs)
        // Check now waits it out too
        now += GarminIntervals.CHECK_NOW_MIN_GAP_MS
        val calls = fake.listCalls
        assertEquals(GarminCheckStatus.RATE_LIMITED, garmin.checkNow(annRow).status)
        assertEquals(calls, fake.listCalls)
        now += HOUR_MS
        assertFalse(garmin.runDue())
        now += HOUR_MS
        // Without Retry-After: 30 minutes, doubled for the second in a row
        fake.retryAfter = null
        assertTrue(garmin.runDue())
        assertEquals(now + 2 * GarminRules.RATE_LIMIT_WAIT_MS, garmin.state(annRow).nextCheckMs)
        // Failures: the interval, then after three in a row an hour, doubling
        fake.listStatus = 500
        repeat(2) {
            now += HOUR_MS
            assertTrue(garmin.runDue())
            assertEquals(now + 30 * MINUTE_MS, garmin.state(annRow).nextCheckMs)
        }
        now += HOUR_MS
        assertTrue(garmin.runDue())
        val failing = garmin.state(annRow)
        assertEquals(GarminCheckStatus.FAILING, failing.status)
        assertEquals(now + GarminRules.FAILURE_WAIT_MS, failing.nextCheckMs)
        fake.listStatus = null
        now += GarminRules.FAILURE_WAIT_MS
        assertTrue(garmin.runDue())
        assertEquals(GarminCheckStatus.OK, garmin.state(annRow).status)
    }

    @Test
    fun aKeyGarminRefusesLaterStopsTheChecks() {
        fake.keys += KEY
        addKeyAndCheck()
        fake.keys.clear()
        // The token in memory is refused, the exchange too
        garmin.close()
        val fresh = newGarmin(newGameAfterClose())
        now += HOUR_MS
        val row = games.last().authenticate(ann.token)!!
        assertTrue(fresh.runDue())
        val state = fresh.state(row)
        assertEquals(GarminCheckStatus.KEY_REJECTED, state.status)
        assertNull(state.nextCheckMs)
        now += 10 * HOUR_MS
        assertFalse(fresh.runDue())
        assertEquals(GarminCheckStatus.KEY_REJECTED, fresh.checkNow(row).status)
        assertEquals(2, fake.tokenCalls)
    }

    @Test
    fun aKeySealedWithAnotherSecretDoesNotOpen() {
        fake.keys += KEY
        addKeyAndCheck()
        val other = newGarmin(newGameAfterClose(), secret = "another secret".repeat(4))
        val row = games.last().authenticate(ann.token)!!
        now += HOUR_MS
        assertTrue(other.runDue())
        assertEquals(GarminCheckStatus.KEY_REJECTED, other.state(row).status)
        assertEquals(1, fake.tokenCalls)
        now += HOUR_MS
        assertFalse(other.runDue())
        // A new key starts over
        assertEquals(
            GarminCheckStatus.NOT_CHECKED,
            other.addKey(row, GarminKeyRequest(KEY, acceptedTerms = true)).status,
        )
        assertTrue(other.runDue())
        assertEquals(GarminCheckStatus.OK, other.state(row).status)
    }

    @Test
    fun removingTheKeyOrThePlayerDeletesIt() {
        fake.keys += KEY
        walk(1)
        addKey()
        assertEquals(GarminStateDto(offered = true), garmin.remove(annRow))
        assertEquals(emptyList(), game.withStore { it.loadGarminKeys() })
        assertEquals(GarminStateDto(offered = true), garmin.remove(annRow))
        now += 2 * HOUR_MS
        assertFalse(garmin.runDue())
        addKey()
        garmin.phone(game.authenticateDevice(ann.token)!!, GarminPhoneRequest(holds = false))
        val name = annRow.name
        garmin.close()
        game.close()
        Store.open(path).use { store ->
            store.setGarminPhone(ann.player.id, "d", holds = true, atMs = now)
            assertEquals(0, Admin(store, PrintStream(ByteArrayOutputStream()), { now }).run(listOf("remove", name)))
            assertEquals(emptyList(), store.loadGarminKeys())
            assertEquals(emptySet(), store.garminPhones(ann.player.id))
        }
    }

    @Test
    fun withoutASecretNothingIsOffered() {
        fake.keys += KEY
        val off = newGarmin(game, secret = null)
        assertEquals(GarminStateDto(offered = false), off.state(annRow))
        assertApi(403, GarminErrors.OFF) { off.addKey(annRow, GarminKeyRequest(KEY, acceptedTerms = true)) }
        assertApi(403, GarminErrors.OFF) { off.setInterval(annRow, GarminIntervalRequest(60)) }
        assertApi(403, GarminErrors.OFF) { off.checkNow(annRow) }
        assertApi(403, GarminErrors.OFF) { off.importActivity(annRow, 1, again = false) }
        // The phone may still say so, and removing is always possible
        assertEquals(GarminPlace.PHONE, off.phone(annDevice, GarminPhoneRequest(holds = true)).place)
        assertEquals(GarminPlace.PHONE, off.remove(annRow).place)
        assertFalse(off.runDue())
        off.start()
        assertEquals(0, fake.tokenCalls)
    }

    @Test
    fun theBackgroundChecksRunAndStop() {
        fake.keys += KEY
        fake.tokenStatus = 503
        addKey()
        fake.tokenStatus = null
        walk(1)
        garmin.start()
        val until = System.currentTimeMillis() + 10_000
        while (fake.fitCalls.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(10)
        garmin.close()
        assertEquals(listOf(1L), fake.fitCalls)
        assertEquals(
            GarminOutcomes.IMPORTED,
            garmin
                .state(annRow)
                .activities
                .single()
                .outcome,
        )
    }

    @Test
    fun theKeyNeverShowsInLogsOrAnswers() {
        val err = ByteArrayOutputStream()
        val before = System.err
        System.setErr(PrintStream(err, true))
        try {
            fake.keys += KEY
            walk(1)
            fake.fitStatus[1] = 500
            val answers = ArrayList<String>()
            answers += addKey().toString()
            garmin.runDue()
            answers += GarminKeyRequest(KEY, acceptedTerms = true).toString()
            answers += garmin.state(annRow).toString()
            fake.listStatus = 401
            now += HOUR_MS
            garmin.runDue()
            answers += garmin.state(annRow).toString()
            fake.keys.clear()
            garmin.remove(annRow)
            answers += assertFailsWith<ApiException> { addKey() }.toString()
            for (text in answers + err.toString()) {
                assertFalse(KEY in text, text)
                assertFalse("token-1" in text, text)
            }
            assertTrue("Garmin" in err.toString(), "nothing logged at all?")
        } finally {
            System.setErr(before)
        }
    }

    @Test
    fun keyChecksAreThrottledAndKeepTheBackoff() {
        fake.keys += KEY
        fake.listStatus = 500
        addKeyAndCheck()
        assertEquals(1, fake.tokenCalls)
        // Added again within the gap: not checked with Garmin, the failures carry over, the check waits for the gap
        now += MINUTE_MS
        val again = addKey()
        assertEquals(1, fake.tokenCalls)
        assertEquals(GarminCheckStatus.NOT_CHECKED, again.status)
        assertEquals(now - MINUTE_MS + GarminIntervals.CHECK_NOW_MIN_GAP_MS, again.nextCheckMs)
        assertTrue("""failures":1""" in game.withStore { it.loadGarminKeys() }.single().stateJson)
        assertFalse(garmin.runDue())
        // While Garmin asks to wait, no key check either
        fake.listStatus = 429
        fake.retryAfter = "7200"
        now += GarminIntervals.CHECK_NOW_MIN_GAP_MS
        assertTrue(garmin.runDue())
        now += 10 * MINUTE_MS
        val limited = addKey()
        assertEquals(GarminCheckStatus.RATE_LIMITED, limited.status)
        assertEquals(2, fake.tokenCalls)
        assertFalse(garmin.runDue())
    }

    @Test
    fun aBusyPlayerIsAnsweredAtOnce() {
        fake.keys += KEY
        addKeyAndCheck()
        val gate = java.util.concurrent.CountDownLatch(1)
        fake.listGate = gate
        now += HOUR_MS
        val check = Thread { garmin.runDue() }.apply { start() }
        while (fake.listWaiting == 0) Thread.sleep(5)
        assertTrue(garmin.state(annRow).checking)
        assertApi(409, GarminErrors.BUSY) { garmin.setInterval(annRow, GarminIntervalRequest(30)) }
        assertApi(409, GarminErrors.BUSY) { garmin.remove(annRow) }
        assertApi(409, GarminErrors.BUSY) { addKey() }
        // Check now answers the state: a check is under way
        assertTrue(garmin.checkNow(annRow).checking)
        gate.countDown()
        check.join()
        assertFalse(garmin.state(annRow).checking)
        assertEquals(30, garmin.setInterval(annRow, GarminIntervalRequest(30)).intervalMinutes)
    }

    @Test
    fun aPlayerTheGameDoesNotKnowIsDropped() {
        fake.keys += KEY
        game.withStore { store ->
            store.execute("PRAGMA foreign_keys=OFF")
            store.putGarminKey(GarminKeyRow("ghost", GarminVault(SECRET).seal("ghost", GarminKey(KEY)), 30, 0, "{}"))
            store.execute("PRAGMA foreign_keys=ON")
        }
        addKey()
        assertTrue(garmin.runDue())
        assertEquals(GarminCheckStatus.OK, garmin.state(annRow).status)
        now += 2 * HOUR_MS
        assertTrue(garmin.runDue())
        assertFalse(garmin.runDue())
    }

    @Test
    fun closingStopsTheCallsToGarmin() {
        fake.keys += KEY
        addKeyAndCheck()
        garmin.close()
        now += HOUR_MS
        assertFalse(garmin.runDue())
        assertApi(503, "unavailable") { garmin.setInterval(annRow, GarminIntervalRequest(30)) }
        assertEquals(1, fake.listCalls)
    }

    companion object {
        const val INVITE = "secret code"
        const val KEY = "personal-api-key-0123456789"
        const val SECRET = "a host secret of at least 32 characters"
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60 * MINUTE_MS
    }
}
