package de.gebites.app.ui.map

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.AgedLand
import de.gebites.core.territory.LandPiece
import de.gebites.core.territory.agedLandOf
import de.gebites.core.territory.agedSinceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.linearref.LengthIndexedLine
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier
import org.locationtech.jts.simplify.TopologyPreservingSimplifier
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import kotlin.math.pow
import kotlin.math.roundToInt
import org.maplibre.geojson.LineString as GeoLine

/*
 * Aging (Look > Motion): land that reached its next aging step (rule 30) since the map last showed it fades to its
 * lighter fill, and the border between it and fresher land of the same owners draws in. The old look goes into the
 * `aged` source of the board style: its fill under the land's borders (aged-fill, aged-stripes, aged-aging), and a line
 * in the old look over the new border (aged-cover) that gives way from its start to its end. The timing is the web
 * app's (web/src/aging.ts).
 */

/** How long the land fades and its border draws in. */
const val AGING_MS = 400L

/** The land's own fill opacity (board style). */
private const val LAND_FILL = 0.88

/** The line in the old look over the new border: wider than the border's white line (6) and colored edge. */
private const val COVER_WIDTH = 8.0

/** [argb] mixed with [white] (0 to 1) of white, as "#RRGGBB": the old look of aged land in one color. */
internal fun lighten(
    argb: Long,
    white: Double,
): String {
    fun channel(shift: Int): Long {
        val c = (argb shr shift) and 0xFF
        return (c + (255 - c) * white).roundToInt().toLong().coerceIn(0, 255) shl shift
    }
    return argbToHex(channel(16) or channel(8) or channel(0))
}

/** How the fade looks some time after it started (see [agingFrame]). */
data class AgingLook(
    /** How much of the old look still shows over the land: 1 at the start, 0 at the end. */
    val old: Double,
    /** How much of the new border has drawn in, from its start: 0 at the start, 1 at the end. */
    val drawn: Double,
)

private fun easeOut(f: Double) = 1 - (1 - f).pow(3)

/** How the fade looks [t] ms after it started: null before it starts and once it is over. */
fun agingFrame(t: Long): AgingLook? {
    if (t < 0 || t >= AGING_MS) return null
    val e = easeOut(t.toDouble() / AGING_MS)
    return AgingLook(1 - e, e)
}

/** What the map does with its land's aging steps for the mark (Look > Motion), see [agingStep]. */
sealed interface AgingStep {
    /** Nothing new. */
    data object None : AgingStep

    /** Only move the mark to [atMs]: the land's steps before never fade. */
    data class Mark(
        val atMs: Long,
    ) : AgingStep

    /** Fade the land whose step differs between [sinceMs] and [atMs]; the mark then moves to [atMs]. */
    data class Fade(
        val sinceMs: Long,
        val atMs: Long,
    ) : AgingStep
}

/**
 * The step for the map's land aged as of [atMs] and the [seen] mark: with no mark yet (a new phone, a join, an app
 * that had only the mark of claims) the land only sets it; a later time fades what stepped down since.
 */
fun agingStep(
    seen: Long?,
    atMs: Long,
): AgingStep =
    when {
        seen == null -> AgingStep.Mark(atMs)
        atMs > seen -> AgingStep.Fade(seen, atMs)
        else -> AgingStep.None
    }

/**
 * Whether any of [pieces] is in another aging step (rule 30) at [atMs] than at the mark [sinceMs], read as
 * [agedLandOf] reads it ([agedSinceOf]). When none is, no land can fade, not even a strip aging with the piece it draws
 * with: a cheap look over the pieces before [agedLandOf].
 */
fun agingChanged(
    pieces: Collection<LandPiece>,
    sinceMs: Long,
    atMs: Long,
): Boolean {
    val since = agedSinceOf(sinceMs, atMs)
    if (atMs <= since) return false
    val sinceMinute = Math.floorDiv(since, MS_PER_MINUTE)
    val atMinute = Math.floorDiv(atMs, MS_PER_MINUTE)
    return pieces.any { Aging.step(sinceMinute - it.fromMinute) != Aging.step(atMinute - it.fromMinute) }
}

/** How much of the view's size [agingBounds] adds on each side: land just out of view as the map moves a little. */
private const val VIEW_PADDING = 0.25

