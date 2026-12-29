package de.gebites.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunLogTest {
    private val header = RunLogHeader("id-1", 1_000)
    private val points = listOf(TrackPoint(50.0, 8.0, 2_000, 4.5f), TrackPoint(50.001, 8.0, 3_000))

    @Test
    fun roundTrip() {
        val lines = listOf(RunLog.header(header)) + points.map(RunLog::point)
        assertEquals(RunLog.Recovered(header, points), RunLog.parse(lines.asSequence()))
    }

    @Test
    fun truncatedLastLineIsSkipped() {
        val last = RunLog.point(TrackPoint(50.002, 8.0, 4_000))
        val lines = listOf(RunLog.header(header)) + points.map(RunLog::point) + last.take(last.length / 2)
        assertEquals(points, RunLog.parse(lines.asSequence())?.points)
    }

    @Test
    fun garbledHeaderIsNull() {
        assertNull(RunLog.parse(sequenceOf("{\"id\":", RunLog.point(points[0]))))
    }

    @Test
    fun emptyIsNull() {
        assertNull(RunLog.parse(emptySequence()))
    }

    @Test
    fun pausesBecomeSegments() {
        val c = TrackPoint(50.002, 8.0, 9_000)
        val lines =
            listOf(RunLog.header(header), RunLog.point(points[0]), RunLog.paused(3_500), RunLog.resumed(5_500)) +
                listOf(RunLog.point(points[1]), RunLog.paused(6_000), RunLog.resumed(7_000)) +
                // A second pause before the next point is the same break
                listOf(RunLog.paused(7_500), RunLog.resumed(8_000), RunLog.point(c))
        val recovered = RunLog.parse(lines.asSequence())!!
        assertEquals(points + c, recovered.points)
        assertEquals(listOf(1, 2), recovered.segmentStarts)
        assertEquals(2_000L + 1_000 + 500, recovered.pausedMs)
        assertEquals(listOf(1, 2, 2), recovered.pauses.map { it.afterPoints })
        assertNull(recovered.pausedAtMs)
    }

    @Test
    fun oldLogIsOneSegment() {
        val recovered = RunLog.parse((listOf(RunLog.header(header)) + points.map(RunLog::point)).asSequence())!!
        assertEquals(emptyList(), recovered.segmentStarts)
        assertEquals(0, recovered.pausedMs)
        assertNull(recovered.pausedAtMs)
    }

    @Test
    fun trailingPauseRestoresPaused() {
        val lines =
            listOf(RunLog.header(header), RunLog.point(points[0]), RunLog.point(points[1]), RunLog.paused(4_000))
        val recovered = RunLog.parse(lines.asSequence())!!
        assertEquals(4_000L, recovered.pausedAtMs)
        assertEquals(2, recovered.pausedAfterPoints)
        assertEquals(emptyList(), recovered.segmentStarts)
        // Resumed but no point since: nothing split
        val resumed = RunLog.parse((lines + RunLog.resumed(5_000)).asSequence())!!
        assertNull(resumed.pausedAtMs)
        assertEquals(1_000L, resumed.pausedMs)
        assertEquals(emptyList(), resumed.segmentStarts)
        // ... but the next point will
        assertTrue(resumed.breakPending)
        assertFalse(recovered.breakPending)
        // Paused before the first point: no segment start at 0
        val early =
            listOf(RunLog.header(header), RunLog.paused(1_500), RunLog.resumed(1_800)) + points.map(RunLog::point)
        assertEquals(emptyList(), RunLog.parse(early.asSequence())!!.segmentStarts)
        assertFalse(RunLog.parse(early.asSequence())!!.breakPending)
    }

    @Test
    fun truncatedEventIsSkipped() {
        val pause = RunLog.paused(4_000)
        val lines = listOf(RunLog.header(header)) + points.map(RunLog::point) + pause.take(pause.length - 3)
        val recovered = RunLog.parse(lines.asSequence())!!
        assertEquals(points, recovered.points)
        assertNull(recovered.pausedAtMs)
        // A point line never reads as an event, an event never as a point
        assertEquals("{\"pausedAtMs\":4000}", pause)
    }
}
