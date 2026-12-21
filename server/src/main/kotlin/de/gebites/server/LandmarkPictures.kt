package de.gebites.server

import de.gebites.core.api.LandmarkPhotoLimits
import de.gebites.core.api.LandmarkRefusals
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * What the server keeps of a landmark photo (rule 41): the JPEG as sent, checked against [LandmarkPhotoLimits] and
 * decoded once, then encoded again from its pixels alone, so no metadata of the sender's (location, camera, time)
 * survives even when the device kept some. Pure.
 */
internal object LandmarkPictures {
    /** The quality of the JPEG the server stores, 0 to 1. */
    private const val QUALITY = 0.85f

    private fun bad(message: String): Nothing = throw ApiException(400, LandmarkRefusals.BAD_PHOTO, message)

    /** [base64] (a [de.gebites.core.api.LandmarkPhotoChange.jpeg]) as the JPEG the server stores; 400 `bad_photo` else. */
    fun clean(base64: String): ByteArray {
        val bytes =
            try {
                Base64.getDecoder().decode(base64)
            } catch (_: IllegalArgumentException) {
                bad("The photo is no base64")
            }
        if (bytes.size > LandmarkPhotoLimits.MAX_BYTES) bad("The photo is over ${LandmarkPhotoLimits.MAX_BYTES} bytes")
        if (bytes.size < 3 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte() || bytes[2] != 0xFF.toByte()) {
            bad("The photo is no JPEG")
        }
        val image =
            try {
                read(bytes)
            } catch (_: IOException) {
                bad("The photo cannot be read")
            } catch (_: RuntimeException) {
                bad("The photo cannot be read")
            }
        return write(image)
    }

    /** The pixels of the JPEG [bytes] as RGB, after checking its size; [IOException] when it is no readable JPEG. */
    private fun read(bytes: ByteArray): BufferedImage {
        val input = ImageIO.createImageInputStream(ByteArrayInputStream(bytes)) ?: throw IOException("no input")
        input.use {
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: throw IOException("no reader")
            try {
                reader.input = input
                if (!reader.formatName.equals("jpeg", ignoreCase = true)) throw IOException("not a JPEG")
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                if (w < 1 || h < 1 || maxOf(w, h) > LandmarkPhotoLimits.MAX_SIDE_PX) {
                    bad("The photo is over ${LandmarkPhotoLimits.MAX_SIDE_PX} px on a side")
                }
                val decoded = reader.read(0)
                val rgb = BufferedImage(decoded.width, decoded.height, BufferedImage.TYPE_INT_RGB)
                val g = rgb.createGraphics()
                try {
                    g.drawImage(decoded, 0, 0, null)
                } finally {
                    g.dispose()
                }
                return rgb
            } finally {
                reader.dispose()
            }
        }
    }

    /** [image] as a JPEG of [QUALITY], with no metadata but what a plain JPEG needs. */
    private fun write(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val param =
                    writer.defaultWriteParam.apply {
                        compressionMode = ImageWriteParam.MODE_EXPLICIT
                        compressionQuality = QUALITY
                    }
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }
}
