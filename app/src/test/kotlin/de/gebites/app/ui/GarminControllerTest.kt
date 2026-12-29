package de.gebites.app.ui

import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.RunImporter
import de.gebites.app.imports.garmin.FakeBox
import de.gebites.app.imports.garmin.FakeGarminApi
import de.gebites.app.imports.garmin.FakeGarminServer
import de.gebites.app.imports.garmin.GarminKeyPlace
import de.gebites.app.imports.garmin.GarminOutcome
import de.gebites.app.imports.garmin.GarminSecrets
import de.gebites.app.imports.garmin.GarminStateStore
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.GarminTrigger
import de.gebites.app.imports.garmin.MapStore
import de.gebites.app.imports.garmin.SetKeyResult
import de.gebites.app.imports.garmin.endingAt
import de.gebites.app.imports.garmin.fitOf
import de.gebites.app.notify.garminImportNotice
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.world.ServerWorld
import de.gebites.core.RecordedRun
import de.gebites.core.api.GarminPlace
import de.gebites.core.garmin.GarminActivity
import de.gebites.core.garmin.GarminActivityType
import de.gebites.core.garmin.GarminError
import de.gebites.core.story.ClaimState
import de.gebites.core.territory.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarminControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val now = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()
    private val runStore by lazy { RunStore(tmp.root) }
    private val tombstones by lazy { Tombstones(tmp.root) { now } }
    private val importer by lazy { RunImporter(runStore, tombstones) { now } }
    private val api = FakeGarminApi()
    private val garmin by lazy {
        GarminSync(
            api,
            GarminSecrets(MapStore(), FakeBox()),
            GarminStateStore(tmp.root),
            importer,
            { runStore.runs.value },
            { false },
            { "p1" },
            { now },
            Dispatchers.Unconfined,
        )
    }

    /** Activity [id]: the test square ending a minute ago; [fast] keeps every fourth point (12 m/s). */
    private fun activity(
        id: Long,
        fast: Boolean = false,
    ): GarminActivity {
        val loop = squareLoop().let { all -> if (fast) all.filterIndexed { i, _ -> i % 4 == 0 } else all }
        val points = endingAt(loop, now - 60_000)
        api.fits[id] = { fitOf(points) }
        return GarminActivity(
            activityId = id,
            activityType = GarminActivityType("running"),
            beginTimestamp = points.first().tMs,
            elapsedDuration = (points.last().tMs - points.first().tMs) / 1000.0,
            startLatitude = 50.1,
        )
    }

    private fun CoroutineScope.controller(
        imported: MutableList<RecordedRun>,
        place: GarminKeyPlace? = null,
    ) = GarminController(this, garmin, place) { imported += it }

    private val server = FakeGarminServer()

    private val place by lazy {
        GarminKeyPlace(
            MapStore(),
            server = { server },
            hasKey = { garmin.ui.value.hasKey },
            account = { "me" },
            clock = { now },
            io = Dispatchers.Unconfined,
            wait = {},
        )
    }

    @Test
    fun aSavedKeyAndItsRemovalAreToldToTheServer() =
        runBlocking {
            val c = controller(mutableListOf(), place)
            c.openKeyDialog()
            c.saveKey("good")
            withTimeout(10_000) { c.ui.first { it.hasKey } }
            withTimeout(10_000) { c.keyDialog.first { it == null } }
            assertEquals(listOf(true), server.reports)
            c.removeKey()
            withTimeout(10_000) { c.ui.first { !it.hasKey } }
            withTimeout(10_000) { while (server.reports.size < 2) yield() }
            assertEquals(listOf(true, false), server.reports)
            assertFalse(c.keyOnServer.value)
        }

    @Test
    fun aRefusedKeyIsTakenBackOnTheServer() =
        runBlocking {
            val c = controller(mutableListOf(), place)
            c.openKeyDialog()
            api.tokens.addLast { throw GarminError.KeyRejected(401) }
            c.saveKey("bad")
            withTimeout(10_000) { c.keyDialog.first { it?.error != null } }
            assertEquals(listOf(true, false), server.reports)
            // Not even a key: the server hears nothing
            c.saveKey("")
            withTimeout(10_000) { c.keyDialog.first { it?.error == SetKeyResult.Invalid } }
            assertEquals(2, server.reports.size)
        }

    @Test
    fun aKeyOnBothStopsThePhonesChecks() =
        runBlocking {
            var onBoth = false
            val g =
                GarminSync(
                    api,
                    GarminSecrets(MapStore(), FakeBox()),
                    GarminStateStore(tmp.newFolder()),
                    importer,
                    { runStore.runs.value },
                    { false },
                    { "p1" },
                    { now },
                    Dispatchers.Unconfined,
                    blocked = { onBoth },
                )
            api.list = { listOf(activity(1)) }
            assertEquals(SetKeyResult.Saved, g.setKey("good"))
            onBoth = true
            assertTrue(g.check(GarminTrigger.Manual).imported.isEmpty())
            assertEquals(0, api.listCalls)
            // The server's key went: the phone checks again
            onBoth = false
            assertEquals(1, g.check(GarminTrigger.Manual).imported.size)
        }

    @Test
    fun noKeyOnThePhoneWhileTheServerHoldsMine() =
        runBlocking {
            server.place = GarminPlace.SERVER
            val c = controller(mutableListOf(), place)
            c.openKeyDialog()
            c.saveKey("good")
            withTimeout(10_000) { c.keyOnServer.first { it } }
            withTimeout(10_000) { c.keyDialog.first { it == null } }
            // Nothing stored, Garmin never asked
            assertFalse(c.ui.value.hasKey)
            assertEquals(0, api.tokenCalls)
            // The key went from the server: opening the settings finds out
            server.place = GarminPlace.NONE
            c.refresh()
            withTimeout(10_000) { c.keyOnServer.first { !it } }
            Unit
        }

    @Test
    fun aRefusedKeyStaysInTheDialog() =
        runBlocking {
            val c = controller(mutableListOf())
            c.openKeyDialog()
            api.tokens.addLast { throw GarminError.KeyRejected(401) }
            c.saveKey("bad")
            val dialog = withTimeout(10_000) { c.keyDialog.first { it?.error != null } }
            assertEquals(SetKeyResult.Rejected, dialog?.error)
            assertFalse(c.ui.value.hasKey)
            c.closeKeyDialog()
            assertNull(c.keyDialog.value)
        }

    @Test
    fun aGoodKeyIsCheckedAtOnce() =
        runBlocking {
            val imported = mutableListOf<RecordedRun>()
            val c = controller(imported)
            api.list = { listOf(activity(1)) }
            c.openKeyDialog()
            c.saveKey("good")
            withTimeout(10_000) { c.ui.first { it.imported == 1 } }
            assertNull(c.keyDialog.value)
            assertTrue(c.ui.value.hasKey)
            assertEquals(1, imported.size)
            c.removeKey()
            withTimeout(10_000) { c.ui.first { !it.hasKey } }
            Unit
        }

    @Test
    fun importAnywayFromTheImportScreen() =
        runBlocking {
            val hooks =
                object : ImportHooks {
                    val shown = mutableListOf<RecordedRun>()

                    override fun closeLand() = Unit

                    override suspend fun showImported(run: RecordedRun) {
                        shown += run
                    }

                    override fun openAlreadyImported(runId: String) = Unit
                }
            api.list = { listOf(activity(2, fast = true)) }
            garmin.setKey("k")
            garmin.check(de.gebites.app.imports.garmin.GarminTrigger.Manual)
            assertEquals(
                GarminOutcome.SkippedFast,
                garmin.ui.value.rows
                    .single()
                    .outcome,
            )
            val imports = ImportController(this, importer, NoHealth, runStore.runs, { "p1" }, { now }, hooks, garmin)
            imports.openImport()
            imports.importGarmin(2)
            withTimeout(10_000) { imports.ui.first { !it.working } }
            assertEquals(RunImporter.garminRunId(2, "p1"), hooks.shown.single().id)
            assertFalse(imports.open.value)
            assertEquals(
                GarminOutcome.Imported,
                garmin.ui.value.rows
                    .single()
                    .outcome,
            )
        }

    @Test
    fun aRunImportedAnotherWayDoesNotOpenOnceImportWasLeft() =
        runBlocking {
            val already = mutableListOf<String>()
            val hooks =
                object : ImportHooks {
                    override fun closeLand() = Unit

                    override suspend fun showImported(run: RecordedRun) = Unit

                    override fun openAlreadyImported(runId: String) {
                        already += runId
                    }
                }
            val points = endingAt(squareLoop(), now - 60_000)
            runStore.save(RecordedRun("gpx", points.first().tMs, points.last().tMs, 0.0, points, imported = true))
            api.list = { listOf(activity(3)) }
            garmin.setKey("k")
            garmin.check(de.gebites.app.imports.garmin.GarminTrigger.Manual)
            val imports = ImportController(this, importer, NoHealth, runStore.runs, { "p1" }, { now }, hooks, garmin)
            imports.openImport()
            imports.importGarmin(3)
            // Left before the download is through
            imports.closeImport()
            withTimeout(10_000) { imports.ui.first { !it.working } }
            assertEquals(2, api.fitCalls.size)
            assertEquals(emptyList(), already)
            // Still there: it opens
            imports.openImport()
            imports.importGarmin(3)
            withTimeout(10_000) { imports.ui.first { !it.working } }
            assertEquals(listOf("gpx"), already)
            assertFalse(imports.open.value)
        }

    @Test
    fun importAgainFromTheImportScreenAsksFirst() =
        runBlocking {
            val hooks =
                object : ImportHooks {
                    val shown = mutableListOf<RecordedRun>()

                    override fun closeLand() = Unit

                    override suspend fun showImported(run: RecordedRun) {
                        shown += run
                    }

                    override fun openAlreadyImported(runId: String) = Unit
                }
            api.list = { listOf(activity(4)) }
            garmin.setKey("k")
            val first = garmin.check(de.gebites.app.imports.garmin.GarminTrigger.Manual).imported.single()
            tombstones.add(first.id, first.sourceKey)
            runStore.delete(first.id)
            garmin.refresh()
            val row =
                garmin.ui.value.rows
                    .single()
            assertEquals(GarminOutcome.Deleted, row.outcome)
            assertTrue(row.canImportAgain)
            assertFalse(row.canImportAnyway)
            // The automatic check leaves it alone
            assertEquals(emptyList(), garmin.check(de.gebites.app.imports.garmin.GarminTrigger.Manual).imported)
            val imports = ImportController(this, importer, NoHealth, runStore.runs, { "p1" }, { now }, hooks, garmin)
            imports.openImport()
            imports.importGarminAgain(4)
            assertEquals(de.gebites.app.imports.ImportWarning.DeletedBefore, imports.ui.value.confirm)
            assertEquals(1, api.fitCalls.size)
            imports.confirmImport()
            withTimeout(10_000) { imports.ui.first { !it.working } }
            val second = hooks.shown.single()
            assertTrue(second.id != first.id)
            assertEquals(listOf(second.id), runStore.runs.value.map { it.id })
            val after =
                garmin.ui.value.rows
                    .single()
            assertEquals(GarminOutcome.Imported, after.outcome)
            assertEquals(second.id, after.runId)
            assertFalse(after.canImportAgain)
        }

    @Test
    fun theNoticeNamesTheLandOnceClaimed() {
        val run = assertIs<ImportResult.Ready>(importer.prepareGarmin(3, fitOf(endingAt(squareLoop(), now)), "p1")).run
        val empty = ServerWorld.UNKNOWN
        assertNull(garminImportNotice(run, empty).claimM2)
        assertEquals(run.distanceM, garminImportNotice(run, empty).distanceM)
        val claim = claimOf(5, runId = run.id)
        val world = World.replay(listOf(claim))
        val claimed = ClaimState(listOf(claim), world.territory.snapshot(), world.effects, world.timeline, 1)
        val notice = garminImportNotice(run, claimed)
        assertEquals(world.effects.getValue(5).claimM2, notice.claimM2)
        assertTrue(notice.claimM2!! > 30_000)
        assertEquals(run.id, notice.runId)
    }

    private object NoHealth : de.gebites.app.imports.HealthReader {
        override fun status() = de.gebites.app.imports.HealthStatus.Unavailable

        override suspend fun hasPermission() = false

        override suspend fun recentSessions(nowMs: Long) = emptyList<de.gebites.app.imports.HealthSession>()

        override suspend fun route(id: String) = de.gebites.app.imports.RouteRead.NoRoute
    }
}
