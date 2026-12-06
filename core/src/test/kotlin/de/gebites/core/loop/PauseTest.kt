package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.track.RunTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pauses ([LoopTracker.breakSegment] through [RunTrack]): no loop closes across one. */
class PauseTest {
    /** Points of [parts] in order, each later part shifted in time to follow on, and the indices where parts start. */
    private fun segments(vararg parts: List<TrackPoint>): Pair<List<TrackPoint>, List<Int>> {
        val points = ArrayList<TrackPoint>()
        val starts = ArrayList<Int>()
        for (part in parts) {
            if (points.isNotEmpty()) starts += points.size
            val shift = if (points.isEmpty()) 0 else points.last().tMs + 60_000 - part.first().tMs
            points += part.map { it.copy(tMs = it.tMs + shift) }
        }
        return points to starts
    }

    @Test
    fun noLoopClosesAcrossAPause() {
        // Three sides of a block, a pause at the corner, then the fourth side back to the start
        val (points, starts) =
            segments(
                track(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0),
                track(0.0 to 200.0, 0.0 to 10.0),
            )
        assertEquals(0, LoopDetector.detect(points, starts).size)
        // Without the pause it is a loop
        assertEquals(1, LoopDetector.detect(points).size)
        // Paused in the middle of the block, resumed elsewhere, back to the pause point and round to the start
        val (walk, walkStarts) =
            segments(
                track(0.0 to 0.0, 200.0 to 0.0, 200.0 to 100.0),
                track(400.0 to 100.0, 200.0 to 100.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 10.0),
            )
        assertEquals(0, LoopDetector.detect(walk, walkStarts).size)
    }

    @Test
    fun aFullLoopAfterAPauseCounts() {
        val square = track(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 10.0)
        val (points, starts) = segments(track(-500.0 to 0.0, -300.0 to 0.0), square)
        val loops = LoopDetector.detect(points, starts)
        assertEquals(1, loops.size)
        assertEquals(40_000.0, loops[0].areaM2, 400.0)
        // A second block after another pause, adjacent to the first: it closes on its own start, and the first loop
        // stays claimed
        val (two, twoStarts) =
            segments(
                square,
                track(
                    0.0 to 0.0,
                    -200.0 to 0.0,
                    -200.0 to 200.0,
                    0.0 to 200.0,
                    0.0 to 20.0,
                ),
            )
        val both = LoopDetector.detect(two, twoStarts)
        assertEquals(2, both.size)
        assertEquals(80_000.0, Areas.m2(LoopDetector.claimGeometry(both)), 1_600.0)
    }

    @Test
    fun liveEqualsFinalWithPausesAndARestoreAtAPause() {
        for (seed in 1..5) {
            val raw = randomWalk(seed, 3_000)
            val pauses = setOf(400, 1_100, 1_101, 2_000, 2_600)
            // Live: breaks before the pause indices
            val live = RunTrack()
            val stored = ArrayList<TrackPoint>()
            val liveLoops = ArrayList<Loop>()
            for ((k, p) in raw.withIndex()) {
                if (k in pauses) live.breakSegment()
                val added = live.add(p)
                if (added.kept) stored += p
                added.loop?.let(liveLoops::add)
            }
            val starts = live.segmentStarts.toList()
            // 1,100 and 1,101 are two pauses around one point; a dropped point there merges them
            assertTrue(starts.size in 4..5, "seed $seed: $starts")
            val final = LoopDetector.detect(stored, starts)
            assertSame(final, liveLoops)
            assertSame(final, LoopDetector.detect(raw, pauses.sorted()))
            assertEquals(0, live.tracker!!.guardTrips)
            // No loop reaches back over a segment start
            for (loop in final) {
                assertTrue(starts.none { it in loop.startIndex + 1..loop.endIndex }, "seed $seed: ${loop.startIndex}")
            }
            // Restored while paused at the second pause: replay up to it, then resume and go on
            val restored = RunTrack()
            val cut = starts[1]
            restored.replay(stored.take(cut), starts.filter { it < cut })
            restored.breakSegment()
            var s = 2
            for (k in cut until stored.size) {
                if (s < starts.size && starts[s] == k) {
                    restored.breakSegment()
                    s++
                }
                restored.add(stored[k])
            }
            assertEquals(starts, restored.segmentStarts)
            assertSame(final, restored.tracker!!.loops)
        }
    }

    @Test
    fun structureStaysSoundAcrossPauses() {
        // Random walks and street grid walks with a pause every few hundred points (sometimes two in a row)
        val walks =
            (1..4).map { randomWalk(it, 4_000, boxM = 300.0) } + (1..4).map { trackM(cityGrid(it, 200), jitterM = 3.0) }
        for ((w, points) in walks.withIndex()) {
            val random = kotlin.random.Random(w)
            val track = RunTrack()
            val tracker = track.tracker!!
            var loops = 0
            for ((k, p) in points.withIndex()) {
                if (random.nextInt(300) == 0) track.breakSegment()
                if (track.add(p).loop != null) loops++
                if (k % 50 == 0) tracker.checkInvariants()?.let { error("walk $w at $k: $it") }
            }
            assertEquals(null, tracker.checkInvariants(), "walk $w")
            assertEquals(0, tracker.guardTrips, "walk $w")
            assertTrue(loops > 0, "walk $w")
            assertTrue(track.segmentStarts.size > 3, "walk $w")
        }
    }

    private fun assertSame(
        expected: List<Loop>,
        actual: List<Loop>,
    ) {
        assertEquals(expected.map { it.startIndex to it.endIndex }, actual.map { it.startIndex to it.endIndex })
        assertEquals(expected.map { it.areaM2 }, actual.map { it.areaM2 })
    }
}
