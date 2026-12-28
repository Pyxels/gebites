package de.gebites.app.ui.map

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerColor
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.territory.FreshLand
import de.gebites.core.territory.MAX_STAMPS
import de.gebites.core.territory.STAMP_STAGGER_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.locationtech.jts.simplify.TopologyPreservingSimplifier
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/*
 * The claim stamp and land changing hands (Look > Motion): land the map has not shown yet comes down onto its place,
 * from slightly larger and faint to its size, and its glow pulses once; land it took from others fades from
 * the look the map last showed to its own instead, its badge swapping halfway. The timing is the web app's
 * (web/src/stamp.ts).
 */

/** The land comes down for this long, then its glow pulses for [STAMP_SETTLE_MS]. */
const val STAMP_DROP_MS = 260L
const val STAMP_SETTLE_MS = 160L
const val STAMP_MS = STAMP_DROP_MS + STAMP_SETTLE_MS

/** Land changing hands fades from its old look to its new one for this long, its badges swapping halfway. */
const val CHANGE_MS = 400L

/** How much larger the land starts. */
const val STAMP_SCALE = 1.18

/** The land's own fill opacity and the width of its glow, which pulses (board style). */
private const val LAND_FILL = 0.88
private const val CASING_WIDTH = 10.0
private const val PULSE_WIDTH = 6.0

/** How one stamp looks some time after it started (see [stampFrame]). */
data class StampLook(
    val scale: Double,
    val fill: Double,
    val line: Double,
    val casing: Double,
)

private fun easeOut(f: Double) = 1 - (1 - f).pow(3)

/** How one stamp looks [t] ms after it started: null before it starts and once it is over. */
fun stampFrame(t: Long): StampLook? {
    if (t < 0 || t >= STAMP_MS) return null
    if (t < STAMP_DROP_MS) {
        val e = easeOut(t.toDouble() / STAMP_DROP_MS)
        return StampLook(STAMP_SCALE + (1 - STAMP_SCALE) * e, LAND_FILL * e, e, CASING_WIDTH)
    }
    // Down: the overlay gives way to the land under it as its glow pulses
    val q = (t - STAMP_DROP_MS).toDouble() / STAMP_SETTLE_MS
    return StampLook(1.0, LAND_FILL * (1 - q), 1 - q * q, CASING_WIDTH + PULSE_WIDTH * sin(PI * q))
}

/**
 * How land changing hands looks [t] ms after its change started: its old look over the new one at [fill], the old
 * owners' badges instead of the new ones while [oldBadges]. Before it starts (waiting its turn) the old look shows
 * whole; null once it is over.
 */
data class ChangeLook(
    val fill: Double,
    val oldBadges: Boolean,
)

fun changeFrame(t: Long): ChangeLook? =
    when {
        t >= CHANGE_MS -> null
        t < 0 -> ChangeLook(LAND_FILL, true)
        else -> ChangeLook(LAND_FILL * (1 - easeOut(t.toDouble() / CHANGE_MS)), t < CHANGE_MS / 2)
    }

/** The steps of what land earns (rule 30), each with its own look. */
val AGING_PERCENTS = listOf(100, 75, 50, 25, 10)

/** How much white is mixed into the pastel of land earning [percent] (rule 30), so each step is told apart. */
fun agingWhite(percent: Int): Double =
    when {
        percent >= 100 -> 0.0
        percent >= 75 -> 0.34
        percent >= 50 -> 0.56
        percent >= 25 -> 0.73
        else -> 0.86
    }

/** The fill of [color]'s land earning [percent]: its pastel, lighter at each step. */
fun agedPastel(
    color: PlayerColor,
    percent: Int,
): String = lighten(color.pastel, agingWhite(percent))

/** What the map does with its land for the mark (Look > Motion), see [stampStep]. */
sealed interface StampStep {
    /** Nothing new. */
    data object None : StampStep

    /** Only move the mark to [seq]: the world before never stamps. */
    data class Mark(
        val seq: Long,
    ) : StampStep

    /** Stamp the land of the claims after [since]; the mark then moves to [upTo]. */
    data class Stamp(
        val since: Long,
        val upTo: Long,
    ) : StampStep
}

/**
 * The step for the map's land up to claim [newest] (-1 with none) and the [seen] mark: with no mark yet (a new phone,
 * a join) or a log that went back (another server, the newest claim deleted) the land only sets the mark; claims after
 * the mark stamp in.
 */
fun stampStep(
    seen: Long?,
    newest: Long,
): StampStep =
    when {
        seen == null || newest < seen -> if (newest >= 0) StampStep.Mark(newest) else StampStep.None
        newest > seen -> StampStep.Stamp(seen, newest)
        else -> StampStep.None
    }

