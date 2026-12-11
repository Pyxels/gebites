package de.gebites.app.run

import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DisplayLineTest {
    private val p = LocalProjection(50.1, 8.6)

    /** A fix [x] m east and [y] m north of (50.1, 8.6). */
    private fun at(
        x: Double,
        y: Double,
    ) = TrackPoint(p.lat(y), p.lon(x), 0)

    /** [n] fixes going east from ([x0], 0), 3 m apart. */
    private fun east(
        n: Int,
        x0: Double = 0.0,
    ) = (0 until n).map { at(x0 + 3.0 * it, 0.0) }

    private fun line(
        points: List<TrackPoint>,
        segmentStarts: List<Int> = emptyList(),
    ) = DisplayLine.of("r", points, segmentStarts).segments

    @Test
    fun aStraightSegmentCollapsesToItsEnds() {
        val points = east(100)
        assertEquals(listOf(listOf(points.first(), points.last())), line(points))
        // Two points are a line already
        assertEquals(listOf(points.take(2)), line(points.take(2)))
    }

    @Test
    fun aCornerBeyondTheToleranceStaysAndOneWithinGoes() {
        // 3 m off the straight way: more than the 2 m, so it is a corner of the line
        val corner = listOf(at(0.0, 0.0), at(25.0, 1.5), at(50.0, 3.0), at(75.0, 1.5), at(100.0, 0.0))
        assertEquals(listOf(listOf(corner[0], corner[2], corner[4])), line(corner))
        // 1 m off: GPS noise, the line goes straight through
        val wobble = listOf(at(0.0, 0.0), at(50.0, 1.0), at(100.0, 0.0))
        assertEquals(listOf(listOf(wobble[0], wobble[2])), line(wobble))
        // A wider tolerance takes the corner too
        val loose = DisplayLine.of("r", corner, toleranceM = 5.0)
        assertEquals(listOf(listOf(corner[0], corner[4])), loose.segments)
    }

    @Test
    fun aRunThatTurnsBackKeepsItsTurningPointAndALoopItsShape() {
        // Out 300 m and back the same way: the far end is on the line through start and end, but not between them
        val out = east(101)
        val outAndBack = out + out.reversed().drop(1)
        assertEquals(listOf(listOf(out.first(), out.last(), out.first())), line(outAndBack))
        // A loop that ends where it began: its corners stay
        val square = squareLoop() + squareLoop().first()
        val simplified = line(square).single()
        assertEquals(5, simplified.size)
        assertSame(square.first(), simplified.first())
        assertSame(square.last(), simplified.last())
    }

    @Test
    fun segmentsAreNeverJoined() {
        // One straight way with a pause in the middle: two lines, the 3 m between them stay a gap
        val points = east(10)
        assertEquals(listOf(listOf(points[0], points[4]), listOf(points[5], points[9])), line(points, listOf(5)))
        // A run resumed 60 m away: each side keeps its own first and last point
        val (resumed, start) = squareResumedAway()
        val segments = line(resumed, listOf(start))
        assertEquals(2, segments.size)
        assertSame(resumed.first(), segments[0].first())
        assertSame(resumed[start - 1], segments[0].last())
        assertSame(resumed[start], segments[1].first())
        assertSame(resumed.last(), segments[1].last())
    }

    @Test
    fun segmentsOfOnePointOrNoneDrawNothing() {
        assertTrue(line(emptyList()).isEmpty())
        assertTrue(line(east(1)).isEmpty())
        assertTrue(line(emptyList(), listOf(0, 3)).isEmpty())
        val points = east(6)
        // Paused right after the resume: the lone fix between draws nothing and joins neither side
        assertEquals(listOf(listOf(points[0], points[2]), listOf(points[4], points[5])), line(points, listOf(3, 4)))
        // A lone fix at the end
        assertEquals(listOf(listOf(points[0], points[4])), line(points, listOf(5)))
        // Starts that are no starts (the first point, beyond the end, twice the same, out of order) change nothing
        assertEquals(
            listOf(listOf(points[0], points[2]), listOf(points[3], points[5])),
            line(points, listOf(0, 9, 3, 3, -1, 6)),
        )
        assertEquals(line(points, listOf(2, 4)), line(points, listOf(4, 2)))
    }

    @Test
    fun aLongNoisyLineComesBackMuchSmallerAndStaysWithinTheTolerance() {
        // 50 km of gentle bends with GPS noise of under a metre, a fix every metre
        val random = Random(7)
        val points =
            (0 until 50_000).map { i ->
                at(i + random.nextDouble(-0.8, 0.8), 300 * sin(i / 800.0) + random.nextDouble(-0.8, 0.8))
            }
        val simplified = line(points).single()
        assertTrue(simplified.size < points.size / 20, "${simplified.size} points left")
        assertTrue(simplified.size > 20, "the bends are gone: ${simplified.size} points left")
        assertSame(points.first(), simplified.first())
        assertSame(points.last(), simplified.last())
        assertWithin(points, simplified, DisplayLine.TOLERANCE_M)
    }

    @Test
    fun aLineThatSplitsOffOnePointAtATimeIsWorkedThroughWithoutNesting() {
        // A zigzag that calms down: the farthest point is always the next one, the worst case for nesting calls
        val n = 5_000
        val points = (0 until n).map { i -> at(10.0 * i, (if (i % 2 == 0) 1 else -1) * (20 + 0.01 * (n - i))) }
        assertEquals(points, line(points).single())
    }

    @Test
    fun aLineComesBackFromItsEncodedFormToTheMillionthOfADegree() {
        // East and west of Greenwich, north and south of the equator, steps small and across half the world
        val points =
            listOf(
                TrackPoint(50.1234564, 8.6543216, 5),
                TrackPoint(50.1234566, 8.6543214, 6),
                TrackPoint(-33.8688197, 151.2092955, 7),
                TrackPoint(0.0, 0.0, 8),
                TrackPoint(-0.0000004, -0.0000006, 9),
                TrackPoint(89.999999, -179.999999, 10),
            )
        val decoded = decodeLine(encodeLine(points))
        assertEquals(points.size, decoded.size)
        for ((p, q) in points.zip(decoded)) {
            assertEquals(p.lat, q.lat, 0.51e-6)
            assertEquals(p.lon, q.lon, 0.51e-6)
            // A line has no times
            assertEquals(0L, q.tMs)
        }
        // On the grid already: back exactly, however often
        assertEquals(encodeLine(points), encodeLine(decoded))
        assertEquals(decoded, decodeLine(encodeLine(decoded)))
        assertEquals("", encodeLine(emptyList()))
        assertEquals(emptyList(), decodeLine(""))
        // The format is the well-known one, here at six decimals: (38.5, -120.2), then (40.7, -120.95)
        assertEquals(
            "_izlhA~rlgdF_{geC~ywl@",
            encodeLine(listOf(TrackPoint(38.5, -120.2, 0), TrackPoint(40.7, -120.95, 0))),
        )
    }

    @Test
    fun aRunsLineIsKeptPerSegmentAndComesBackAsItWas() {
        val (resumed, start) = squareResumedAway()
        val made = DisplayLine.of("r", resumed, listOf(start))
        val kept = made.encoded()
        assertEquals(2, kept.size)
        val back = DisplayLine.ofEncoded("r", kept)
        assertEquals("r", back.runId)
        assertEquals(made.segments.map { it.size }, back.segments.map { it.size })
        for ((segment, backSegment) in made.segments.zip(back.segments)) {
            for ((p, q) in segment.zip(backSegment)) {
                assertEquals(p.lat, q.lat, 0.51e-6)
                assertEquals(p.lon, q.lon, 0.51e-6)
            }
        }
        assertEquals(kept, back.encoded())
        // A run without a line keeps none
        assertTrue(DisplayLine.of("r", east(1)).encoded().isEmpty())
    }

    @Test
    fun textThatIsNoLineDrawsWhatItCanAndNeverFails() {
        val good = encodeLine(east(3))
        assertEquals(3, decodeLine(good).size)
        // Cut off in the middle of a point, a character outside the format, a number that never ends
        assertEquals(2, decodeLine(good.dropLast(1)).size)
        assertEquals(3, decodeLine("$good \"").size)
        assertEquals(emptyList(), decodeLine("\u0001\u0002"))
        assertEquals(emptyList(), decodeLine("~".repeat(40)))
        // A stretch that decodes to less than a line is left out
        val line = DisplayLine.ofEncoded("r", listOf(good, "", encodeLine(east(1)), "\u0001"))
        assertEquals(1, line.segments.size)
    }

    /** Fails unless every one of [points] is at most [toleranceM] from the stretch of [simplified] it lies on. */
    private fun assertWithin(
        points: List<TrackPoint>,
        simplified: List<TrackPoint>,
        toleranceM: Double,
    ) {
        var k = 0
        for (point in points) {
            if (point === simplified[k + 1] && k + 2 < simplified.size) k++
            val d = distance(point, simplified[k], simplified[k + 1])
            // A millimetre of slack: the line is measured on a flat map around its own first point, this one is not
            assertTrue(d <= toleranceM + 1e-3, "$d m off")
        }
    }

    private fun distance(
        point: TrackPoint,
        from: TrackPoint,
        to: TrackPoint,
    ): Double {
        val (px, py) = p.x(point.lon) to p.y(point.lat)
        val (ax, ay) = p.x(from.lon) to p.y(from.lat)
        val (dx, dy) = p.x(to.lon) - ax to p.y(to.lat) - ay
        val t = (((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}
