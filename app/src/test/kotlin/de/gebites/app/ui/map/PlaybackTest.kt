package de.gebites.app.ui.map

import de.gebites.core.TrackPoint
import de.gebites.core.geo.GeoCodec
import de.gebites.core.story.PLAYBACK_MS
import org.maplibre.geojson.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Run playback (Look > Motion), timed as on the web (web/src/playback.test.ts). */
class PlaybackTest {
    private fun p(
        lon: Double,
        lat: Double = 50.0,
    ) = TrackPoint(lat, lon, 0)

    // Two parts of the same length with a pause far away between them: 0..2, then 10..12 (degrees east)
    private val track = listOf(p(8.0), p(8.001), p(8.002), p(8.010), p(8.011), p(8.012))
    private val parts = playbackPath(track, listOf(3), emptyList())

    @Test
    fun theDotRunsAtAnEvenSpeedAndJumpsThePause() {
        assertEquals(8.0, assertNotNull(dotAt(parts, 0)).lon, 1e-9)
        // A quarter of the way: half of the first part
        assertEquals(8.001, assertNotNull(dotAt(parts, PLAYBACK_MS / 4)).lon, 1e-6)
        // Just past half: the second part already
        assertTrue(assertNotNull(dotAt(parts, PLAYBACK_MS / 2 + 10)).lon > 8.010)
        assertEquals(8.012, assertNotNull(dotAt(parts, PLAYBACK_MS)).lon, 1e-9)
        assertEquals(8.012, assertNotNull(dotAt(parts, PLAYBACK_MS * 3)).lon, 1e-9)
        assertNull(dotAt(playbackPath(emptyList(), emptyList(), emptyList()), 0))
    }

    @Test
    fun aLoopStampsInWhenTheDotClosesIt() {
        assertEquals(0L, loopStartMs(parts, 0))
        assertEquals(PLAYBACK_MS / 2, loopStartMs(parts, 2))
        assertEquals(PLAYBACK_MS / 2, loopStartMs(parts, 3))
        assertEquals(PLAYBACK_MS, loopStartMs(parts, 5))
        // The line back's loops, and what no loop of the track closed: at the end
        val closed = playbackPath(track.take(3), emptyList(), listOf(p(8.002), p(8.0)))
        assertEquals(PLAYBACK_MS / 2, loopStartMs(closed, 2))
        assertEquals(PLAYBACK_MS, loopStartMs(closed, 3))
        // Along the line back after the track
        assertEquals(8.001, assertNotNull(dotAt(closed, PLAYBACK_MS * 3 / 4)).lon, 1e-6)
    }

    @Test
    fun theLastStampEndsThePlayback() {
        assertEquals(PLAYBACK_MS, playbackMs(emptyList()))
        assertEquals(PLAYBACK_MS + STAMP_MS, playbackMs(listOf(0, PLAYBACK_MS)))
        assertEquals(0, loopsDown(listOf(0, 1000), STAMP_DROP_MS - 1))
        assertEquals(1, loopsDown(listOf(0, 1000), STAMP_DROP_MS))
        assertEquals(2, loopsDown(listOf(0, 1000), 1000 + STAMP_DROP_MS))
    }

    @Test
    fun theDotAndTheStartMarker() {
        val features = playbackFeatures(parts, PLAYBACK_MS, "#123456").features().orEmpty()
        assertEquals(listOf("start", "dot"), features.map { it.getStringProperty("kind") })
        assertTrue(features.all { it.getStringProperty("base") == "#123456" })
        assertEquals(8.0, (features[0].geometry() as Point).longitude(), 1e-9)
        assertEquals(8.012, (features[1].geometry() as Point).longitude(), 1e-9)
    }

    @Test
    fun eachLoopStampsInAsAWhole() {
        val ring = listOf(listOf(8.0, 50.0), listOf(8.001, 50.0), listOf(8.001, 50.001), listOf(8.0, 50.0))
        val shape =
            StampShape(
                GeoCodec.toCoords(GeoCodec.fromCoords(listOf(listOf(ring)))),
                8.0,
                50.0,
                8.001,
                50.001,
                "#a",
                "#b",
            )
        val shapes = listOf(listOf(shape, shape), listOf(shape))
        val starts = listOf(0L, 100L)
        assertEquals(2, playbackStampFeatures(shapes, starts, 10).features()?.size)
        assertEquals(3, playbackStampFeatures(shapes, starts, 110).features()?.size)
        assertEquals(1, playbackStampFeatures(shapes, starts, STAMP_MS).features()?.size)
        assertEquals(0, playbackStampFeatures(shapes, starts, 100 + STAMP_MS).features()?.size)
    }
}
