package de.gebites.app.ui

import de.gebites.app.imports.HealthReader
import de.gebites.app.imports.HealthSession
import de.gebites.app.imports.HealthStatus
import de.gebites.app.imports.ImportWarning
import de.gebites.app.imports.RouteRead
import de.gebites.app.imports.RunImporter
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.squareLoop
import de.gebites.core.RecordedRun
import de.gebites.core.pathLengthM
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImportControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private val now = 1_796_558_400_000L
    private val store by lazy { RunStore(tmp.root) }
    private val tombstones by lazy { Tombstones(tmp.root) { now } }
    private var refused = emptySet<String>()
    private val importer by lazy { RunImporter(store, tombstones, { refused }) { now } }

    /** The test square, one point per second, ending a minute before now. */
    private val points =
        squareLoop().let { pts ->
            pts.mapIndexed { i, p ->
                p.copy(
                    tMs =
                        now - 60_000 - (pts.size - 1 - i) * 1_000L,
                )
            }
        }

    private val gpx: ByteArray =
        buildString {
            append("<?xml version=\"1.0\"?><gpx version=\"1.1\" xmlns=\"http://www.topografix.com/GPX/1/1\">")
            append("<trk><trkseg>")
            points.forEach { p ->
                append("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><time>${Instant.ofEpochMilli(p.tMs)}</time></trkpt>")
            }
            append("</trkseg></trk></gpx>")
        }.toByteArray()

    /** A run of mine over the same minutes, recorded or [imported]: the import looks like the same run twice. */
    private fun recordSameRun(imported: Boolean = false): RecordedRun {
        val (start, end) = points.first().tMs to points.last().tMs
        val run = RecordedRun("mine", start, end, pathLengthM(points), points, imported = imported)
        store.save(run)
        return run
    }

    private object NoHealth : HealthReader {
        override fun status() = HealthStatus.Unavailable

        override suspend fun hasPermission() = false

        override suspend fun recentSessions(nowMs: Long) = emptyList<HealthSession>()

        override suspend fun route(id: String) = RouteRead.NoRoute
    }

    private class Hooks : ImportHooks {
        val imported = mutableListOf<RecordedRun>()
        val already = mutableListOf<String>()

        override fun closeLand() = Unit

        override suspend fun showImported(run: RecordedRun) {
            imported += run
        }

        override fun openAlreadyImported(runId: String) {
            already += runId
        }
    }

    private fun CoroutineScope.controller(hooks: Hooks) =
        ImportController(this, importer, NoHealth, store.runs, { "p1" }, { now }, hooks)

    private suspend fun ImportController.awaitQuestion(): ImportWarning =
        withTimeout(10_000) {
            ui
                .first {
                    it.confirm !=
                        null
                }.confirm!!
        }

    private suspend fun ImportController.awaitIdle() = withTimeout(10_000) { ui.first { !it.working } }

    @Test
    fun aQuestionWaitsForImportThenTheRunIsSaved() =
        runBlocking {
            val mine = recordSameRun()
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            assertEquals(ImportWarning.Duplicate(mine.startedAtMs), c.awaitQuestion())
            // Nothing saved while the question shows
            assertEquals(listOf("mine"), store.runs.value.map { it.id })
            c.confirmImport()
            c.awaitIdle()
            val run = hooks.imported.single()
            assertTrue(run.imported)
            assertEquals(
                setOf("mine", run.id),
                store.runs.value
                    .map { it.id }
                    .toSet(),
            )
            assertFalse(c.open.value)
            assertNull(c.ui.value.confirm)
        }

    @Test
    fun aRunImportedAnotherWayOpensInsteadOfASecondCopy() =
        runBlocking {
            // The same activity came in from Garmin before
            val garmin = recordSameRun(imported = true)
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            c.awaitIdle()
            assertNull(c.ui.value.confirm)
            assertEquals(listOf(garmin.id), hooks.already)
            assertTrue(hooks.imported.isEmpty())
            assertEquals(listOf(garmin.id), store.runs.value.map { it.id })
            assertFalse(c.open.value)
        }

    @Test
    fun aRunImportedAnotherWayWhileAQuestionIsOpenOpensInstead() =
        runBlocking {
            val mine = recordSameRun()
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            assertEquals(ImportWarning.Duplicate(mine.startedAtMs), c.awaitQuestion())
            // The Garmin check saves the same activity meanwhile
            store.save(mine.copy(id = "garmin", imported = true))
            c.confirmImport()
            c.awaitIdle()
            assertEquals(listOf("garmin"), hooks.already)
            assertTrue(hooks.imported.isEmpty())
            assertEquals(
                setOf("mine", "garmin"),
                store.runs.value
                    .map { it.id }
                    .toSet(),
            )
        }

    @Test
    fun aRefusedRunOfTheSameActivityDoesNotStopTheImport() =
        runBlocking {
            // Another account's import on this phone, which the server refused
            val other = recordSameRun(imported = true)
            refused = setOf(other.id)
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            assertEquals(ImportWarning.Duplicate(other.startedAtMs), c.awaitQuestion())
            c.confirmImport()
            c.awaitIdle()
            assertTrue(hooks.already.isEmpty())
            val run = hooks.imported.single()
            assertEquals(
                setOf(other.id, run.id),
                store.runs.value
                    .map { it.id }
                    .toSet(),
            )
        }

    @Test
    fun aDeletedFileAsksFirstThenComesBackAsANewRun() =
        runBlocking {
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            c.awaitIdle()
            val first = hooks.imported.single()
            tombstones.add(first.id, first.sourceKey)
            store.delete(first.id)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            assertEquals(ImportWarning.DeletedBefore, c.awaitQuestion())
            // Cancel: nothing saved, still deleted
            c.cancelImport()
            assertTrue(store.runs.value.isEmpty())
            assertTrue(tombstones.isDeleted(null, first.sourceKey))
            c.importGpx { gpx.inputStream() }
            assertEquals(ImportWarning.DeletedBefore, c.awaitQuestion())
            c.confirmImport()
            c.awaitIdle()
            val second = hooks.imported.last()
            assertTrue(second.id != first.id)
            assertEquals(listOf(second.id), store.runs.value.map { it.id })
            assertFalse(tombstones.isDeleted(null, first.sourceKey))
        }

    @Test
    fun cancelSavesNothing() =
        runBlocking {
            recordSameRun()
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            c.awaitQuestion()
            c.cancelImport()
            assertFalse(c.ui.value.working)
            assertNull(c.ui.value.confirm)
            assertTrue(c.open.value)
            assertEquals(listOf("mine"), store.runs.value.map { it.id })
            assertTrue(hooks.imported.isEmpty())
            // A confirm after the cancel finds nothing to save
            c.confirmImport()
            assertEquals(listOf("mine"), store.runs.value.map { it.id })
        }

    @Test
    fun leavingImportWithAQuestionOpenSavesNothing() =
        runBlocking {
            recordSameRun()
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            c.awaitQuestion()
            c.closeImport()
            assertFalse(c.open.value)
            assertFalse(c.ui.value.working)
            assertNull(c.ui.value.confirm)
            assertEquals(listOf("mine"), store.runs.value.map { it.id })
            assertTrue(hooks.imported.isEmpty())
        }

    @Test
    fun aRunBuiltAfterImportWasLeftIsDropped() =
        runBlocking {
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            // Left before the file is read: the run is built, then dropped
            c.importGpx { gpx.inputStream() }
            c.closeImport()
            c.awaitIdle()
            assertFalse(c.open.value)
            assertTrue(store.runs.value.isEmpty())
            assertTrue(hooks.imported.isEmpty())
        }

    @Test
    fun withoutQuestionsTheRunIsSavedAndAgainItsDetailOpens() =
        runBlocking {
            val hooks = Hooks()
            val c = controller(hooks)
            c.openImport()
            c.importGpx { gpx.inputStream() }
            c.awaitIdle()
            val run = hooks.imported.single()
            assertEquals(listOf(run.id), store.runs.value.map { it.id })
            // The same file again: nothing new, the run's detail says it was imported already
            c.openImport()
            c.importGpx { gpx.inputStream() }
            c.awaitIdle()
            assertEquals(listOf(run.id), hooks.already)
            assertFalse(c.open.value)
        }
}
