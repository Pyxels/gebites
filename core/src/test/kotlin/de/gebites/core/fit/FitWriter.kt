package de.gebites.core.fit

import java.io.ByteArrayOutputStream

/**
 * A tiny FIT encoder for tests: header (12, 14 or more bytes, header CRC set or 0), definition and data records (normal and
 * compressed timestamp headers), either byte order, developer fields, and the file CRC. Values are written in the
 * order of the definition's fields.
 */
class FitWriter(
    private val headerSize: Int = 14,
    private val headerCrc: Boolean = true,
) {
    data class Field(
        val number: Int,
        val size: Int,
        val baseType: Int,
    )

    private class Def(
        val fields: List<Field>,
        val bigEndian: Boolean,
        val developerSizes: List<Int>,
    )

    private val data = ByteArrayOutputStream()
    private val defs = HashMap<Int, Def>()

    fun define(
        local: Int,
        global: Int,
        fields: List<Field>,
        bigEndian: Boolean = false,
        developerSizes: List<Int> = emptyList(),
    ): FitWriter {
        val developer = developerSizes.isNotEmpty()
        data.write(0x40 or (if (developer) 0x20 else 0) or local)
        data.write(0)
        data.write(if (bigEndian) 1 else 0)
        int(global.toLong(), 2, bigEndian)
        data.write(fields.size)
        for (f in fields) {
            data.write(f.number)
            data.write(f.size)
            data.write(f.baseType)
        }
        if (developer) {
            data.write(developerSizes.size)
            developerSizes.forEachIndexed { i, size ->
                data.write(i)
                data.write(size)
                data.write(0)
            }
        }
        defs[local] = Def(fields, bigEndian, developerSizes)
        return this
    }

    /** A data message of local type [local]; with [compressedOffset] it gets a compressed timestamp header. */
    fun data(
        local: Int,
        vararg values: Long,
        compressedOffset: Int? = null,
    ): FitWriter {
        val def = defs.getValue(local)
        require(values.size == def.fields.size)
        if (compressedOffset != null) {
            data.write(0x80 or (local shl 5) or (compressedOffset and 0x1F))
        } else {
            data.write(local)
        }
        def.fields.forEachIndexed { i, f -> int(values[i], f.size, def.bigEndian) }
        for (size in def.developerSizes) repeat(size) { data.write(0xAB) }
        return this
    }

    fun raw(vararg bytes: Int): FitWriter {
        for (b in bytes) data.write(b)
        return this
    }

    private fun int(
        value: Long,
        size: Int,
        bigEndian: Boolean,
    ) {
        for (i in 0 until size) {
            val shift = if (bigEndian) 8 * (size - 1 - i) else 8 * i
            data.write(((value shr shift) and 0xFF).toInt())
        }
    }

    fun bytes(): ByteArray {
        val body = data.toByteArray()
        val out = ByteArrayOutputStream()
        val header = ByteArray(headerSize)
        header[0] = headerSize.toByte()
        header[1] = 0x20
        header[2] = 0x08
        header[3] = 0x08
        for (i in 0 until 4) header[4 + i] = ((body.size shr (8 * i)) and 0xFF).toByte()
        header[8] = '.'.code.toByte()
        header[9] = 'F'.code.toByte()
        header[10] = 'I'.code.toByte()
        header[11] = 'T'.code.toByte()
        if (headerSize >= 14 && headerCrc) {
            val crc = Fit.crc(header, 0, 12)
            header[12] = (crc and 0xFF).toByte()
            header[13] = (crc shr 8).toByte()
        }
        out.write(header)
        out.write(body)
        val all = out.toByteArray()
        val crc = Fit.crc(all, 0, all.size)
        out.write(crc and 0xFF)
        out.write(crc shr 8)
        return out.toByteArray()
    }

    companion object {
        const val ENUM = 0x00
        const val UINT8 = 0x02
        const val UINT16 = 0x84
        const val SINT32 = 0x85
        const val UINT32 = 0x86

        val TIMESTAMP = Field(253, 4, UINT32)
        val LAT = Field(0, 4, SINT32)
        val LON = Field(1, 4, SINT32)

        /** Semicircles of [degrees]. */
        fun semicircles(degrees: Double): Long = Math.round(degrees * 2147483648.0 / 180.0) and 0xFFFFFFFFL

        /** FIT seconds of Unix [epochMs]. */
        fun fitSeconds(epochMs: Long): Long = epochMs / 1000 - Fit.EPOCH_OFFSET_S

        /** file_id type activity, local 0. */
        fun activity(
            headerSize: Int = 14,
            headerCrc: Boolean = true,
        ): FitWriter =
            FitWriter(headerSize, headerCrc)
                .define(0, 0, listOf(Field(0, 1, ENUM), Field(1, 2, UINT16)))
                .data(0, 4, 1)
    }
}
