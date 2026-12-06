package de.gebites.app.ui.map

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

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
