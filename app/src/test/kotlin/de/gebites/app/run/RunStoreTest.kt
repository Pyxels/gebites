package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun run(
        id: String,
        startedAtMs: Long,
    ) = RecordedRun(
        id = id,
        startedAtMs = startedAtMs,
        endedAtMs = startedAtMs + 60_000,
        distanceM = 100.0,
        points = listOf(TrackPoint(50.0, 8.0, startedAtMs), TrackPoint(50.001, 8.0, startedAtMs + 1_000)),
    )

    @Test
    fun saveThenLoad() {
        val store = RunStore(tmp.root)
        val r = run("a", 1_000)
        store.save(r)
        assertEquals(listOf(r), RunStore(tmp.root).loadAll())
        assertEquals(listOf(RunMeta.of(r)), store.runs.value)
        assertEquals(RunMeta.of(r), store.meta("a"))
        assertNull(store.meta("b"))
    }

    @Test
    fun brokenAndTemporaryFilesAreSkipped() {
        val store = RunStore(tmp.root)
        val r = run("a", 1_000)
        store.save(r)
        File(tmp.root, "runs/broken.json").writeText("{\"id\":")
        File(tmp.root, "runs/b.json.tmp").writeText("")
        assertEquals(listOf(r), store.loadAll())
    }

    @Test
    fun brokenFileIsSetAsideOnce() {
        val store = RunStore(tmp.root) { 7 }
        store.save(run("a", 1_000))
        File(tmp.root, "runs/broken.json").writeText("{\"id\":")
        store.refresh()
        assertEquals(listOf("a"), store.runs.value.map { it.id })
        assertFalse(File(tmp.root, "runs/broken.json").exists())
        assertTrue(File(tmp.root, "runs/broken.json.corrupt-7").isFile)
        assertEquals(listOf("a"), store.loadAll().map { it.id })
    }

    @Test
    fun sortedByStart() {
        val store = RunStore(tmp.root)
        val late = run("late", 5_000)
        val early = run("early", 1_000)
        store.save(late)
        store.save(early)
        assertEquals(listOf(early, late), store.loadAll())
        assertEquals(listOf(early, late).map(RunMeta::of), store.runs.value)
        store.refresh()
        assertEquals(listOf(early, late).map(RunMeta::of), store.runs.value)
    }

    @Test
    fun aRunSavedWithoutAllItsPausesIsReadWithThem() {
        // As an import was written before imports kept their paused time: two segments 5 minutes apart, no pausedMs
        val json =
            """{"id":"old","startedAtMs":0,"endedAtMs":420000,"distanceM":140.0,"points":[""" +
                """{"lat":50.1,"lon":8.6,"tMs":0},{"lat":50.1,"lon":8.601,"tMs":60000},""" +
                """{"lat":50.11,"lon":8.601,"tMs":360000},{"lat":50.11,"lon":8.602,"tMs":420000}],""" +
                """"version":2,"imported":true,"source":"garmin","segmentStarts":[2]}"""
        File(tmp.root, "runs").mkdirs()
        val file = File(tmp.root, "runs/old.json")
        file.writeText(json)
        // A recorded run whose recorder counted 9 s, by the tap, of the 29 s gap in its track
        val base = run("rec", 500_000)
        val points = base.points + TrackPoint(50.002, 8.0, 530_000)
        val recorded = base.copy(points = points, segmentStarts = listOf(2), pausedMs = 9_000)
        val store = RunStore(tmp.root)
        store.save(recorded)
        store.refresh()
        val old = assertNotNull(store.load("old"))
        assertEquals(300_000L, old.pausedMs)
        assertEquals(120_000L, old.movingMs)
        // The list says what the run itself says
        val listed = store.runs.value.single { it.id == "old" }
        assertEquals(300_000L, listed.pausedMs)
        assertEquals(120_000L, listed.movingMs)
        assertEquals(RunMeta.of(old), listed)
        val read = recorded.copy(pausedMs = 29_000)
        assertEquals(read, store.load("rec"))
        assertEquals(29_000L, store.meta("rec")?.pausedMs)
        assertEquals(listOf(old, read), store.loadAll())
        // Run files are never rewritten
        assertEquals(json, file.readText())
    }
}
