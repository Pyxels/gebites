package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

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
        assertEquals(listOf(r), store.runs.value)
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
    fun sortedByStart() {
        val store = RunStore(tmp.root)
        val late = run("late", 5_000)
        val early = run("early", 1_000)
        store.save(late)
        store.save(early)
        assertEquals(listOf(early, late), store.loadAll())
        assertEquals(listOf(early, late), store.runs.value)
        store.refresh()
        assertEquals(listOf(early, late), store.runs.value)
    }
}
