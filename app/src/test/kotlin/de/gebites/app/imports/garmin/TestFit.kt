package de.gebites.app.imports.garmin

import de.gebites.core.TrackPoint
import de.gebites.core.fit.Fit
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToLong

/** A minimal FIT activity file of [points] (file_id, then one record per point, little-endian, 12-byte header). */
fun fitOf(points: List<TrackPoint>): ByteArray {
    val data = ByteArrayOutputStream()

    fun int(
        v: Long,
        size: Int,
    ) {
        for (i in 0 until size) data.write(((v shr (8 * i)) and 0xFF).toInt())
    }
    // file_id: local 0, field 0 (type, enum) = 4 (activity)
    data.write(0x40)
    int(0, 2)
    int(0, 2)
    data.write(1)
    data.write(0)
    data.write(1)
    data.write(0)
    data.write(0x00)
    data.write(4)
    // record: local 1, timestamp, position_lat, position_long
    data.write(0x41)
    int(0, 2)
    int(20, 2)
    data.write(3)
    for ((num, type) in listOf(253 to 0x86, 0 to 0x85, 1 to 0x85)) {
        data.write(num)
        data.write(4)
        data.write(type)
    }
    for (p in points) {
        data.write(0x01)
        int(p.tMs / 1000 - Fit.EPOCH_OFFSET_S, 4)
        int((p.lat * 2147483648.0 / 180.0).roundToLong(), 4)
        int((p.lon * 2147483648.0 / 180.0).roundToLong(), 4)
    }
    val body = data.toByteArray()
    val out = ByteArrayOutputStream()
    val header = ByteArray(12)
    header[0] = 12
    header[1] = 0x20
    ".FIT".forEachIndexed { i, c -> header[8 + i] = c.code.toByte() }
    for (i in 0 until 4) header[4 + i] = ((body.size shr (8 * i)) and 0xFF).toByte()
    out.write(header)
    out.write(body)
    val all = out.toByteArray()
    val crc = Fit.crc(all, 0, all.size)
    out.write(crc and 0xFF)
    out.write(crc shr 8)
    return out.toByteArray()
}

/** [entries] as a ZIP, by name. */
fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, bytes) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

/** [points] moved to end at [endMs], one second apart. */
fun endingAt(
    points: List<TrackPoint>,
    endMs: Long,
    stepMs: Long = 1_000,
): List<TrackPoint> = points.mapIndexed { i, p -> p.copy(tMs = endMs - (points.size - 1 - i) * stepMs) }
