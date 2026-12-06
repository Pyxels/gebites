package de.gebites.core.imports

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.toUpload
import de.gebites.core.pathLengthM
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
    private val day = Imports.MAX_AGE_MS
    private val min = 60_000L

    private fun points(
        endedAtMs: Long,
        n: Int = 3,
    ) = (0 until n).map { TrackPoint(50.0 + it * 0.001, 8.0, endedAtMs - (n - 1 - it) * 1_000L) }

    @Test
    fun freshness() {
        assertTrue(Imports.isFresh(now - day + 1, now))
        assertFalse(Imports.isFresh(now - day, now))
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
        assertEquals(pathLengthM(seg1 + seg2), ok.distanceM)
        assertTrue(ok.imported)
        assertEquals("gpx", ok.source)
        assertTrue(ok.toUpload().imported)

        assertEquals(
            ImportOutcome.Stale(now - day),
            Imports.buildRun("id", listOf(points(now - day)), Imports.SOURCE_GPX, now),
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
        val wrap = listOf(TrackPoint(50.0, 8.0, Long.MIN_VALUE + 1), TrackPoint(50.0, 8.001, Long.MIN_VALUE + 2))
        assertIs<ImportOutcome.Stale>(Imports.buildRun("id", listOf(wrap), Imports.SOURCE_GPX, now))
        val long = listOf(TrackPoint(50.0, 8.0, now - 8 * day), TrackPoint(50.0, 8.001, now))
        assertEquals(ImportOutcome.TooLong, Imports.buildRun("id", listOf(long), Imports.SOURCE_GPX, now))
        val far = listOf(TrackPoint(50.0, 8.0, now), TrackPoint(51.5, 8.0, now))
        assertEquals(ImportOutcome.OutOfRange, Imports.buildRun("id", listOf(far), Imports.SOURCE_GPX, now))
        val polar = listOf(TrackPoint(86.0, 8.0, now), TrackPoint(86.0, 8.001, now))
        assertEquals(ImportOutcome.OutOfRange, Imports.buildRun("id", listOf(polar), Imports.SOURCE_GPX, now))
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
