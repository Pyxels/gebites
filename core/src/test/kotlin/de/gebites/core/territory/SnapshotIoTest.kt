package de.gebites.core.territory

import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.CoordinateXY
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What [SnapshotWriter] writes, [SnapshotReader] reads back as the very same values. */
class SnapshotIoTest {
    private fun reader(out: SnapshotWriter) = SnapshotReader(out.toByteArray(), 0, out.size)

    /** A square with a square hole, from [x]/[y], by the positions given (not put on the grid). */
    private fun land(
        x: Double,
        y: Double,
        factory: GeometryFactory = Geo.FACTORY,
        position: (Double, Double) -> Coordinate = ::Coordinate,
    ): MultiPolygon {
        fun ring(
            from: Double,
            to: Double,
        ) = factory.createLinearRing(
            arrayOf(
                position(x + from, y + from),
                position(x + to, y + from),
                position(x + to, y + to),
                position(x + from, y + to),
                position(x + from, y + from),
            ),
        )
        val holed = factory.createPolygon(ring(0.0, 0.9), arrayOf(ring(0.3, 0.6)))
        return factory.createMultiPolygon(arrayOf(holed, factory.createPolygon(ring(2.0, 3.0))))
    }

    @Test
    fun numbersComeBackAsWritten() {
        val counts = listOf(0, 1, 127, 128, 255, 16_383, 16_384, 2_097_151, 2_097_152, 268_435_456, Int.MAX_VALUE)
        val longs = listOf(0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE, 1_765_324_800_000L)
        // Among them doubles that differ only in their bits
        val doubles =
            listOf(0.0, -0.0, 1e-7, 8.6000000499999, Double.MIN_VALUE, Double.NaN, Double.fromBits(0x7ff8000000000001L))
        val out = SnapshotWriter(capacity = 1)
        counts.forEach(out::count)
        longs.forEach(out::long)
        longs.forEach(out::optionalLong)
        out.optionalLong(null)
        doubles.forEach(out::double)
        out.int(-7)
        out.bool(true)
        out.bool(false)
        out.text("grüße ☂")
        out.text("")
        val input = reader(out)
        assertEquals(counts, counts.map { input.number() })
        assertEquals(longs, longs.map { input.long() })
        assertEquals(longs, longs.map { input.optionalLong() })
        assertEquals(null, input.optionalLong())
        assertEquals(doubles.map { it.toRawBits() }, doubles.map { input.double().toRawBits() })
        assertEquals(-7, input.int())
        assertEquals(listOf(true, false), listOf(input.bool(), input.bool()))
        assertEquals("grüße ☂", input.text())
        assertEquals("", input.text())
        assertTrue(input.atEnd)
        assertFailsWith<IllegalArgumentException> { SnapshotWriter().count(-1) }
    }

    @Test
    fun idsAndOwnerSetsAreWrittenOnce() {
        val a = "0d9f1a52-6c1b-4a8e-9c53-1b2f6f0e7a11"
        val b = "7b0c2f6e-93d4-4f0a-8a55-5e1c9d3b2c40"
        val out = SnapshotWriter()
        out.string(a)
        val one = out.size
        repeat(10) { out.string(a) }
        // Each further use is one byte
        assertEquals(one + 10, out.size)
        val sets = listOf(OwnerSet.of(a, b), OwnerSet.solo(b), OwnerSet.of(b, a), OwnerSet.solo(a), OwnerSet.solo(b))
        sets.forEach(out::owners)
        out.doubles(linkedMapOf(b to 2.5, a to -0.0))
        out.doubles(emptyMap())
        val input = reader(out)
        repeat(11) { assertEquals(a, input.string()) }
        assertEquals(sets, sets.map { input.owners() })
        assertEquals(listOf(b to 2.5, a to -0.0), input.doubles().toList())
        assertTrue(input.doubles().isEmpty())
        assertTrue(input.atEnd)
    }

    @Test
    fun hashMapsAreWrittenInTheOrderOfTheirKeys() {
        // Two maps with the same entries in another order of their own
        val put = HashMap<Long, String>()
        for (k in listOf(33L, 1L, 17L)) put[k] = "v$k"
        val other = HashMap<Long, String>(64)
        for (k in listOf(17L, 33L, 1L)) other[k] = "v$k"

        fun written(map: Map<Long, String>) =
            SnapshotWriter()
                .also { out ->
                    out.sorted(map) { k, v ->
                        out.long(k)
                        out.text(v)
                    }
                }.toByteArray()
                .toList()
        assertEquals(written(put), written(other))
    }

