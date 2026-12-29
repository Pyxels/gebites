package de.gebites.app.run

import de.gebites.app.ui.map.RunsRender
import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.pathLengthM
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The run index: the saved runs as metas, made of the run files only when those are new or changed. */
class RunIndexTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Reads run files for a store, noting each file read; the names in [fail] cannot be read (a disk error). */
    private class Reads {
        val names = ArrayList<String>()
        val fail = HashSet<String>()

        val reader: (File) -> String = { file ->
            names += file.name
            if (file.name in fail) throw IOException("unreadable")
            file.readText()
        }
    }

    private fun store(reads: Reads = Reads()) = RunStore(tmp.root, reads.reader)

    private val indexFile get() = File(tmp.root, "run-index.json")

    private fun runFile(id: String) = File(tmp.root, "runs/$id.json")

    private fun run(
        id: String,
        startedAtMs: Long,
        points: List<TrackPoint> = squareLoop(),
    ) = RecordedRun(id, startedAtMs, startedAtMs + 1_000L * points.size, pathLengthM(points), points, 2)

    private fun jsonOf(run: RecordedRun) = GebitesJson.encodeToString(RecordedRun.serializer(), run)

    /** Three runs on disk and their index, as a start left them. */
    private fun threeRunsIndexed(): List<RecordedRun> {
        val runs = listOf(run("a", 1_000), run("b", 2_000_000), run("c", 4_000_000))
        val first = store()
        runs.forEach(first::save)
        first.refresh()
        assertTrue(indexFile.isFile)
        return runs
    }

    @Test
    fun theIndexIsBuiltFromTheRunFilesAndThenReusedWithoutReadingAnyOfThem() {
        val runs = listOf(run("a", 1_000), run("b", 2_000_000), run("c", 4_000_000))
        // Run files without an index, as an app from before the index left them
        val before = store()
        runs.forEach(before::save)
        assertFalse(indexFile.exists())

        val building = Reads()
        val built = store(building)
        built.refresh()
        assertEquals(setOf("a.json", "b.json", "c.json"), building.names.toSet())
        assertEquals(3, building.names.size)
        assertEquals(runs.map(RunMeta::of), built.runs.value)
        assertTrue(indexFile.isFile)

        // The next start: the same runs, and not one run file read
        indexFile.setLastModified(1_000_000)
        val text = indexFile.readText()
        val reusing = Reads()
        val reused = store(reusing)
        reused.refresh()
        assertEquals(emptyList(), reusing.names)
        assertEquals(runs.map(RunMeta::of), reused.runs.value)
        // Nothing changed, so the index was not written again either
        assertEquals(1_000_000, indexFile.lastModified())
        assertEquals(text, indexFile.readText())
        // The run files keep their format: they are what was saved
        assertEquals(runs, reused.loadAll())
    }

    @Test
    fun anEntryIsMadeAnewOnlyWhenItsFilesLengthOrTimeChanged() {
        val runs = threeRunsIndexed()
        // "a": other content of another length at the same time; "b": the same content at another time
        val a = runFile("a")
        val aTime = a.lastModified()
        val shorter = runs[0].copy(points = runs[0].points.take(50), distanceM = 150.0)
        a.writeText(jsonOf(shorter))
        a.setLastModified(aTime)
        val b = runFile("b")
        b.setLastModified(b.lastModified() + 5_000)

        val reads = Reads()
        val store = store(reads)
        store.refresh()
        assertEquals(setOf("a.json", "b.json"), reads.names.toSet())
        assertEquals(2, reads.names.size)
        assertEquals(listOf(RunMeta.of(shorter), RunMeta.of(runs[1]), RunMeta.of(runs[2])), store.runs.value)
        assertEquals(50, store.meta("a")?.pointCount)

        // The new entries are in the index: the start after reads nothing
        val after = Reads()
        val again = store(after)
        again.refresh()
        assertEquals(emptyList(), after.names)
        assertEquals(store.runs.value, again.runs.value)
    }

    @Test
    fun anIndexThatIsMissingBrokenOrOfAnotherVersionIsBuiltAnew() {
        val runs = threeRunsIndexed()
        val good = indexFile.readText()
        assertTrue("\"schema\":2" in good)
        assertTrue("\"lineToleranceM\":2.0" in good)
        val spoiled =
            listOf<(File) -> Unit>(
                { it.delete() },
                { it.writeText("{\"schema\":2,\"entries\":{\"a.json\":") },
                { it.writeText("not json at all") },
                // An older schema, and lines simplified with another tolerance: its entries are not gone by
                { it.writeText(good.replace("\"schema\":2", "\"schema\":1")) },
                { it.writeText(good.replace("\"lineToleranceM\":2.0", "\"lineToleranceM\":5.0")) },
            )
        for (spoil in spoiled) {
            spoil(indexFile)
            val reads = Reads()
            val store = store(reads)
            store.refresh()
            assertEquals(setOf("a.json", "b.json", "c.json"), reads.names.toSet())
            assertEquals(runs.map(RunMeta::of), store.runs.value)
            // Written anew as it was: the start after goes by it again
            assertEquals(good, indexFile.readText())
            val after = Reads()
            store(after).refresh()
            assertEquals(emptyList(), after.names)
        }
    }

    @Test
    fun runsIndexedBeforeStopsCountedGetTheirPausedTime() {
        // Ten minutes standing at its middle, nothing marked as a pause
        val square = squareLoop()
        val points = square.take(50) + square.drop(50).map { it.copy(tMs = it.tMs + 600_000) }
        val import =
            run("import", 1_000, points)
                .copy(endedAtMs = points.last().tMs, imported = true, source = "garmin", sourceKey = "garmin:1")
        // Recorded, with a pause of 40 s tapped while standing there
        val recorded =
            run("recorded", 1_000, points)
                .copy(endedAtMs = points.last().tMs, segmentStarts = listOf(50), pausedMs = 40_000)
        store().apply { refresh() }.also {
            it.save(import)
            it.save(recorded)
        }
        val stopMs = 601_000L
        // The index as the app before wrote it: another schema, no paused time
        val written = indexFile.readText()
        assertTrue("\"pausedMs\":$stopMs" in written)
        indexFile.writeText(
            written.replace("\"schema\":2", "\"schema\":1").replace("\"pausedMs\":$stopMs", "\"pausedMs\":0"),
        )
        val store = store()
        store.refresh()
        for (run in listOf(import, recorded)) {
            assertEquals(stopMs, store.meta(run.id)?.pausedMs)
            val read = assertNotNull(store.load(run.id))
            // Only the paused time differs, and its file stays as it was saved
            assertEquals(run.copy(pausedMs = stopMs), read)
            assertEquals(jsonOf(run), runFile(run.id).readText())
            // Saved as it was read, it reads the same
            store.save(read)
            assertEquals(read, store.load(run.id))
            // Its points gone, the meta has it too
            store.dropPoints(read)
            assertEquals(stopMs, store.meta(run.id)?.pausedMs)
        }
    }

    @Test
    fun savingAndDeletingKeepTheIndexInStep() {
        val runs = threeRunsIndexed()
        val store = store()
        store.refresh()
        val d = run("d", 6_000_000)
        store.save(d)
        store.delete("b")
        // "c" saved again under its id, as another run
        val replaced = run("c", 5_000_000, squareLoop().take(120))
        store.save(replaced)
        val expected = listOf(RunMeta.of(runs[0]), RunMeta.of(replaced), RunMeta.of(d))
        assertEquals(expected, store.runs.value)
        assertNull(store.meta("b"))

        // The next start has all of it from the index alone
        val reads = Reads()
        val next = store(reads)
        next.refresh()
        assertEquals(emptyList(), reads.names)
        assertEquals(expected, next.runs.value)
        assertEquals(replaced, next.load("c"))
    }

    @Test
    fun aSaveBeforeTheFirstRefreshLeavesTheIndexForTheRefresh() {
        val runs = threeRunsIndexed()
        val text = indexFile.readText()
        // A run saved before the runs were read at this start (a recording stopped at once)
        val reads = Reads()
        val store = store(reads)
        val d = run("d", 6_000_000)
        store.save(d)
        assertEquals(listOf(RunMeta.of(d)), store.runs.value)
        // Written from this one run, the index would lose the three others
        assertEquals(text, indexFile.readText())
        store.refresh()
        assertEquals((runs + d).map(RunMeta::of), store.runs.value)
        assertEquals(emptyList(), reads.names)
        val after = Reads()
        val next = store(after)
        next.refresh()
        assertEquals(emptyList(), after.names)
        assertEquals((runs + d).map(RunMeta::of), next.runs.value)
    }

    @Test
    fun aRunFileThatCannotBeReadIsLeftOutWithoutFailingTheRest() {
        val runs = listOf(run("a", 1_000), run("b", 2_000_000), run("c", 4_000_000))
        val before = store()
        runs.forEach(before::save)
        runFile("broken").writeText("{\"id\":")

        // A disk error on "b", and a file that does not parse
        val reads = Reads().apply { fail += "b.json" }
        val store = RunStore(tmp.root, reads.reader) { 7 }
        store.refresh()
        assertEquals(listOf("a", "c"), store.runs.value.map { it.id })
        assertNull(store.load("b"))
        // The one that could not be read stays for the next try; the broken one is set aside
        assertTrue(runFile("b").isFile)
        assertFalse(runFile("broken").exists())
        assertTrue(File(tmp.root, "runs/broken.json.corrupt-7").isFile)

        // The error gone: only that file is read, and the run is back
        val later = Reads()
        val next = store(later)
        next.refresh()
        assertEquals(listOf("b.json"), later.names)
        assertEquals(runs.map(RunMeta::of), next.runs.value)
    }

    @Test
    fun filesAddedOrRemovedBehindTheStoresBackAreFollowedAtTheNextRefresh() {
        val runs = threeRunsIndexed()
        val reads = Reads()
        val store = store(reads)
        store.refresh()
        assertEquals(emptyList(), reads.names)

        val d = run("d", 6_000_000)
        runFile("d").writeText(jsonOf(d))
        assertTrue(runFile("a").delete())
        // Until then the list still has the run that is gone; nothing fails on it
        assertEquals(listOf("a", "b", "c"), store.runs.value.map { it.id })
        assertNotNull(store.meta("a"))

        store.refresh()
        assertEquals(listOf("d.json"), reads.names)
        assertEquals(listOf(RunMeta.of(runs[1]), RunMeta.of(runs[2]), RunMeta.of(d)), store.runs.value)
        val after = Reads()
        val next = store(after)
        next.refresh()
        assertEquals(emptyList(), after.names)
        assertEquals(store.runs.value, next.runs.value)
    }

    @Test
    fun aRunLoadedWhoseFileIsGoneLeavesTheListAndABrokenOneIsSetAside() {
        threeRunsIndexed()
        val store = RunStore(tmp.root, { it.readText() }) { 7 }
        store.refresh()
        assertTrue(runFile("a").delete())
        runFile("b").writeText("{\"id\":")
        // Listed, but their points cannot be had: never an empty run in their place
        assertNull(store.load("a"))
        assertNull(store.load("b"))
        assertEquals(listOf("c"), store.runs.value.map { it.id })
        assertTrue(File(tmp.root, "runs/b.json.corrupt-7").isFile)
        // A run that was never there changes nothing
        assertNull(store.load("nope"))
        assertEquals(listOf("c"), store.runs.value.map { it.id })
        // And the index followed
        val reads = Reads()
        val next = store(reads)
        next.refresh()
        assertEquals(emptyList(), reads.names)
        assertEquals(listOf("c"), next.runs.value.map { it.id })
    }

    @Test
    fun aRunLoadedThatCannotBeReadNowStaysListed() {
        threeRunsIndexed()
        val reads = Reads()
        val store = store(reads)
        store.refresh()
        reads.fail += "a.json"
        assertNull(store.load("a"))
        assertEquals(listOf("a", "b", "c"), store.runs.value.map { it.id })
        reads.fail.clear()
        assertEquals("a", store.load("a")?.id)
    }

    /** Runs of every kind: recorded with and without pauses, imports saved with and without their paused time. */
    private fun mixedRuns(): List<RecordedRun> {
        val (resumed, start) = squareResumedAway()
        val recorded = run("recorded", 1_000)
        val paused = run("paused", 2_000_000, resumed).copy(segmentStarts = listOf(start), pausedMs = 42_000)
        // An import as saved before imports kept their paused time: the gap between its segments is its pause
        val oldImport =
            run("old-import", 4_000_000, resumed)
                .copy(segmentStarts = listOf(start), imported = true, source = "garmin", sourceKey = "garmin:1")
        val newImport = oldImport.copy(id = "new-import", startedAtMs = 6_000_000, pausedMs = 60_000, source = "gpx")
        val empty = RecordedRun("empty", 8_000_000, 8_060_000, 0.0, emptyList(), 2)
        val onePoint = RecordedRun("one", 9_000_000, 9_060_000, 0.0, squareLoop().take(1), 2)
        return listOf(recorded, paused, oldImport, newImport, empty, onePoint)
    }

    /** What [meta] says is what its fully read [run] says. */
    private fun assertSameFacts(
        run: RecordedRun,
        meta: RunMeta,
    ) {
        assertEquals(RunMeta.of(run), meta)
        assertEquals(run.id, meta.id)
        assertEquals(run.startedAtMs, meta.startedAtMs)
        assertEquals(run.endedAtMs, meta.endedAtMs)
        assertEquals(run.distanceM, meta.distanceM)
        assertEquals(run.pausedMs, meta.pausedMs)
        assertEquals(run.durationMs, meta.durationMs)
        assertEquals(run.movingMs, meta.movingMs)
        assertEquals(run.imported, meta.imported)
        assertEquals(run.source, meta.source)
        assertEquals(run.sourceKey, meta.sourceKey)
        assertEquals(run.points.size, meta.pointCount)
        assertEquals(run.points.lastOrNull()?.lon, meta.endLon)
        assertEquals(run.points.lastOrNull()?.lat, meta.endLat)
        if (run.points.isEmpty()) {
            assertNull(meta.bounds)
        } else {
            val bounds = assertNotNull(meta.bounds)
            assertEquals(run.points.minOf { it.lon }, bounds.west)
            assertEquals(run.points.maxOf { it.lon }, bounds.east)
            assertEquals(run.points.minOf { it.lat }, bounds.south)
            assertEquals(run.points.maxOf { it.lat }, bounds.north)
        }
    }

    @Test
    fun theMetaOfEveryRunSaysWhatItsFullyReadRunSays() {
        val saved = mixedRuns()
        // Written as files, as another app version left them: read at the first refresh
        File(tmp.root, "runs").mkdirs()
        saved.forEach { runFile(it.id).writeText(jsonOf(it)) }
        val built = store()
        built.refresh()
        assertEquals(saved.size, built.runs.value.size)
        for (meta in built.runs.value) assertSameFacts(assertNotNull(built.load(meta.id)), meta)
        // The old import's pause is the one worked out when it is read, in the list as in the run
        assertEquals(60_000L, built.meta("old-import")?.pausedMs)
        assertEquals(60_000L, built.load("old-import")?.pausedMs)
        // A recorded one's too, for which 42 s were tapped
        assertEquals(60_000L, built.meta("paused")?.pausedMs)
        assertEquals(2, built.meta("paused")?.segmentCount)
        assertEquals(1, built.meta("recorded")?.segmentCount)
        assertEquals(0, built.meta("empty")?.segmentCount)

        // From the index alone: the very same metas
        val reads = Reads()
        val reused = store(reads)
        reused.refresh()
        assertEquals(emptyList(), reads.names)
        assertEquals(built.runs.value, reused.runs.value)
        for (meta in reused.runs.value) assertSameFacts(assertNotNull(reused.load(meta.id)), meta)

        // And as made by saving: an import saved without its pause is listed with it at once
        val other = File(tmp.newFolder(), "files")
        val saving = RunStore(other)
        saved.forEach(saving::save)
        for (meta in saving.runs.value) assertSameFacts(assertNotNull(saving.load(meta.id)), meta)
        assertEquals(built.runs.value, saving.runs.value)
    }

    /** The lines of a render, per run id: each line a list of (lon, lat). */
    private fun linesOf(render: RunsRender): Map<String, List<List<Pair<Double, Double>>>> =
        Json
            .parseToJsonElement(render.json)
            .jsonObject
            .getValue("features")
            .jsonArray
            .associate { feature ->
                val id =
                    feature.jsonObject
                        .getValue("properties")
                        .jsonObject
                        .getValue("id")
                        .jsonPrimitive.content
                val lines =
                    feature.jsonObject
                        .getValue("geometry")
                        .jsonObject
                        .getValue("coordinates")
                        .jsonArray
                        .map { line ->
                            line.jsonArray.map {
                                it.jsonArray[0].jsonPrimitive.double to it.jsonArray[1].jsonPrimitive.double
                            }
                        }
                id to lines
            }

    @Test
    fun theMapLinesFromTheIndexAreThoseOfTheFullRuns() {
        val saved = mixedRuns()
        val first = store()
        saved.forEach(first::save)
        first.refresh()
        val reads = Reads()
        val store = store(reads)
        store.refresh()
        val full = store.loadAll()
        reads.names.clear()

        val fromIndex = RunsRender.of(store.runs.value.map { DisplayLine.of(it) }, 1)
        val fromRuns = RunsRender.of(full.map { DisplayLine.of(it) }, 1)
        // No run file was read for the lines of the index
        assertEquals(emptyList(), reads.names)
        assertEquals(fromRuns.count, fromIndex.count)
        val index = linesOf(fromIndex)
        val runs = linesOf(fromRuns)
        // The runs with a line: not the one without points, nor the one with a single point
        assertEquals(setOf("recorded", "paused", "old-import", "new-import"), runs.keys)
        assertEquals(runs.keys, index.keys)
        // The same lines point for point, to the millionth of a degree the index keeps (about 0.1 m)
        for ((id, lines) in runs) {
            val kept = index.getValue(id)
            assertEquals(lines.map { it.size }, kept.map { it.size }, "segments of $id")
            for ((line, keptLine) in lines.zip(kept)) {
                for ((p, q) in line.zip(keptLine)) {
                    assertTrue(abs(p.first - q.first) <= 0.51e-6, "lon of $id")
                    assertTrue(abs(p.second - q.second) <= 0.51e-6, "lat of $id")
                }
            }
        }
        // A pause shows as a gap in both
        assertEquals(2, index.getValue("paused").size)
        // Kept once more, the lines stay as they are: nothing drifts from one index to the next
        for (meta in store.runs.value) assertEquals(meta.line, DisplayLine.of(meta).encoded())
    }
}
