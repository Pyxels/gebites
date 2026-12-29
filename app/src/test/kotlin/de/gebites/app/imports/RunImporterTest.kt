package de.gebites.app.imports

import de.gebites.app.imports.garmin.endingAt
import de.gebites.app.imports.garmin.fitOf
import de.gebites.app.run.RunMeta
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.squareLoop
import de.gebites.app.run.squareResumedAway
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.pending
import de.gebites.core.TrackPoint
import de.gebites.core.api.RunRefusals
import de.gebites.core.imports.Imports
import de.gebites.core.loop.LoopDetector
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunImporterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val store by lazy { RunStore(tmp.root) }
    private val tombstones by lazy { Tombstones(tmp.root) { now } }
    private val importer by lazy { RunImporter(store, tombstones) { now } }

    /** The 4 ha test square as GPX, one point per second, ending [endedAgoMs] before now. */
    private fun gpx(endedAgoMs: Long = 60_000): ByteArray {
        val points = squareLoop()
        val end = now - endedAgoMs
        return buildString {
            append("<?xml version=\"1.0\"?><gpx version=\"1.1\" xmlns=\"http://www.topografix.com/GPX/1/1\">")
            append("<trk><trkseg>")
            points.forEachIndexed { i, p ->
                val t = Instant.ofEpochMilli(end - (points.size - 1 - i) * 1_000L)
                append("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><time>$t</time></trkpt>")
            }
            append("</trkseg></trk></gpx>")
        }.toByteArray()
    }

    @Test
    fun theSameActivityCountsWhileItWaitsForItsUploadButNotOnceRefused() {
        var data = SyncData()
        val importer = RunImporter(store, tombstones, { data.rejected.keys }) { now }
        val run = assertIs<ImportResult.Ready>(importer.prepareGpx(gpx(), "p1")).run
        assertNull(importer.sameImport(run))
        store.save(run.copy(id = "other"))
        // Neither uploaded nor refused: it waits for its upload
        assertEquals(listOf("other"), data.pending(store.runs.value).map { it.id })
        assertEquals("other", importer.sameImport(run)?.id)
        data = data.copy(rejected = mapOf("other" to RunRefusals.RUN_CONFLICT))
        assertNull(importer.sameImport(run))
    }

    @Test
    fun gpxIsSavedAsImportedRun() {
        val run = assertIs<ImportResult.Imported>(importer.importGpx(gpx(), "p1")).run
        assertTrue(run.imported)
        assertEquals(Imports.SOURCE_GPX, run.source)
        assertEquals(now - 60_000, run.endedAtMs)
        assertEquals(1, LoopDetector.detect(run.points).size)
        assertEquals(run, store.load(run.id))
        assertEquals(listOf(RunMeta.of(run)), store.runs.value)
        // Again: found by its id, nothing new saved
        assertEquals(ImportResult.AlreadyImported(run), importer.importGpx(gpx(), "p1"))
        assertEquals(1, store.loadAll().size)
        // Another player importing the same file gets another id
        val other = assertIs<ImportResult.Imported>(importer.importGpx(gpx(), "p2")).run
        assertNotEquals(run.id, other.id)
    }

    @Test
    fun preparedRunIsSavedOnlyWhenAskedTo() {
        val run = assertIs<ImportResult.Ready>(importer.prepareGpx(gpx(), "p1")).run
        assertNull(store.load(run.id))
        assertEquals(emptyList(), store.runs.value)
        // Not saved, so not imported either: preparing again gives it again
        assertEquals(ImportResult.Ready(run), importer.prepareGpx(gpx(), "p1"))
        assertEquals(ImportResult.Imported(run), importer.save(run))
        assertEquals(ImportResult.AlreadyImported(run), importer.prepareGpx(gpx(), "p1"))
        // An empty route is no route
        assertEquals(ImportResult.Failed(ImportError.NoRoute), importer.prepareHealth("s", emptyList(), "p1"))
    }

    @Test
    fun staleRunIsNotSaved() {
        assertEquals(
            ImportResult.Failed(ImportError.Stale),
            importer.importGpx(gpx(endedAgoMs = Imports.MAX_AGE_MS), "p1"),
        )
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun badFiles() {
        assertEquals(ImportResult.Failed(ImportError.NotGpx), importer.importGpx("PK\u0003\u0004".toByteArray(), "p1"))
        assertEquals(
            ImportResult.Failed(ImportError.NoTrack),
            importer.importGpx("<gpx><wpt lat=\"1\" lon=\"1\"/></gpx>".toByteArray(), "p1"),
        )
        assertEquals(
            ImportResult.Failed(ImportError.TooLarge),
            importer.importGpx(ByteArray(RunImporter.MAX_GPX_BYTES + 1), "p1"),
        )
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun readCapped() {
        assertEquals(5, RunImporter.readCapped(ByteArray(5).inputStream(), max = 5)?.size)
        assertNull(RunImporter.readCapped(ByteArray(6).inputStream(), max = 5))
    }

    @Test
    fun healthRoute() {
        val square = squareLoop()
        val shift = now - 60_000 - square.last().tMs
        val points =
            square.mapIndexed { i, p -> RoutePoint(p.tMs + shift, p.lat, p.lon, if (i % 2 == 1) 4.5 else null) }
        val run = assertIs<ImportResult.Imported>(importer.importHealth("session-1", points, "p1")).run
        assertTrue(run.imported)
        assertEquals(Imports.SOURCE_HEALTH_CONNECT, run.source)
        assertEquals(Imports.runId(Imports.KIND_HEALTH_CONNECT, "p1", "session-1"), run.id)
        assertEquals(TrackPoint(square[1].lat, square[1].lon, square[1].tMs + shift, 4.5f), run.points[1])
        assertNull(run.points[0].acc)
        assertEquals(run, importer.importedHealthRun("session-1", "p1"))
        assertNull(importer.importedHealthRun("session-1", "p2"))
        assertEquals(ImportResult.AlreadyImported(run), importer.importHealth("session-1", points, "p1"))
        assertEquals(ImportResult.Failed(ImportError.NoRoute), importer.importHealth("session-2", emptyList(), "p1"))
        assertFalse(store.has(Imports.runId(Imports.KIND_HEALTH_CONNECT, "p1", "session-2")))
    }

    @Test
    fun healthRouteSplitsAtLongGaps() {
        // Three sides, 5 minutes without points, resumed 60 m away, the last side: two segments, no loop across the gap
        val (square, corner) = squareResumedAway()
        val shifted =
            square.mapIndexed { i, p -> if (i < corner) p else p.copy(tMs = p.tMs + 5 * 60_000) }
        val shift = now - 60_000 - shifted.last().tMs
        val points = shifted.map { RoutePoint(it.tMs + shift, it.lat, it.lon, null) }
        val run = assertIs<ImportResult.Imported>(importer.importHealth("session-gap", points, "p1")).run
        assertEquals(listOf(corner), run.segmentStarts)
        assertEquals(0, LoopDetector.detect(run.points, run.segmentStarts).size)
    }

    @Test
    fun aDeletedImportIsNeverImportedAgain() {
        val run = assertIs<ImportResult.Imported>(importer.importGpx(gpx(), "p1")).run
        assertEquals(Imports.sourceKey(Imports.KIND_GPX, Imports.sha256Hex(gpx())), run.sourceKey)
        tombstones.add(run.id, run.sourceKey)
        store.delete(run.id)
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.importGpx(gpx(), "p1"))
        // By its file, whoever imports it on this phone (a new account, say)
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.importGpx(gpx(), "p2"))
        // Remembered across restarts
        val again = RunImporter(RunStore(tmp.root), Tombstones(tmp.root)) { now }
        assertEquals(ImportResult.Failed(ImportError.Deleted), again.importGpx(gpx(), "p1"))
        assertTrue(store.loadAll().isEmpty())
        // Another file still imports
        assertIs<ImportResult.Imported>(importer.importGpx(gpx(endedAgoMs = 120_000), "p1"))
    }

    @Test
    fun aDeletedImportComesBackOnlyWhenAskedAgainAsANewRun() {
        val first = assertIs<ImportResult.Imported>(importer.importGpx(gpx(), "p1")).run
        tombstones.add(first.id, first.sourceKey)
        store.delete(first.id)
        // Asked again: a run with a new id, so the server takes it as a new run
        val again = assertIs<ImportResult.Ready>(importer.prepareGpx(gpx(), "p1", again = true))
        assertTrue(again.again)
        val second = again.run
        assertNotEquals(first.id, second.id)
        assertEquals(first.sourceKey, second.sourceKey)
        // Not saved yet: still deleted
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.prepareGpx(gpx(), "p1"))
        assertIs<ImportResult.Imported>(importer.save(second))
        // Saved: found again like any import, also without again, and by a new importer (restart)
        assertEquals(ImportResult.AlreadyImported(second), importer.prepareGpx(gpx(), "p1"))
        assertEquals(ImportResult.AlreadyImported(second), importer.prepareGpx(gpx(), "p1", again = true))
        val restarted = RunImporter(RunStore(tmp.root), Tombstones(tmp.root)) { now }
        assertEquals(ImportResult.AlreadyImported(second), restarted.prepareGpx(gpx(), "p1"))
        // The first run stays deleted
        assertTrue(tombstones.isDeleted(first.id))
        // Deleted once more: deleted again, and a third import gets a third id
        tombstones.add(second.id, second.sourceKey)
        store.delete(second.id)
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.prepareGpx(gpx(), "p1"))
        val third = assertIs<ImportResult.Ready>(importer.prepareGpx(gpx(), "p1", again = true)).run
        assertEquals(3, setOf(first.id, second.id, third.id).size)
        // A file never deleted is no import again
        assertFalse(assertIs<ImportResult.Ready>(importer.prepareGpx(gpx(endedAgoMs = 120_000), "p1", true)).again)
    }

    @Test
    fun importAgainWaitsForTheDeletionToSyncAndCopesWithoutASourceKey() {
        val first = assertIs<ImportResult.Imported>(importer.importGpx(gpx(), "p1")).run
        // Deleted offline: the server may still hold it
        tombstones.add(first.id, first.sourceKey, serverConfirmed = false)
        store.delete(first.id)
        assertEquals(ImportResult.Failed(ImportError.DeletePending), importer.prepareGpx(gpx(), "p1", again = true))
        tombstones.confirm(first.id)
        assertIs<ImportResult.Ready>(importer.prepareGpx(gpx(), "p1", again = true))

        // A deletion remembered without its source (deleted on another phone, the run file gone)
        val points = squareLoop().mapIndexed { i, p -> RoutePoint(now - 600_000 + i * 1_000L, p.lat, p.lon, 5.0) }
        val run = assertIs<ImportResult.Imported>(importer.importHealth("s9", points, "p1")).run
        tombstones.add(run.id, null)
        store.delete(run.id)
        assertTrue(importer.isDeletedHealth("s9", "p1"))
        val again = assertIs<ImportResult.Ready>(importer.prepareHealth("s9", points, "p1", again = true))
        assertTrue(again.again)
        assertNotEquals(run.id, again.run.id)
        assertIs<ImportResult.Imported>(importer.save(again.run))
        assertFalse(importer.isDeletedHealth("s9", "p1"))
        assertEquals(again.run, importer.importedHealthRun("s9", "p1"))
        assertEquals(ImportResult.AlreadyImported(again.run), importer.prepareHealth("s9", points, "p1"))
    }

    @Test
    fun aDeletedHealthSessionOrGarminActivityComesBackWhenAskedAgain() {
        val points = squareLoop().mapIndexed { i, p -> RoutePoint(now - 600_000 + i * 1_000L, p.lat, p.lon, 5.0) }
        val run = assertIs<ImportResult.Imported>(importer.importHealth("s1", points, "p1")).run
        tombstones.add(run.id, run.sourceKey)
        store.delete(run.id)
        assertNull(importer.importedHealthRun("s1", "p1"))
        val again = assertIs<ImportResult.Ready>(importer.prepareHealth("s1", points, "p1", again = true)).run
        assertIs<ImportResult.Imported>(importer.save(again))
        assertFalse(importer.isDeletedHealth("s1", "p1"))
        assertEquals(again, importer.importedHealthRun("s1", "p1"))

        val fit = fitOf(endingAt(squareLoop(), now - 60_000))
        val garmin = assertIs<ImportResult.Ready>(importer.prepareGarmin(9L, fit, "p1")).run
        importer.save(garmin)
        tombstones.add(garmin.id, garmin.sourceKey)
        store.delete(garmin.id)
        assertTrue(importer.isDeletedGarmin(9L, "p1"))
        val garminAgain = assertIs<ImportResult.Ready>(importer.prepareGarmin(9L, fit, "p1", again = true))
        assertTrue(garminAgain.again)
        assertIs<ImportResult.Imported>(importer.save(garminAgain.run))
        assertFalse(importer.isDeletedGarmin(9L, "p1"))
        assertEquals(garminAgain.run, importer.importedGarminRun(9L, "p1"))
    }

    @Test
    fun aDeletedHealthSessionIsNeverImportedAgain() {
        val points = squareLoop().mapIndexed { i, p -> RoutePoint(now - 600_000 + i * 1_000L, p.lat, p.lon, 5.0) }
        val run = assertIs<ImportResult.Imported>(importer.importHealth("s1", points, "p1")).run
        assertEquals("hc:s1", run.sourceKey)
        tombstones.add(run.id, run.sourceKey)
        store.delete(run.id)
        assertTrue(importer.isDeletedHealth("s1", "p1"))
        assertFalse(importer.isDeletedHealth("s2", "p1"))
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.importHealth("s1", points, "p1"))
        assertIs<ImportResult.Imported>(importer.importHealth("s2", points, "p1"))
    }

    @Test
    fun garminFit() {
        val fit = fitOf(endingAt(squareLoop(), now - 60_000))
        val run = assertIs<ImportResult.Ready>(importer.prepareGarmin(42L, fit, "p1")).run
        assertEquals(Imports.SOURCE_GARMIN, run.source)
        assertEquals("garmin:42", run.sourceKey)
        assertEquals(Imports.runId(Imports.KIND_GARMIN, "p1", "42"), run.id)
        assertEquals(RunImporter.garminRunId(42L, "p1"), run.id)
        assertTrue(run.imported)
        assertEquals(now - 60_000, run.endedAtMs)
        assertEquals(1, LoopDetector.detect(run.points).size)
        assertNull(importer.importedGarminRun(42L, "p1"))
        // Saved, then found again
        assertIs<ImportResult.Imported>(importer.save(run))
        assertEquals(ImportResult.AlreadyImported(run), importer.prepareGarmin(42L, fit, "p1"))
        assertEquals(run, importer.importedGarminRun(42L, "p1"))
    }

    @Test
    fun garminDeletedNotFitAndNoRoute() {
        val fit = fitOf(endingAt(squareLoop(), now - 60_000))
        val run = assertIs<ImportResult.Ready>(importer.prepareGarmin(7L, fit, "p1")).run
        tombstones.add(run.id, run.sourceKey)
        assertTrue(importer.isDeletedGarmin(7L, "p1"))
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.prepareGarmin(7L, fit, "p1"))
        // Another player's id, but the same activity: the source key still matches
        assertEquals(ImportResult.Failed(ImportError.Deleted), importer.prepareGarmin(7L, fit, "p2"))
        assertEquals(ImportResult.Failed(ImportError.NotFit), importer.prepareGarmin(8L, gpx(), "p1"))
        assertEquals(
            ImportResult.Failed(ImportError.NotFit),
            importer.prepareGarmin(8L, fit.copyOf(fit.size - 3), "p1"),
        )
        assertEquals(ImportResult.Failed(ImportError.NoRoute), importer.prepareGarmin(9L, fitOf(emptyList()), "p1"))
        assertEquals(
            ImportResult.Failed(ImportError.Stale),
            importer.prepareGarmin(10L, fitOf(endingAt(squareLoop(), now - Imports.MAX_AGE_MS)), "p1"),
        )
    }
}
