package de.gebites.core.territory

import de.gebites.core.geo.Geo
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.impl.CoordinateArraySequence
import java.security.MessageDigest
import java.util.IdentityHashMap

/** The bytes of one position of a ring: two doubles. */
private const val POSITION_BYTES = 16

/** The fewest positions of a ring (a triangle, closed). */
private const val MIN_RING = 4

/** A snapshot that cannot be read: cut short, or holding what no writer writes. */
internal class SnapshotFormatException(
    message: String,
) : RuntimeException(message)

/**
 * Writes the bytes of a [WorldSnapshot]: big endian, counts as varints, doubles by their raw bits (so a value comes
 * back as the very same double, never rounded again).
 *
 * Player ids, owner sets and geometries are written once and referred to by number after that: a reference is the
 * number of the value in the order of first use, and a number one past the last known is followed by the value
 * itself. Geometries are told apart by identity, not by equality: the same geometry held in several places (the land
 * of an owner in the territory and in its checkpoints) is written once and is one object again after reading, and two
 * equal geometries stay two.
 */
internal class SnapshotWriter(
    capacity: Int = 1 shl 16,
) {
    private var bytes = ByteArray(capacity)
    private val strings = HashMap<String, Int>()
    private val ownerSets = HashMap<OwnerSet, Int>()
    private val geometries = IdentityHashMap<MultiPolygon, Int>()

    /** The number of bytes written. */
    var size = 0
        private set

    private fun room(more: Int) {
        if (size + more > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + more))
    }

    fun byte(v: Int) {
        room(1)
        bytes[size++] = v.toByte()
    }

    fun bool(v: Boolean) = byte(if (v) 1 else 0)

    fun int(v: Int) {
        room(Int.SIZE_BYTES)
        putInt(size, v)
        size += Int.SIZE_BYTES
    }

    /** Sets the four bytes at [at], written before, to [v]. */
    fun putInt(
        at: Int,
        v: Int,
    ) {
        for (k in 0 until Int.SIZE_BYTES) bytes[at + k] = (v ushr (Int.SIZE_BITS - Byte.SIZE_BITS * (k + 1))).toByte()
    }

    fun long(v: Long) {
        room(Long.SIZE_BYTES)
        for (k in 0 until Long.SIZE_BYTES) {
            bytes[size + k] = (v ushr (Long.SIZE_BITS - Byte.SIZE_BITS * (k + 1))).toByte()
        }
        size += Long.SIZE_BYTES
    }

    fun optionalLong(v: Long?) {
        bool(v != null)
        if (v != null) long(v)
    }

    fun double(v: Double) = long(v.toRawBits())

    /** A number that is never negative (a size, an index), as a varint. */
    fun count(n: Int) {
        require(n >= 0) { "a count of $n" }
        var rest = n
        while (rest >= VARINT_MORE) {
            byte((rest and VARINT_BITS) or VARINT_MORE)
            rest = rest ushr VARINT_SHIFT
        }
        byte(rest)
    }

    fun raw(b: ByteArray) {
        room(b.size)
        b.copyInto(bytes, size)
        size += b.size
    }

    /** A string by itself (not numbered): its UTF-8 bytes after their count. */
    fun text(s: String) {
        val utf8 = s.toByteArray(Charsets.UTF_8)
        count(utf8.size)
        raw(utf8)
    }

    /** A string that comes up often (a player id), numbered. */
    fun string(s: String) {
        if (reference(strings, s)) text(s)
    }

    fun owners(o: OwnerSet) {
        if (!reference(ownerSets, o)) return
        count(o.ids.size)
        o.ids.forEach(::string)
    }

    /** Player ids to doubles (areas), in the map's order. */
    fun doubles(map: Map<String, Double>) {
        count(map.size)
        for ((id, v) in map) {
            string(id)
            double(v)
        }
    }

    /** [map] in the order of its keys, each entry written by [entry]: a hash map has no order of its own to keep. */
    inline fun <K : Comparable<K>, V> sorted(
        map: Map<K, V>,
        entry: (K, V) -> Unit,
    ) {
        count(map.size)
        for (e in map.entries.sortedBy { it.key }) entry(e.key, e.value)
    }

    /** An envelope of land (it has a width and a height), or the null envelope of no land. */
    fun envelope(e: Envelope) {
        bool(e.isNull)
        if (e.isNull) return
        // Envelope's constructor orders each pair itself, which only gives the same doubles back for a real box
        check(e.minX < e.maxX && e.minY < e.maxY) { "an envelope without width or height" }
        double(e.minX)
        double(e.maxX)
        double(e.minY)
        double(e.maxY)
    }

    /**
     * A geometry as replay holds it, numbered by identity. Refuses whatever [SnapshotReader.geometry] would not build
     * the same again: another factory or grid, positions with a height or of another class than JTS's plain one.
     */
    fun geometry(g: MultiPolygon) {
        if (!reference(geometries, g)) return
        check(g.factory === Geo.FACTORY) { "a geometry of another factory" }
        count(g.numGeometries)
        for (n in 0 until g.numGeometries) {
            val p = g.getGeometryN(n) as Polygon
            // The polygons of a fixed claim may come from a factory of their own, on the same grid
            check(p.precisionModel == Geo.PRECISION) { "a polygon on another grid" }
            count(1 + p.numInteriorRing)
            ring(p.exteriorRing)
            for (h in 0 until p.numInteriorRing) ring(p.getInteriorRingN(h))
        }
    }

    private fun ring(r: LinearRing) {
        val seq = r.coordinateSequence
        check(seq is CoordinateArraySequence && seq.dimension == XYZ && seq.measures == 0) { "an unusual ring" }
        val n = seq.size()
        check(n >= MIN_RING) { "a ring of $n positions" }
        count(n)
        room(n * POSITION_BYTES)
        for (i in 0 until n) {
            val c = seq.getCoordinate(i)
            check(c.javaClass == Coordinate::class.java && c.z.isNaN()) { "a position that is not plain x and y" }
            double(c.x)
            double(c.y)
        }
    }

    /** Writes the number of [value] in [known]; true when it is new, so the value itself has to follow. */
    private fun <T> reference(
        known: MutableMap<T, Int>,
        value: T,
    ): Boolean {
        val n = known[value]
        count(n ?: known.size)
        if (n != null) return false
        known[value] = known.size
        return true
    }

    /** Feeds the bytes written so far to [digest] and starts over (for writing without numbered values only). */
    fun drainTo(digest: MessageDigest) {
        digest.update(bytes, 0, size)
        size = 0
    }

    /** The CRC32 of the bytes written so far. */
    fun crc32(): Int = crc32(bytes, size)

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    companion object {
        const val VARINT_SHIFT = 7
        const val VARINT_MORE = 1 shl VARINT_SHIFT
        const val VARINT_BITS = VARINT_MORE - 1

        /** The dimension of a sequence of JTS's plain coordinates (x, y and an unused z). */
        const val XYZ = 3

        /** The CRC32 of the first [length] of [bytes]. */
        fun crc32(
            bytes: ByteArray,
            length: Int,
        ): Int =
            java.util.zip
                .CRC32()
                .also { it.update(bytes, 0, length) }
                .value
                .toInt()
    }
}