/** How long a batch of [count] stamps takes. */
fun stampsMs(count: Int): Long = if (count > 0) (count - 1) * STAMP_STAGGER_MS + STAMP_MS else 0

/** A badge of the old owners of land changing hands: image [icon] at [lon], [lat], in land of [areaM2]. */
class OldBadge(
    val lon: Double,
    val lat: Double,
    val areaM2: Double,
    val icon: String,
)

/**
 * The look land changing hands comes from, its old owners' as the map last showed it: [pastel] and [base], [pattern]
 * the stripes of co-owners, both as light as that land's aging step (rule 30), and their [badges] inside it.
 */
class FromLook(
    val pastel: String,
    val base: String,
    val pattern: String?,
    val badges: List<OldBadge>,
)

/**
 * One claim's land to stamp in, in its holders' look: [coords] (rings of lon/lat) scaled around the middle of its box
 * ([west], [south], [east], [north]); [pattern] the stripes of co-owners. With [from] it changes hands from that look
 * instead. [slot] is its claim's place in the batch: all land of one claim moves at once.
 */
class StampShape(
    val coords: MultiPolygonCoords,
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
    val pastel: String,
    val base: String,
    val pattern: String? = null,
    val slot: Int = 0,
    val from: FromLook? = null,
)

/**
 * [land] in the look of [group] (the map's own: its stripes for co-owners), simplified to [tolerance] degrees (detail
 * finer than a pixel does not show, and the stamp rebuilds its shape every frame), in batch [slot]. Land taken from
 * others ([FreshLand.from]) changes hands from the look of [fromGroup]; without it (its old owners not known) it stamps.
 */
fun stampShapeOf(
    land: FreshLand,
    group: OwnerGroupUi,
    tolerance: Double = 0.0,
    slot: Int = 0,
    fromGroup: OwnerGroupUi? = null,
): StampShape {
    val env = land.land.envelopeInternal
    val color = group.members.first().color
    val shape =
        if (tolerance > 0) Geo.polygonal(TopologyPreservingSimplifier.simplify(land.land, tolerance)) else land.land
    val from =
        fromGroup?.takeIf { land.from != null }?.let { g ->
            val c = g.members.first().color
            FromLook(
                pastel = agedPastel(c, land.fromAgingPercent),
                base = argbToHex(c.base),
                pattern = if (g.isSolo) null else stripeImage(g, land.fromAgingPercent),
                badges = land.fromBadges.map { OldBadge(it.lon, it.lat, it.areaM2, badgeImage(g)) },
            )
        }
    return StampShape(
        coords = GeoCodec.toCoords(shape),
        west = env.minX,
        south = env.minY,
        east = env.maxX,
        north = env.maxY,
        pastel = agedPastel(color, land.agingPercent),
        base = argbToHex(color.base),
        pattern = if (group.isSolo) null else stripeImage(group, land.agingPercent),
        slot = slot,
        from = from,
    )
}

/** What of [lands] (oldest first) moves in the view [west]..[north]: the land in it of its newest [MAX_STAMPS] claims. */
fun stampsInView(
    lands: List<FreshLand>,
    west: Double,
    south: Double,
    east: Double,
    north: Double,
): List<FreshLand> {
    val inView =
        lands.filter {
            val e = it.land.envelopeInternal
            e.minX <= east && west <= e.maxX && e.minY <= north && south <= e.maxY
        }
    val seqs =
        inView
            .map { it.seq }
            .distinct()
            .takeLast(MAX_STAMPS)
            .toHashSet()
    return inView.filter { it.seq in seqs }
}

/** The batch slot of each of [lands] (oldest first): one per claim, so a claim's parts move together. */
fun stampSlots(lands: List<FreshLand>): List<Int> {
    var slot = -1
    var last: Long? = null
    return lands.map {
        if (it.seq != last) {
            slot++
            last = it.seq
        }
        slot
    }
}

/** How many slots [shapes] take. */
fun slotCount(shapes: List<StampShape>): Int = (shapes.maxOfOrNull { it.slot } ?: -1) + 1

/**
 * The stamp layer's features [elapsed] ms into a batch of [shapes] (oldest first, each slot [STAMP_STAGGER_MS] later),
 * of the land that stamps in.
 */
