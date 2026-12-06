package de.gebites.app.feedback

import de.gebites.core.TrackPoint
import de.gebites.core.api.FeedbackRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FeedbackFitTest {
    private fun run(
        n: Int,
        starts: List<Int> = emptyList(),
    ) = FeedbackRun(
        "saved",
        "r1",
        0,
        n.toLong(),
        points = List(n) { TrackPoint(50.0 + it * 1e-5, 8.0, it.toLong()) },
        segmentStarts = starts,
    )

    @Test
    fun thinningKeepsStartsAndTheEnd() {
        val r = run(1_001, starts = listOf(333, 501))
        val thin = thinRun(r, 100)
        assertEquals(1_001, thin.thinnedFrom)
        assertTrue(thin.points.size <= 104)
        assertEquals(r.points.first(), thin.points.first())
        assertEquals(r.points.last(), thin.points.last())
        assertEquals(listOf(r.points[333], r.points[501]), thin.segmentStarts.map { thin.points[it] })
        assertSame(r, thinRun(r, 2_000))
    }

    @Test
    fun dropsInOrder() {
        val big = "A".repeat(10_000)
        val r = report().copy(screenPng = big, markedPng = big, run = run(6_000))
        val size = feedbackBytes(r)
        assertSame(r, fitFeedback(r, size))

        val thinned = fitFeedback(r, size - 10)
        assertEquals(listOf("run-thinned"), thinned.dropped)
        assertTrue(assertNotNull(thinned.run).points.size <= FEEDBACK_RUN_POINTS)

        val noRun = fitFeedback(r, 25_000)
        assertNull(noRun.run)
        assertEquals(listOf("run"), noRun.dropped)

        val noScreen = fitFeedback(r, 15_000)
        assertEquals(listOf("run", "screen"), noScreen.dropped)
        assertNull(noScreen.screenPng)
        assertEquals(big, noScreen.markedPng)

        val bare = fitFeedback(r, 1_000)
        assertEquals(listOf("run", "pictures"), bare.dropped)
        assertNull(bare.screenPng)
        assertNull(bare.markedPng)
    }
}
