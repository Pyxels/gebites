package de.gebites.app.ui

import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.RunImporter
import de.gebites.app.imports.garmin.FakeBox
import de.gebites.app.imports.garmin.FakeGarminApi
import de.gebites.app.imports.garmin.GarminActivity
import de.gebites.app.imports.garmin.GarminActivityType
import de.gebites.app.imports.garmin.GarminError
import de.gebites.app.imports.garmin.GarminOutcome
import de.gebites.app.imports.garmin.GarminSecrets
import de.gebites.app.imports.garmin.GarminStateStore
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.MapStore
import de.gebites.app.imports.garmin.SetKeyResult
import de.gebites.app.imports.garmin.endingAt
import de.gebites.app.imports.garmin.fitOf
import de.gebites.app.notify.garminImportNotice
import de.gebites.app.run.ClaimState
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.territory.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    private fun CoroutineScope.controller(imported: MutableList<RecordedRun>) =
        GarminController(this, garmin) { imported += it }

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
        val empty = ClaimState(emptyList(), World().territory.snapshot(), emptyMap(), emptyList(), 0)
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