fun stampFeatures(
    shapes: List<StampShape>,
    elapsed: Long,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        shapes.mapNotNull { shape ->
            if (shape.from != null) return@mapNotNull null
            val look = stampFrame(elapsed - shape.slot * STAMP_STAGGER_MS) ?: return@mapNotNull null
            val cx = (shape.west + shape.east) / 2
            val cy = (shape.south + shape.north) / 2
            val geometry =
                MultiPolygon.fromLngLats(
                    shape.coords.map { polygon ->
                        polygon.map { ring ->
                            ring.map { (lon, lat) ->
                                Point.fromLngLat(cx + (lon - cx) * look.scale, cy + (lat - cy) * look.scale)
                            }
                        }
                    },
                )
            Feature.fromGeometry(geometry).apply {
                addStringProperty("pastel", shape.pastel)
                addStringProperty("base", shape.base)
                addNumberProperty("o", look.fill)
                addNumberProperty("lo", look.line)
                addNumberProperty("w", look.casing)
                shape.pattern?.let { addStringProperty("pattern", it) }
            }
        },
    )

private fun geometryOf(shape: StampShape): MultiPolygon =
    MultiPolygon.fromLngLats(
        shape.coords.map { polygon -> polygon.map { ring -> ring.map { (lon, lat) -> Point.fromLngLat(lon, lat) } } },
    )

/**
 * The fade layers' features [elapsed] ms into a batch of [shapes]: the old look over the land changing hands, fading
 * out, and the old owners' badges until halfway.
 */
fun fadeFeatures(
    shapes: List<StampShape>,
    elapsed: Long,
): FeatureCollection {
    val features = ArrayList<Feature>()
    for (shape in shapes) {
        val from = shape.from ?: continue
        val look = changeFrame(elapsed - shape.slot * STAMP_STAGGER_MS) ?: continue
        features +=
            Feature.fromGeometry(geometryOf(shape)).apply {
                addStringProperty("pastel", from.pastel)
                addStringProperty("base", from.base)
                addNumberProperty("o", look.fill)
                from.pattern?.let { addStringProperty("pattern", it) }
            }
        if (!look.oldBadges) continue
        for (b in from.badges) {
            features +=
                Feature.fromGeometry(Point.fromLngLat(b.lon, b.lat)).apply {
                    addStringProperty("icon", b.icon)
                    addNumberProperty("area", b.areaM2)
                    addNumberProperty("o", 1.0)
                }
        }
    }
    return FeatureCollection.fromFeatures(features)
}

/** Which of [shapes] still show their old owners' badges [elapsed] ms into the batch: the map's own hide there. */
fun oldBadgesShown(
    shapes: List<StampShape>,
    elapsed: Long,
): Set<Int> =
    shapes.indices
        .filterTo(HashSet()) { i ->
            shapes[i].from != null && changeFrame(elapsed - shapes[i].slot * STAMP_STAGGER_MS)?.oldBadges == true
        }

/**
 * The badges layer's filter while the old owners' badges of [shapes] numbered [hidden] show: [original] and none
 * within that land (the new owners' badges there swap in halfway).
 */
fun badgesFilter(
    original: Expression?,
    shapes: List<StampShape>,
    hidden: Set<Int>,
): Expression {
    val base = original ?: Expression.literal(true)
    if (hidden.isEmpty()) return base
    val within =
        hidden.sorted().flatMap { i ->
            shapes[i].coords.map { polygon ->
                Expression.within(
                    Polygon.fromLngLats(polygon.map { ring -> ring.map { (lon, lat) -> Point.fromLngLat(lon, lat) } }),
                )
            }
        }
    return Expression.all(base, Expression.not(Expression.any(*within.toTypedArray())))
}

/** The owner groups of the render the map showed last, by key (see [StampEffect]). */
private class ShownGroups(
    var groups: Map<String, OwnerGroupUi> = emptyMap(),
)

/** The part of the [MotionGate] the stamp is. */
const val STAMP_PART = "stamp"

/**
 * Land not shown yet stamps in or changes hands (Look > Motion) while [stampable] (the map shows with nothing over it,
 * the app is on screen and the home camera is placed): the newest few claims of [render] in view, one after another,
 * the land they took from others fading from the look the map last showed (asked of [TerritoryRender.motion]) into
 * the `fade` source, the rest into the `stamp` source. The map holds the land of [render] back ([gate]) until the
 * first frame is drawn, so the old look shows before the new one. The mark moves on ([onStampMark]) once the server
 * answered or did not in time (that land just shows), not when cut off before; land out of view counts as shown; with no mark yet ([stampSeen] null: a new phone, a join) the land only sets it. New land
 * cuts a running batch short.
 */
