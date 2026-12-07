package de.gebites.core.fit

import de.gebites.core.TrackPoint

/**
 * The track of a FIT activity file: the points with a position in file order, the indices where segments 2..n start
 * (after a timer stop and start, see [de.gebites.core.RecordedRun.segmentStarts]) and the session's sport (FIT enum:
 * 1 running, 11 walking, 17 hiking), null when the file names none.
 */
data class FitActivity(
    val points: List<TrackPoint>,
    val segmentStarts: List<Int>,
    val sport: Int?,
) {
    /** [points] split at [segmentStarts], as `Imports.buildRun` takes them. */
    val segments: List<List<TrackPoint>>
        get() {
            if (points.isEmpty()) return emptyList()
            val bounds = listOf(0) + segmentStarts + points.size
            return bounds.zipWithNext { from, to -> points.subList(from, to) }
        }
}

/** Why bytes give no FIT activity. */
class FitException(
    val reason: Reason,
) : Exception(reason.name) {
    enum class Reason {
        /** No FIT header (size, ".FIT" signature). */
        NotFit,

        /** The header or file checksum does not match. */
        BadCrc,

        /** The file ends before its header says, or a record runs past the data. */
        Truncated,

        /** A record makes no sense: an undefined local type, an unknown architecture. */
        Malformed,

        /** A FIT file of another kind than an activity (a course, settings, ...). */
        NotActivity,
    }
}

/**
 * A reader for FIT activity files, written from the public description of the format (header, definition and data
 * records, base types, CRC). It reads only what a run needs: record timestamps and positions, timer events for
 * pauses, the session's sport and the file type. Everything else, developer fields and unknown messages included,
 * is skipped by its size. Only the first file of a chained file is read.
 */
object Fit {
    /** The FIT epoch, 1989-12-31T00:00:00Z, in Unix seconds. */
    const val EPOCH_OFFSET_S = 631_065_600L

    private const val MESG_FILE_ID = 0
    private const val MESG_SESSION = 18
    private const val MESG_RECORD = 20
    private const val MESG_EVENT = 21

    private const val FIELD_TIMESTAMP = 253
    private const val FILE_TYPE_ACTIVITY = 4L
    private const val EVENT_TIMER = 0L
    private const val EVENT_TYPE_START = 0L
    private const val EVENT_TYPE_STOP = 1L
    private const val EVENT_TYPE_STOP_ALL = 4L

    private const val INVALID_SINT32 = 0x7FFFFFFFL
    private const val INVALID_UINT32 = 0xFFFFFFFFL
    private const val INVALID_ENUM = 0xFFL

    private const val SEMICIRCLE_DEGREES = 180.0 / 2147483648.0

