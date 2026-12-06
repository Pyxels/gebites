package de.gebites.app.feedback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.maps.MapLibreMap
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/** The longest side of a feedback picture, in pixels. */
const val PICTURE_MAX_SIDE = 1280

/** How long the map may take to hand over its picture. */
private const val MAP_TIMEOUT_MS = 2_000L

/** A picture of the screen as PNG [png] of [width] by [height]; [mapIncluded] is null when no map was wanted. */
class Picture(
    val png: ByteArray,
    val width: Int,
    val height: Int,
    val mapIncluded: Boolean?,
)

/** Records everything this draws into [layer], then draws it as before. */
fun Modifier.captured(layer: GraphicsLayer): Modifier =
    drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }

/**
 * The map's own picture. The map draws on a surface of its own, which no picture of the window holds, so it is asked
 * for one ([MapLibreMap.snapshot]); [map] is set while the map is shown.
 */
class MapCapture {
    @Volatile
    internal var map: MapLibreMap? = null

    /** The map's next frame; null without a map or when it does not come within [timeoutMs]. */
    suspend fun bitmap(timeoutMs: Long = MAP_TIMEOUT_MS): Bitmap? =
        withContext(Dispatchers.Main) {
            val m = map ?: return@withContext null
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { continuation ->
                    // A late picture after the timeout is dropped
                    m.snapshot { bitmap -> if (continuation.isActive) continuation.resume(bitmap) }
                }
            }
        }
}

/**
 * A picture of the screen: the map's picture from [map] (when [needsMap]) under the screens recorded into [layer], on
 * [groundArgb] where neither draws, at most [PICTURE_MAX_SIDE] on its longest side. Dialogs and sheets are windows of
 * their own and are not in it. Null when it could not be made.
 */
suspend fun capturePicture(
    layer: GraphicsLayer,
    map: MapCapture?,
    groundArgb: Int,
    needsMap: Boolean,
): Picture? =
    try {
        val overlay = withContext(Dispatchers.Main) { layer.toImageBitmap() }.asAndroidBitmap()
        val mapBitmap = if (needsMap) map?.bitmap() else null
        withContext(Dispatchers.Default) {
            try {
                composite(overlay, mapBitmap, groundArgb)?.let { (png, w, h) ->
                    Picture(png, w, h, if (needsMap) mapBitmap != null else null)
                }
            } finally {
                overlay.recycle()
                mapBitmap?.recycle()
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

private fun composite(
    overlay: Bitmap,
    mapBitmap: Bitmap?,
    groundArgb: Int,
): Triple<ByteArray, Int, Int>? {
    if (overlay.width <= 0 || overlay.height <= 0) return null
    val scale = minOf(1f, PICTURE_MAX_SIDE.toFloat() / max(overlay.width, overlay.height))
    val width = (overlay.width * scale).roundToInt().coerceAtLeast(1)
    val height = (overlay.height * scale).roundToInt().coerceAtLeast(1)
    val out = createBitmap(width, height)
    try {
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val target = Rect(0, 0, width, height)
        canvas.drawColor(groundArgb)
        mapBitmap?.let { drawReadable(canvas, it, target, paint) }
        drawReadable(canvas, overlay, target, paint)
        return encode(out)?.let { Triple(it, width, height) }
    } finally {
        out.recycle()
    }
}

/** Draws [bitmap] into [target]; a hardware bitmap is copied into memory first (a software canvas cannot read it). */
private fun drawReadable(
    canvas: Canvas,
    bitmap: Bitmap,
    target: Rect,
    paint: Paint,
) {
    val readable =
        if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return else bitmap
    try {
        canvas.drawBitmap(readable, null, target, paint)
    } finally {
        if (readable !== bitmap) readable.recycle()
    }
}

private fun encode(bitmap: Bitmap): ByteArray? =
    ByteArrayOutputStream().use { out ->
        if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
    }

/** [png] with [strokes] drawn on it in [MARK_INK] at its full size, as PNG bytes; null when it could not be made. */
suspend fun markPng(
    png: ByteArray,
    strokes: List<Stroke>,
): ByteArray? =
    withContext(Dispatchers.Default) {
        try {
            val options = BitmapFactory.Options().apply { inMutable = true }
            val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size, options) ?: return@withContext null
            try {
                drawStrokes(Canvas(bitmap), bitmap.width, bitmap.height, strokes)
                encode(bitmap)
            } finally {
                bitmap.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

private fun drawStrokes(
    canvas: Canvas,
    width: Int,
    height: Int,
    strokes: List<Stroke>,
) {
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MARK_INK
            style = Paint.Style.STROKE
            strokeWidth = markWidth(width, height)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    for (stroke in strokes) {
        val first = stroke.points.firstOrNull() ?: continue
        val path = Path().apply { moveTo(first.x, first.y) }
        // A single point is drawn as a dot: a line of no length with round ends
        if (stroke.points.size == 1) path.lineTo(first.x, first.y)
        stroke.points.drop(1).forEach { path.lineTo(it.x, it.y) }
        canvas.drawPath(path, paint)
    }
}
