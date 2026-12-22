package de.gebites.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import de.gebites.app.R
import de.gebites.app.ui.LandmarkUi
import de.gebites.app.ui.UNHELD_LANDMARK_FILL
import de.gebites.app.ui.landmarkIcon
import de.gebites.core.api.LandmarkDto
import de.gebites.core.geo.LocalProjection
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

private const val WHITE = 0xFFFFFFFF.toInt()

/** The 8 directions a halo is drawn in, in units of its width. */
val HALO_OFFSETS: List<Pair<Int, Int>> =
    listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)

/** rgba(27, 36, 64, 0.15): the flat shadow of the Board look, as under the badges. */
private const val SHADOW = 0x261B2440

/** The dark halo around a white icon on slices of differing lightness: the Board ink. */
const val LANDMARK_HALO = 0xFF1B2440L

/**
 * The look of a landmark marker: its [icon] (see [LandmarkUi.icon]) in [ink] on [fills], one pie slice each clockwise
 * from the top (co-owners), with a dark [halo] around the icon when asked. A [pending] proposal is hollow: a ring in
 * [ink] instead of the white border. A [photo] dot on the rim tells that its holding has a photo (rule 38).
 */
@Immutable
data class LandmarkMarker(
    val icon: String,
    val fills: List<Long>,
    val ink: Long,
    val halo: Boolean = false,
    val pending: Boolean = false,
    val photo: Boolean = false,
)

/** The marker of [landmark]. */
fun markerOf(landmark: LandmarkUi): LandmarkMarker =
    LandmarkMarker(landmark.icon, landmark.fills, landmark.ink, landmark.halo, photo = landmark.photo != null)

/** The fill of a pending proposal's hollow marker. */
const val PENDING_LANDMARK_FILL = 0xFFFFFFFFL

/** The marker of a pending proposal with [icon]: hollow, its ring and icon in the grey of an unheld landmark. */
fun pendingMarkerOf(icon: String): LandmarkMarker =
    LandmarkMarker(landmarkIcon(icon), listOf(PENDING_LANDMARK_FILL), UNHELD_LANDMARK_FILL, pending = true)

/**
 * The image name of a landmark marker: its icon and colours, so each look is drawn once and a new holder's colour gets
 * a new name (as [badgeImage] does).
 */
fun landmarkImage(marker: LandmarkMarker): String =
    "landmark-" + marker.icon + "-" + marker.fills.joinToString("-") { hex(it) } + "-" + hex(marker.ink) +
        (if (marker.halo) "-halo" else "") +
        (if (marker.pending) "-pending" else "") +
        if (marker.photo) "-photo" else ""

private fun hex(argb: Long): String = String.format(Locale.ROOT, "%08X", argb)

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

/**
 * The point of a pending proposal with [icon] at ([lon], [lat]), with its hollow marker image as `icon` and neither
 * `id` nor `key`: it shows only where taps open nothing (picking mode, a proposal opened from the Landmarks screen).
 */
fun pendingFeature(
    lon: Double,
    lat: Double,
    icon: String,
): Feature =
    Feature.fromGeometry(Point.fromLngLat(lon, lat)).apply {
        addStringProperty("icon", landmarkImage(pendingMarkerOf(icon)))
    }

/** One point per pending proposal of [pending] (see [pendingFeature]), for picking mode. */
fun pendingFeatures(pending: List<LandmarkDto>): List<Feature> = pending.map { pendingFeature(it.lon, it.lat, it.icon) }

/**
 * The landmarks ready for the map: GeoJSON of their points ([landmarkFeatures], in picking mode the pending
 * proposals of [pendingFeatures] under them, for a proposal opened from the Landmarks screen that one after them) and
 * the markers it draws.
 */
