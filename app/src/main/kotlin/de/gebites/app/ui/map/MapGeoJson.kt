package de.gebites.app.ui.map

import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.GeoCodec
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

/** The live track as one line; empty below 2 points. */
fun trackFeatures(points: List<TrackPoint>): FeatureCollection =
    FeatureCollection.fromFeatures(listOfNotNull(points.toLineFeature()))

/** The own position: the last fix, if any. */
fun meFeatures(points: List<TrackPoint>): FeatureCollection =
    FeatureCollection.fromFeatures(listOfNotNull(points.lastOrNull()?.let { Feature.fromGeometry(it.toPoint()) }))

/** One line per saved run. */
fun runsFeatures(runs: List<RecordedRun>): FeatureCollection =
    FeatureCollection.fromFeatures(runs.mapNotNull { it.points.toLineFeature() })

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

/** One feature per owner with its colours as `pastel` and `base`. */
fun territoryFeatures(
    territory: Territory,
    owner: (String) -> OwnerUi,
): FeatureCollection =
    FeatureCollection.fromFeatures(
        territory.byOwner.map { (id, land) ->
            val color = owner(id).color
            Feature.fromGeometry(land.toGeoJson()).apply {
                addStringProperty("pastel", argbToHex(color.pastel))
                addStringProperty("base", argbToHex(color.base))
            }
        },
    )

/** The badge image name of an owner. */
fun badgeImage(ownerId: String): String = "badge-$ownerId"

/** One point per badge, with its image as `icon`. */
fun badgeFeatures(territory: Territory): FeatureCollection =
    FeatureCollection.fromFeatures(
        territory.badgePoints().map { b ->
            Feature
                .fromGeometry(
                    Point.fromLngLat(b.lon, b.lat),
                ).apply { addStringProperty("icon", badgeImage(b.ownerId)) }
        },
    )
