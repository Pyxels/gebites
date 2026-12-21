package de.gebites.app.ui.map

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerPalette
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import de.gebites.core.haversineM
import de.gebites.core.story.PLAYBACK_MS
import de.gebites.core.story.PlaybackLand
import de.gebites.core.story.playbackLandsOf
import de.gebites.core.territory.FreshLand
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.math.pow

/*
 * Run playback (Look > Motion): a run's detail plays the run once its camera framed it with its track: a dot in the
 * runner's colour with a white ring moves along the track in [PLAYBACK_MS] at an even speed, jumping the gaps between
 * its parts, then along the line back of a run closed by hand. Each loop's land stamps in as the dot closes it, in the
 * runner's look, as the detail shows the run's land, and the run's outline grows loop by loop. At the end the
 * dot stays as the end marker beside a small start marker. The dot and the start marker go into the `playback` source
 * of the board style (features with `kind` "start" or "dot" and the colour `base`), the land into the `stamp` source
 * (nothing else stamps in a run's detail), the outline into `focus`. The timing is the web app's (web/src/playback.ts).
 */

/**
 * The line the dot runs along: [points] (the track, then the line back) with the distance along it to each
 * ([distances], metres; a jump between parts adds nothing), the first [trackSize] of them the track's.
 */
class PlaybackPath(
    val points: List<TrackPoint>,
    val distances: DoubleArray,
    val trackSize: Int,
) {
    val lengthM: Double get() = distances.lastOrNull() ?: 0.0
}

/** The path of a track of [points] split at [segmentStarts], then along [closeLine] (empty: not closed by hand). */
fun playbackPath(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    closeLine: List<TrackPoint>,
): PlaybackPath {
    val all = points + closeLine
    val starts = segmentStarts.toHashSet()
    val d = DoubleArray(all.size)
    for (k in 1 until all.size) {
        val jump = k < points.size && k in starts
        d[k] = d[k - 1] + if (jump) 0.0 else haversineM(all[k - 1], all[k])
    }
    return PlaybackPath(all, d, points.size)
}

/** Where the dot is [elapsedMs] into the playback (at the end from [PLAYBACK_MS] on); null for an empty path. */
fun dotAt(
    path: PlaybackPath,
    elapsedMs: Long,
): TrackPoint? {
    val pts = path.points
    if (pts.isEmpty()) return null
    val f = (elapsedMs.toDouble() / PLAYBACK_MS).coerceIn(0.0, 1.0)
    if (f >= 1.0 || path.lengthM <= 0.0) return if (f >= 1.0) pts.last() else pts.first()
    val target = path.lengthM * f
    // The last point at or before the target; after a jump the dot is at the next part's start
    var lo = 0
    var hi = pts.lastIndex
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (path.distances[mid] <= target) lo = mid else hi = mid - 1
    }
    if (lo == pts.lastIndex) return pts.last()
    val a = pts[lo]
    val b = pts[lo + 1]
    val span = path.distances[lo + 1] - path.distances[lo]
    if (span <= 0.0) return b
    val q = (target - path.distances[lo]) / span
    return TrackPoint(a.lat + (b.lat - a.lat) * q, a.lon + (b.lon - a.lon) * q, a.tMs)
}

/**
 * When the dot reaches track point [index] (see [PlaybackLand.index]): at the end for the line back's loops (an index
 * from the track's size on).
 */
fun loopStartMs(
    path: PlaybackPath,
    index: Int,
): Long {
    if (index >= path.trackSize) return PLAYBACK_MS
    if (path.lengthM <= 0.0) return 0
    return (PLAYBACK_MS * path.distances[index.coerceAtLeast(0)] / path.lengthM).toLong()
}

/** The `playback` source's features [elapsedMs] into the playback: the start marker and the dot, in [base]. */
fun playbackFeatures(
    path: PlaybackPath,
    elapsedMs: Long,
    base: String,
): FeatureCollection {
    val start = path.points.firstOrNull() ?: return FeatureCollection.fromFeatures(emptyList())
    val dot = dotAt(path, elapsedMs) ?: start
    return FeatureCollection.fromFeatures(
        listOf("start" to start, "dot" to dot).map { (kind, p) ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addStringProperty("kind", kind)
                addStringProperty("base", base)
            }
        },
    )
}

/** How long a playback of loops that start at [starts] takes: the dot's run, or the last stamp's end. */
fun playbackMs(starts: List<Long>): Long = maxOf(PLAYBACK_MS, (starts.maxOrNull() ?: 0) + STAMP_MS)

/** How many loops of those that start at [starts] (in order) are down [elapsedMs] in: the outline holds their land. */
fun loopsDown(
    starts: List<Long>,
    elapsedMs: Long,
): Int = starts.count { elapsedMs >= it + STAMP_DROP_MS }

/** The `stamp` source's features [elapsedMs] in: each loop's [shapes] stamping in together from its start ([starts]). */
fun playbackStampFeatures(
    shapes: List<List<StampShape>>,
    starts: List<Long>,
    elapsedMs: Long,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        shapes.flatMapIndexed { k, loop ->
            loop.flatMap { stampFeatures(listOf(it), elapsedMs - starts[k]).features().orEmpty() }
        },
    )

/** The owners the loops' land stamps in with: the runner's look, as the detail shows the run's land. */
private val RUNNER = OwnerSet.solo("runner")

/** The runner's look, for the land of each loop. */
private fun runnerGroup(colorIndex: Int) =
    OwnerGroupUi(RUNNER.key, listOf(OwnerUi(RUNNER.key, null, colorIndex, false)))

