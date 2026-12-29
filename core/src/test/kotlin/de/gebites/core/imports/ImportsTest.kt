package de.gebites.core.imports

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.toUpload
import de.gebites.core.pathLengthM
import de.gebites.core.segmentGapsMs
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImportsTest {
    private val now = 1_796_558_400_000L
    private val min = 60_000L
    private val day = 24 * 60 * min
    private val window = Imports.MAX_AGE_MS

    private fun points(
        endedAtMs: Long,
        n: Int = 3,
    ) = (0 until n).map { TrackPoint(50.0 + it * 0.00005, 8.0, endedAtMs - (n - 1 - it) * 1_000L) }

    @Test
    fun freshness() {
        assertTrue(Imports.isFresh(now - window + 1, now))
        assertFalse(Imports.isFresh(now - window, now))
        // A week: three days late is fresh, a minute past seven days is not
        assertEquals(7 * day, window)
        assertTrue(Imports.isFresh(now - 3 * day, now))
        assertFalse(Imports.isFresh(now - 7 * day - min, now))
        assertTrue(Imports.isFresh(now, now))
        assertTrue(Imports.isFresh(now + 4 * min, now))
        assertFalse(Imports.isFresh(now + 6 * min, now))
        // No wrap-around for absurd times
        assertFalse(Imports.isFresh(Long.MIN_VALUE + 1, now))
        assertFalse(Imports.isFresh(Long.MIN_VALUE, now))
        assertFalse(Imports.isFresh(Long.MAX_VALUE, now))
    }

    @Test
    fun runIdIsStablePerPlayer() {
        val a = Imports.runId("gpx", "p1", "abc")
        assertEquals(a, Imports.runId("gpx", "p1", "abc"))
        assertNotEquals(a, Imports.runId("gpx", "p2", "abc"))
        assertNotEquals(a, Imports.runId("hc", "p1", "abc"))
        // Canonical lower-case UUID, as the server requires
        assertEquals(UUID.fromString(a).toString(), a)
        assertEquals(64, Imports.sha256Hex(byteArrayOf(1, 2)).length)
    }

    @Test
    fun buildRun() {
        val seg1 = points(now - 10_000)
        val seg2 = points(now - 1_000)
        val ok = assertIs<ImportOutcome.Ok>(Imports.buildRun("id", listOf(seg1, seg2), Imports.SOURCE_GPX, now)).run
        assertEquals("id", ok.id)
        assertEquals(now - 12_000, ok.startedAtMs)
        assertEquals(now - 1_000, ok.endedAtMs)
        assertEquals(seg1 + seg2, ok.points)
        // Each segment of the file is a segment of the run; the jump between them is not distance
        assertEquals(listOf(3), ok.segmentStarts)
        assertEquals(RecordedRun.VERSION, ok.version)
        assertEquals(pathLengthM(seg1) + pathLengthM(seg2), ok.distanceM, 1e-9)
        assertEquals(listOf(3), ok.toUpload().segmentStarts)
        // Filtered: a spike and a point standing still go, empty segments split nothing
        val spike = TrackPoint(50.01, 8.0, now - 9_500)
        val still = seg1[2].copy(tMs = now - 9_000)
        val cleaned =
            Imports.buildRun(
                "id",
                listOf(emptyList(), seg1 + spike + still, emptyList(), seg2),
                Imports.SOURCE_GPX,
                now,
            )
        assertEquals(ok, assertIs<ImportOutcome.Ok>(cleaned).run)
        assertTrue(ok.imported)
        assertEquals("gpx", ok.source)
        assertTrue(ok.toUpload().imported)

        assertEquals(
            ImportOutcome.Stale(now - window),
            Imports.buildRun("id", listOf(points(now - window)), Imports.SOURCE_GPX, now),
        )
        assertEquals(
            ImportOutcome.FromFuture(now + 10 * min),
            Imports.buildRun("id", listOf(points(now + 10 * min)), Imports.SOURCE_GPX, now),
        )
        assertEquals(
            ImportOutcome.TooFewPoints,
            Imports.buildRun("id", listOf(points(now, 1), emptyList()), Imports.SOURCE_GPX, now),
        )
        assertEquals(
            ImportOutcome.TooManyPoints,
            Imports.buildRun("id", listOf(points(now, ApiLimits.MAX_POINTS + 1)), Imports.SOURCE_GPX, now),
        )
        val wrap = listOf(TrackPoint(50.0, 8.0, Long.MIN_VALUE + 1), TrackPoint(50.0, 8.001, Long.MIN_VALUE + 60_001))
        assertIs<ImportOutcome.Stale>(Imports.buildRun("id", listOf(wrap), Imports.SOURCE_GPX, now))
        val long = listOf(TrackPoint(50.0, 8.0, now - 8 * day), TrackPoint(50.0, 8.001, now))
        assertEquals(ImportOutcome.TooLong, Imports.buildRun("id", listOf(long), Imports.SOURCE_GPX, now))
        val far = listOf(TrackPoint(50.0, 8.0, now), TrackPoint(51.5, 8.0, now))
        assertEquals(ImportOutcome.OutOfRange, Imports.buildRun("id", listOf(far), Imports.SOURCE_GPX, now))
        val polar = listOf(TrackPoint(86.0, 8.0, now), TrackPoint(86.0, 8.001, now))
        assertEquals(ImportOutcome.OutOfRange, Imports.buildRun("id", listOf(polar), Imports.SOURCE_GPX, now))
    }

    @Test
    fun pausesAreTheGapsBetweenTheSegments() {
        fun built(segments: List<List<TrackPoint>>) =
            assertIs<ImportOutcome.Ok>(Imports.buildRun("id", segments, Imports.SOURCE_GARMIN, now)).run

        // One segment: no pause, all of it is moving time
        val one = built(listOf(points(now - min)))
        assertEquals(emptyList(), one.segmentStarts)
        assertEquals(0, one.pausedMs)
        assertEquals(2_000, one.movingMs)
        // Three segments of 2 s each: 7 s between the first two, 4 minutes between the last two
        val seg1 = points(now - 5 * min - 10_000)
        val seg2 = points(now - 5 * min - 1_000)
        val seg3 = points(now - min + 1_000)
        val run = built(listOf(seg1, seg2, seg3))
        assertEquals(listOf(3, 6), run.segmentStarts)
        assertEquals(7_000 + 4 * min, run.pausedMs)
        assertEquals(6_000, run.movingMs)
        // By the definition other players' view of the track uses, over the points that are kept and uploaded
        assertEquals(segmentGapsMs(run.points, run.segmentStarts), run.pausedMs)
        assertEquals(run.points, run.toUpload().points)
        // A point dropped at the end of a segment (standing still) leaves the gap at the last kept point
        val still = seg1[2].copy(tMs = seg1[2].tMs + 3_000)
        assertEquals(run, built(listOf(seg1 + still, seg2, seg3)))
    }

    @Test
    fun aStopTheWatchDidNotMarkIsPausedTime() {
        // Two parts of 2 s in one segment, half an hour and a few metres apart
        val before = points(now - 40 * min)
        val stopped = before + points(now - 10 * min + 2_000).map { it.copy(lat = it.lat + 0.00015) }
        val outcome = Imports.buildRun("id", listOf(stopped), Imports.SOURCE_GARMIN, now)
        val run = assertIs<ImportOutcome.Ok>(outcome).run
        assertEquals(stopped, run.points)
        assertEquals(emptyList(), run.segmentStarts)
        assertEquals(30 * min, run.pausedMs)
        assertEquals(4_000, run.movingMs)
        assertEquals(run, run.withTrackPauses())
    }

    @Test
    fun healthRoutesSplitAtGaps() {
        val a = points(now - 600_000)
        val b = points(now - 300_000)
        val c = points(now - 300_000 + Imports.HEALTH_GAP_MS + 3_000)
        // Exactly the gap stays one segment
        val d = listOf(c.last().copy(tMs = c.last().tMs + Imports.HEALTH_GAP_MS))
        assertEquals(listOf(a, b, c + d), Imports.splitAtGaps(a + b + c + d))
        assertEquals(emptyList(), Imports.splitAtGaps(emptyList()))
        // Times going back never split
        assertEquals(listOf(b + a), Imports.splitAtGaps(b + a))
    }

    @Test
    fun oldRunFilesDecodeAsNotImported() {
        val json = """{"id":"a","startedAtMs":1,"endedAtMs":2,"distanceM":0.0,"points":[],"version":1}"""
        val run = GebitesJson.decodeFromString(RecordedRun.serializer(), json)
        assertFalse(run.imported)
        assertNull(run.source)
        assertFalse(run.toUpload().imported)
        val encoded = GebitesJson.encodeToString(RecordedRun.serializer(), run)
        assertFalse("imported" in encoded, encoded)
    }
}
