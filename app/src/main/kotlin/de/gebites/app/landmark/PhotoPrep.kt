package de.gebites.app.landmark

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import de.gebites.core.api.LandmarkPhotoLimits
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/**
 * A landmark photo as the phone sends it (rule 41): the picture at [uri] turned upright (the decoder applies its EXIF
 * orientation), shrunk to at most [LandmarkPhotoLimits.DEVICE_LONG_SIDE_PX] on its long side and encoded as a JPEG of
 * [LandmarkPhotoLimits.DEVICE_QUALITY] (lower should it be above [LandmarkPhotoLimits.MAX_BYTES]). A JPEG made from pixels carries no metadata (location, camera, time). Throws
 * [IOException] when the picture cannot be read. Blocking.
 */
object PhotoPrep {
    @Throws(IOException::class)
    fun prepare(
        resolver: ContentResolver,
        uri: Uri,
    ): ByteArray {
        val upright =
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    if (w <= 0 || h <= 0) throw IOException("not a picture")
                    val scale = minOf(1f, LandmarkPhotoLimits.DEVICE_LONG_SIDE_PX.toFloat() / maxOf(w, h))
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1),
                    )
                    // Pixels to compress, not to draw
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: IllegalArgumentException) {
                throw IOException("cannot decode", e)
            } catch (e: SecurityException) {
                throw IOException("cannot open", e)
            }
        // Lower quality only should a picture still be larger than the server takes
        for (quality in QUALITIES) {
            val out = ByteArrayOutputStream()
            if (!upright.compress(Bitmap.CompressFormat.JPEG, quality, out)) throw IOException("cannot encode")
            if (out.size() <= LandmarkPhotoLimits.MAX_BYTES) return out.toByteArray()
        }
        throw IOException("too large")
    }

    private val QUALITIES = listOf(LandmarkPhotoLimits.DEVICE_QUALITY, 60, 40)
}