/**
 * Plays run [runId] while [playing] (a run's detail, not recording) once [framedRun] is that run (the detail's camera
 * framed it with its track; null until then), and again each time [playbackKey] changes (Replay run): the dot along
 * [points] (jumping the gaps at [segmentStarts], then along the [closeLine] of a run closed by hand, empty otherwise)
 * in the colours of [colorIndex]; the loops of [runLand] (empty: nothing stamps, as for a preview) stamp in, in the
 * runner's look as the detail shows the run's land (who holds it now does not matter), and the outline of [runLand]
 * grows loop by loop. With animations off only the start and end markers show. Leaving the detail (or another run)
 * clears it. The outline that stays, at the end and when
 * the playback stops while the detail stays (a replay, a run starts recording), is [runLand] as it is then: land the
 * run gains mid-play (closing the loop) is not drawn over with the outline of the land it had.
 */
@Composable
fun PlaybackEffect(
    map: MapLibreMap?,
    style: Style?,
    playing: Boolean,
    playbackKey: Int,
    framedRun: String?,
    runId: String?,
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    closeLine: List<TrackPoint>,
    colorIndex: Int,
    runLand: MultiPolygon = Geo.EMPTY,
) {
    val currentPoints by rememberUpdatedState(points)
    val currentStarts by rememberUpdatedState(segmentStarts)
    val currentLine by rememberUpdatedState(closeLine)
    val currentLand by rememberUpdatedState(runLand)
    val currentRunId by rememberUpdatedState(runId)
    val currentColorIndex by rememberUpdatedState(colorIndex)
    LaunchedEffect(style, map, playing, framedRun, runId, playbackKey, colorIndex) {
        val s = style ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        val source = s.getSourceAs<GeoJsonSource>("playback") ?: return@LaunchedEffect
        val stamp = s.getSourceAs<GeoJsonSource>("stamp")
        val focus = s.getSourceAs<GeoJsonSource>("focus")
        val track = currentPoints
        if (!playing || runId == null || framedRun != runId || track.isEmpty()) {
            source.setGeoJson(EMPTY_COLLECTION)
            return@LaunchedEffect
        }
        val color = PlayerPalette[colorIndex.mod(PlayerPalette.size)]
        val base = argbToHex(color.base)
        val path = playbackPath(track, currentStarts, currentLine)
        // Whether this playback drew the outline: it then leaves the run's land outlined
        var outlined = false
        try {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                source.setGeoJson(playbackFeatures(path, PLAYBACK_MS, base))
                awaitCancellation()
            }
            val land = currentLand
            // Half a pixel at this zoom: finer detail does not show, and the shapes are rebuilt every frame
            val tolerance = 360.0 / (TILE_PX * 2.0.pow(m.cameraPosition.zoom)) / 2
            val runner = runnerGroup(colorIndex)
            val (loops, shapes, outlines) =
                withContext(Dispatchers.Default) {
                    // Who holds the land now does not matter here: no split by holder
                    val loops = playbackLandsOf(track, currentStarts, currentLine.isNotEmpty(), land)
                    // In the runner's look, as the detail shows the run's land, whoever holds it now
                    val shapes =
                        loops.map { loop ->
                            if (loop.land.isEmpty) {
                                emptyList()
                            } else {
                                listOf(stampShapeOf(FreshLand(-1, RUNNER, loop.land, 0.0, 100), runner, tolerance))
                            }
                        }
                    // The outline after each loop: the land of the loops so far
                    val outlines = loops.runningFold(Geo.EMPTY) { sofar, loop -> Geo.union(sofar, loop.land) }
                    Triple(loops, shapes, outlines)
                }
            val starts = loops.map { loopStartMs(path, it.index) }
            val total = playbackMs(starts)
            var down = -1
            val start = withFrameMillis { it }
            while (true) {
                val elapsed = withFrameMillis { it } - start
                if (elapsed >= total) break
                source.setGeoJson(playbackFeatures(path, elapsed, base))
                if (loops.isEmpty()) continue
                stamp?.setGeoJson(playbackStampFeatures(shapes, starts, elapsed))
                val n = loopsDown(starts, elapsed)
                // Once the run's land changed (the map outlined it anew) the outline grows no more
                if (n != down && currentLand === land) {
                    down = n
                    outlined = true
                    focus?.setGeoJson(focusFeatures(outlines[n], color, false))
                }
            }
            source.setGeoJson(playbackFeatures(path, PLAYBACK_MS, base))
            if (loops.isNotEmpty()) {
                stamp?.setGeoJson(EMPTY_COLLECTION)
                focus?.setGeoJson(focusFeatures(currentLand, color, false))
                outlined = false
            }
            awaitCancellation()
        } finally {
            if (!s.live) return@LaunchedEffect // a destroyed map's style is not touched
            // Leaving the detail or a replay: no dot, no markers, no stamp. A playback stopped mid-way while the detail
            // stays leaves the run's whole land outlined; another screen or run outlines its own (the map does)
            source.setGeoJson(EMPTY_COLLECTION)
            stamp?.setGeoJson(EMPTY_COLLECTION)
            if (outlined && currentRunId == runId) {
                val now = PlayerPalette[currentColorIndex.mod(PlayerPalette.size)]
                focus?.setGeoJson(focusFeatures(currentLand, now, false))
            }
        }
    }
}

/** A map tile's size in pixels at zoom 0 (the whole world). */
private const val TILE_PX = 512.0
