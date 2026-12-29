package de.gebites.app.ui.map

import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/*
 * The soft glow along the border of land. A wide see-through line overlaps itself in dark spikes along tight zigzags,
 * so the glow has sources of its own, which the style simplifies at every zoom; the border and the land stay exact.
 * The web app does the same (web/src/map/sources.ts).
 */

/** The sources of land that glows, and where the glow's own line goes ([glowFeatures]). */
internal val GLOW_SOURCES = mapOf("territory" to "territory-glow", "stamp" to "stamp-glow")

/** Slivers narrower than this on average do not glow: zoomed out their glow would show without a line in it. */
private const val MIN_GLOW_WIDTH_M = 2.0

private const val M_PER_DEGREE = 111_320.0

/**
 * The line the glow of [land] follows, with the properties of its land. Lines, not polygons: where a strip is narrower
 * than what the style simplifies away, its ring folds up, and MapLibre drops a folded polygon but draws a folded line.
 */
fun glowFeatures(land: FeatureCollection): FeatureCollection =
    FeatureCollection.fromFeatures(
        land.features().orEmpty().mapNotNull { feature ->
            val rings = (feature.geometry() as? MultiPolygon)?.coordinates().orEmpty().flatten()
            val lines = rings.filter { widthM(it) >= MIN_GLOW_WIDTH_M }.map(::openedOnItsLongestEdge)
            if (lines.isEmpty()) {
                null
            } else {
                Feature.fromGeometry(MultiLineString.fromLngLats(lines), feature.properties())
            }
        },
    )

/** The closed [ring] as a line from the middle of its longest edge around to it: on a straight its ends do not show. */
private fun openedOnItsLongestEdge(ring: List<Point>): List<Point> {
    val width = cos(ring[0].latitude() * PI / 180)
    val longest =
        (0 until ring.size - 1).maxBy { i ->
            val dx = (ring[i + 1].longitude() - ring[i].longitude()) * width
            val dy = ring[i + 1].latitude() - ring[i].latitude()
            dx * dx + dy * dy
        }
    val (a, b) = ring[longest] to ring[longest + 1]
    val seam = Point.fromLngLat((a.longitude() + b.longitude()) / 2, (a.latitude() + b.latitude()) / 2)
    return listOf(seam) + ring.drop(longest + 1) + ring.subList(1, longest + 1) + seam
}

/** How wide the closed [ring] is on average, taken as a strip: its area over half its length. */
private fun widthM(ring: List<Point>): Double {
    val o = ring[0]
    val width = cos(o.latitude() * PI / 180)
    var twice = 0.0
    var length = 0.0
    for ((a, b) in ring.zipWithNext()) {
        val (ax, ay) = (a.longitude() - o.longitude()) * width to a.latitude() - o.latitude()
        val (bx, by) = (b.longitude() - o.longitude()) * width to b.latitude() - o.latitude()
        twice += ax * by - bx * ay
        length += hypot(bx - ax, by - ay)
    }
    return if (length > 0) abs(twice) / length * M_PER_DEGREE else 0.0
}

/** Where features go: a source of the map, or a list in tests. */
internal interface FeatureSink {
    fun set(features: FeatureCollection)

    fun set(json: String)
}

private fun GeoJsonSource.sink() =
    object : FeatureSink {
        override fun set(features: FeatureCollection) = setGeoJson(features)

        override fun set(json: String) = setGeoJson(json)
    }

/** Land on the map with its glow ([GLOW_SOURCES]): both are always filled and emptied together. */
class LandSource internal constructor(
    private val land: FeatureSink,
    private val glow: FeatureSink?,
) {
    fun setGeoJson(features: FeatureCollection) {
        land.set(features)
        glow?.set(glowFeatures(features))
    }

    /** Ready made: [landJson] and the [glowJson] of its [glowFeatures]. */
    fun setGeoJson(
        landJson: String,
        glowJson: String,
    ) {
        land.set(landJson)
        glow?.set(glowJson)
    }

    fun clear() = setGeoJson(EMPTY_COLLECTION, EMPTY_COLLECTION)
}

/** The land source [id], one of [GLOW_SOURCES]; null when the style has none. */
internal fun Style.landSource(id: String): LandSource? =
    getSourceAs<GeoJsonSource>(id)?.let {
        LandSource(it.sink(), getSourceAs<GeoJsonSource>(GLOW_SOURCES.getValue(id))?.sink())
    }