@Immutable
data class LandmarkRender(
    val json: String,
    val markers: Set<LandmarkMarker>,
) {
    companion object {
        val EMPTY = LandmarkRender(EMPTY_COLLECTION, emptySet())

        fun of(
            landmarks: List<LandmarkUi>,
            pending: List<LandmarkDto> = emptyList(),
        ): LandmarkRender =
            if (landmarks.isEmpty() && pending.isEmpty()) {
                EMPTY
            } else {
                LandmarkRender(
                    FeatureCollection
                        .fromFeatures(
                            pendingFeatures(pending) + landmarkFeatures(landmarks).features().orEmpty(),
                        ).toJson(),
                    landmarks.map(::markerOf).toSet() + pending.map { pendingMarkerOf(it.icon) },
                )
            }

        /**
         * The [landmarks] as at home and, after them, the pending proposal with [icon] at ([lon], [lat]) as a hollow
         * marker: what the map draws for a proposal opened from the Landmarks screen.
         */
        fun withProposal(
            landmarks: List<LandmarkUi>,
            lon: Double,
            lat: Double,
            icon: String,
        ): LandmarkRender =
            LandmarkRender(
                FeatureCollection
                    .fromFeatures(landmarkFeatures(landmarks).features().orEmpty() + pendingFeature(lon, lat, icon))
                    .toJson(),
                landmarks.map(::markerOf).toSet() + pendingMarkerOf(icon),
            )
    }
}

/**
 * The photo dot on a marker's rim: its radius, its camera's size and the room around the marker it needs (it reaches
 * 18 × (√½ - 1) + 7, about 1.7 dp, past the marker's square), in dp.
 */
private const val PHOTO_DOT_RADIUS_DP = 7f
private const val PHOTO_DOT_ICON_DP = 9.5f
private const val PHOTO_DOT_PAD_DP = 2f
private const val SQRT_HALF = 0.70710677f

/** The corners of a circle drawn on the map. */
private const val CIRCLE_POINTS = 48

/** A polygon of [CIRCLE_POINTS] corners per centre of [centres] (lon, lat), [radiusM] around it, as GeoJSON. */
fun pickCirclesJson(
    centres: List<Pair<Double, Double>>,
    radiusM: Double,
): String {
    if (centres.isEmpty()) return EMPTY_COLLECTION
    return FeatureCollection
        .fromFeatures(
            centres.map { (lon, lat) ->
                val proj = LocalProjection(lat, lon)
                val ring =
                    (0..CIRCLE_POINTS).map { i ->
                        val a = 2 * PI * (i % CIRCLE_POINTS) / CIRCLE_POINTS
                        Point.fromLngLat(proj.lon(radiusM * cos(a)), proj.lat(radiusM * sin(a)))
                    }
                Feature.fromGeometry(Polygon.fromLngLats(listOf(ring)))
            },
        ).toJson()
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

    /** The name of each icon, for the icon grid of a new landmark (read out by screen readers). */
    val LABELS: Map<String, Int> =
        mapOf(
            "tower" to R.string.landmark_icon_tower,
            "church" to R.string.landmark_icon_church,
            "windmill" to R.string.landmark_icon_windmill,
            "bridge" to R.string.landmark_icon_bridge,
            "fountain" to R.string.landmark_icon_fountain,
            "statue" to R.string.landmark_icon_statue,
            "tree" to R.string.landmark_icon_tree,
            "viewpoint" to R.string.landmark_icon_viewpoint,
            "castle" to R.string.landmark_icon_castle,
            "lighthouse" to R.string.landmark_icon_lighthouse,
            "cafe" to R.string.landmark_icon_cafe,
            "playground" to R.string.landmark_icon_playground,
            "harbour" to R.string.landmark_icon_harbour,
            "stadium" to R.string.landmark_icon_stadium,
            "station" to R.string.landmark_icon_station,
            "museum" to R.string.landmark_icon_museum,
            "market" to R.string.landmark_icon_market,
            "hill" to R.string.landmark_icon_hill,
            "lake" to R.string.landmark_icon_lake,
            "star" to R.string.landmark_icon_star,
            "gate" to R.string.landmark_icon_gate,
            "ruin" to R.string.landmark_icon_ruin,
            "monument" to R.string.landmark_icon_monument,
            "pool" to R.string.landmark_icon_pool,
            "flag" to R.string.landmark_icon_flag,
        )

    /** The drawing of [icon], the fallback for a name without one. */
    @DrawableRes
    fun of(icon: String): Int = BY_ICON[icon] ?: R.drawable.ic_landmark_unknown
}

