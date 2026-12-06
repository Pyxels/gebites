package de.gebites.app.ui.map

import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerColor
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.GeoCodec
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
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

/** The lines of the saved runs, one per segment. */
fun runsFeatures(runs: List<RecordedRun>): FeatureCollection =
    FeatureCollection.fromFeatures(runs.flatMap { it.points.toLineFeatures(it.segmentStarts) })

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
 * One feature per owner set with the (first) owner's colours as `pastel` and `base`; co-owned land also gets its
 * stripe image as `pattern` (the style draws it striped instead of plain).
 */
fun territoryFeatures(
    territory: Territory,
    group: (OwnerSet) -> OwnerGroupUi,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        territory.byOwner.map { (owners, land) ->
            val g = group(owners)
            val color = g.members.first().color
            Feature.fromGeometry(land.toGeoJson()).apply {
                addStringProperty("pastel", argbToHex(color.pastel))
                addStringProperty("base", argbToHex(color.base))
                if (!g.isSolo) addStringProperty("pattern", stripeImage(g))
            }
        },
    )

/**
 * The badge image name of an owner group: its key and its look (names, colours). A new look gets a new name, so the
 * map never keeps drawing an image it has cached under the old name (seen: "?" badges after the names arrived).
 */
fun badgeImage(group: OwnerGroupUi): String = "badge-${group.key}-${lookOf(group)}"

/** The stripe pattern image name of a co-owner group, by key and look as [badgeImage]. */
fun stripeImage(group: OwnerGroupUi): String = "stripes-${group.key}-${lookOf(group)}"

private fun lookOf(group: OwnerGroupUi): String = Integer.toHexString(group.members.hashCode())

/** One point per badge, with its image as `icon`. */
fun badgeFeatures(
    territory: Territory,
    group: (OwnerSet) -> OwnerGroupUi,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        territory.badgePoints().map { b ->
            Feature
                .fromGeometry(
                    Point.fromLngLat(b.lon, b.lat),
                ).apply { addStringProperty("icon", badgeImage(group(b.owners))) }
        },
    )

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

/** An outline of [land] in [color] as `base`, one feature (none when empty): lost land, the land tapped. */
fun outlineFeatures(
    land: JtsMultiPolygon,
    color: PlayerColor,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        if (land.isEmpty) {
            emptyList()
        } else {
            listOf(Feature.fromGeometry(land.toGeoJson()).apply { addStringProperty("base", argbToHex(color.base)) })
        },
    )
