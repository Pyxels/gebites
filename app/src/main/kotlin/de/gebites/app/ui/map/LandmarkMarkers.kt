package de.gebites.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import de.gebites.app.R
import de.gebites.app.ui.LandmarkUi
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.util.Locale
import kotlin.math.ceil

private const val WHITE = 0xFFFFFFFF.toInt()

/** rgba(27, 36, 64, 0.15): the flat shadow of the Board look, as under the badges. */
private const val SHADOW = 0x261B2440

/** The look of a landmark marker: its [icon] (see [LandmarkUi.icon]) in [ink] on [fill]. */
@Immutable
data class LandmarkMarker(
    val icon: String,
    val fill: Long,
    val ink: Long,
)

/** The marker of [landmark]. */
fun markerOf(landmark: LandmarkUi): LandmarkMarker = LandmarkMarker(landmark.icon, landmark.fill, landmark.ink)

/**
 * The image name of a landmark marker: its icon and colours, so each look is drawn once and a new holder's colour gets
 * a new name (as [badgeImage] does).
 */
fun landmarkImage(marker: LandmarkMarker): String =
    String.format(Locale.ROOT, "landmark-%s-%08X-%08X", marker.icon, marker.fill, marker.ink)

/**
 * One point per landmark, with its marker image as `icon`, its `id` (a tap opens its card) and its holder's owner set
 * key as `key` (a player view keeps the landmarks of its player's land bright by it; none for a landmark nobody holds).
 */
fun landmarkFeatures(landmarks: List<LandmarkUi>): FeatureCollection =
    FeatureCollection.fromFeatures(
        landmarks.map { l ->
            Feature.fromGeometry(Point.fromLngLat(l.lon, l.lat)).apply {
                addStringProperty("icon", landmarkImage(markerOf(l)))
                addStringProperty("id", l.id)
                l.holder?.let { addStringProperty("key", it.key) }
            }
        },
    )

/** The landmarks ready for the map: GeoJSON of their points ([landmarkFeatures]) and the markers it draws. */
@Immutable
data class LandmarkRender(
    val json: String,
    val markers: Set<LandmarkMarker>,
) {
    companion object {
        val EMPTY = LandmarkRender(EMPTY_COLLECTION, emptySet())

        fun of(landmarks: List<LandmarkUi>): LandmarkRender =
            if (landmarks.isEmpty()) {
                EMPTY
            } else {
                LandmarkRender(landmarkFeatures(landmarks).toJson(), landmarks.map(::markerOf).toSet())
            }
    }
}

/**
 * The drawings of the landmark icons: one vector per name of `LandmarkIcons` (Material Symbols where one fits, Apache
 * License 2.0, else drawn for gebites), and [FALLBACK][de.gebites.app.ui.FALLBACK_LANDMARK_ICON] for any other name.
 */
object LandmarkDrawables {
    val BY_ICON: Map<String, Int> =
        mapOf(
            "tower" to R.drawable.ic_landmark_tower,
            "church" to R.drawable.ic_landmark_church,
            "windmill" to R.drawable.ic_landmark_windmill,
            "bridge" to R.drawable.ic_landmark_bridge,
            "fountain" to R.drawable.ic_landmark_fountain,
            "statue" to R.drawable.ic_landmark_statue,
            "tree" to R.drawable.ic_landmark_tree,
            "viewpoint" to R.drawable.ic_landmark_viewpoint,
            "castle" to R.drawable.ic_landmark_castle,
            "lighthouse" to R.drawable.ic_landmark_lighthouse,
            "cafe" to R.drawable.ic_landmark_cafe,
            "playground" to R.drawable.ic_landmark_playground,
            "harbour" to R.drawable.ic_landmark_harbour,
            "stadium" to R.drawable.ic_landmark_stadium,
            "station" to R.drawable.ic_landmark_station,
            "museum" to R.drawable.ic_landmark_museum,
            "market" to R.drawable.ic_landmark_market,
            "hill" to R.drawable.ic_landmark_hill,
            "lake" to R.drawable.ic_landmark_lake,
            "star" to R.drawable.ic_landmark_star,
            "gate" to R.drawable.ic_landmark_gate,
            "ruin" to R.drawable.ic_landmark_ruin,
            "monument" to R.drawable.ic_landmark_monument,
            "pool" to R.drawable.ic_landmark_pool,
            "flag" to R.drawable.ic_landmark_flag,
        )

    /** The drawing of [icon], the fallback for a name without one. */
    @DrawableRes
    fun of(icon: String): Int = BY_ICON[icon] ?: R.drawable.ic_landmark_unknown
}

/**
 * Landmark marker bitmaps for the map's icon-only symbol layer, drawn like the land badges: a circle in the holder's
 * colour with a white border and the flat shadow 3 dp straight down, the icon in the middle. The bitmap carries the
 * display density, so MapLibre draws it at its dp size.
 */
object MarkerIcons {
    fun render(
        ctx: Context,
        marker: LandmarkMarker,
    ): Bitmap {
        val metrics = ctx.resources.displayMetrics

        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, metrics)

        val size = dp(36f)
        val border = dp(3f)
        val shadow = dp(3f)
        val icon = dp(20f)
        val bitmap =
            Bitmap.createBitmap(metrics, ceil(size).toInt(), ceil(size + shadow).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2
        fill.color = SHADOW
        canvas.drawCircle(r, r + shadow, r, fill)
        fill.color = WHITE
        canvas.drawCircle(r, r, r, fill)
        fill.color = marker.fill.toInt()
        canvas.drawCircle(r, r, r - border, fill)
        ContextCompat.getDrawable(ctx, LandmarkDrawables.of(marker.icon))?.mutate()?.let { d ->
            d.setTint(marker.ink.toInt())
            val inset = ((size - icon) / 2).toInt()
            d.setBounds(inset, inset, ceil(size).toInt() - inset, ceil(size).toInt() - inset)
            d.draw(canvas)
        }
        return bitmap
    }
}