/** The view [west]..[north] with [VIEW_PADDING] around it, as the bounds of [agedLandOf]. */
fun agingBounds(
    west: Double,
    south: Double,
    east: Double,
    north: Double,
): Envelope =
    Envelope(west, east, south, north).apply {
        expandBy((east - west) * VIEW_PADDING, (north - south) * VIEW_PADDING)
    }

/**
 * Land fading to its lighter fill, in its old look: [coords] (rings of lon/lat) in [pastel] or the stripes [pattern],
 * with [white] of white over it, and its new border [edge] (lines of lon/lat) covered in [cover].
 */
class AgingShape(
    val coords: MultiPolygonCoords,
    val edge: List<LineString>,
    val pastel: String,
    val pattern: String?,
    val white: Double,
    val cover: String,
)

/**
 * [land] in the old look of [group] (the map's own: its stripes for co-owners), simplified to [tolerance] degrees as
 * the stamp's shapes.
 */
fun agingShapeOf(
    land: AgedLand,
    group: OwnerGroupUi,
    tolerance: Double = 0.0,
): AgingShape {
    val color = group.members.first().color
    val shape =
        if (tolerance > 0) Geo.polygonal(TopologyPreservingSimplifier.simplify(land.land, tolerance)) else land.land
    val lines =
        (0 until land.edge.numGeometries)
            .map { land.edge.getGeometryN(it) as LineString }
            .map { if (tolerance > 0) DouglasPeuckerSimplifier.simplify(it, tolerance) as LineString else it }
            .filter { !it.isEmpty }
    val white = agingWhite(land.fromPercent)
    return AgingShape(
        coords = GeoCodec.toCoords(shape),
        edge = lines,
        pastel = argbToHex(color.pastel),
        pattern = if (group.isSolo) null else stripeImage(group),
        white = white,
        cover = lighten(color.pastel, white),
    )
}

/** What of [lands] fades in the view [west]..[north]: all of it there, at once. */
fun agingInView(
    lands: List<AgedLand>,
    west: Double,
    south: Double,
    east: Double,
    north: Double,
): List<AgedLand> =
    lands.filter {
        val e = it.land.envelopeInternal
        e.minX <= east && west <= e.maxX && e.minY <= north && south <= e.maxY
    }

/**
 * The `aged` source's features [elapsed] ms into the fade of [shapes] (all at once): their old look, fading out, and
 * the cover over each new border, giving way from its start. Null once it is over.
 */
fun agingFeatures(
    shapes: List<AgingShape>,
    elapsed: Long,
): FeatureCollection? {
    val look = agingFrame(elapsed) ?: return null
    val features = ArrayList<Feature>()
    for (shape in shapes) {
        val geometry =
            MultiPolygon.fromLngLats(
                shape.coords.map { polygon ->
                    polygon.map { ring -> ring.map { (lon, lat) -> Point.fromLngLat(lon, lat) } }
                },
            )
        features +=
            Feature.fromGeometry(geometry).apply {
                addStringProperty("pastel", shape.pastel)
                addNumberProperty("o", LAND_FILL * look.old)
                if (shape.white > 0) addNumberProperty("ao", shape.white * look.old)
                shape.pattern?.let { addStringProperty("pattern", it) }
            }
        for (line in shape.edge) {
            val rest = trimmed(line, look.drawn) ?: continue
            features +=
                Feature.fromGeometry(GeoLine.fromLngLats(rest.coordinates.map { Point.fromLngLat(it.x, it.y) })).apply {
                    addStringProperty("cover", shape.cover)
                    addNumberProperty("w", COVER_WIDTH)
                    addNumberProperty("lo", LAND_FILL)
                }
        }
    }
    return FeatureCollection.fromFeatures(features)
}

/** [line] without its first [drawn] share of its length; null when nothing is left. */
internal fun trimmed(
    line: LineString,
    drawn: Double,
): LineString? {
    val length = line.length
    if (length <= 0 || drawn >= 1) return null
    if (drawn <= 0) return line
    val rest = LengthIndexedLine(line).extractLine(length * drawn, length) as? LineString ?: return null
    return rest.takeIf { it.numPoints >= 2 && it.length > 0 }
}

