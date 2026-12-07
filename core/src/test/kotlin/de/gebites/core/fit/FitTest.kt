package de.gebites.core.fit

import de.gebites.core.fit.FitWriter.Companion.LAT
import de.gebites.core.fit.FitWriter.Companion.LON
import de.gebites.core.fit.FitWriter.Companion.SINT32
import de.gebites.core.fit.FitWriter.Companion.TIMESTAMP
import de.gebites.core.fit.FitWriter.Companion.UINT8
import de.gebites.core.fit.FitWriter.Companion.fitSeconds
import de.gebites.core.fit.FitWriter.Companion.semicircles
import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FitTest {
    private val t0 = Instant.parse("2026-12-06T18:14:44Z").toEpochMilli()
    private val s0 = fitSeconds(t0)

    private fun FitWriter.records(
        count: Int,
        from: Int = 0,
        local: Int = 1,
    ): FitWriter {
        for (i in from until from + count) {
            data(local, s0 + i, semicircles(50.1 + i * 0.0001), semicircles(8.6 + i * 0.0001))
        }
        return this
    }

    private fun FitWriter.recordDef(local: Int = 1): FitWriter = define(local, 20, listOf(TIMESTAMP, LAT, LON))

    private fun FitWriter.eventDef(local: Int = 2): FitWriter =
        define(local, 21, listOf(TIMESTAMP, FitWriter.Field(0, 1, 0), FitWriter.Field(1, 1, 0)))

    private fun simple(
        headerSize: Int = 14,
        headerCrc: Boolean = true,
    ): ByteArray =
        FitWriter
            .activity(headerSize, headerCrc)
            .recordDef()
            .records(3)
            .bytes()

    private fun reason(bytes: ByteArray) = assertFailsWith<FitException> { Fit.decode(bytes) }.reason

    private fun assertNear(
        expected: Double,
        actual: Double,
    ) = assertTrue(kotlin.math.abs(expected - actual) < 1e-6, "$expected vs $actual")

    @Test
    fun recordsGiveDegreesAndTimes() {
        val fit = Fit.decode(simple())
        assertEquals(3, fit.points.size)
        assertNear(50.1, fit.points[0].lat)
        assertNear(8.6, fit.points[0].lon)
        assertNear(50.1002, fit.points[2].lat)
        assertEquals(listOf(t0, t0 + 1000, t0 + 2000), fit.points.map { it.tMs })
        assertTrue(fit.points.all { it.acc == null })
        assertEquals(emptyList(), fit.segmentStarts)
        assertNull(fit.sport)
    }

    @Test
    fun negativeSemicirclesAndTheEpoch() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .data(1, 0, semicircles(-33.9), semicircles(-151.2))
                .bytes()
        val p = Fit.decode(bytes).points.single()
        assertNear(-33.9, p.lat)
        assertNear(-151.2, p.lon)
        assertEquals(Instant.parse("1989-12-31T00:00:00Z").toEpochMilli(), p.tMs)
    }

    @Test
    fun crcIsCrc16Arc() {
        val check = "123456789".toByteArray()
        assertEquals(0xBB3D, Fit.crc(check, 0, check.size))
    }

    @Test
    fun headerVariants() {
        assertEquals(3, Fit.decode(simple(headerSize = 12)).points.size)
        assertEquals(3, Fit.decode(simple(headerSize = 14, headerCrc = false)).points.size)
        assertEquals(3, Fit.decode(simple(headerSize = 14, headerCrc = true)).points.size)
        // A longer header of a future version: its size is the data offset
        assertEquals(3, Fit.decode(simple(headerSize = 16, headerCrc = true)).points.size)
        assertEquals(3, Fit.decode(simple(headerSize = 13)).points.size)
        val short = simple(headerSize = 12)
        short[0] = 11
        assertEquals(FitException.Reason.NotFit, reason(short))
    }

    @Test
    fun badHeaderCrc() {
        val bytes = simple()
        bytes[12] = (bytes[12] + 1).toByte()
        assertEquals(FitException.Reason.BadCrc, reason(bytes))
    }

    @Test
    fun badFileCrc() {
        val bytes = simple()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte()
        assertEquals(FitException.Reason.BadCrc, reason(bytes))
        val flipped = simple()
        flipped[20] = (flipped[20].toInt() xor 0x10).toByte()
        assertEquals(FitException.Reason.BadCrc, reason(flipped))
    }

    @Test
    fun truncated() {
        val bytes = simple()
        assertEquals(FitException.Reason.Truncated, reason(bytes.copyOf(bytes.size - 1)))
        assertEquals(FitException.Reason.Truncated, reason(bytes.copyOf(13)))
        assertEquals(FitException.Reason.Truncated, reason(bytes.copyOf(5)))
    }

    @Test
    fun notFit() {
        assertEquals(FitException.Reason.NotFit, reason(ByteArray(0)))
        assertEquals(FitException.Reason.NotFit, reason("<gpx></gpx>     ".toByteArray()))
        val bytes = simple()
        bytes[9] = 'X'.code.toByte()
        assertEquals(FitException.Reason.NotFit, reason(bytes))
        assertTrue(Fit.hasSignature(simple()))
    }

    @Test
    fun otherFileTypesAreRefused() {
        val course =
            FitWriter()
                .define(0, 0, listOf(FitWriter.Field(0, 1, 0)))
                .data(0, 6)
                .recordDef()
                .records(2)
                .bytes()
        assertEquals(FitException.Reason.NotActivity, reason(course))
    }

    @Test
    fun undefinedLocalTypeIsMalformed() {
        val bytes = FitWriter.activity().raw(0x05, 1, 2, 3).bytes()
        assertEquals(FitException.Reason.Malformed, reason(bytes))
    }

    @Test
    fun recordRunningPastTheDataIsTruncated() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .raw(0x01, 1, 2, 3)
                .bytes()
        assertEquals(FitException.Reason.Truncated, reason(bytes))
    }

    @Test
    fun compressedTimestamps() {
        // A full timestamp ending in 0x1D, then offsets 0x1E, 0x1F and 0x02 (rolled over: +0x20)
        val base = (s0 and 0x1FL.inv()) + 0x1D
        val bytes =
            FitWriter
                .activity()
                .recordDef(1)
                .define(2, 20, listOf(LAT, LON))
                .data(1, base, semicircles(50.0), semicircles(8.0))
                .data(2, semicircles(50.001), semicircles(8.0), compressedOffset = 0x1E)
                .data(2, semicircles(50.002), semicircles(8.0), compressedOffset = 0x1F)
                .data(2, semicircles(50.003), semicircles(8.0), compressedOffset = 0x02)
                .bytes()
        val times = Fit.decode(bytes).points.map { (it.tMs / 1000) - Fit.EPOCH_OFFSET_S - base }
        assertEquals(listOf(0L, 1L, 2L, 5L), times)
    }

    @Test
    fun compressedTimestampWithoutAFullOneIsMalformed() {
        val bytes =
            FitWriter
                .activity()
                .define(2, 20, listOf(LAT, LON))
                .data(2, 1, 1, compressedOffset = 3)
                .bytes()
        assertEquals(FitException.Reason.Malformed, reason(bytes))
    }

    @Test
    fun bigEndianDefinitions() {
        val bytes =
            FitWriter
                .activity()
                .define(1, 20, listOf(TIMESTAMP, LAT, LON), bigEndian = true)
                .records(2)
                .bytes()
        val fit = Fit.decode(bytes)
        assertNear(50.1001, fit.points[1].lat)
        assertNear(8.6001, fit.points[1].lon)
        assertEquals(t0 + 1000, fit.points[1].tMs)
    }

    @Test
    fun developerFieldsAndUnknownMessagesAreSkipped() {
        val bytes =
            FitWriter
                .activity()
                .define(3, 0xFF00, listOf(FitWriter.Field(7, 3, 0x0D), FitWriter.Field(9, 1, UINT8)))
                .data(3, 0x123456, 7)
                .define(
                    1,
                    20,
                    listOf(TIMESTAMP, FitWriter.Field(2, 2, 0x84), LAT, FitWriter.Field(13, 1, 0x01), LON),
                    developerSizes = listOf(4, 1),
                ).data(1, s0, 500, semicircles(50.1), 20, semicircles(8.6))
                .data(1, s0 + 1, 500, semicircles(50.2), 20, semicircles(8.7))
                .data(3, 1, 2)
                .bytes()
        val fit = Fit.decode(bytes)
        assertEquals(2, fit.points.size)
        assertNear(50.2, fit.points[1].lat)
        assertNear(8.7, fit.points[1].lon)
    }

    @Test
    fun localTypeRedefinedMidFile() {
        val bytes =
            FitWriter
                .activity()
                .recordDef(1)
                .records(2)
                .define(1, 0xFF01, listOf(FitWriter.Field(0, 4, SINT32)))
                .data(1, 99)
                .define(1, 20, listOf(LAT, LON, TIMESTAMP))
                .data(1, semicircles(51.0), semicircles(9.0), s0 + 10)
                .bytes()
        val fit = Fit.decode(bytes)
        assertEquals(3, fit.points.size)
        assertNear(51.0, fit.points[2].lat)
        assertEquals(t0 + 10_000, fit.points[2].tMs)
    }

    @Test
    fun invalidPositionsAreDropped() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .data(1, s0, 0x7FFFFFFF, 0x7FFFFFFF)
                .data(1, s0 + 1, semicircles(50.1), 0x7FFFFFFF)
                .data(1, s0 + 2, semicircles(50.1), semicircles(8.6))
                .data(1, 0xFFFFFFFF, semicircles(50.1), semicircles(8.6))
                .bytes()
        val fit = Fit.decode(bytes)
        // Only the third has a position and a time; a record with an invalid timestamp is dropped
        assertEquals(listOf(t0 + 2000), fit.points.map { it.tMs })
    }

    @Test
    fun timerStopAndStartBeginSegments() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .eventDef()
                .data(2, s0, 0, 0)
                .records(3)
                .data(2, s0 + 3, 0, 1)
                // Points without a position after the start do not take the segment start
                .data(2, s0 + 60, 0, 0)
                .data(1, s0 + 60, 0x7FFFFFFF, 0x7FFFFFFF)
                .records(2, from = 61)
                .data(2, s0 + 70, 0, 4)
                .data(2, s0 + 80, 0, 0)
                .records(2, from = 81)
                // A stop with no start after it ends the file without a new segment
                .data(2, s0 + 90, 0, 1)
                .bytes()
        val fit = Fit.decode(bytes)
        assertEquals(7, fit.points.size)
        assertEquals(listOf(3, 5), fit.segmentStarts)
        assertEquals(listOf(3, 2, 2), fit.segments.map { it.size })
    }

    @Test
    fun otherEventsDoNotSplit() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .eventDef()
                .records(2)
                .data(2, s0 + 2, 9, 1)
                .data(2, s0 + 2, 9, 0)
                .records(2, from = 3)
                .bytes()
        assertEquals(emptyList(), Fit.decode(bytes).segmentStarts)
    }

    @Test
    fun sessionSportIsRead() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .records(2)
                .define(4, 18, listOf(TIMESTAMP, FitWriter.Field(5, 1, 0), FitWriter.Field(6, 1, 0)))
                .data(4, s0 + 2, 17, 0)
                .bytes()
        assertEquals(17, Fit.decode(bytes).sport)
    }

    @Test
    fun recordsWithoutPositionsGiveNoPoints() {
        val bytes =
            FitWriter
                .activity()
                .define(1, 20, listOf(TIMESTAMP, FitWriter.Field(3, 1, UINT8)))
                .data(1, s0, 120)
                .data(1, s0 + 1, 121)
                .bytes()
        val fit = Fit.decode(bytes)
        assertEquals(emptyList(), fit.points)
        assertEquals(emptyList(), fit.segments)
    }

    @Test
    fun truncationsAndCorruptionsOnlyEverThrowFitException() {
        val bytes =
            FitWriter
                .activity()
                .recordDef()
                .eventDef()
                .define(2, 20, listOf(LAT, LON))
                .records(20)
                .data(2, semicircles(50.0), semicircles(8.0), compressedOffset = 3)
                .bytes()
        val random = Random(42)
        repeat(2000) {
            val cut = bytes.copyOf(random.nextInt(bytes.size))
            try {
                Fit.decode(cut)
            } catch (_: FitException) {
            }
        }
        // Corrupted data with a recomputed CRC: the reader still fails only with FitException
        repeat(2000) {
            val bad = bytes.copyOf()
            val i = 14 + random.nextInt(bad.size - 16)
            bad[i] = random.nextInt(256).toByte()
            val crc = Fit.crc(bad, 0, bad.size - 2)
            bad[bad.size - 2] = (crc and 0xFF).toByte()
            bad[bad.size - 1] = (crc shr 8).toByte()
            try {
                Fit.decode(bad)
            } catch (_: FitException) {
            }
        }
    }
}
