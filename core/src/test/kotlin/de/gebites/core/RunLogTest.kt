package de.gebites.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
