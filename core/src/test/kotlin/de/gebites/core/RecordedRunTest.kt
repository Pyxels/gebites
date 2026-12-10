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
    fun importsSavedWithoutPausesGetThemFromTheirSegments() {
        val points = listOf(1_000L, 2_000, 30_000, 61_000).map { TrackPoint(50.0, 8.0, it) }
        val old = run.copy(points = points, version = RecordedRun.VERSION, segmentStarts = listOf(2), imported = true)
        assertEquals(0, old.pausedMs)
        val fixed = old.withImportPauses()
        assertEquals(old.copy(pausedMs = 28_000), fixed)
        assertEquals(32_000, fixed.movingMs)
        // Worked out once: an import that has its paused time keeps it, as does one without a pause
        assertEquals(fixed, fixed.withImportPauses())
        assertEquals(5_000, old.copy(pausedMs = 5_000).withImportPauses().pausedMs)
        val oneSegment = old.copy(segmentStarts = emptyList())
        assertEquals(oneSegment, oneSegment.withImportPauses())
        // A recorded run's paused time is its recorder's, whatever its segments say
        val recorded = old.copy(imported = false)
        assertEquals(recorded, recorded.withImportPauses())
        assertEquals(20_000, recorded.copy(pausedMs = 20_000).withImportPauses().pausedMs)
    }

    @Test
    fun pathLengthSkipsThePause() {
        val points = listOf(TrackPoint(50.0, 8.0, 0), TrackPoint(50.001, 8.0, 1), TrackPoint(51.0, 8.0, 2))
        assertEquals(haversineM(points[0], points[1]), pathLengthM(points, listOf(2)), 1e-9)
    }
}
