package de.gebites.core.joint

import de.gebites.core.TrackPoint
import de.gebites.core.api.JointKind
import de.gebites.core.loop.trackM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

class JointMatcherTest {
    /** A 300 m square loop (1200 m), its south west corner [x0]/[y0] metres from the origin, run anticlockwise. */
    private fun square(
        x0: Double = 0.0,
        y0: Double = 0.0,
        side: Double = 300.0,
    ) = listOf(x0 to y0, x0 + side to y0, x0 + side to y0 + side, x0 to y0 + side, x0 to y0)

    /** Points along [corners] at 4 m/s, 1 Hz, starting [startMs] after the base time. */
    private fun run(
        corners: List<Pair<Double, Double>>,
        startMs: Long = 0,
    ): List<TrackPoint> = trackM(corners, speed = 4.0).map { it.copy(tMs = it.tMs + startMs) }

    private fun match(
        a: List<TrackPoint>,
        b: List<TrackPoint>,
        aStarts: List<Int> = emptyList(),
    ): String? {
        val ta = assertNotNull(MatchTrack.of(a, aStarts))
        val tb = assertNotNull(MatchTrack.of(b))
        val ab = JointMatcher.match(ta, tb)
        assertEquals(ab, JointMatcher.match(tb, ta), "symmetric")
        return ab
    }

    @Test
    fun sideBySideIsTogether() {
        assertEquals(JointKind.TOGETHER, match(run(square()), run(square(10.0))))
    }

    @Test
    fun overlapBelowHalfIsNotTogether() {
        // The same loop, started when the other was 60 % through: only the course matches
        assertEquals(JointKind.COURSE, match(run(square()), run(square(), startMs = 180_000)))
    }

    @Test
    fun sixtyMetresApartIsNothing() {
        assertNull(match(run(square()), run(square(60.0))))
    }

    @Test
    fun closeForThreeQuartersIsNothing() {
        // Together for three sides, then b runs its fourth side 100 m off to the west
        val b = listOf(0.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0, -100.0 to 300.0, -100.0 to 0.0, 0.0 to 0.0)
        assertNull(match(run(square()), run(b)))
    }

    @Test
    fun aPauseIsNotCounted() {
        // a: a lap, a 5 minute pause, another lap; b runs 600 m south and back meanwhile (1200 m, 5 minutes)
        val lap = run(square())
        val second = run(square(), startMs = lap.last().tMs - lap.first().tMs + 5 * MINUTE)
        val a = lap + second
        val b = run(square() + listOf(0.0 to -600.0) + square())
        assertEquals(JointKind.TOGETHER, match(a, b, aStarts = listOf(lap.size)))
    }

    @Test
    fun theSameCourseAnHourLater() {
        assertEquals(JointKind.COURSE, match(run(square()), run(square(5.0), startMs = HOUR)))
    }

    @Test
    fun theSameCourseFourHoursLaterIsNothing() {
        assertNull(match(run(square()), run(square(), startMs = 4 * HOUR)))
    }

    @Test
    fun aCourseCoveredFourFifthsIsNothing() {
        // b's last 300 m of 1300 run 100 m west of a's loop
        val b =
            listOf(
                0.0 to 0.0,
                300.0 to 0.0,
                300.0 to 300.0,
                0.0 to 300.0,
                -100.0 to 300.0,
                -100.0 to 0.0,
                0.0 to 0.0,
            )
        assertNull(match(run(square()), run(b, startMs = HOUR)))
    }

    @Test
    fun aShortRunOnTheLongRunsPathIsNothing() {
        // b covers one side of a's loop: b lies on a, but a does not lie on b
        assertNull(match(run(square()), run(listOf(0.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0), startMs = HOUR)))
    }

    @Test
    fun theOppositeDirectionAtTheSameTimeIsTheSameCourse() {
        assertEquals(JointKind.COURSE, match(run(square()), run(square().reversed())))
    }

    @Test
    fun farApartIsRejectedEarly() {
        assertNull(match(run(square()), run(square(5_000.0))))
    }

    @Test
    fun tooFewPointsHaveNoTrack() {
        assertNull(MatchTrack.of(run(square()).take(1)))
    }

    @Test
    fun standingTogetherStillCounts() {
        // A 600 m loop with 3 minutes standing at its half: the standing fixes are filtered out (no step), so the
        // gap must hold the position, not count as unknown (else under half of the overlap would be known)
        fun withStop(xOff: Double): List<TrackPoint> {
            val loop = run(square(xOff, side = 150.0))
            val half = loop.size / 2
            val stop = 3 * MINUTE
            val standing = (1..stop / 1_000).map { loop[half].copy(tMs = loop[half].tMs + it * 1_000) }
            return loop.take(half + 1) + standing + loop.drop(half + 1).map { it.copy(tMs = it.tMs + stop) }
        }
        assertEquals(JointKind.TOGETHER, match(withStop(0.0), withStop(10.0)))
    }

    @Test
    fun anExactFixAtTheEndIsKnown() {
        // b ends exactly where the overlap ends: the last sample hits its last fix
        val a = run(square())
        val b = run(square(10.0)).take(201)
        val ta = assertNotNull(MatchTrack.of(a))
        val tb = assertNotNull(MatchTrack.of(b))
        assertEquals(tb.endMs, b.last().tMs)
        assertEquals(JointKind.TOGETHER, JointMatcher.match(ta, tb))
    }

    @Test
    fun aPathologicalTrackIsRejectedQuickly() {
        // 50k fixes 31 s apart that jump 40 km back and forth: every jump starts a segment, nothing is gridded long
        val far = run(listOf(0.0 to 0.0, 40_000.0 to 0.0))
        val jumps = (0 until 50_000).map { k -> (if (k % 2 == 0) far.first() else far.last()).copy(tMs = k * 31_000L) }
        val track = assertNotNull(MatchTrack.of(jumps))
        val started = System.nanoTime()
        assertNull(JointMatcher.match(track, assertNotNull(MatchTrack.of(run(square())))))
        JointMatcher.match(track, track)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue(ms < 5_000, "took $ms ms")
    }
}
