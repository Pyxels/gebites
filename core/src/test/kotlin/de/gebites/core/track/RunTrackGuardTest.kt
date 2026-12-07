package de.gebites.core.track

import de.gebites.core.TrackPoint
import de.gebites.core.loop.Loop
import de.gebites.core.loop.LoopTracker
import org.locationtech.jts.geom.TopologyException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The live preview's guard: a loop detection that throws is dropped, the track goes on. */
class RunTrackGuardTest {
    /** Throws from the [after]th point on. */
    private class Failing(
        private val after: Int,
    ) : LoopTracker() {
        private var n = 0

        override fun add(p: TrackPoint): Loop? {
            if (++n >= after) throw TopologyException("test")
            return super.add(p)
        }
    }

    /** 1 Hz, about 11 m apart: every point is kept. */
    private val points = (0 until 6).map { TrackPoint(50.0 + it * 0.0001, 8.0, 1_000L * (it + 1)) }

    @Test
    fun guardedTrackDropsTheTrackerAndKeepsThePoints() {
        val errors = ArrayList<RuntimeException>()
        val track = RunTrack(Failing(after = 3)) { errors += it }
        val kept = points.map { track.add(it).kept }
        assertEquals(List(points.size) { true }, kept)
        assertEquals(points.size, track.size)
        assertNull(track.tracker)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is TopologyException)
    }

    @Test
    fun segmentsGoOnAfterTheTrackerFailed() {
        val plain = RunTrack(tracker = null)
        val guarded = RunTrack(Failing(after = 2)) { }
        for ((k, p) in points.withIndex()) {
            if (k == 4) {
                plain.breakSegment()
                guarded.breakSegment()
            }
            assertEquals(plain.add(p).kept, guarded.add(p).kept)
        }
        assertEquals(plain.segmentStarts, guarded.segmentStarts)
        assertEquals(listOf(4), guarded.segmentStarts)
    }

    @Test
    fun unguardedTrackThrows() {
        val failing = Failing(after = 2)
        val track = RunTrack(failing)
        track.add(points[0])
        assertFailsWith<TopologyException> { track.add(points[1]) }
        assertSame(failing, track.tracker)
    }
}