/** The part of the [MotionGate] the aging fade is. */
const val AGING_PART = "aging"

/**
 * Fades the land of [render] whose aging step changed between the mark [agingSeen] (ms; null: never shown, which only
 * sets it) and [TerritoryRender.agedAtMs], while [stampable] (as [StampEffect]): all of it in view at once, into the
 * `aged` source. The map holds the land of [render] back ([gate]) until the first frame is drawn, so the old look shows
 * before the new one. The mark moves on at once ([onAgingMark]) to [TerritoryRender.agedAtMs], land out of view
 * counting as shown; only the land in and near the view is worked out. Land claimed after the mark stamps in instead.
 * A new render cuts a running fade short.
 */
@Composable
fun AgingEffect(
    map: MapLibreMap?,
    style: Style?,
    mapView: MapView,
    render: TerritoryRender,
    stampable: Boolean,
    agingSeen: Long?,
    onAgingMark: (Long) -> Unit,
    gate: MotionGate,
) {
    val currentAgingSeen by rememberUpdatedState(agingSeen)
    val currentOnAgingMark by rememberUpdatedState(onAgingMark)
    // The mark this map set last: the saved one follows it a moment later, and a new render meanwhile must not fade
    // the same land again
    var marked by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(style, map, render, stampable) {
        // Whatever comes of it, the land of this render then shows
        try {
            val s = style ?: return@LaunchedEffect
            val m = map ?: return@LaunchedEffect
            if (!stampable || !render.fromClaims) return@LaunchedEffect
            // No saved mark (a new phone, a join) wins over this map's: it was reset
            val seen = currentAgingSeen?.let { marked ?: it }
            val step = agingStep(seen, render.agedAtMs)
            if (step is AgingStep.Mark) {
                marked = step.atMs
                currentOnAgingMark(step.atMs)
            }
            if (step !is AgingStep.Fade) return@LaunchedEffect
            // Reduced motion: the land just shows as it is. Nothing stepped since the mark: nothing to work out
            val canFade =
                ValueAnimator.areAnimatorsEnabled() &&
                    agingChanged(render.territory.pieces, step.sinceMs, step.atMs)
            val aged =
                if (canFade) {
                    // Only the land in and near the view; the rest counts as shown all the same
                    val near = m.projection.visibleRegion.latLngBounds
                    val bounds =
                        agingBounds(near.longitudeWest, near.latitudeSouth, near.longitudeEast, near.latitudeNorth)
                    withContext(Dispatchers.Default) {
                        agedLandOf(render.territory, step.sinceMs, step.atMs, bounds)
                    }
                } else {
                    emptyList()
                }
            // The mark moves once the land to fade is known: a render meanwhile fades it instead
            marked = step.atMs
            currentOnAgingMark(step.atMs)
            if (aged.isEmpty()) return@LaunchedEffect
            val view = m.projection.visibleRegion.latLngBounds
            // Half a pixel, as the stamp
            val tolerance = (view.latitudeNorth - view.latitudeSouth) / mapView.height.coerceAtLeast(1) / 2
            val groups = render.owners.associateBy { it.key }
            val shapes =
                withContext(Dispatchers.Default) {
                    agingInView(aged, view.longitudeWest, view.latitudeSouth, view.longitudeEast, view.latitudeNorth)
                        .mapNotNull { land -> groups[land.owners.key]?.let { agingShapeOf(land, it, tolerance) } }
                }
            if (shapes.isEmpty() || !s.live) return@LaunchedEffect
            val source = s.getSourceAs<GeoJsonSource>("aged") ?: return@LaunchedEffect
            try {
                // The old look first: the map shows the new land only once it is drawn
                source.setGeoJson(agingFeatures(shapes, 0) ?: return@LaunchedEffect)
                gate.ready(AGING_PART, render.version)
                val start = withFrameMillis { it }
                while (true) {
                    val elapsed = withFrameMillis { it } - start
                    source.setGeoJson(agingFeatures(shapes, elapsed) ?: break)
                }
            } finally {
                // Not on a destroyed map's style (leaving the map mid-fade)
                if (s.live) source.setGeoJson(EMPTY_COLLECTION)
            }
        } finally {
            gate.ready(AGING_PART, render.version)
        }
    }
}