/**
 * Reads what a [SnapshotWriter] wrote, from [start] to [end] of [bytes]. Anything else ends in a
 * [SnapshotFormatException] (or another [RuntimeException] of JTS for a ring it refuses): the caller takes every one
 * of them as an unreadable snapshot.
 */
internal class SnapshotReader(
    private val bytes: ByteArray,
    start: Int,
    private val end: Int,
) {
    private var at = start
    private val strings = ArrayList<String>()
    private val ownerSets = ArrayList<OwnerSet>()
    private val geometries = ArrayList<MultiPolygon>()

    val atEnd: Boolean get() = at == end

    /** Ends the reading unless [ok]: the snapshot holds what no writer writes. */
    inline fun expect(
        ok: Boolean,
        what: () -> String,
    ) {
        if (!ok) throw SnapshotFormatException(what())
    }

    private fun need(more: Long) = expect(more <= end - at) { "cut short" }

    fun byte(): Int {
        need(1)
        return bytes[at++].toInt() and BYTE
    }

    fun bool(): Boolean {
        val v = byte()
        expect(v <= 1) { "a flag of $v" }
        return v == 1
    }

    fun int(): Int {
        need(Int.SIZE_BYTES.toLong())
        return intAt(bytes, at).also { at += Int.SIZE_BYTES }
    }

    fun long(): Long {
        need(Long.SIZE_BYTES.toLong())
        var v = 0L
        for (k in 0 until Long.SIZE_BYTES) v = (v shl Byte.SIZE_BITS) or (bytes[at + k].toLong() and BYTE.toLong())
        at += Long.SIZE_BYTES
        return v
    }

    fun optionalLong(): Long? = if (bool()) long() else null

    fun double(): Double = Double.fromBits(long())

    /** A number that is never negative, see [SnapshotWriter.count]. */
    fun number(): Int {
        var v = 0L
        var shift = 0
        while (true) {
            expect(shift < Int.SIZE_BITS) { "a count too long" }
            val b = byte()
            v = v or ((b and SnapshotWriter.VARINT_BITS).toLong() shl shift)
            if (b < SnapshotWriter.VARINT_MORE) break
            shift += SnapshotWriter.VARINT_SHIFT
        }
        expect(v <= Int.MAX_VALUE) { "a count too large" }
        return v.toInt()
    }

    /**
     * The count of things that follow, each of at least one byte: never more than the bytes left, so a broken count
     * cannot ask for a huge list.
     */
    fun count(): Int = number().also { need(it.toLong()) }

    fun raw(n: Int): ByteArray {
        need(n.toLong())
        return bytes.copyOfRange(at, at + n).also { at += n }
    }

    fun text(): String = String(raw(count()), Charsets.UTF_8)

    fun string(): String = referred(strings, ::text)

    fun owners(): OwnerSet = referred(ownerSets) { OwnerSet.of(List(count()) { string() }) }

    /** Player ids to doubles in the order written. */
    fun doubles(): LinkedHashMap<String, Double> {
        val out = LinkedHashMap<String, Double>()
        repeat(count()) { out[string()] = double() }
        return out
    }

    fun envelope(): Envelope {
        if (bool()) return Envelope()
        val minX = double()
        val maxX = double()
        val minY = double()
        val maxY = double()
        expect(minX < maxX && minY < maxY) { "an envelope without width or height" }
        return Envelope(minX, maxX, minY, maxY)
    }

    /**
     * A geometry, built as replay builds its own (the factory, plain positions without a height), from the very
     * doubles written: not through JTS's readers, which put every position on the grid again.
     */
    fun geometry(): MultiPolygon =
        referred(geometries) {
            val polygons =
                Array(count()) {
                    val rings = count()
                    expect(rings >= 1) { "a polygon without a shell" }
                    val shell = ring()
                    Geo.FACTORY.createPolygon(shell, Array(rings - 1) { ring() })
                }
            Geo.FACTORY.createMultiPolygon(polygons)
        }

    private fun ring(): LinearRing {
        val n = number()
        expect(n >= MIN_RING) { "a ring of $n positions" }
        need(n.toLong() * POSITION_BYTES)
        return Geo.FACTORY.createLinearRing(Array(n) { Coordinate(double(), double()) })
    }

    /** The value of the number read: one of [known], or the next one, which follows and is read by [next]. */
    private inline fun <T> referred(
        known: MutableList<T>,
        next: () -> T,
    ): T {
        val n = number()
        expect(n <= known.size) { "a reference to nothing" }
        if (n < known.size) return known[n]
        // Read first: the value may hold references of its own (an owner set its ids)
        return next().also { known += it }
    }

    companion object {
        private const val BYTE = 0xff

        /** The big endian int at [at] of [bytes]. */
        fun intAt(
            bytes: ByteArray,
            at: Int,
        ): Int {
            var v = 0
            for (k in 0 until Int.SIZE_BYTES) v = (v shl Byte.SIZE_BITS) or (bytes[at + k].toInt() and BYTE)
            return v
        }
    }
}