    @Test
    fun geometryComesBackToTheBitAndTheSameObjectStaysOne() {
        // Positions off the grid: read back as they are, not put on it
        val a = land(8.60000004999, 50.10000001234)
        val equal = land(8.60000004999, 50.10000001234)
        val b = land(-0.0, 1e-9)
        val out = SnapshotWriter()
        listOf(a, b, a, equal, Geo.EMPTY, a, Geo.EMPTY).forEach(out::geometry)
        val input = reader(out)
        val read = List(7) { input.geometry() }
        assertTrue(input.atEnd)
        assertEquals(listOf(a, b, a, equal, Geo.EMPTY, a, Geo.EMPTY).map(::bits), read.map(::bits))
        assertSame(read[0], read[2])
        assertSame(read[0], read[5])
        assertSame(read[4], read[6])
        // Equal is not the same: two objects stay two
        assertNotSame(read[0], read[3])
        for (g in read) {
            assertSame(Geo.FACTORY, g.factory)
            assertEquals(a.srid, g.srid)
        }
        assertEquals(a.envelopeInternal, read[0].envelopeInternal)
        assertTrue(a.equalsExact(read[0]))
    }

    @Test
    fun aClaimThatHadToBeFixedIsWrittenAsItIs() {
        // A ring that crosses itself: reading it as a claim fixes it and puts the crossing on the grid
        val ring = listOf(8.6 to 50.1, 8.602 to 50.1007, 8.602 to 50.1, 8.6 to 50.1011, 8.6 to 50.1)
        val fixed = GeoCodec.fromCoords(listOf(listOf(ring.map { (lon, lat) -> listOf(lon, lat) })))
        assertEquals(2, fixed.numGeometries)
        val out = SnapshotWriter()
        out.geometry(fixed)
        val read = reader(out).geometry()
        assertEquals(bits(fixed), bits(read))
        assertTrue(fixed.equalsExact(read))
    }

    @Test
    fun geometryThatWouldNotComeBackExactlyIsRefused() {
        // Another factory, positions with a height, positions of another class
        val foreign = land(1.0, 2.0, GeometryFactory())
        val high = land(1.0, 2.0) { x, y -> Coordinate(x, y, 5.0) }
        val flat = land(1.0, 2.0) { x, y -> CoordinateXY(x, y) }
        for (g in listOf(foreign, high, flat)) assertFailsWith<IllegalStateException> { SnapshotWriter().geometry(g) }
        SnapshotWriter().geometry(land(1.0, 2.0))
    }

    @Test
    fun envelopesComeBackAsTheyAre() {
        val envelopes = listOf(Envelope(), Envelope(8.6, 8.7, 50.1, 50.2), Envelope(-1e-7, 0.0, -0.5, 1e-7))
        val out = SnapshotWriter()
        envelopes.forEach(out::envelope)
        val input = reader(out)
        val read = envelopes.map { input.envelope() }
        assertEquals(envelopes, read)
        assertTrue(read[0].isNull)
        // Land has a width and a height: a box without is not written
        assertFailsWith<IllegalStateException> { SnapshotWriter().envelope(Envelope(1.0, 1.0, 2.0, 3.0)) }
    }

    @Test
    fun whatNoWriterWritesIsRefused() {
        fun refused(
            vararg bytes: Int,
            read: (SnapshotReader) -> Any?,
        ) {
            val input = SnapshotReader(ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size)
            assertFailsWith<SnapshotFormatException> { read(input) }
        }
        // Cut short
        refused { it.byte() }
        refused(1, 2, 3) { it.int() }
        refused(1, 2, 3, 4, 5, 6, 7) { it.long() }
        refused(0x80) { it.number() }
        // A count of more than an int, a count of more things than bytes are left
        refused(0xff, 0xff, 0xff, 0xff, 0x7f) { it.number() }
        refused(0xff, 0xff, 0xff, 0xff, 0xff, 0x01) { it.number() }
        refused(5, 1, 2) { it.count() }
        refused(9, 1, 2) { it.text() }
        // A flag that is neither, a reference past the next one
        refused(2) { it.bool() }
        refused(1) { it.string() }
        refused(3) { it.owners() }
        refused(1) { it.geometry() }
        // A polygon without rings, a ring of three positions, a ring of more positions than there are bytes
        refused(0, 1, 0) { it.geometry() }
        refused(0, 1, 1, 3) { it.geometry() }
        refused(0, 1, 1, 0x7f) { it.geometry() }
        // An envelope the wrong way round
        val out = SnapshotWriter()
        out.bool(false)
        listOf(2.0, 1.0, 0.0, 1.0).forEach(out::double)
        assertFailsWith<SnapshotFormatException> { reader(out).envelope() }
    }

    @Test
    fun aRingThatDoesNotCloseIsRefusedByJts() {
        val out = SnapshotWriter()
        out.count(0)
        out.count(1)
        out.count(1)
        out.count(4)
        repeat(8) { out.double(it.toDouble()) }
        assertFailsWith<IllegalArgumentException> { reader(out).geometry() }
    }
}
