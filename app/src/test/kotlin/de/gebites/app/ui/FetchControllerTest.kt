package de.gebites.app.ui

import de.gebites.app.imports.FetchedActivity
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.ServerFetch
import de.gebites.app.imports.toFetch
import de.gebites.app.net.ApiError
import de.gebites.core.api.GarminActivityDto
import de.gebites.core.api.GarminCheckStatus
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminPlace
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.PolarStatus
import de.gebites.core.api.UploadResult
import de.gebites.core.imports.FetchOutcomes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FetchControllerTest {
    private val now = 1_000_000_000_000L
    private val minute = 60_000L
    private val connected =
        ServerFetch(ImportSource.Polar, offered = true, connected = true, status = PolarStatus.OK, lastCheckedMs = 0)

    private fun exercise(
        id: String,
        outcome: String,
        runId: String? = null,
        overlap: String? = null,
        untilMs: Long = now + minute,
    ) = FetchedActivity(
        id,
        now - 2 * minute,
        now - minute,
        "RUNNING",
        outcome,
        runId,
        distanceM = 5_200.0,
        overlapRunId = overlap,
        importUntilMs = untilMs,
    )

    private class FakeServer : FetchServer {
        var state = ServerFetch(ImportSource.Polar, offered = true)
        var fail: ApiError? = null
        var actFail: ApiError? = null
        var page = "https://flow.polar.com/oauth2/authorization?state=s"
        val imports = ArrayList<Pair<String, Boolean>>()
        var onImport: () -> Unit = {}

        /** Holds the answers of actions back until it completes. */
        var hold: CompletableDeferred<Unit>? = null

        override suspend fun state(): ServerFetch {
            fail?.let { throw it }
            return state
        }

        override suspend fun connect(): String {
            hold?.await()
            actFail?.let { throw it }
            return page
        }

        override suspend fun check(): ServerFetch {
            hold?.await()
            actFail?.let { throw it }
            state = state.copy(checking = true)
            return state
        }

        override suspend fun setInterval(minutes: Int): ServerFetch {
            state = state.copy(intervalMinutes = minutes)
            return state
        }

        override suspend fun disconnect(): ServerFetch {
            state = ServerFetch(ImportSource.Polar, offered = true)
            return state
        }

        override suspend fun import(
            activityId: String,
            again: Boolean,
        ): UploadResult {
            actFail?.let { throw it }
            imports += activityId to again
            onImport()
            return UploadResult("r1", 1)
        }
    }

    private class Calls : FetchHooks {
        var imported = 0
        var connected = 0
        val byHand = ArrayList<Double?>()
        val seen = ArrayList<ServerFetch>()

        override fun answered(state: ServerFetch) {
            seen += state
        }

        override fun imported() {
            imported++
        }

        override fun connected() {
            connected++
        }

        override fun importedByHand(distanceM: Double?) {
            byHand += distanceM
        }
    }

    private fun withPolar(block: suspend CoroutineScope.(FetchController, FakeServer, Calls) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val server = FakeServer()
            val calls = Calls()
            scope.block(FetchController(ImportSource.Polar, scope, server, { now }, calls), server, calls)
            scope.cancel()
        }

    private suspend fun FetchController.until(what: (FetchUi) -> Boolean): FetchUi =
        withTimeout(10_000) { ui.first(what) }

    @Test
    fun anAnswerForTheAccountBeforeChangesNothing() =
        withPolar { c, server, calls ->
            val hold = CompletableDeferred<Unit>()
            server.hold = hold
            server.state = connected
            c.checkNow()
            c.openConnect()
            c.connect()
            yield()
            c.forget()
            hold.complete(Unit)
            repeat(10) { yield() }
            assertEquals(FetchUi(ImportSource.Polar), c.ui.value)
            assertTrue(calls.seen.isEmpty())
            // And nothing of it opens Polar's page
            assertNull(withTimeoutOrNull(50) { c.pages.first() })
        }

    @Test
    fun anOlderServerOffersNothingAndNoAnswerOffersRetry() =
        withPolar { c, server, _ ->
            server.fail = ApiError.Network(IOException("down"))
            c.reload()
            val down = c.until { it.loadFailed }
            assertNull(down.state)
            assertTrue(down.showsSettings)
            assertFalse(down.connectable)
            server.fail = ApiError.Http(404, "not_found")
            c.reload()
            val old = c.until { it.state != null }
            assertFalse(old.showsSettings)
            assertFalse(old.connectable)
            server.fail = null
            c.reload()
            assertTrue(c.until { it.connectable }.showsSettings)
        }

    @Test
    fun connectOpensPolarsPageAndSaysSoOnceBack() =
        withPolar { c, server, calls ->
            c.reload()
            c.until { it.connectable }
            c.openConnect()
            c.connect()
            assertEquals(server.page, withTimeout(10_000) { c.pages.first() })
            c.until { it.connect == null }
            // Back without having allowed it: nothing to say
            val first = launch { c.watch() }
            c.until { it.connectable }
            first.cancel()
            assertEquals(0, calls.connected)
            // Back again, now connected: said once
            server.state = connected
            val second = launch { c.watch() }
            c.until { it.connected }
            c.reload()
            second.cancel()
            assertEquals(1, calls.connected)
        }

    @Test
    fun onlyAWebPageIsOpened() =
        withPolar { c, server, _ ->
            server.page = "intent://evil"
            c.openConnect()
            c.connect()
            assertEquals(FetchProblem.Other, c.until { it.connect?.problem != null }.connect?.problem)
        }

    @Test
    fun connectedElsewhereMeanwhileShowsTheState() =
        withPolar { c, server, _ ->
            server.state = connected
            server.actFail = ApiError.Http(409, PolarErrors.CONNECTED)
            c.openConnect()
            c.connect()
            assertNull(c.until { it.connected }.connect)
        }

    @Test
    fun aCheckThatImportsAsksForASync() =
        withPolar { c, server, calls ->
            server.state = connected.copy(activities = listOf(exercise("a", FetchOutcomes.IMPORTED, "r1")))
            c.reload()
            c.until { it.connected }
            assertEquals(listOf(server.state), calls.seen)
            // What was imported before is no news
            assertEquals(0, calls.imported)
            c.checkNow()
            c.until { it.state?.checking == true && !it.acting }
            assertEquals(0, calls.imported)
            server.state =
                server.state.copy(
                    checking = false,
                    activities = server.state.activities + exercise("b", FetchOutcomes.IMPORTED, "r2"),
                )
            c.reload()
            c.until { it.state?.checking == false }
            assertEquals(1, calls.imported)
        }

    @Test
    fun watchAsksAgainWhileACheckRuns() =
        withPolar { c, server, _ ->
            server.state = connected.copy(checking = true)
            val watching = launch { c.watch() }
            c.until { it.state?.checking == true }
            server.state = connected
            c.until { it.state?.checking == false }
            watching.cancel()
        }

    @Test
    fun aFailedLoadIsNotShownAgainAfterLeaving() =
        withPolar { c, server, _ ->
            server.fail = ApiError.Http(503, "down")
            c.reload()
            assertTrue(c.until { it.loadFailed }.unanswered)
            c.left()
            assertFalse(c.ui.value.unanswered)
        }

    @Test
    fun aRefusedCheckSaysWhy() =
        withPolar { c, server, _ ->
            server.state = connected
            server.actFail = ApiError.Http(429, PolarErrors.TOO_SOON)
            c.checkNow()
            assertEquals(FetchProblem.TooSoon, c.until { it.problem != null }.problem)
            c.until { !it.acting }
            c.left()
            assertNull(c.ui.value.problem)
        }

    @Test
    fun disconnectOffersConnectAgain() =
        withPolar { c, server, _ ->
            server.state = connected
            c.reload()
            c.until { it.connected }
            c.disconnect()
            assertTrue(c.until { !it.connected }.connectable)
        }

    @Test
    fun importAnywaySaysHowFarAndImportAgainAsksFirst() =
        withPolar { c, server, calls ->
            server.state =
                connected.copy(
                    activities =
                        listOf(
                            exercise("a", FetchOutcomes.SKIPPED_FAST),
                            exercise("b", FetchOutcomes.DELETED),
                        ),
                )
            c.reload()
            c.until { it.connected }
            server.onImport = {
                server.state = connected.copy(activities = listOf(exercise("a", FetchOutcomes.IMPORTED, "r1")))
            }
            c.importAnyway("a")
            c.until { it.importing == null }
            assertEquals(listOf<Double?>(5_200.0), calls.byHand)
            assertTrue(calls.imported > 0)
            c.requestAgain("b")
            assertEquals("b", c.ui.value.confirmAgain)
            c.cancelAgain()
            c.confirmAgain()
            assertEquals(listOf("a" to false), server.imports)
            c.requestAgain("b")
            c.confirmAgain()
            c.until { it.importing == null }
            assertEquals(listOf("a" to false, "b" to true), server.imports)
        }

    @Test
    fun anotherAccountShowsNothingOfTheOneBefore() =
        withPolar { c, server, _ ->
            server.state = connected
            c.reload()
            c.until { it.connected }
            c.forget()
            assertEquals(FetchUi(ImportSource.Polar), c.ui.value)
        }

    @Test
    fun theIntervalIsTheServers() =
        withPolar { c, server, _ ->
            server.state = connected.copy(source = ImportSource.Garmin, intervalMinutes = 60)
            c.reload()
            c.until { it.connected }
            c.setInterval(30)
            c.until { it.state?.intervalMinutes == 30 && !it.acting }
        }

    @Test
    fun garminOnTheServerReadsTheSame() {
        val activity = GarminActivityDto(7, 1, 2, "running", FetchOutcomes.IMPORTED, "r1", 5_200.0)
        val state =
            GarminStateDto(
                offered = true,
                place = GarminPlace.SERVER,
                status = GarminCheckStatus.OK,
                activities = listOf(activity),
            )
        val fetch = state.toFetch()
        assertTrue(fetch.connected)
        assertTrue(fetch.canCheck(now))
        assertEquals("7", fetch.activities.single().id)
        assertEquals(60, fetch.intervalMinutes)
        // On a phone, or a key Garmin refused: no checks
        assertFalse(state.copy(place = GarminPlace.PHONE).toFetch().connected)
        assertFalse(state.copy(status = GarminCheckStatus.KEY_REJECTED).toFetch().canCheck(now))
        assertEquals(FetchProblem.NotConnected, FetchProblem.of(ApiError.Http(409, GarminErrors.NO_KEY)))
        assertEquals(FetchProblem.Busy, FetchProblem.of(ApiError.Http(409, GarminErrors.BUSY)))
        assertEquals(FetchProblem.Offline, FetchProblem.of(ApiError.Http(503, "unavailable")))
    }

    @Test
    fun checkNowWaitsAfterACheckAndWhilePolarIsBusy() {
        val fresh = connected.copy(lastCheckedMs = now - minute)
        assertFalse(fresh.canCheck(now))
        assertEquals(now + 4 * minute, fresh.checkAgainAtMs(now))
        assertTrue(fresh.canCheck(now + 4 * minute))
        assertTrue(connected.canCheck(now))
        assertFalse(connected.copy(checking = true).canCheck(now))
        assertFalse(connected.copy(offered = false).canCheck(now))
        val busy = connected.copy(status = PolarStatus.RATE_LIMITED, nextCheckMs = now + minute)
        assertFalse(busy.canCheck(now))
        assertTrue(busy.canCheck(now + minute))
        for (status in listOf(PolarStatus.REVOKED, PolarStatus.CONSENTS)) {
            assertFalse(connected.copy(status = status).canCheck(now))
        }
    }

    @Test
    fun theStateIsAskedForAgainAroundChecks() {
        val checking = connected.copy(checking = true)
        assertEquals(listOf(3_000L, 10_000L, 30_000L, 30_000L), (0..3).map { checking.pollDelayMs(it, now) })
        assertNull(connected.pollDelayMs(0, now))
        assertEquals(10 * minute + 5_000, connected.copy(nextCheckMs = now + 10 * minute).pollDelayMs(0, now))
        assertEquals(30_000, connected.copy(nextCheckMs = now).pollDelayMs(0, now))
        assertNull(connected.copy(nextCheckMs = now - 3 * minute).pollDelayMs(0, now))
    }

    @Test
    fun rowsOfferWhatIsPossible() {
        val state =
            connected.copy(
                activities =
                    listOf(
                        exercise("in", FetchOutcomes.IMPORTED, "r1"),
                        exercise("no-land", FetchOutcomes.IMPORTED, "r2"),
                        exercise("twice", FetchOutcomes.SKIPPED_DUPLICATE, overlap = "mine"),
                        exercise("gone", FetchOutcomes.DELETED, "r3"),
                        exercise("late", FetchOutcomes.SKIPPED_FAST, untilMs = now),
                    ),
            )

        fun rows(s: ServerFetch) = fetchRows(s, now, { it == "r1" }, { if (it == "mine") 7L else null })
        val rows = rows(state).associateBy { it.id }
        assertEquals("r1", rows.getValue("in").openRunId)
        assertNull(rows.getValue("no-land").openRunId)
        assertEquals(setOf(state.activities.first { it.id == "no-land" }.runId), unknownRuns(state) { it == "r1" })
        assertEquals(7L, rows.getValue("twice").overlapStartMs)
        assertEquals(listOf("twice"), rows.values.filter { it.canImportAnyway }.map { it.id })
        assertEquals(listOf("gone"), rows.values.filter { it.canImportAgain }.map { it.id })
        // Nothing by hand while a check runs
        assertTrue(rows(state.copy(checking = true)).none { it.canImportAnyway || it.canImportAgain })
    }
}
