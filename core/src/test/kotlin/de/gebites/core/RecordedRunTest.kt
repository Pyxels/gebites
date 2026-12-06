package de.gebites.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
}