@Composable
fun StampEffect(
    map: MapLibreMap?,
    style: Style?,
    mapView: MapView,
    render: TerritoryRender,
    stampable: Boolean,
    stampSeen: Long?,
    onStampMark: (Long) -> Unit,
    gate: MotionGate,
) {
    val currentStampSeen by rememberUpdatedState(stampSeen)
    val currentOnStampMark by rememberUpdatedState(onStampMark)
    // The mark this map set last: the saved one follows it a moment later, and a new render meanwhile must not stamp
    // the same land again
    var marked by remember { mutableStateOf<Long?>(null) }
    // The owner groups of the render before, taken when a render is shown, not when its motion starts (a render may
    // come before the last one's starts): land's old owners may hold nothing now, their look (and its images, which
    // the map keeps one render longer) is the one it showed
    val shownGroups = remember { ShownGroups() }
    val groups = remember(render) { render.owners.associateBy { it.key } }
    val known = remember(render) { shownGroups.groups + groups }
    SideEffect { shownGroups.groups = groups }
    // The badges filter of the style, which a change of hands narrows for a moment
    val styleBadges = remember(style) { style?.getLayerAs<SymbolLayer>("badges")?.filter }
    LaunchedEffect(style, map, render, stampable) {
        // Whatever comes of it, the land of this render then shows
        try {
            val s = style ?: return@LaunchedEffect
            val m = map ?: return@LaunchedEffect
            if (!stampable || !render.fromClaims) return@LaunchedEffect
            // No saved mark (a new phone, a join) wins over this map's: it was reset
            val seen = currentStampSeen?.let { marked ?: it }
            val step = stampStep(seen, render.lands.newestSeq)
            if (step is StampStep.Mark) {
                marked = step.seq
                currentOnStampMark(step.seq)
            }
            if (step !is StampStep.Stamp) return@LaunchedEffect
            val markSeen = {
                marked = step.upTo
                currentOnStampMark(step.upTo)
            }
            // Reduced motion: the land just shows as it is
            if (!ValueAnimator.areAnimatorsEnabled()) {
                markSeen()
                return@LaunchedEffect
            }
            val view = m.projection.visibleRegion.latLngBounds
            // Half a pixel: finer detail does not show, and the shapes are rebuilt every frame
            val tolerance = (view.latitudeNorth - view.latitudeSouth) / mapView.height.coerceAtLeast(1) / 2
            val shapes =
                withContext(Dispatchers.Default) {
                    // A claim newer than this render stamps in with the render that has it
                    val fresh = render.motion.fresh(step.since).filter { it.seq <= step.upTo }
                    val shown =
                        stampsInView(
                            fresh,
                            view.longitudeWest,
                            view.latitudeSouth,
                            view.longitudeEast,
                            view.latitudeNorth,
                        )
                    val slots = stampSlots(shown)
                    shown.mapIndexedNotNull { i, land ->
                        val group = groups[land.owners.key] ?: return@mapIndexedNotNull null
                        stampShapeOf(land, group, tolerance, slots[i], land.from?.let { known[it.key] })
                    }
                }
            // Only now: cut off while the server was asked, the land still stamps in next time
            markSeen()
            if (shapes.isEmpty() || !s.live) return@LaunchedEffect
            val stamp = s.getSourceAs<GeoJsonSource>("stamp") ?: return@LaunchedEffect
            val changes = shapes.any { it.from != null }
            val fade = s.getSourceAs<GeoJsonSource>("fade").takeIf { changes }
            val badges = s.getLayerAs<SymbolLayer>("badges").takeIf { changes }
            val total = stampsMs(slotCount(shapes))
            var hidden = emptySet<Int>()
            val draw = { elapsed: Long ->
                stamp.setGeoJson(stampFeatures(shapes, elapsed))
                fade?.setGeoJson(fadeFeatures(shapes, elapsed))
                val now = oldBadgesShown(shapes, elapsed)
                if (badges != null && now != hidden) {
                    badges.setFilter(badgesFilter(styleBadges, shapes, now))
                    hidden = now
                }
            }
            try {
                // The old look first: the map shows the new land only once it is drawn
                draw(0)
                gate.ready(STAMP_PART, render.version)
                val start = withFrameMillis { it }
                while (true) {
                    val elapsed = withFrameMillis { it } - start
                    if (elapsed >= total) break
                    draw(elapsed)
                }
            } finally {
                // Not on a destroyed map's style (leaving the map mid-batch)
                if (s.live) {
                    stamp.setGeoJson(EMPTY_COLLECTION)
                    fade?.setGeoJson(EMPTY_COLLECTION)
                    if (hidden.isNotEmpty()) badges?.setFilter(styleBadges ?: Expression.literal(true))
                }
            }
        } finally {
            gate.ready(STAMP_PART, render.version)
        }
    }
}
