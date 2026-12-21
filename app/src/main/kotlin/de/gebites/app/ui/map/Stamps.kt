package de.gebites.app.ui.map

import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.territory.FreshLand
import de.gebites.core.territory.MAX_STAMPS
import de.gebites.core.territory.STAMP_STAGGER_MS
import org.locationtech.jts.simplify.TopologyPreservingSimplifier
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/*
 * The claim stamp (Look > Motion): land the map has not shown yet comes down onto its place, from slightly larger and
 * faint to its size, and its white border pulses once. The timing is the web app's (web/src/stamp.ts).
 */

/** The land comes down for this long, then its border pulses for [STAMP_SETTLE_MS]. */
const val STAMP_DROP_MS = 260L
const val STAMP_SETTLE_MS = 160L
const val STAMP_MS = STAMP_DROP_MS + STAMP_SETTLE_MS

/** How much larger the land starts. */
const val STAMP_SCALE = 1.18

/** The land's own fill opacity and white border (board style). */
private const val LAND_FILL = 0.88
private const val CASING_WIDTH = 6.0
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
    // Down: the overlay gives way to the land under it as the border pulses
    val q = (t - STAMP_DROP_MS).toDouble() / STAMP_SETTLE_MS
    return StampLook(1.0, LAND_FILL * (1 - q), 1 - q * q, CASING_WIDTH + PULSE_WIDTH * sin(PI * q))
}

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

/**
 * One claim's land to stamp in, in its holders' look: [coords] (rings of lon/lat) scaled around the middle of its box
 * ([west], [south], [east], [north]); [pattern] the stripes of co-owners.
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
)

/**
 * [land] in the look of [group] (the map's own: its stripes for co-owners), simplified to [tolerance] degrees (detail
 * finer than a pixel does not show, and the stamp rebuilds its shape every frame).
 */
fun stampShapeOf(
    land: FreshLand,
    group: OwnerGroupUi,
    tolerance: Double = 0.0,
): StampShape {
    val env = land.land.envelopeInternal
    val color = group.members.first().color
    val shape =
        if (tolerance > 0) Geo.polygonal(TopologyPreservingSimplifier.simplify(land.land, tolerance)) else land.land
    return StampShape(
        coords = GeoCodec.toCoords(shape),
        west = env.minX,
        south = env.minY,
        east = env.maxX,
        north = env.maxY,
        pastel = argbToHex(color.pastel),
        base = argbToHex(color.base),
        pattern = if (group.isSolo) null else stripeImage(group),
    )
}

/** What of [lands] (oldest first) stamps in the view [west]..[north]: the newest [MAX_STAMPS] in it. */
fun stampsInView(
    lands: List<FreshLand>,
    west: Double,
    south: Double,
    east: Double,
    north: Double,
): List<FreshLand> =
    lands
        .filter {
            val e = it.land.envelopeInternal
            e.minX <= east && west <= e.maxX && e.minY <= north && south <= e.maxY
        }.takeLast(MAX_STAMPS)

/** The stamp layer's features [elapsed] ms into a batch of [shapes] (oldest first, each [STAMP_STAGGER_MS] later). */
fun stampFeatures(
    shapes: List<StampShape>,
    elapsed: Long,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        shapes.mapIndexedNotNull { i, shape ->
            val look = stampFrame(elapsed - i * STAMP_STAGGER_MS) ?: return@mapIndexedNotNull null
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
