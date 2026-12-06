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
    fun pathLengthSkipsThePause() {
        val points = listOf(TrackPoint(50.0, 8.0, 0), TrackPoint(50.001, 8.0, 1), TrackPoint(51.0, 8.0, 2))
        assertEquals(haversineM(points[0], points[1]), pathLengthM(points, listOf(2)), 1e-9)
    }
}
