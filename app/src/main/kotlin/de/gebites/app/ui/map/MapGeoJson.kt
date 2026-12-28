package de.gebites.app.ui.map

import de.gebites.app.run.DisplayLine
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerColor
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.MapLand
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import de.gebites.core.territory.agingStepsOf
import de.gebites.core.territory.mapLandsOf
import org.locationtech.jts.geom.Geometry
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import kotlin.math.roundToInt
import org.locationtech.jts.geom.LineString as JtsLineString
import org.locationtech.jts.geom.MultiPolygon as JtsMultiPolygon

private fun TrackPoint.toPoint(): Point = Point.fromLngLat(lon, lat)

private fun List<TrackPoint>.toLineFeature(): Feature? =
    if (size < 2) null else Feature.fromGeometry(LineString.fromLngLats(map { it.toPoint() }))

/** One line per segment: the way between a pause and the resume is not drawn. */
private fun List<TrackPoint>.toLineFeatures(segmentStarts: List<Int>): List<Feature> {
    val bounds = listOf(0) + segmentStarts.filter { it in 1 until size } + size
    return bounds.zipWithNext().mapNotNull { (from, to) -> subList(from, to).toLineFeature() }
}

/** The live (or summary) track, one line per segment; empty below 2 points. */
fun trackFeatures(
    points: List<TrackPoint>,
    segmentStarts: List<Int> = emptyList(),
): FeatureCollection = FeatureCollection.fromFeatures(points.toLineFeatures(segmentStarts))

/** The own position: the last fix, if any. */
fun meFeatures(points: List<TrackPoint>): FeatureCollection =
    FeatureCollection.fromFeatures(listOfNotNull(points.lastOrNull()?.let { Feature.fromGeometry(it.toPoint()) }))

/**
 * The [lines] of the saved runs, one feature per run with the run's id as `id` and one line per segment (the way
 * between a pause and the resume is not drawn). A run without a line to draw has no feature.
 */
fun runsFeatures(lines: List<DisplayLine>): FeatureCollection =
    FeatureCollection.fromFeatures(
        lines.filter { it.segments.isNotEmpty() }.map { line ->
            Feature
                .fromGeometry(MultiLineString.fromLngLats(line.segments.map { s -> s.map { it.toPoint() } }))
                .apply { addStringProperty("id", line.runId) }
        },
    )

private fun JtsMultiPolygon.toGeoJson(): MultiPolygon =
    MultiPolygon.fromLngLats(
        GeoCodec.toCoords(this).map { polygon ->
            polygon.map { ring -> ring.map { (lon, lat) -> Point.fromLngLat(lon, lat) } }
        },
    )

/** The union of the loops closed so far in the recording run, one feature (none when empty). */
fun liveLoopsFeatures(union: JtsMultiPolygon): FeatureCollection =
    FeatureCollection.fromFeatures(
        if (union.isEmpty) emptyList() else listOf(Feature.fromGeometry(union.toGeoJson())),
    )

/** The land of runs not yet synced (a preview: it claims once the server took the run), one feature each. */
fun pendingFeatures(claims: List<JtsMultiPolygon>): FeatureCollection =
    FeatureCollection.fromFeatures(claims.filterNot { it.isEmpty }.map { Feature.fromGeometry(it.toGeoJson()) })

/**
 * The land of a territory as the map draws it at a time ([mapLandsOf]), kept for the last territory and aging steps
 * asked for: a redraw for new names or colours, or at a time when no piece stepped down, unions nothing again.
 */
class MapLandsMemo {
    private var territory: Territory? = null
    private var steps: List<Int>? = null
    private var lands: List<MapLand> = emptyList()

    @Synchronized
    fun of(
        territory: Territory,
        atMs: Long,
    ): List<MapLand> {
        val steps = agingStepsOf(territory, atMs)
        if (territory !== this.territory || steps != this.steps) {
            lands = mapLandsOf(territory, atMs)
            this.territory = territory
            this.steps = steps
        }
        return lands
    }
}

/**
 * One feature per piece of [lands] ([mapLandsOf]: the land of one owner set in one aging step), with its [OwnerSet.key] as `key` (a player view keeps its player's land bright by it), the (first) owner's
 * colours as `pastel` and `base`; the pastel is mixed with more white at each step of what the land earns
 * ([agingWhite]). Co-owned land also gets its stripe image as `pattern` (the style draws it striped instead of plain).
 * `gained` is the seq of the piece's newest claim: where two lands meet, the newer
 * one's coloured edge is drawn on top.
 */
fun territoryFeatures(
    lands: List<MapLand>,
    group: (OwnerSet) -> OwnerGroupUi,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        lands.map { piece ->
            val g = group(piece.owners)
            val color = g.members.first().color
            Feature.fromGeometry(piece.land.toGeoJson()).apply {
                addStringProperty("key", piece.owners.key)
                addStringProperty("pastel", agedPastel(color, piece.agingPercent))
                addStringProperty("base", argbToHex(color.base))
                addNumberProperty("gained", piece.lastGainSeq)
                if (!g.isSolo) addStringProperty("pattern", stripeImage(g, piece.agingPercent))
            }
        },
    )

/**
 * The badge image name of an owner group: its key and its look (names, colours). A new look gets a new name, so the
 * map never keeps drawing an image it has cached under the old name (seen: "?" badges after the names arrived).
 */
