package de.gebites.app.landmark

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhotoQueueTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val jpeg = byteArrayOf(-1, -40, 1, 2, 3)

    @Test
    fun changesWaitOldestFirstAndSurviveARestart() {
        val dir = tmp.newFolder()
        val q = PhotoQueue(dir)
        q.add(QueuedPhoto("b", "l2", createdAtMs = 2, hasPicture = true), jpeg)
        q.add(QueuedPhoto("a", "l1", createdAtMs = 1, reuse = "old"))
        assertEquals(listOf("a", "b"), q.pending.value.map { it.id })
        val again = PhotoQueue(dir)
        assertEquals(q.pending.value, again.pending.value)
        assertContentEquals(jpeg, again.pictureOf("b")!!.readBytes())
        assertNull(again.pictureOf("a"))
    }

    @Test
    fun aNewChangeReplacesTheOneWaitingForItsLandmark() {
        val q = PhotoQueue(tmp.newFolder())
        q.add(QueuedPhoto("a", "l1", createdAtMs = 1, hasPicture = true), jpeg)
        q.add(QueuedPhoto("b", "l2", createdAtMs = 2))
        q.add(QueuedPhoto("c", "l1", createdAtMs = 3, reuse = "old"))
        assertEquals(listOf("b", "c"), q.pending.value.map { it.id })
        assertNull(q.pictureOf("a"))
    }

    @Test
    fun removalsAndWhatWaitsBeforeThemAreKept() {
        val q = PhotoQueue(tmp.newFolder())
        // Add, then remove: the removal must remove the picture just added, not the one shown before
        q.add(QueuedPhoto("a", "l1", createdAtMs = 1, hasPicture = true), jpeg)
        q.add(QueuedPhoto("r", "l1", createdAtMs = 2))
        assertEquals(listOf("a", "r"), q.pending.value.map { it.id })
        // A picture after the removal replaces only what waits after it
        q.add(QueuedPhoto("b", "l1", createdAtMs = 3, reuse = "old"))
        q.add(QueuedPhoto("c", "l1", createdAtMs = 4, hasPicture = true), jpeg)
        assertEquals(listOf("a", "r", "c"), q.pending.value.map { it.id })
    }

    @Test
    fun removedChangesAndTheirPicturesGo() {
        val q = PhotoQueue(tmp.newFolder())
        q.add(QueuedPhoto("a", "l1", createdAtMs = 1, hasPicture = true), jpeg)
        q.remove("a")
        assertEquals(emptyList(), q.pending.value)
        assertNull(q.pictureOf("a"))
    }

    @Test
    fun aChangeWithoutItsPictureIsDropped() {
        val dir = tmp.newFolder()
        val q = PhotoQueue(dir)
        q.add(QueuedPhoto("a", "l1", createdAtMs = 1, hasPicture = true), jpeg)
        File(dir, "landmark-photo-queue/a.jpg").delete()
        assertEquals(emptyList(), PhotoQueue(dir).pending.value)
    }

    @Test
    fun aPictureWithoutItsChangeIsCleanedUp() {
        val dir = tmp.newFolder()
        val queueDir = File(dir, "landmark-photo-queue").apply { mkdirs() }
        File(queueDir, "orphan.jpg").writeBytes(jpeg)
        File(queueDir, "1-x.json.tmp").writeText("{")
        PhotoQueue(dir)
        assertEquals(emptyList(), queueDir.list()!!.toList())
    }

    @Test
    fun refusalsAreToldOnceAndSurviveARestart() {
        val dir = tmp.newFolder()
        val q = PhotoQueue(dir)
        q.refuse("l1", "not_holder")
        q.refuse("l1", "not_holder")
        q.refuse("l2", "too_many_photos")
        val both = listOf(PhotoRefusal("l1", "not_holder"), PhotoRefusal("l2", "too_many_photos"))
        assertEquals(both, PhotoQueue(dir).refused.value)
        assertEquals(both, q.takeRefused())
        assertEquals(emptyList(), q.takeRefused())
        assertEquals(emptyList(), PhotoQueue(dir).refused.value)
    }
}
