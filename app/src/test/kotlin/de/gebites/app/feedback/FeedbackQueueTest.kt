package de.gebites.app.feedback

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedbackQueueTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun queue() = FeedbackQueue(tmp.root, clock = { 7 })

    @Test
    fun keepsReportsOldestFirstUntilRemoved() {
        val q = queue()
        val late = report(createdAtMs = 2_000)
        val early = report(createdAtMs = 1_000)
        assertTrue(q.add(late))
        assertTrue(q.add(early))
        assertEquals(listOf(early.id, late.id), q.ids())
        assertEquals(2, q.count.value)
        assertEquals(late, q.load(late.id))
        // Kept across a restart
        assertEquals(listOf(early.id, late.id), queue().ids())
        q.remove(early.id)
        assertEquals(listOf(late.id), q.ids())
        assertEquals(1, q.count.value)
        assertNull(q.load(early.id))
    }

    @Test
    fun refusesBeyondTheCap() {
        val q = queue()
        repeat(FEEDBACK_QUEUE_MAX) { assertTrue(q.add(report(createdAtMs = it.toLong()))) }
        assertFalse(q.add(report()))
        assertEquals(FEEDBACK_QUEUE_MAX, q.count.value)
    }

    @Test
    fun leftoverTmpIsIgnoredAndRemoved() {
        val dir = File(tmp.root, "feedback-queue").apply { mkdirs() }
        val leftover = File(dir, "5-abc.json.tmp").apply { writeText("{") }
        val q = queue()
        assertFalse(leftover.exists())
        assertEquals(emptyList(), q.ids())
        assertEquals(0, q.count.value)
    }

    @Test
    fun anUnreadableReportIsSetAside() {
        val q = queue()
        val r = report()
        q.add(r)
        val file = File(tmp.root, "feedback-queue").listFiles()!!.single()
        file.writeText("{ not json")
        assertNull(q.load(r.id))
        assertEquals(emptyList(), q.ids())
        assertEquals(0, q.count.value)
        assertTrue(File(tmp.root, "feedback-queue/${file.name}.corrupt-7").isFile)
    }
}
