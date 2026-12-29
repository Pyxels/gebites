package de.gebites.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecordedRunTest {
    private val run =
        RecordedRun(
            id = "8a7f",
            startedAtMs = 1_000,
            endedAtMs = 61_000,
            distanceM = 12.5,
            points = listOf(TrackPoint(50.0, 8.0, 1_000, 3f), TrackPoint(50.0001, 8.0, 2_000)),
        )

    @Test
    fun roundTrip() {
        val json = GebitesJson.encodeToString(RecordedRun.serializer(), run)
        assertEquals(run, GebitesJson.decodeFromString(RecordedRun.serializer(), json))
        assertEquals(60_000, run.durationMs)
    }

    @Test
    fun unknownKeyIsIgnored() {
        val json =
            """{"id":"8a7f","startedAtMs":1000,"endedAtMs":61000,"distanceM":12.5,"points":[],"status":"synced"}"""
        assertEquals(run.copy(points = emptyList()), GebitesJson.decodeFromString(RecordedRun.serializer(), json))
    }

    @Test
    fun nullAccuracyIsOmitted() {
        val json = GebitesJson.encodeToString(TrackPoint.serializer(), TrackPoint(50.0, 8.0, 1_000))
        assertFalse("acc" in json, json)
    }

    @Test
    fun version1DecodesWithOneSegment() {
        val json = """{"id":"8a7f","startedAtMs":1000,"endedAtMs":61000,"distanceM":12.5,"points":[]}"""
        val old = GebitesJson.decodeFromString(RecordedRun.serializer(), json)
        assertEquals(1, old.version)
        assertEquals(emptyList(), old.segmentStarts)
        assertEquals(0, old.pausedMs)
        assertEquals(60_000, old.movingMs)
    }

    @Test
    fun version2RoundTrips() {
        val points = run.points + TrackPoint(50.0002, 8.0, 30_000)
        val v2 = run.copy(points = points, version = RecordedRun.VERSION, segmentStarts = listOf(2), pausedMs = 20_000)
        val json = GebitesJson.encodeToString(RecordedRun.serializer(), v2)
        assertEquals(v2, GebitesJson.decodeFromString(RecordedRun.serializer(), json))
        assertEquals(40_000, v2.movingMs)
    }

    @Test
    fun segmentStartsValidity() {
        assertTrue(validSegmentStarts(emptyList(), 0))
        assertTrue(validSegmentStarts(listOf(1, 5), 6))
        assertFalse(validSegmentStarts(listOf(0), 6))
        assertFalse(validSegmentStarts(listOf(6), 6))
        assertFalse(validSegmentStarts(listOf(3, 3), 6))
        assertFalse(validSegmentStarts(listOf(4, 2), 6))
    }

    @Test
    fun segmentGapsAreThePauses() {
        val points = listOf(0L, 10_000, 70_000, 80_000, 75_000, 90_000).map { TrackPoint(50.0, 8.0, it) }
        assertEquals(0, segmentGapsMs(points, emptyList()))
        assertEquals(60_000, segmentGapsMs(points, listOf(2)))
        assertEquals(60_000 + 15_000, segmentGapsMs(points, listOf(2, 5)))
        // A gap that runs backwards counts nothing, nor does an index that is no segment start
        assertEquals(60_000, segmentGapsMs(points, listOf(2, 4)))
        assertEquals(0, segmentGapsMs(points, listOf(-1, 0, 6, 7)))
        assertEquals(0, segmentGapsMs(emptyList(), listOf(1)))
    }

    @Test
    fun runsSavedWithoutPausesGetThemFromTheirSegments() {
        val points = listOf(1_000L, 2_000, 30_000, 61_000).map { TrackPoint(50.0, 8.0, it) }
        val old = run.copy(points = points, version = RecordedRun.VERSION, segmentStarts = listOf(2), imported = true)
        assertEquals(0, old.pausedMs)
        val fixed = old.withTrackPauses()
        assertEquals(old.copy(pausedMs = 28_000), fixed)
        assertEquals(32_000, fixed.movingMs)
        // Once more changes nothing. The larger value counts: the stored one, or the one the track tells
        assertEquals(fixed, fixed.withTrackPauses())
        assertEquals(28_000, old.copy(pausedMs = 5_000).withTrackPauses().pausedMs)
        assertEquals(40_000, old.copy(pausedMs = 40_000).withTrackPauses().pausedMs)
        // Without its points a run keeps what it has, as does one without a pause
        val bare = old.copy(points = emptyList(), segmentStarts = emptyList(), pausedMs = 5_000)
        assertEquals(bare, bare.withTrackPauses())
        val oneSegment = old.copy(segmentStarts = emptyList())
        assertEquals(oneSegment, oneSegment.withTrackPauses())
        // A recorded run the same: its recorder's number may have a pause its track does not know
        val recorded = old.copy(imported = false)
        assertEquals(recorded.copy(pausedMs = 28_000), recorded.withTrackPauses())
        assertEquals(28_000, recorded.copy(pausedMs = 20_000).withTrackPauses().pausedMs)
        assertEquals(40_000, recorded.copy(pausedMs = 40_000).withTrackPauses().pausedMs)
    }

    /** A point [m] metres north of the others at [tMs]. */
    private fun north(
        m: Double,
        tMs: Long,
    ) = TrackPoint(50.0 + Math.toDegrees(m / EARTH_RADIUS_M), 8.0, tMs)

    @Test
    fun aStopIsALongGapThatWentNowhere() {
        fun pausedMs(
            gapMs: Long,
            m: Double,
        ) = trackPausedMs(listOf(north(0.0, 1_000), north(m, 1_000 + gapMs)), emptyList(), 0, 3_500_000)
        // More than 2 minutes, less than 50 m
        assertEquals(120_001, pausedMs(120_001, 10.0))
        assertEquals(0, pausedMs(120_000, 10.0))
        assertEquals(0, pausedMs(119_999, 10.0))
        assertEquals(3_420_000, pausedMs(3_420_000, 49.9))
        assertEquals(0, pausedMs(3_420_000, 50.1))
        // Time that runs backwards, or so far that it wraps, is no stop
        assertEquals(0, pausedMs(-3_420_000, 10.0))
        val wrap = listOf(north(0.0, Long.MIN_VALUE + 1), north(10.0, Long.MAX_VALUE))
        assertEquals(0, trackPausedMs(wrap, emptyList(), Long.MIN_VALUE, Long.MAX_VALUE))
        assertEquals(0, trackPausedMs(emptyList(), emptyList(), 0, 1_000))
        assertEquals(0, trackPausedMs(listOf(north(0.0, 0)), emptyList(), 0, 1_000))
    }

    @Test
    fun aStopAtASegmentStartCountsOnce() {
        val points =
            listOf(north(0.0, 0), north(10.0, 5_000), north(20.0, 305_000), north(30.0, 310_000), north(40.0, 510_000))
        // Two stops of 300 and 200 s; as segment starts they are pauses, with the same time
        for (starts in listOf(emptyList(), listOf(2), listOf(4), listOf(2, 4))) {
            assertEquals(500_000, trackPausedMs(points, starts, 0, 510_000), "$starts")
        }
        assertEquals(listOf(Pause(5_000, 305_000, 2)), stopsOf(points, listOf(4), 0, 510_000))
        // The pauses alone stay what they were
        assertEquals(300_000, segmentGapsMs(points, listOf(2)))
    }

    @Test
    fun savedRunsGetTheStopsInsideTheirSegments() {
        val points = listOf(north(0.0, 1_000), north(10.0, 6_000), north(20.0, 306_000), north(30.0, 336_000))
        val stored = run.copy(endedAtMs = 336_000, points = points, segmentStarts = listOf(3), imported = true)
        // Saved with the gap at its segment start only
        val fixed = stored.copy(pausedMs = 30_000).withTrackPauses()
        assertEquals(stored.copy(pausedMs = 330_000), fixed)
        assertEquals(5_000, fixed.movingMs)
        assertEquals(fixed, fixed.withTrackPauses())
        // One segment: no pause of its own, but a stop
        assertEquals(300_000, stored.copy(segmentStarts = emptyList()).withTrackPauses().pausedMs)
        // Recorded: the pause tapped is the one at the segment start, so only the stop comes on top. Written, read by
        // whatever app and written again it stays
        val recorded = stored.copy(imported = false, pausedMs = 28_000).withTrackPauses()
        assertEquals(330_000, recorded.pausedMs)
        val json = GebitesJson.encodeToString(RecordedRun.serializer(), recorded)
        assertEquals(recorded, GebitesJson.decodeFromString(RecordedRun.serializer(), json).withTrackPauses())
    }

    @Test
    fun aRecordedRunHasItsPausesAndItsTracksOnce() {
        val points = listOf(north(0.0, 0), north(10.0, 5_000), north(20.0, 305_000), north(30.0, 310_000))

        fun paused(
            starts: List<Int>,
            vararg pauses: Pause,
        ) = recordedPausedMs(points, starts, pauses.toList(), 0, 310_000)
        assertEquals(300_000, paused(emptyList()))
        // Tapped for all of the gap, or for a part before or after: from the last point to the next it is one pause
        assertEquals(300_000, paused(listOf(2), Pause(6_000, 304_000, 2)))
        assertEquals(300_000, paused(listOf(2), Pause(6_000, 186_000, 2)))
        assertEquals(300_000, paused(listOf(2), Pause(6_000, 66_000, 2)))
        assertEquals(300_000, paused(listOf(2), Pause(244_000, 304_000, 2)))
        assertEquals(300_000, paused(listOf(2), Pause(6_000, 66_000, 2), Pause(244_000, 304_000, 2)))
        // The phone's clock an hour off: the place of the pause counts, not its times
        assertEquals(300_000, paused(listOf(2), Pause(-3_594_000, -3_296_000, 2)))
        assertEquals(300_000, paused(listOf(2), Pause(-3_594_000, -3_534_000, 2)))
        // The resume never reached the log: the pause goes on over later points
        assertEquals(304_000, paused(emptyList(), Pause(6_000, 310_000, 2)))
        // Before the first point and after the last one the track knows of no pause
        assertEquals(330_000, paused(emptyList(), Pause(0, 20_000, 0), Pause(300_000, 400_000, 4)))
        // The stops are whole, whatever the phone's clock says of the end
        assertEquals(300_000, recordedPausedMs(points, emptyList(), emptyList(), -290_000, 20_000))
    }

    @Test
    fun aWrongTimeAtASegmentStartDoesNotMakeThePause() {
        // Paused for five minutes before the third point, whose time is wrong
        val points = listOf(0L, 2_000, 302_000, 304_000, 306_000).mapIndexed { k, t -> north(k * 6.0, t) }
        for (by in listOf(3_600_000L, -3_600_000, -1024 * 7 * 24 * 3_600_000L)) {
            val wrong = points.mapIndexed { k, p -> if (k == 2) p.copy(tMs = p.tMs + by) else p }
            // Up to the first point with a right time
            assertEquals(302_000, trackPausedMs(wrong, listOf(2), 0, 306_000), "by $by")
            val pause = Pause(3_000, 301_000, 2)
            assertEquals(302_000, recordedPausedMs(wrong, listOf(2), listOf(pause), 0, 306_000), "by $by")
        }
    }

    @Test
    fun aWrongTimeInsideARealStopIsPassedOver() {
        // Ten minutes standing after the third point; a fix before or after it has a time from within the stop
        val times = listOf(0L, 2_000, 4_000, 604_000, 606_000, 608_000, 610_000)
        for (k in listOf(1, 5)) {
            val points = times.mapIndexed { i, t -> north(i * 6.0, if (i == k) 300_000 else t) }
            assertEquals(listOf(Pause(4_000, 604_000, 3)), stopsOf(points, emptyList(), 0, 610_000), "$k")
        }
    }

    @Test
    fun aWrongTimeIsPassedOver() {
        // Ten minutes standing after the third point
        val times = listOf(0L, 2_000, 4_000, 604_000, 606_000, 608_000)
        val points = times.mapIndexed { k, t -> north(k * 6.0, t) }

        fun stops(points: List<TrackPoint>) = stopsOf(points, emptyList(), 0, 608_000)
        assertEquals(listOf(Pause(4_000, 604_000, 3)), stops(points))
        for (k in points.indices) {
            for (by in listOf(3_600_000L, -3_600_000L)) {
                val stop = stops(points.mapIndexed { i, p -> if (i == k) p.copy(tMs = p.tMs + by) else p }).single()
                val expected =
                    when (k) {
                        2 -> 2_000L to 604_000L
                        3 -> 4_000L to 606_000L
                        else -> 4_000L to 604_000L
                    }
                assertEquals(expected, stop.fromMs to stop.toMs, "$k by $by")
            }
        }
        // A pause beside the wrong time stays a pause
        val wrong = points.mapIndexed { k, p -> if (k == 3) p.copy(tMs = p.tMs + 3_600_000) else p }
        assertEquals(emptyList(), stopsOf(wrong, listOf(3), 0, 608_000))
        assertEquals(emptyList(), stopsOf(wrong, listOf(4), 0, 608_000))
    }

    @Test
    fun aRoundRunWithWrongTimesIsNoStop() {
        // Five minutes around a block, back where they began, with times from an hour before
        val round = (0..150).map { k -> north(if (k <= 75) k * 6.0 else (150 - k) * 6.0, 400_000 + k * 2_000L) }
        val before = (0..199).map { north(-6.0 * (200 - it), it * 2_000L) }
        val after = (1..200).map { north(6.0 * it, 700_000 + it * 2_000L) }
        val wrong = round.map { it.copy(tMs = it.tMs - 3_600_000) }
        assertEquals(emptyList(), stopsOf(before + wrong + after, emptyList(), 0, 1_100_000))
    }

    @Test
    fun pathLengthSkipsThePause() {
        val points = listOf(TrackPoint(50.0, 8.0, 0), TrackPoint(50.001, 8.0, 1), TrackPoint(51.0, 8.0, 2))
        assertEquals(haversineM(points[0], points[1]), pathLengthM(points, listOf(2)), 1e-9)
    }
}
