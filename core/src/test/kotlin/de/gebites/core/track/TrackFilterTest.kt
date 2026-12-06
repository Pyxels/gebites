package de.gebites.core.track

import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackFilterTest {
    private val proj = LocalProjection(50.1, 8.6)

    /** A point [x], [y] metres from the origin at second [s]. */
    private fun at(
        x: Double,
        y: Double,
        s: Long,
        acc: Float? = 5f,
    ) = TrackPoint(proj.lat(y), proj.lon(x), 1_700_000_000_000L + s * 1_000, acc)

    @Test
    fun accuracy() {
        assertFalse(TrackFilter.keeps(null, at(0.0, 0.0, 0, acc = 31f)))
        assertTrue(TrackFilter.keeps(null, at(0.0, 0.0, 0, acc = 30f)))
        assertTrue(TrackFilter.keeps(null, at(0.0, 0.0, 0, acc = null)))
        assertFalse(TrackFilter.keeps(null, at(0.0, 0.0, 0, acc = Float.NaN)))
    }

    @Test
    fun spikes() {
        val last = at(0.0, 0.0, 0)
        // 200 m in 2 s is no running
        assertFalse(TrackFilter.keeps(last, at(200.0, 0.0, 2)))
        // The same jump after 40 s without fixes (a tunnel) is kept
        assertTrue(TrackFilter.keeps(last, at(200.0, 0.0, 40)))
        // 11 m/s still counts as running
        assertTrue(TrackFilter.keeps(last, at(11.0, 0.0, 1)))
        // A time that does not increase is not judged
        assertTrue(TrackFilter.keeps(last, at(200.0, 0.0, 0)))
        assertTrue(TrackFilter.keeps(last, at(200.0, 0.0, -5)))
        // Absurd times do not wrap into the window
        assertTrue(TrackFilter.keeps(last.copy(tMs = Long.MIN_VALUE + 1), at(200.0, 0.0, 0).copy(tMs = Long.MAX_VALUE)))
    }

    @Test
    fun standingStill() {
        val last = at(0.0, 0.0, 0)
        assertFalse(TrackFilter.keeps(last, at(2.9, 0.0, 10)))
        assertTrue(TrackFilter.keeps(last, at(3.1, 0.0, 10)))
    }

    @Test
    fun resetKeepsTheFirstPointOfASegment() {
        val filter = TrackFilter()
        assertTrue(filter.accept(at(0.0, 0.0, 0)))
        assertFalse(filter.accept(at(500.0, 0.0, 5)))
        filter.reset()
        assertTrue(filter.accept(at(500.0, 0.0, 6)))
        assertEquals(at(500.0, 0.0, 6), filter.lastKept)
        // Dropped points never become the reference
        assertFalse(filter.accept(at(501.0, 0.0, 7)))
        assertTrue(filter.accept(at(504.0, 0.0, 8)))
    }

    @Test
    fun filterMapsSegmentStarts() {
        val points =
            listOf(at(0.0, 0.0, 0), at(1.0, 0.0, 1, acc = 50f), at(10.0, 0.0, 2), at(900.0, 0.0, 3), at(910.0, 0.0, 4))
        // Index 3 starts a segment, so the jump to it is kept
        val filtered = TrackFilter.filter(points, listOf(1, 3))
        assertEquals(listOf(points[0], points[2], points[3], points[4]), filtered.points)
        // The break at index 1 met a dropped point: the next kept one starts the segment
        assertEquals(listOf(1, 2), filtered.segmentStarts)
        // Without the break the jump is a spike, and the point after it too
        assertEquals(listOf(points[0], points[2]), TrackFilter.filter(points).points)
    }

    @Test
    fun idempotent() {
        repeat(20) { seed ->
            val random = Random(seed)
            var x = 0.0
            var y = 0.0
            var s = 0L
            val raw =
                List(1_500) {
                    x += random.nextDouble(-4.0, 4.0)
                    y += random.nextDouble(-4.0, 4.0)
                    // Steps of 0 to 3 s, sometimes none (same time) or backwards, sometimes a long gap
                    s +=
                        when (random.nextInt(50)) {
                            0 -> -3L
                            1 -> 0L
                            2 -> 45L
                            else -> random.nextLong(1, 4)
                        }
                    when (random.nextInt(30)) {
                        0 -> at(x + random.nextDouble(-400.0, 400.0), y + 300, s)
                        1 -> at(x, y, s, acc = random.nextDouble(25.0, 60.0).toFloat())
                        2 -> at(x, y, s, acc = null)
                        else -> at(x, y, s)
                    }
                }
            val starts = (1 until raw.size).filter { random.nextInt(200) == 0 }
            val once = TrackFilter.filter(raw, starts)
            assertTrue(once.points.size in 100 until raw.size, "seed $seed kept ${once.points.size}")
            val twice = TrackFilter.filter(once.points, once.segmentStarts)
            assertEquals(once, twice, "seed $seed")
        }
    }
}