fun badgeImage(group: OwnerGroupUi): String = "badge-${group.key}-${lookOf(group)}"

/**
 * The stripe pattern image name of a co-owner group, by key and look as [badgeImage], and by the aging step of land
 * earning [agingPercent] (its stripes are lighter).
 */
fun stripeImage(
    group: OwnerGroupUi,
    agingPercent: Int = 100,
): String = "stripes-${group.key}-${lookOf(group)}-${(agingWhite(agingPercent) * 100).roundToInt()}"

private fun lookOf(group: OwnerGroupUi): String = Integer.toHexString(group.members.hashCode())

/** The sort key steps: my largest pieces, then my other land, then everybody else's (each by area within). */
private const val BADGE_SORT_STEP = 1e9

/**
 * One point per badge, with its image as `icon`, its owner set's key as `key` (a tap on a solo owner's badge opens
 * their player view) and its land's area as `area`. The map hides badges that collide,
 * placing them by `sort`: the `keep` ones first, then my other badges ([meId] among the owners), then the others,
 * each by area, largest first. `keep` marks the badge of my largest land of each owner set: the style shows it at
 * every zoom, where the others need more area the further out; collision still applies to it, so it can still give
 * way to another `keep` badge.
 */
fun badgeFeatures(
    territory: Territory,
    group: (OwnerSet) -> OwnerGroupUi,
    meId: String? = null,
): FeatureCollection {
    val points = territory.badgePoints()
    val largest = points.groupBy { it.owners }.mapValues { (_, bs) -> bs.maxOf { it.areaM2 } }
    return FeatureCollection.fromFeatures(
        points.map { b ->
            val mine = meId != null && meId in b.owners
            Feature.fromGeometry(Point.fromLngLat(b.lon, b.lat)).apply {
                addStringProperty("icon", badgeImage(group(b.owners)))
                addStringProperty("key", b.owners.key)
                addNumberProperty("area", b.areaM2)
                val keep = mine && b.areaM2 == largest[b.owners]
                val step =
                    when {
                        keep -> -BADGE_SORT_STEP
                        mine -> 0.0
                        else -> BADGE_SORT_STEP
                    }
                addNumberProperty("sort", step - b.areaM2)
                if (keep) addBooleanProperty("keep", true)
            }
        },
    )
}

/**
 * The land of the run a detail shows, one feature (none when empty) with the owner's colours as `pastel` and `base`;
 * a [preview] (not uploaded yet) also gets `preview`, so the style draws its outline dashed.
 */
fun focusFeatures(
    land: JtsMultiPolygon,
    color: PlayerColor,
    preview: Boolean,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        if (land.isEmpty) {
            emptyList()
        } else {
            listOf(
                Feature.fromGeometry(land.toGeoJson()).apply {
                    addStringProperty("pastel", argbToHex(color.pastel))
                    addStringProperty("base", argbToHex(color.base))
                    if (preview) addBooleanProperty("preview", true)
                },
            )
        },
    )

/** How close to a land border (in degrees, about 1 m) a piece of the lost outline counts as on it. */
private const val ON_BORDER_DEG = 1e-5

/**
 * The outline of the land I lost ([lost]) without the pieces on a border of [territory]'s land: those are drawn as
 * that land's edge already (where the taker's claim ends, or where my land goes on). What is left runs through the
 * taker's land: where my land used to end.
 */
fun lostOutline(
    lost: JtsMultiPolygon,
    territory: Territory,
): Geometry {
    val outline = lost.boundary
    if (lost.isEmpty) return outline
    val envelope = lost.envelopeInternal
    val borders =
        territory.byOwner.values
            .filter { it.envelopeInternal.intersects(envelope) }
            .map { it.boundary }
    if (borders.isEmpty()) return outline
    // One segment per quadrant: the band only has to cover the borders, its ends do not matter
    return outline.difference(Geo.FACTORY.buildGeometry(borders).buffer(ON_BORDER_DEG, 1))
}

/** The lines of [outline] (see [lostOutline]) in [color] as `base`, one feature per line. */
fun lostFeatures(
    outline: Geometry,
    color: PlayerColor,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        (0 until outline.numGeometries)
            .mapNotNull { outline.getGeometryN(it) as? JtsLineString }
            .filter { it.numPoints >= 2 }
            .map { line ->
                Feature
                    .fromGeometry(LineString.fromLngLats(line.coordinates.map { Point.fromLngLat(it.x, it.y) }))
                    .apply { addStringProperty("base", argbToHex(color.base)) }
            },
    )

/** An outline of [land] in [color] as `base`, one feature (none when empty): lost land, the land tapped. */
fun outlineFeatures(
    land: JtsMultiPolygon,
    color: PlayerColor,
): FeatureCollection = outlineFeatures(listOf(land to color))

/** An outline of each of [lands] in its colour as `base`, one feature each (none for an empty one). */
fun outlineFeatures(lands: List<Pair<JtsMultiPolygon, PlayerColor>>): FeatureCollection =
    FeatureCollection.fromFeatures(
        lands.filterNot { (land, _) -> land.isEmpty }.map { (land, color) ->
            Feature.fromGeometry(land.toGeoJson()).apply { addStringProperty("base", argbToHex(color.base)) }
        },
    )
