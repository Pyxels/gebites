package de.gebites.app.imports.garmin

import de.gebites.app.imports.ImportError
import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.RunImporter
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.runOf
import de.gebites.app.run.squareLoop
import de.gebites.core.garmin.GarminActivity
import de.gebites.core.garmin.GarminActivityType
import de.gebites.core.garmin.GarminError
import de.gebites.core.garmin.GarminKey
import de.gebites.core.imports.Imports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarminSyncTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-07 12:00 UTC */
    private var now = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()
    private var recording = false
    private var me: String? = "p1"
    private val runStore by lazy { RunStore(tmp.root) }
    private val tombstones by lazy { Tombstones(tmp.root) { now } }
    private var refused = emptySet<String>()
    private val importer by lazy { RunImporter(runStore, tombstones, { refused }) { now } }
    private val store = MapStore()
    private val box = FakeBox()
    private val secrets = GarminSecrets(store, box)
    private val state by lazy { GarminStateStore(tmp.root) }
    private val api = FakeGarminApi()
    private val sync by lazy {
        GarminSync(api, secrets, state, importer, {
            runStore.runs.value
        }, { recording }, { me }, { now }, Dispatchers.Unconfined)
    }

    private val gmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)

    /**
     * A Garmin activity [id] whose square loop ended [endAgoMs] ago; its FIT is served too. With [fast] only every
     * fourth point is kept, one second apart: 12 m/s, a ride. [laps] times around makes it longer (one lap takes
     * about four and a half minutes).
     */
    private fun activity(
        id: Long,
        endAgoMs: Long = 60_000,
        type: String = "running",
        gps: Boolean = true,
        fast: Boolean = false,
        manual: Boolean = false,
        laps: Int = 1,
    ): GarminActivity {
        val lap = squareLoop().let { all -> if (fast) all.filterIndexed { i, _ -> i % 4 == 0 } else all }
        val loop = (1..laps).flatMap { lap }
        val points = endingAt(loop, now - endAgoMs)
        api.fits[id] = { fitOf(points) }
        val start = points.first().tMs
        val end = points.last().tMs
        return GarminActivity(
            activityId = id,
            activityType = GarminActivityType(type),
            startTimeGmt = gmt.format(Instant.ofEpochMilli(start)),
            endTimeGmt = gmt.format(Instant.ofEpochMilli(end)),
            beginTimestamp = start,
            elapsedDuration = (end - start) / 1000.0,
            distance = 800.0,
            startLatitude = if (gps) 50.1 else null,
            isManualActivity = manual,
        )
    }

    private fun jwt(expS: Long?): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val payload = if (expS == null) """{"sub":"x"}""" else """{"sub":"x","exp":$expS}"""
        return enc.encodeToString(
            """{"alg":"none"}""".toByteArray(),
        ) + "." + enc.encodeToString(payload.toByteArray()) +
            ".sig"
    }

    private fun withKey(): Unit =
        runBlocking {
            assertEquals(SetKeyResult.Saved, sync.setKey("  my-key\n"))
        }

    /** The runs a check imported. */
    private fun check(trigger: GarminTrigger = GarminTrigger.Manual) = checkAll(trigger).imported

    private fun checkAll(trigger: GarminTrigger) = runBlocking { sync.check(trigger) }

    private fun outcome(id: Long) = state.load().seen(id)?.outcome

    /** A run on the phone from [startMs] to [endMs], recorded or [imported] (only its time window matters here). */
    private fun phoneRun(
        id: String,
        startMs: Long,
        endMs: Long,
        imported: Boolean = false,
    ) {
        val run = runOf(id, squareLoop(lat0 = 50.2))
        runStore.save(run.copy(startedAtMs = startMs, endedAtMs = endMs, imported = imported))
    }

    @Test
    fun aFreshRunIsImportedOnce() {
        withKey()
        assertEquals(listOf("my-key"), api.keysSeen)
        val a = activity(11)
        api.list = { listOf(a) }
        val imported = check()
        val run = imported.single()
        assertEquals(Imports.SOURCE_GARMIN, run.source)
        assertEquals("garmin:11", run.sourceKey)
        assertEquals(RunImporter.garminRunId(11, "p1"), run.id)
        assertEquals(run, runStore.load(run.id))
        assertEquals(GarminOutcome.Imported, outcome(11))
        val ui = sync.ui.value
        assertEquals(GarminStatus.Ok, ui.status)
        assertEquals(1, ui.imported)
        assertEquals(now, ui.lastCheckedMs)
        assertEquals(run.id, ui.rows.single().runId)
        // Again a minute later: nothing new, no second download, the cached token reused
        now += GarminSync.MIN_GAP_MS
        assertEquals(emptyList(), check())
        assertEquals(listOf(11L), api.fitCalls)
        assertEquals(1, api.tokenCalls)
        assertEquals(2, api.listCalls)
    }

    @Test
    fun deletedImportsNeverComeBack() {
        withKey()
        tombstones.add(RunImporter.garminRunId(5, "p1"), "garmin:5")
        val a = activity(5)
        api.list = { listOf(a) }
        assertEquals(emptyList(), check())
        assertEquals(emptyList(), api.fitCalls)
        assertEquals(GarminOutcome.Deleted, outcome(5))
    }

    @Test
    fun anImportDeletedLaterShowsDeleted() {
        withKey()
        val a = activity(6)
        api.list = { listOf(a) }
        val run = check().single()
        tombstones.add(run.id, run.sourceKey)
        runStore.delete(run.id)
        runBlocking { sync.refresh() }
        assertEquals(
            GarminOutcome.Deleted,
            sync.ui.value.rows
                .single()
                .outcome,
        )
    }

    @Test
    fun staleIgnoredAndNoGps() {
        withKey()
        // Past the 7 days but still listed, and past the list window
        val stale = activity(1, endAgoMs = Imports.MAX_AGE_MS + 3_600_000L)
        val ancient = activity(2, endAgoMs = GarminSync.LIST_WINDOW_MS + 3_600_000L)
        val treadmill = activity(3, type = "treadmill_running")
        val ride = activity(4, type = "cycling")
        val manual = activity(5, manual = true)
        val noGps = activity(6, gps = false)
        val walk = activity(7, type = "hiking")
        api.list = { listOf(walk, noGps, manual, ride, treadmill, stale, ancient) }
        val imported = check()
        assertEquals(listOf(RunImporter.garminRunId(7, "p1")), imported.map { it.id })
        assertEquals(listOf(7L), api.fitCalls)
        assertEquals(GarminOutcome.Stale, outcome(1))
        assertEquals(GarminOutcome.NoGps, outcome(6))
        for (id in listOf(2L, 3L, 4L, 5L)) assertNull(outcome(id))
        val rows = sync.ui.value.rows
        assertEquals(setOf(1L, 6L, 7L), rows.map { it.id }.toSet())
        assertTrue(rows.none { it.canImportAnyway })
    }

    @Test
    fun fastAndOverlappingAreSkippedThenImportedAnyway() {
        withKey()
        // A run already on the phone over the same time as activity 22
        val mine = endingAt(squareLoop(lat0 = 50.2), now - 60_000)
        runStore.save(runOf("mine", mine).copy(startedAtMs = mine.first().tMs, endedAtMs = mine.last().tMs))
        val fast = activity(21, endAgoMs = 3 * 3_600_000L, fast = true)
        val same = activity(22)
        api.list = { listOf(same, fast) }
        assertEquals(emptyList(), check())
        assertEquals(GarminOutcome.SkippedFast, outcome(21))
        assertEquals(GarminOutcome.SkippedDuplicate, outcome(22))
        assertTrue(state.load().seen(21)!!.kmh!! > 20)
        assertEquals(mine.first().tMs, state.load().seen(22)!!.overlapStartMs)
        val ui = sync.ui.value
        assertEquals(2, ui.skipped)
        assertTrue(ui.rows.all { it.canImportAnyway })

        val run = assertIs<ImportResult.Imported>(runBlocking { sync.importAnyway(21) }).run
        assertEquals(Imports.SOURCE_GARMIN, run.source)
        assertIs<ImportResult.Imported>(runBlocking { sync.importAnyway(22) })
        assertEquals(listOf(22L, 21L, 21L, 22L), api.fitCalls)
        assertEquals(GarminOutcome.Imported, outcome(21))
        assertEquals(GarminOutcome.Imported, outcome(22))
        assertEquals(2, sync.ui.value.imported)
        // Not skipped any more: no second Import anyway
        assertEquals(ImportResult.Failed(ImportError.GarminFailed), runBlocking { sync.importAnyway(21) })
    }

    @Test
    fun importAnywayOfARunImportedAnotherWayGivesThatRun() {
        withKey()
        val a = activity(23)
        // Its GPX file was imported by hand before the check
        phoneRun("gpx", a.startMs!!, a.endMs!!, imported = true)
        api.list = { listOf(a) }
        assertEquals(emptyList(), check())
        assertEquals(GarminOutcome.SkippedDuplicate, outcome(23))
        val result = assertIs<ImportResult.AlreadyImported>(runBlocking { sync.importAnyway(23) })
        assertEquals("gpx", result.run.id)
        assertEquals(listOf("gpx"), runStore.runs.value.map { it.id })
        // Still skipped, so it can be imported once the other run is gone
        val row =
            sync.ui.value.rows
                .single()
        assertEquals(GarminOutcome.SkippedDuplicate, row.outcome)
        assertTrue(row.canImportAnyway)
        runStore.delete("gpx")
        val run = assertIs<ImportResult.Imported>(runBlocking { sync.importAnyway(23) }).run
        assertEquals(RunImporter.garminRunId(23, "p1"), run.id)
        assertEquals(listOf(run.id), runStore.runs.value.map { it.id })
        assertEquals(GarminOutcome.Imported, outcome(23))
    }

    @Test
    fun importAnywayPassesOverARunTheServerRefused() {
        withKey()
        val a = activity(25)
        // Another account's import of the same activity, on this phone still
        phoneRun("other", a.startMs!!, a.endMs!!, imported = true)
        refused = setOf("other")
        api.list = { listOf(a) }
        check()
        val run = assertIs<ImportResult.Imported>(runBlocking { sync.importAnyway(25) }).run
        assertEquals(setOf("other", run.id), runStore.runs.value.mapTo(HashSet()) { it.id })
    }

    @Test
    fun importAgainOfARunImportedAnotherWayGivesThatRun() {
        withKey()
        val a = activity(24)
        api.list = { listOf(a) }
        val run = check().single()
        tombstones.add(run.id, run.sourceKey)
        runStore.delete(run.id)
        phoneRun("gpx", run.startedAtMs, run.endedAtMs, imported = true)
        val before = state.load().seen(24)
        val result = assertIs<ImportResult.AlreadyImported>(runBlocking { sync.importAgain(24) })
        assertEquals("gpx", result.run.id)
        assertEquals(listOf("gpx"), runStore.runs.value.map { it.id })
        // Still deleted, so it can be imported again once the other run is gone
        assertEquals(before, state.load().seen(24))
        val row =
            sync.ui.value.rows
                .single()
        assertEquals(GarminOutcome.Deleted, row.outcome)
        assertTrue(row.canImportAgain)
        runStore.delete("gpx")
        val again = assertIs<ImportResult.Imported>(runBlocking { sync.importAgain(24) }).run
        assertEquals(listOf(again.id), runStore.runs.value.map { it.id })
        assertEquals(
            GarminOutcome.Imported to again.id,
            sync.ui.value.rows
                .single()
                .let { it.outcome to it.runId },
        )
    }

    @Test
    fun importAnywayAfter7DaysRefuses() {
        withKey()
        val fast = activity(31, fast = true)
        api.list = { listOf(fast) }
        check()
        assertEquals(GarminOutcome.SkippedFast, outcome(31))
        now += Imports.MAX_AGE_MS
        runBlocking { sync.refresh() }
        val row =
            sync.ui.value.rows
                .single()
        assertEquals(GarminOutcome.Stale, row.outcome)
        assertFalse(row.canImportAnyway)
        assertEquals(ImportResult.Failed(ImportError.Stale), runBlocking { sync.importAnyway(31) })
        assertEquals(listOf(31L), api.fitCalls)
    }

    @Test
    fun noCheckWhileARunRecordsOrWithoutAccount() {
        withKey()
        api.list = { listOf(activity(1)) }
        recording = true
        assertEquals(emptyList(), check())
        recording = false
        me = null
        assertEquals(emptyList(), check())
        assertEquals(0, api.listCalls)
        me = "p1"
        assertEquals(1, check().size)
    }

    @Test
    fun noKeyNoCheck() {
        api.list = { listOf(activity(1)) }
        assertEquals(emptyList(), check())
        assertEquals(0, api.tokenCalls + api.listCalls)
        assertFalse(sync.ui.value.hasKey)
    }

    @Test
    fun foregroundAndBackgroundThrottle() {
        withKey()
        check(GarminTrigger.Foreground)
        now += GarminSync.FOREGROUND_EVERY_MS - 1
        check(GarminTrigger.Foreground)
        assertEquals(1, api.listCalls)
        // The background job runs on its own schedule, but not right after another check
        check(GarminTrigger.Background)
        assertEquals(2, api.listCalls)
        now += 30_000
        check(GarminTrigger.Background)
        assertEquals(2, api.listCalls)
        // Check now waits a minute after any check too
        check(GarminTrigger.Manual)
        assertEquals(2, api.listCalls)
        now += 30_000
        check(GarminTrigger.Manual)
        assertEquals(3, api.listCalls)
        now += GarminSync.FOREGROUND_EVERY_MS
        check(GarminTrigger.Foreground)
        assertEquals(4, api.listCalls)
    }

    @Test
    fun tokenIsReusedUntilAnHourBeforeItExpires() {
        api.tokens.addLast { jwt(now / 1000 + 24 * 3600) }
        api.tokens.addLast { jwt(null) }
        withKey()
        check()
        now += 22 * 3_600_000L
        check()
        assertEquals(1, api.tokenCalls)
        // 23 h after issue: within the last hour, so a new exchange (this one without exp: 23 h)
        now += 3_600_000L
        check()
        assertEquals(2, api.tokenCalls)
        now += 23 * 3_600_000L - GarminSync.MIN_GAP_MS
        check()
        assertEquals(2, api.tokenCalls)
        now += GarminSync.MIN_GAP_MS
        check()
        assertEquals(3, api.tokenCalls)
    }

    @Test
    fun jwtExpiry() {
        assertEquals(1_800_000_000_000L, GarminSync.jwtExpiryMs(jwt(1_800_000_000L)))
        assertNull(GarminSync.jwtExpiryMs(jwt(null)))
        assertNull(GarminSync.jwtExpiryMs("not-a-jwt"))
        assertNull(GarminSync.jwtExpiryMs("a.!!!.c"))
        assertNull(GarminSync.jwtExpiryMs("a.${Base64.getUrlEncoder().encodeToString("[1]".toByteArray())}.c"))
        assertEquals(now + 23 * 3_600_000L, GarminSync.validUntil("opaque", now))
    }

    @Test
    fun aRefusedTokenIsExchangedOnce() {
        withKey()
        api.nextDataError = GarminError.Unauthorized(401)
        check()
        assertEquals(2, api.tokenCalls)
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
        assertEquals(listOf("token-1", "token-2"), api.usedTokens)
    }

    @Test
    fun aCallRefusedWithAFreshTokenIsAFailureNotARefusedKey() {
        withKey()
        api.list = { throw GarminError.Unauthorized(401) }
        check()
        // Only the token endpoint judges the key: this is a failure with the usual backoff
        assertEquals(GarminStatus.Failing, sync.ui.value.status)
        assertEquals(2, api.listCalls)
        assertEquals(2, api.tokenCalls)
        api.list = { emptyList() }
        now += 15 * 60_000L
        check(GarminTrigger.Background)
        assertEquals(3, api.listCalls)
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
    }

    @Test
    fun aRefusedKeyStopsChecksUntilANewKey() {
        withKey()
        secrets.clearToken()
        api.tokens.addLast { throw GarminError.KeyRejected(401) }
        check()
        assertEquals(GarminStatus.KeyRejected, sync.ui.value.status)
        now += 3_600_000L
        check()
        check(GarminTrigger.Background)
        assertEquals(0, api.listCalls)
        runBlocking { sync.setKey("new-key") }
        check()
        assertEquals(1, api.listCalls)
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
    }

    @Test
    fun theTokenEndpointRefusingTheKeyStopsChecks() {
        withKey()
        // The cached token is gone (expired): the exchange refuses the key
        secrets.clearToken()
        api.tokens.addLast { throw GarminError.KeyRejected(403) }
        check()
        assertEquals(GarminStatus.KeyRejected, sync.ui.value.status)
        now += 24 * 3_600_000L
        check(GarminTrigger.Background)
        assertEquals(0, api.listCalls)
        assertTrue(sync.ui.value.hasKey)
    }

    @Test
    fun rateLimitBacksOff() {
        withKey()
        api.list = { throw GarminError.RateLimited(null) }
        check()
        assertEquals(GarminStatus.RateLimited, sync.ui.value.status)
        assertEquals(now + GarminSync.RATE_LIMIT_WAIT_MS, sync.ui.value.retryAtMs)
        now += GarminSync.RATE_LIMIT_WAIT_MS - 1
        // Check now waits out a rate limit too
        check()
        assertEquals(1, api.listCalls)
        now += 1
        check(GarminTrigger.Background)
        assertEquals(2, api.listCalls)
        assertEquals(now + 2 * GarminSync.RATE_LIMIT_WAIT_MS, sync.ui.value.retryAtMs)
        api.list = { throw GarminError.RateLimited(120_000) }
        now += 2 * GarminSync.RATE_LIMIT_WAIT_MS
        check(GarminTrigger.Background)
        assertEquals(now + 120_000, sync.ui.value.retryAtMs)
        api.list = { emptyList() }
        now += 120_000
        check(GarminTrigger.Background)
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
        assertNull(sync.ui.value.retryAtMs)
    }

    @Test
    fun failuresInARowWait() {
        withKey()
        api.list = { throw GarminError.Network("x") }
        check(GarminTrigger.Background)
        now += 15 * 60_000L
        check(GarminTrigger.Background)
        assertNull(sync.ui.value.retryAtMs)
        now += 15 * 60_000L
        check(GarminTrigger.Background)
        assertEquals(GarminStatus.Offline, sync.ui.value.status)
        assertEquals(now + GarminSync.FAILURE_WAIT_MS, sync.ui.value.retryAtMs)
        now += 15 * 60_000L
        check(GarminTrigger.Background)
        assertEquals(3, api.listCalls)
        // Check now goes ahead anyway
        api.list = { throw GarminError.Server(503) }
        check(GarminTrigger.Manual)
        assertEquals(4, api.listCalls)
        assertEquals(GarminStatus.Failing, sync.ui.value.status)
        assertEquals(now + 2 * GarminSync.FAILURE_WAIT_MS, sync.ui.value.retryAtMs)
        assertEquals(GarminSync.MAX_WAIT_MS, GarminSync.backoff(GarminSync.FAILURE_WAIT_MS, 5))
        assertEquals(GarminSync.MAX_WAIT_MS, GarminSync.backoff(GarminSync.FAILURE_WAIT_MS, 80))
    }

    @Test
    fun anUnreadableDownloadIsMarkedAndTheCheckGoesOn() {
        withKey()
        val broken = activity(41)
        api.fits[41] = { throw GarminError.Malformed("zip") }
        val notFit = activity(42)
        api.fits[42] = { "nope".toByteArray() }
        val good = activity(43)
        api.list = { listOf(broken, notFit, good) }
        assertEquals(1, check().size)
        assertEquals(GarminOutcome.Unreadable, outcome(41))
        assertEquals(GarminOutcome.Unreadable, outcome(42))
        assertEquals(GarminOutcome.Imported, outcome(43))
    }

    @Test
    fun aFailedDownloadIsTriedAgain() {
        withKey()
        val a = activity(51)
        api.list = { listOf(a) }
        val fit = api.fits.getValue(51)
        api.fits[51] = { throw GarminError.Network("x") }
        assertEquals(emptyList(), check())
        assertNull(outcome(51))
        api.fits[51] = fit
        now += GarminSync.MIN_GAP_MS
        assertEquals(1, check().size)
    }

    @Test
    fun oldEntriesArePruned() {
        withKey()
        api.list = { listOf(activity(61)) }
        check()
        assertEquals(GarminOutcome.Imported, outcome(61))
        api.list = { emptyList() }
        now += GarminSync.KEEP_MS + 3_600_000L
        check()
        assertNull(outcome(61))
    }

    @Test
    fun pagesOnlyWhileAWholePageIsRecent() {
        withKey()
        val many = (1..45L).map { activity(1000 + it, endAgoMs = 20 * 3_600_000L) }
        api.list = { many }
        check()
        assertEquals(3, api.listCalls)
        assertEquals(45, state.load().activities.size)
        val few =
            (1..25L).map {
                activity(
                    2000 + it,
                    endAgoMs = if (it <= 10) 3_600_000L else GarminSync.LIST_WINDOW_MS + 3_600_000L,
                )
            }
        api.list = { few }
        now += GarminSync.MIN_GAP_MS
        check()
        assertEquals(4, api.listCalls)
    }

    @Test
    fun keys() {
        runBlocking {
            assertEquals(SetKeyResult.Invalid, sync.setKey("  "))
            assertEquals(SetKeyResult.Invalid, sync.setKey("kéy"))
            api.tokens.addLast { throw GarminError.KeyRejected(401) }
            assertEquals(SetKeyResult.Rejected, sync.setKey("bad"))
            assertFalse(secrets.hasKey())
            api.tokens.addLast { throw GarminError.Network("x") }
            assertEquals(SetKeyResult.Unchecked, sync.setKey("offline"))
            assertTrue(secrets.hasKey())
            assertNull(secrets.token())
            assertEquals(GarminStatus.NotChecked, sync.ui.value.status)
            assertEquals(SetKeyResult.Saved, sync.setKey("good"))
            assertEquals(StoredKey.Present(GarminKey("good")), secrets.key())
            assertTrue(store.values.values.none { it.contains("good") })
        }
    }

    @Test
    fun removeKeyClearsEverything() {
        withKey()
        api.list = { listOf(activity(71)) }
        check()
        runBlocking { sync.removeKey() }
        assertFalse(secrets.hasKey())
        assertEquals(emptyMap(), store.values)
        assertEquals(1, box.destroyed)
        assertEquals(GarminStateData(), state.load())
        assertFalse(GarminStateStore(tmp.root).load().activities.isNotEmpty())
        val ui = sync.ui.value
        assertFalse(ui.hasKey)
        assertEquals(emptyList(), ui.rows)
        assertEquals("off", sync.diagnostics())
    }

    @Test
    fun aKeyThatNoLongerOpensIsCleared() {
        withKey()
        // The Keystore key is gone (a restore, an OEM reset)
        box.generation++
        check()
        assertFalse(secrets.hasKey())
        assertTrue(sync.ui.value.keyLost)
        assertEquals(0, api.listCalls)
        runBlocking { sync.setKey("again") }
        assertFalse(sync.ui.value.keyLost)
    }

    @Test
    fun diagnosticsNeverHoldTheKey() {
        withKey()
        check()
        assertEquals("on, status=Ok", sync.diagnostics())
    }

    @Test
    fun stateSurvivesARestart() {
        withKey()
        api.list = { listOf(activity(81)) }
        check()
        val again =
            GarminSync(
                api,
                GarminSecrets(store, box),
                GarminStateStore(tmp.root),
                importer,
                { runStore.runs.value },
                { false },
                { "p1" },
                { now },
                Dispatchers.Unconfined,
            )
        now += GarminSync.MIN_GAP_MS
        assertEquals(emptyList(), runBlocking { again.check(GarminTrigger.Manual) }.imported)
        assertEquals(listOf(81L), api.fitCalls)
        assertEquals(2, api.listCalls)
    }

    @Test
    fun aFileGarminRefusesIsMarkedAndTheOthersGoOn() {
        withKey()
        val missing = activity(91)
        api.fits[91] = { throw GarminError.Server(404) }
        val refused = activity(92)
        api.fits[92] = { throw GarminError.Unauthorized(403) }
        val good = activity(93, endAgoMs = 2 * 3_600_000L)
        api.list = { listOf(missing, refused, good) }
        assertEquals(1, check().size)
        assertEquals(GarminOutcome.Unreadable, outcome(91))
        // Refused twice, the second time with a token just issued: this file, not the key
        assertEquals(GarminOutcome.Unreadable, outcome(92))
        assertEquals(GarminOutcome.Imported, outcome(93))
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
    }

    @Test
    fun aFileGarminKeepsFailingIsGivenUpAfterThreeChecks() {
        withKey()
        val failing = activity(95)
        api.fits[95] = { throw GarminError.Server(500) }
        val older = activity(96, endAgoMs = 5 * 3_600_000L)
        api.list = { listOf(failing, older) }
        repeat(GarminSync.FIT_TRIES - 1) {
            assertEquals(emptyList(), check())
            assertNull(outcome(95))
            assertNull(outcome(96))
            assertEquals(GarminStatus.Failing, sync.ui.value.status)
            now += 15 * 60_000L
        }
        assertEquals(1, check().size)
        assertEquals(GarminOutcome.Unreadable, outcome(95))
        assertEquals(GarminOutcome.Imported, outcome(96))
        assertEquals(emptyMap(), state.load().fitFailures)
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
    }

    @Test
    fun anUnexpectedErrorCountsAsAFailureWithItsBackoff() {
        withKey()
        api.list = { throw IllegalStateException("bug") }
        repeat(GarminSync.FAILURES_BEFORE_WAIT) {
            check(GarminTrigger.Background)
            now += 15 * 60_000L
        }
        val ui = sync.ui.value
        assertEquals(GarminStatus.PhoneFailing, ui.status)
        assertTrue(ui.retryAtMs!! > now)
        assertEquals(now - 15 * 60_000L, ui.lastCheckedMs)
        check(GarminTrigger.Background)
        assertEquals(GarminSync.FAILURES_BEFORE_WAIT, api.listCalls)
    }

    @Test
    fun aKeystoreFailingForNowKeepsTheKey() {
        withKey()
        box.failing = true
        check(GarminTrigger.Background)
        assertTrue(secrets.hasKey())
        assertFalse(sync.ui.value.keyLost)
        assertEquals(GarminStatus.PhoneFailing, sync.ui.value.status)
        assertEquals(StoredKey.Unavailable, secrets.key())
        assertNull(secrets.token())
        assertEquals(0, api.listCalls)
        assertEquals(0, box.destroyed)
        box.failing = false
        now += 15 * 60_000L
        check(GarminTrigger.Background)
        assertEquals(1, api.listCalls)
        assertEquals(GarminStatus.Ok, sync.ui.value.status)
    }

    @Test
    fun aKeystoreFailingWhenSavingAKeyStoresNothing() {
        box.failing = true
        assertEquals(SetKeyResult.Failed, runBlocking { sync.setKey("k") })
        assertFalse(secrets.hasKey())
    }

    @Test
    fun aRateLimitWhenSavingAKeyIsKept() {
        api.tokens.addLast { throw GarminError.RateLimited(600_000) }
        assertEquals(SetKeyResult.Unchecked, runBlocking { sync.setKey("k") })
        assertEquals(GarminStatus.RateLimited, sync.ui.value.status)
        assertEquals(now + 600_000, sync.ui.value.retryAtMs)
        check(GarminTrigger.Background)
        assertEquals(1, api.tokenCalls)
        assertEquals(0, api.listCalls)
        // Saved again while limited and offline: the wait stays
        api.tokens.addLast { throw GarminError.Network("x") }
        runBlocking { sync.setKey("k2") }
        assertEquals(now + 600_000, sync.ui.value.retryAtMs)
        now += 600_000
        check(GarminTrigger.Background)
        assertEquals(1, api.listCalls)
    }

    @Test
    fun outcomesOfFailedImports() {
        assertNull(GarminSync.outcomeOf(ImportError.FromFuture))
        assertNull(GarminSync.outcomeOf(ImportError.SaveFailed))
        assertEquals(GarminOutcome.NotImportable, GarminSync.outcomeOf(ImportError.TooLong))
        assertEquals(GarminOutcome.Unreadable, GarminSync.outcomeOf(ImportError.NotFit))
    }

    @Test
    fun importAnywayWithALostKeySaysSo() {
        withKey()
        api.list = { listOf(activity(97, fast = true)) }
        check()
        box.generation++
        assertEquals(ImportResult.Failed(ImportError.GarminFailed), runBlocking { sync.importAnyway(97) })
        assertTrue(sync.ui.value.keyLost)
        assertFalse(sync.ui.value.hasKey)
    }

    @Test
    fun aTokenErrorDuringADownloadIsACheckFailureNotTheFiles() {
        withKey()
        val one = activity(101)
        api.fits[101] = { throw GarminError.Unauthorized(401) }
        api.list = { listOf(one) }
        repeat(GarminSync.FIT_TRIES + 1) {
            api.tokens.addLast { throw GarminError.Server(500) }
            assertEquals(emptyList(), check())
            assertEquals(GarminStatus.Failing, sync.ui.value.status)
            assertNull(outcome(101))
            assertEquals(emptyMap(), state.load().fitFailures)
            now += 6 * 3_600_000L
        }
    }

    @Test
    fun aSecondFileRefusedWithAFreshTokenFailsTheCheck() {
        withKey()
        val first = activity(111)
        val second = activity(112, endAgoMs = 2 * 3_600_000L)
        val third = activity(113, endAgoMs = 3 * 3_600_000L)
        for (id in listOf(111L, 112L, 113L)) api.fits[id] = { throw GarminError.Unauthorized(403) }
        api.list = { listOf(first, second, third) }
        assertEquals(emptyList(), check())
        assertEquals(GarminOutcome.Unreadable, outcome(111))
        assertNull(outcome(112))
        assertNull(outcome(113))
        // One exchange (after the key was saved) and three downloads, not two of each per activity
        assertEquals(2, api.tokenCalls)
        assertEquals(listOf(111L, 111L, 112L), api.fitCalls)
        assertEquals(GarminStatus.Failing, sync.ui.value.status)
        assertEquals(1, state.load().failures)
    }

    @Test
    fun failedDownloadsArePrunedWithTheActivities() {
        val data =
            GarminStateData(
                fitFailures = mapOf(1L to GarminFitFailure(1, endMs = 1_000), 2L to GarminFitFailure(2, endMs = 5_000)),
            )
        assertEquals(setOf(2L), data.pruned(beforeMs = 2_000).fitFailures.keys)
    }

    @Test
    fun aFileFailingIsForgottenWhenItsActivityIsOld() {
        withKey()
        val failing = activity(121)
        api.fits[121] = { throw GarminError.Server(503) }
        api.list = { listOf(failing) }
        check()
        assertEquals(setOf(121L), state.load().fitFailures.keys)
        api.list = { emptyList() }
        now += GarminSync.KEEP_MS + 3_600_000L
        check()
        assertEquals(emptyMap(), state.load().fitFailures)
    }

    @Test
    fun aShortPhoneRunInsideALongWatchRunDoesNotBlockTheImport() {
        withKey()
        // An hour on the watch; the phone recorded one minute of it (started and stopped again to rely on the watch)
        val watch = activity(131, laps = 14)
        val start = watch.startMs!!
        assertTrue(watch.endMs!! - start >= 60 * 60_000L)
        phoneRun("mine", start + 10 * 60_000L, start + 11 * 60_000L)
        api.list = { listOf(watch) }
        val result = checkAll(GarminTrigger.Background)
        assertEquals(listOf(RunImporter.garminRunId(131, "p1")), result.imported.map { it.id })
        assertEquals(emptyList(), result.skipsToTell)
        assertEquals(GarminOutcome.Imported, outcome(131))
        assertEquals(0, sync.ui.value.skipped)
    }

    @Test
    fun aPhoneRunCoveringHalfOfTheWatchRunSkipsIt() {
        withKey()
        val half = activity(141)
        val under = activity(142, endAgoMs = 2 * 3_600_000L)
        val all = activity(143, endAgoMs = 4 * 3_600_000L)
        val inside = activity(144, endAgoMs = 6 * 3_600_000L)

        fun halfOf(a: GarminActivity) = (a.endMs!! - a.startMs!!) / 2
        // Exactly half of the watch's run, and one millisecond less
        phoneRun("half", half.startMs!!, half.startMs!! + halfOf(half))
        phoneRun("under", under.startMs!!, under.startMs!! + halfOf(under) - 1)
        // All of it, and a run much longer than the watch's that contains it
        phoneRun("all", all.startMs!!, all.endMs!!)
        phoneRun("long", inside.startMs!! - 3_600_000L, inside.endMs!! + 3_600_000L)
        api.list = { listOf(half, under, all, inside) }
        assertEquals(listOf(RunImporter.garminRunId(142, "p1")), check().map { it.id })
        assertEquals(GarminOutcome.SkippedDuplicate, outcome(141))
        assertEquals(GarminOutcome.Imported, outcome(142))
        assertEquals(GarminOutcome.SkippedDuplicate, outcome(143))
        assertEquals(GarminOutcome.SkippedDuplicate, outcome(144))
        assertEquals(half.startMs, state.load().seen(141)!!.overlapStartMs)
        assertEquals(inside.startMs!! - 3_600_000L, state.load().seen(144)!!.overlapStartMs)
    }

    @Test
    fun aBackgroundSkipIsHandedOutOnceForItsNotification() {
        withKey()
        val ride = activity(151, endAgoMs = 3 * 3_600_000L, fast = true)
        val same = activity(152)
        phoneRun("mine", same.startMs!!, same.endMs!!)
        api.list = { listOf(same, ride) }
        val result = checkAll(GarminTrigger.Background)
        assertEquals(emptyList(), result.imported)
        assertEquals(listOf(152L, 151L), result.skipsToTell.map { it.id })
        assertEquals(
            listOf(GarminOutcome.SkippedDuplicate, GarminOutcome.SkippedFast),
            result.skipsToTell.map { it.outcome },
        )
        assertEquals(same.startMs, result.skipsToTell.first().overlapStartMs)
        assertTrue(result.skipsToTell.last().kmh!! > 20)
        // Written down as told: the next background check does not hand them out again
        assertTrue(state.load().activities.none { it.skipUntold })
        now += GarminSync.MIN_GAP_MS
        assertEquals(emptyList(), checkAll(GarminTrigger.Background).skipsToTell)
        // Import anyway stays on the card
        val ui = sync.ui.value
        assertEquals(2, ui.skipped)
        assertTrue(ui.rows.all { it.canImportAnyway })
    }

    @Test
    fun aSkipMadeOnScreenIsNotToldLater() {
        withKey()
        val ride = activity(161, fast = true)
        api.list = { listOf(ride) }
        assertEquals(GarminCheck.NONE, checkAll(GarminTrigger.Foreground))
        assertEquals(GarminOutcome.SkippedFast, outcome(161))
        // Check now, the same
        now += GarminSync.MIN_GAP_MS
        val same = activity(162)
        phoneRun("mine", same.startMs!!, same.endMs!!)
        api.list = { listOf(same, ride) }
        assertEquals(GarminCheck.NONE, checkAll(GarminTrigger.Manual))
        assertEquals(GarminOutcome.SkippedDuplicate, outcome(162))
        assertTrue(state.load().activities.none { it.skipUntold })
        // The background job finds nothing to tell
        now += GarminSync.MIN_GAP_MS
        assertEquals(GarminCheck.NONE, checkAll(GarminTrigger.Background))
    }

    @Test
    fun aSkipLeftUntoldIsHandedOutByTheNextBackgroundCheckUnlessTooOld() {
        // What a background check that was cut off (the job stopped) leaves behind
        val fresh =
            GarminSeen(
                id = 1,
                startMs = now - 2 * 3_600_000L,
                endMs = now - 3_600_000L,
                typeKey = "running",
                outcome = GarminOutcome.SkippedFast,
                kmh = 25,
                skipUntold = true,
            )
        val stale = fresh.copy(id = 2, endMs = now - Imports.MAX_AGE_MS)
        val told = fresh.copy(id = 3, skipUntold = false)
        // Imported anyway meanwhile
        val imported = fresh.copy(id = 4, outcome = GarminOutcome.Imported)
        val data = GarminStateData(activities = listOf(fresh, stale, told, imported))
        assertEquals(listOf(fresh), data.untoldSkips(now))
        assertTrue(data.withSkipsTold().activities.none { it.skipUntold })

        withKey()
        state.save(state.load().copy(activities = data.activities))
        // A check on screen leaves them for the background job
        assertEquals(emptyList(), checkAll(GarminTrigger.Foreground).skipsToTell)
        now += GarminSync.MIN_GAP_MS
        assertEquals(listOf(1L), checkAll(GarminTrigger.Background).skipsToTell.map { it.id })
        assertTrue(state.load().activities.none { it.skipUntold })
        now += GarminSync.MIN_GAP_MS
        assertEquals(emptyList(), checkAll(GarminTrigger.Background).skipsToTell)
    }
}
