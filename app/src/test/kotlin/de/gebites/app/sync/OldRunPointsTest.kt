package de.gebites.app.sync

import de.gebites.app.feedback.savedFeedbackRun
import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.RunImporter
import de.gebites.app.run.RunMeta
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.squareLoop
import de.gebites.app.ui.serverServesTracks
import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.imports.Imports
import de.gebites.core.pathLengthM
import de.gebites.core.score.Season
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Old runs the server holds give up their points on the phone, and only those. */
class OldRunPointsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val day = 24 * 60 * 60 * 1000L

    /** 1 October 2026, noon in Berlin: its season is final on 3 November. */
    private val october = Season(2026, 10).startMs + 12 * 60 * 60 * 1000L
    private var now = october + 60 * day
    private var recording = false
    private val store by lazy { RunStore(tmp.root) }
    private val tombstones by lazy { Tombstones(tmp.root) { now } }
    private val fetched = ArrayList<String>()

    /** The server's track of a run id; the run as saved unless a test changes it. */
    private var serverTrack: (String) -> RunTrackDto? = { id -> store.load(id)?.let(::trackOf) }

    private val served = VersionDto("0.9.0", "0.1.0")

    private fun pass(perPass: Int = OldRunPoints.PER_PASS) =
        OldRunPoints(store, tombstones, { now }, { recording }, ::serverServesTracks, perPass)

    private fun trackOf(run: RecordedRun) =
        RunTrackDto(run.id, "p1", run.startedAtMs, run.endedAtMs, run.points, run.segmentStarts)

    private fun saveRun(
        id: String,
        endedAtMs: Long = october,
        sourceKey: String? = null,
    ): RecordedRun {
        val square = squareLoop()
        val points = square.mapIndexed { i, p -> p.copy(tMs = endedAtMs - 1_000L * (square.size - 1 - i)) }
        val run =
            RecordedRun(
                id,
                points.first().tMs,
                endedAtMs,
                pathLengthM(points),
                points,
                RecordedRun.VERSION,
                imported = sourceKey != null,
                source = sourceKey?.let { Imports.SOURCE_GPX },
                segmentStarts = listOf(40),
                sourceKey = sourceKey,
            )
        store.save(run)
        return run
    }

    private fun taken(
        vararg ids: String,
        acceptedAtMs: Long = october,
    ) = SyncData(
        results = ids.associateWith { UploadResult(it, 1, acceptedAtMs = acceptedAtMs) },
        serverVersion = served,
    )

    private fun runPass(
        data: SyncData,
        oldRuns: OldRunPoints = pass(),
    ): List<String> =
        oldRuns.pass(data, "p1") { id ->
            fetched += id
            serverTrack(id)
        }

    private fun assertKept(
        data: SyncData,
        id: String = "a",
    ) {
        assertEquals(emptyList(), runPass(data))
        assertTrue(store.hasPoints(id))
        assertNotNull(store.load(id))
    }

    @Test
    fun aRunTheServerTookLongAgoGivesUpItsPointsAndKeepsItsMeta() {
        val run = saveRun("a", sourceKey = "gpx:abc")
        val meta = RunMeta.of(run.withImportPauses())
        assertEquals(listOf("a"), runPass(taken("a")))
        assertEquals(listOf("a"), fetched)
        assertNull(store.load("a"))
        assertFalse(store.hasPoints("a"))
        assertTrue(store.pointsDropped("a"))
        assertTrue(store.has("a"))
        assertFalse(File(tmp.root, "runs/a.json").exists())
        assertTrue(File(tmp.root, "runs/a.meta").isFile)
        assertEquals(listOf(meta), store.runs.value)
        assertTrue(meta.line.isNotEmpty())
        assertEquals("gpx:abc", store.loadInfo("a")?.sourceKey)
        assertEquals(emptyList(), store.loadAll())
        // A start with the index: the same
        RunStore(tmp.root).also { it.refresh() }.let { assertEquals(listOf(meta), it.runs.value) }
        // The index deleted: made anew from the files, the run without points among them
        assertTrue(File(tmp.root, "run-index.json").delete())
        val rebuilt = RunStore(tmp.root).also { it.refresh() }
        assertEquals(listOf(meta), rebuilt.runs.value)
        assertNull(rebuilt.load("a"))
        assertEquals("gpx:abc", rebuilt.meta("a")?.sourceKey)
        // Nothing is fetched again
        fetched.clear()
        assertEquals(emptyList(), runPass(taken("a")))
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun aRunTheServerDidNotTakeKeepsItsPoints() {
        saveRun("a")
        assertKept(SyncData(serverVersion = served))
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun aRefusedRunKeepsItsPoints() {
        saveRun("a")
        assertKept(taken("a").copy(rejected = mapOf("a" to "bad_run")))
    }

    @Test
    fun aRunWaitingAfterAFailedUploadKeepsItsPoints() {
        saveRun("a")
        assertKept(taken("a").copy(uploadFailures = mapOf("a" to UploadFailure(1, october, 503))))
    }

    @Test
    fun aDeletedRunKeepsItsPoints() {
        saveRun("a")
        val data = taken("a")
        assertKept(data.copy(results = mapOf("a" to data.results.getValue("a").copy(deleted = true))))
        // Deleted on the phone, the server not told yet
        tombstones.add("a", null, serverConfirmed = false)
        assertKept(data)
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun aYoungRunKeepsItsPoints() {
        // Ended 20 days ago
        saveRun("a", endedAtMs = now - 20 * day)
        assertKept(taken("a", acceptedAtMs = now - 20 * day))
        // Ended long ago, but synced 20 days ago
        saveRun("b")
        assertKept(taken("b", acceptedAtMs = now - 20 * day), "b")
        // No time of the sync known (an older server)
        assertKept(SyncData(results = mapOf("b" to UploadResult("b", 1)), serverVersion = served), "b")
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun aRunWhoseSeasonIsNotFinalKeepsItsPoints() {
        // Synced on 1 October, 31 days later its season is not final yet (3 November)
        now = october + 31 * day
        saveRun("a")
        assertKept(taken("a"))
        now = Season(2026, 10).finalAtMs + day
        assertEquals(listOf("a"), runPass(taken("a")))
    }

    @Test
    fun anOlderServerOrAnUnknownOneIsNeverAsked() {
        saveRun("a")
        assertKept(taken("a").copy(serverVersion = VersionDto("0.7.0", "0.1.0")))
        assertKept(taken("a").copy(serverVersion = null))
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun nothingWhileARunRecords() {
        saveRun("a")
        recording = true
        assertKept(taken("a"))
        assertEquals(emptyList(), fetched)
    }

    @Test
    fun aFailedFetchKeepsThePointsAndIsAskedAgainOnlyLater() {
        saveRun("a")
        serverTrack = { null }
        val oldRuns = pass()
        assertEquals(emptyList(), runPass(taken("a"), oldRuns))
        assertTrue(store.hasPoints("a"))
        assertEquals(listOf("a"), fetched)
        // The next sync does not ask again
        serverTrack = { id -> store.load(id)?.let(::trackOf) }
        assertEquals(emptyList(), runPass(taken("a"), oldRuns))
        assertEquals(listOf("a"), fetched)
        now += OldRunPoints.RETRY_MS
        assertEquals(listOf("a"), runPass(taken("a"), oldRuns))
    }

    @Test
    fun aTrackThatDiffersKeepsThePoints() {
        val run = saveRun("a")
        val track = trackOf(run)
        val last = run.points.last()
        val others =
            listOf(
                track.copy(runId = "b"),
                track.copy(playerId = "p2"),
                track.copy(startedAtMs = run.startedAtMs + 1),
                track.copy(endedAtMs = run.endedAtMs + 1),
                track.copy(segmentStarts = emptyList()),
                track.copy(points = run.points.dropLast(1)),
                track.copy(points = run.points.dropLast(1) + TrackPoint(last.lat + 0.0001, last.lon, last.tMs)),
                track.copy(points = emptyList()),
            )
        for (other in others) {
            serverTrack = { other }
            assertKept(taken("a"))
            now += OldRunPoints.RETRY_MS
        }
        assertEquals(others.size, fetched.size)
    }

    @Test
    fun atMostAFewRunsInOnePassOldestFirst() {
        val ids = (1..7).map { "r$it" }
        ids.forEachIndexed { i, id -> saveRun(id, endedAtMs = october - (10 - i) * day) }
        val data = taken(*ids.toTypedArray())
        assertEquals(ids.take(OldRunPoints.PER_PASS), runPass(data))
        assertEquals(OldRunPoints.PER_PASS, fetched.size)
        assertEquals(ids.drop(OldRunPoints.PER_PASS), runPass(data))
        assertEquals(ids.size, fetched.size)
        // Failed fetches count too
        saveRun("x")
        saveRun("y")
        serverTrack = { null }
        assertEquals(emptyList(), runPass(taken("x", "y"), pass(perPass = 1)))
        assertEquals(ids.size + 1, fetched.size)
    }

    @Test
    fun aRunSavedAgainMeanwhileKeepsItsPoints() {
        val run = saveRun("a")
        serverTrack = { id ->
            // The server answers, and meanwhile the file changed
            store.save(run.copy(distanceM = run.distanceM + 1))
            store.load(id)?.let(::trackOf)
        }
        assertKept(taken("a"))
    }

    @Test
    fun saveAfterTheDropBringsThePointsBack() {
        val run = saveRun("a")
        runPass(taken("a"))
        store.save(run)
        assertEquals(run, store.load("a"))
        assertFalse(File(tmp.root, "runs/a.meta").exists())
        assertEquals(listOf(RunMeta.of(run)), store.runs.value)
    }

    @Test
    fun bothFilesLeftByAStopHalfWayCountAsTheRunWithItsPoints() {
        val run = saveRun("a")
        runPass(taken("a"))
        // As if the run file had not been deleted yet
        File(tmp.root, "runs/a.json").writeText(GebitesJson.encodeToString(RecordedRun.serializer(), run))
        File(tmp.root, "run-index.json").delete()
        val restarted = RunStore(tmp.root).also { it.refresh() }
        assertEquals(listOf(RunMeta.of(run)), restarted.runs.value)
        assertEquals(run, restarted.load("a"))
    }

    @Test
    fun deletingARunWithoutPointsDeletesItsFile() {
        saveRun("a")
        runPass(taken("a"))
        store.delete("a")
        assertFalse(store.has("a"))
        assertTrue(store.runs.value.isEmpty())
        assertTrue(
            RunStore(tmp.root)
                .also { it.refresh() }
                .runs.value
                .isEmpty(),
        )
    }

    @Test
    fun anImportWithoutPointsIsStillFoundAgain() {
        val importer = RunImporter(store, tombstones) { now }
        val points = squareLoop()
        val gpx =
            buildString {
                append("<?xml version=\"1.0\"?><gpx version=\"1.1\" xmlns=\"http://www.topografix.com/GPX/1/1\">")
                append("<trk><trkseg>")
                points.forEachIndexed { i, p ->
                    val t = Instant.ofEpochMilli(october - 60_000 - (points.size - 1 - i) * 1_000L)
                    append("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><time>$t</time></trkpt>")
                }
                append("</trkseg></trk></gpx>")
            }
        now = october
        val imported = assertIs<ImportResult.Imported>(importer.importGpx(gpx.toByteArray(), "p1")).run
        now = october + 60 * day
        assertEquals(listOf(imported.id), runPass(taken(imported.id)))
        assertNull(store.load(imported.id))
        // The same file again: found, not imported anew
        val again = assertIs<ImportResult.AlreadyImported>(importer.importGpx(gpx.toByteArray(), "p1"))
        assertEquals(imported.id, again.run.id)
        assertEquals(imported.sourceKey, again.run.sourceKey)
    }

    @Test
    fun feedbackLeavesOutANewestRunWithoutPoints() {
        val run = saveRun("a")
        assertEquals(run.points, savedFeedbackRun(RunMeta.of(run), store::load)?.points)
        runPass(taken("a"))
        val newest = store.runs.value.maxBy { it.endedAtMs }
        assertNull(savedFeedbackRun(newest, store::load))
    }
}