/**
 * Landmark marker bitmaps for the map's icon-only symbol layer, drawn like the land badges: a circle in the holder's
 * colour (co-owners in pie slices) with a white border (a pending proposal's in its ink) and the flat shadow 3 dp
 * straight down, the icon in the middle (with a dark halo when asked), and for a photo a white camera on a dark dot
 * centred on the rim at the top right, with equal room around the marker so its centre (the anchor) stays. The
 * bitmap carries the display density, so MapLibre draws it at its dp size.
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
        // Room for the photo dot over the rim, the same on every side so the marker's centre (its anchor) stays
        val pad = if (marker.photo) dp(PHOTO_DOT_PAD_DP) else 0f
        val bitmap =
            Bitmap.createBitmap(
                metrics,
                ceil(size + 2 * pad).toInt(),
                ceil(size + shadow + 2 * pad).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        canvas.translate(pad, pad)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2
        fill.color = SHADOW
        canvas.drawCircle(r, r + shadow, r, fill)
        // A pending proposal: a ring in its ink, for the white border
        fill.color = if (marker.pending) marker.ink.toInt() else WHITE
        canvas.drawCircle(r, r, r, fill)
        val inner = RectF(border, border, size - border, size - border)
        val sweep = 360f / marker.fills.size
        marker.fills.forEachIndexed { i, c ->
            fill.color = c.toInt()
            canvas.drawArc(inner, -90f + i * sweep, sweep, true, fill)
        }
        ContextCompat.getDrawable(ctx, LandmarkDrawables.of(marker.icon))?.mutate()?.let { d ->
            val inset = ((size - icon) / 2).toInt()
            val end = ceil(size).toInt() - inset
            if (marker.halo) {
                // The icon in the halo colour, nudged 1 dp all around, under the icon itself
                val o = ceil(dp(1f)).toInt()
                d.setTint(LANDMARK_HALO.toInt())
                for ((dx, dy) in HALO_OFFSETS) {
                    d.setBounds(inset + dx * o, inset + dy * o, end + dx * o, end + dy * o)
                    d.draw(canvas)
                }
            }
            d.setTint(marker.ink.toInt())
            d.setBounds(inset, inset, end, end)
            d.draw(canvas)
        }
        if (marker.photo) drawPhotoDot(ctx, canvas, size, ::dp)
        return bitmap
    }

    /**
     * The photo dot: a white camera on a dark dot with a white border, centred on the rim of a [size] marker at its top
     * right (45°), so it covers little of the icon.
     */
    private fun drawPhotoDot(
        ctx: Context,
        canvas: Canvas,
        size: Float,
        dp: (Float) -> Float,
    ) {
        val r = dp(PHOTO_DOT_RADIUS_DP)
        val half = size / 2
        val cx = half + half * SQRT_HALF
        val cy = half - half * SQRT_HALF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = WHITE
        canvas.drawCircle(cx, cy, r, paint)
        paint.color = LANDMARK_HALO.toInt()
        canvas.drawCircle(cx, cy, r - dp(1.5f), paint)
        ContextCompat.getDrawable(ctx, R.drawable.ic_photo)?.mutate()?.let { d ->
            val h = dp(PHOTO_DOT_ICON_DP) / 2
            d.setTint(WHITE)
            d.setBounds((cx - h).toInt(), (cy - h).toInt(), ceil(cx + h).toInt(), ceil(cy + h).toInt())
            d.draw(canvas)
        }
    }
}