    /**
     * Decodes [bytes]; throws [FitException] and nothing else. The header is 12 bytes or more (its first byte); its
     * CRC (bytes 12 and 13) is checked when the header has one and it is not 0.
     */
    fun decode(bytes: ByteArray): FitActivity {
        if (bytes.size < 12) {
            val started = bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) >= 12
            throw FitException(if (started) FitException.Reason.Truncated else FitException.Reason.NotFit)
        }
        // The header size is the data offset: 12 or 14 today, larger ones are skipped over
        val headerSize = bytes[0].toInt() and 0xFF
        if (headerSize < 12) throw FitException(FitException.Reason.NotFit)
        if (!hasSignature(bytes)) throw FitException(FitException.Reason.NotFit)
        if (bytes.size < headerSize) throw FitException(FitException.Reason.Truncated)
        if (headerSize >= 14) {
            val stored = u16le(bytes, 12)
            if (stored != 0 && stored != crc(bytes, 0, 12)) throw FitException(FitException.Reason.BadCrc)
        }
        val dataSize = u32le(bytes, 4)
        val end = headerSize.toLong() + dataSize
        if (end + 2 > bytes.size) throw FitException(FitException.Reason.Truncated)
        val dataEnd = end.toInt()
        if (u16le(bytes, dataEnd) != crc(bytes, 0, dataEnd)) throw FitException(FitException.Reason.BadCrc)
        return Decoder(bytes, headerSize, dataEnd).run()
    }

    /** Whether [bytes] start like a FIT file (".FIT" at offset 8). */
    fun hasSignature(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[8] == '.'.code.toByte() &&
            bytes[9] == 'F'.code.toByte() &&
            bytes[10] == 'I'.code.toByte() &&
            bytes[11] == 'T'.code.toByte()

    /** The nibble table of the FIT CRC-16 (the reflected polynomial 0xA001), one entry per 4-bit value. */
    private val CRC_TABLE =
        IntArray(16) { n ->
            var c = n
            repeat(4) { c = if (c and 1 != 0) (c shr 1) xor 0xA001 else c shr 1 }
            c
        }

    /** The FIT CRC-16 of [length] bytes of [bytes] from [from]. */
    fun crc(
        bytes: ByteArray,
        from: Int,
        length: Int,
    ): Int {
        var crc = 0
        for (i in from until from + length) {
            val b = bytes[i].toInt() and 0xFF
            var tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[b and 0xF]
            tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[(b shr 4) and 0xF]
        }
        return crc
    }

    private fun u16le(
        bytes: ByteArray,
        at: Int,
    ): Int = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private fun u32le(
        bytes: ByteArray,
        at: Int,
    ): Long = u16le(bytes, at).toLong() or (u16le(bytes, at + 2).toLong() shl 16)

    private class FieldDef(
        val number: Int,
        val size: Int,
    )

    private class Definition(
        val global: Int,
        val bigEndian: Boolean,
        val fields: List<FieldDef>,
        val developerBytes: Int,
    )

    private class Decoder(
        private val bytes: ByteArray,
        start: Int,
        private val end: Int,
    ) {
        private var pos = start
        private val definitions = arrayOfNulls<Definition>(16)
        private val points = ArrayList<TrackPoint>()
        private val segmentStarts = ArrayList<Int>()
        private var sport: Int? = null

        /** The last full timestamp seen in any message (FIT seconds), for compressed timestamp headers. */
        private var lastTimestamp: Long? = null
        private var stopped = false
        private var breakPending = false

        fun run(): FitActivity {
            while (pos < end) {
                val header = byte()
                when {
                    header and 0x80 != 0 -> {
                        val previous = lastTimestamp ?: throw FitException(FitException.Reason.Malformed)
                        val offset = (header and 0x1F).toLong()
                        var t = (previous and 0x1FL.inv()) + offset
                        if (offset < (previous and 0x1F)) t += 0x20
                        lastTimestamp = t
                        message(definition((header shr 5) and 0x3), compressed = t)
                    }

                    header and 0x40 != 0 -> {
                        define(header and 0x0F, developer = header and 0x20 != 0)
                    }

                    else -> {
                        message(definition(header and 0x0F), compressed = null)
                    }
                }
            }
            return FitActivity(points, segmentStarts, sport)
        }

        private fun definition(local: Int): Definition =
            definitions[local] ?: throw FitException(FitException.Reason.Malformed)

        private fun define(
            local: Int,
            developer: Boolean,
        ) {
            skip(1)
            val bigEndian =
                when (byte()) {
                    0 -> false
                    1 -> true
                    else -> throw FitException(FitException.Reason.Malformed)
                }
            val global = int(2, bigEndian).toInt()
            val count = byte()
            val fields = ArrayList<FieldDef>(count)
            repeat(count) {
                val number = byte()
                val size = byte()
                skip(1)
                fields += FieldDef(number, size)
            }
            var developerBytes = 0
            if (developer) {
                repeat(byte()) {
                    skip(1)
                    developerBytes += byte()
                    skip(1)
                }
            }
            definitions[local] = Definition(global, bigEndian, fields, developerBytes)
        }

        private fun message(
            def: Definition,
            compressed: Long?,
        ) {
            var timestamp = compressed
            var lat = INVALID_SINT32
            var lon = INVALID_SINT32
            var field0 = INVALID_UINT32
            var field1 = INVALID_UINT32
            var field5 = INVALID_UINT32
            for (f in def.fields) {
                val wanted =
                    when (f.number) {
                        FIELD_TIMESTAMP -> f.size == 4
                        0, 1 -> f.size == 1 || f.size == 2 || f.size == 4
                        5 -> def.global == MESG_SESSION && f.size == 1
                        else -> false
                    }
                if (!wanted) {
                    skip(f.size)
                    continue
                }
                val value = int(f.size, def.bigEndian)
                when (f.number) {
                    FIELD_TIMESTAMP -> {
                        if (value != INVALID_UINT32) {
                            timestamp = value
                            lastTimestamp = value
                        }
                    }

                    0 -> {
                        field0 = value
                        if (f.size == 4) lat = value
                    }

                    1 -> {
                        field1 = value
                        if (f.size == 4) lon = value
                    }

                    5 -> {
                        field5 = value
                    }
                }
            }
            skip(def.developerBytes)
            when (def.global) {
                MESG_FILE_ID -> fileId(field0)
                MESG_RECORD -> record(timestamp, lat, lon)
                MESG_EVENT -> event(field0, field1)
                MESG_SESSION -> session(field5)
            }
        }

        private fun session(sportValue: Long) {
            if (sport == null && sportValue != INVALID_ENUM && sportValue != INVALID_UINT32) sport = sportValue.toInt()
        }

        private fun fileId(type: Long) {
            if (type != INVALID_UINT32 && type != INVALID_ENUM && type != FILE_TYPE_ACTIVITY) {
                throw FitException(FitException.Reason.NotActivity)
            }
        }

        private fun event(
            event: Long,
            type: Long,
        ) {
            if (event != EVENT_TIMER) return
            when (type) {
                EVENT_TYPE_STOP, EVENT_TYPE_STOP_ALL -> {
                    stopped = true
                }

                EVENT_TYPE_START -> {
                    if (stopped) breakPending = true
                    stopped = false
                }
            }
        }

        private fun record(
            timestamp: Long?,
            lat: Long,
            lon: Long,
        ) {
            if (timestamp == null || lat == INVALID_SINT32 || lon == INVALID_SINT32) return
            val latDeg = lat.toInt() * SEMICIRCLE_DEGREES
            val lonDeg = lon.toInt() * SEMICIRCLE_DEGREES
            if (latDeg !in -90.0..90.0 || lonDeg !in -180.0..180.0) return
            if (breakPending && points.isNotEmpty()) segmentStarts += points.size
            breakPending = false
            points += TrackPoint(latDeg, lonDeg, (timestamp + EPOCH_OFFSET_S) * 1000)
        }

        private fun byte(): Int {
            if (pos >= end) throw FitException(FitException.Reason.Truncated)
            return bytes[pos++].toInt() and 0xFF
        }

        private fun skip(n: Int) {
            if (n > end - pos) throw FitException(FitException.Reason.Truncated)
            pos += n
        }

        /** An unsigned integer of [size] bytes (at most 4) in the given byte order. */
        private fun int(
            size: Int,
            bigEndian: Boolean,
        ): Long {
            if (size > end - pos) throw FitException(FitException.Reason.Truncated)
            var v = 0L
            for (i in 0 until size) {
                val b = (bytes[pos + i].toLong() and 0xFF)
                v = if (bigEndian) (v shl 8) or b else v or (b shl (8 * i))
            }
            pos += size
            return v
        }
    }
}
