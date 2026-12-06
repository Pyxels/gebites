package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.geo.LocalProjection
import de.gebites.core.pathLengthM
import de.gebites.core.track.RunTrack
import de.gebites.core.track.TrackFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A gap between fixes that needs more than running speed starts a new segment ([TrackFilter.breaksGap]). */
class GapBreakTest {
    /** [first], then [second] shifted to start [gapS] seconds after the end of [first]. */
    private fun withGap(
        first: List<TrackPoint>,
        second: List<TrackPoint>,
        gapS: Long,
    ): List<TrackPoint> {
        val shift = first.last().tMs + gapS * 1_000 - second.first().tMs
        return first + second.map { it.copy(tMs = it.tMs + shift) }
    }

    /** East along a block, then (after the gap) north-west corner, back west and south to the start. */
    private fun block(gapS: Long): List<TrackPoint> =
        withGap(
            track(0.0 to 0.0, 1_000.0 to 0.0),
            track(1_000.0 to 1_000.0, 0.0 to 1_000.0, 0.0 to 10.0),
            gapS,
        )

    @Test
    fun aTramRideBreaksTheTrack() {
        // 1,000 m in 2 min (8.3 m/s): not run, so no line and no loop over it
        val points = block(gapS = 120)
        val firstPart = track(0.0 to 0.0, 1_000.0 to 0.0).size
        val track = RunTrack()
        points.forEach { track.add(it) }
        assertEquals(listOf(firstPart), track.segmentStarts)
        assertEquals(0, track.tracker!!.loops.size)
        assertEquals(0, LoopDetector.detect(points).size)
        // The ride does not count as distance
        assertEquals(2_990.0, pathLengthM(points, track.segmentStarts), 20.0)
    }

    @Test
    fun aSlowGapStaysConnected() {
        // The same 1,000 m over 6 min is 2.8 m/s: a long tunnel at running speed, the loop closes
        val slow = block(gapS = 360)
        assertEquals(1, LoopDetector.detect(slow).size)
        // A 2 min gap at 3 m/s (360 m) stays one segment
        val tunnel = withGap(track(0.0 to 0.0, 300.0 to 0.0), track(660.0 to 0.0, 900.0 to 0.0), 120)
        assertEquals(emptyList(), TrackFilter.filter(tunnel).segmentStarts)
        // 30 s or less is the speed filter's: no break even at 10 m/s
        val p = LocalProjection(LAT0, LON0)
        val a = TrackPoint(p.lat(0.0), p.lon(0.0), 0L)
        assertEquals(false, TrackFilter.breaksGap(a, TrackPoint(p.lat(0.0), p.lon(300.0), 30_000L)))
        assertEquals(true, TrackFilter.breaksGap(a, TrackPoint(p.lat(0.0), p.lon(300.0), 31_000L)))
        // A time that does not increase is not judged
        assertEquals(false, TrackFilter.breaksGap(a, TrackPoint(p.lat(0.0), p.lon(5_000.0), 0L)))
    }

    @Test
    fun replayEqualsLive() {
        // A random walk with vehicle gaps (a jump of 2 km over 3 min) and a pause
        val proj = LocalProjection(LAT0, LON0)
        val degPerM = proj.lon(1.0) - proj.lon(0.0)
        val raw =
            randomWalk(3, 3_000).mapIndexed { k, pt ->
                val jumps = k / 700
                pt.copy(lon = pt.lon + jumps * 2_000.0 * degPerM, tMs = pt.tMs + jumps * 180_000L)
            }
        val live = RunTrack()
        val stored = ArrayList<TrackPoint>()
        val liveLoops = ArrayList<Loop>()
        var pauseStart = -1
        for ((k, p) in raw.withIndex()) {
            if (k == 1_500) live.breakSegment()
            val added = live.add(p)
            if (added.kept) {
                if (k >= 1_500 && pauseStart < 0) pauseStart = stored.size
                stored += p
            }
            added.loop?.let(liveLoops::add)
        }
        val starts = live.segmentStarts.toList()
        // Four gaps and one pause
        assertEquals(5, starts.size, "$starts")
        assertTrue(pauseStart in starts)
        assertTrue(liveLoops.isNotEmpty())
        // The server's detection on the upload
        assertSame(liveLoops, LoopDetector.detect(stored, starts))
        // The restore: the log holds the kept points and the pause only; the gaps are found again
        val restored = RunTrack()
        restored.replay(stored, listOf(pauseStart))
        assertEquals(starts, restored.segmentStarts)
        assertSame(liveLoops, restored.tracker!!.loops)
        // An import without any starts finds the gaps too
        assertEquals(4, TrackFilter.filter(raw).segmentStarts.size)
    }

    @Test
    fun gapBreaksStopAtTheSegmentCap() {
        // A jump of 1 km every minute: far more gaps than the server takes
        val p = LocalProjection(LAT0, LON0)
        val points =
            (0 until ApiLimits.MAX_SEGMENTS + 50).flatMap { k ->
                listOf(
                    TrackPoint(p.lat(0.0), p.lon(k * 1_000.0), k * 60_000L),
                    TrackPoint(p.lat(10.0), p.lon(k * 1_000.0), k * 60_000L + 5_000),
                )
            }
        val live = RunTrack()
        points.forEach { live.add(it) }
        assertEquals(ApiLimits.MAX_SEGMENTS, live.segmentStarts.size)
        val replayed = RunTrack()
        replayed.replay(points, live.segmentStarts)
        assertEquals(live.segmentStarts, replayed.segmentStarts)
    }

    private fun assertSame(
        expected: List<Loop>,
        actual: List<Loop>,
    ) {
        assertEquals(expected.map { it.startIndex to it.endIndex }, actual.map { it.startIndex to it.endIndex })
        assertEquals(expected.map { it.areaM2 }, actual.map { it.areaM2 })
    }
}
