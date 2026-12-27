package de.gebites.core.geo

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.noding.NodedSegmentString
import org.locationtech.jts.noding.Noder
import org.locationtech.jts.noding.SegmentString
import org.locationtech.jts.noding.snapround.SnapRoundingNoder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [GridNoder] must give what JTS's own snap rounding gives, to the last bit and in the same order. */
class GridNoderTest {
    /** The noded lines by the raw bits of their positions, each with the line it comes from. */
    private fun noded(
        noder: Noder,
        lines: List<List<Coordinate>>,
    ): List<String> {
        noder.computeNodes(lines.mapIndexed { i, l -> NodedSegmentString(l.map { it.copy() }.toTypedArray(), i) })
        return noder.nodedSubstrings.map { s ->
            s as SegmentString
            "${s.data}:" + s.coordinates.joinToString { "${it.x.toRawBits()} ${it.y.toRawBits()}" }
        }
    }

    private fun assertSame(
        pm: PrecisionModel,
        lines: List<List<Coordinate>>,
        what: String,
    ): Int {
        val expected = noded(SnapRoundingNoder(pm), lines)
        assertEquals(expected, noded(GridNoder(pm), lines), what)
        return expected.size
    }

    /** Lines of [size] cells across on [pm]: walks, on the grid and off it, that share corners and run on each other. */
    private fun lines(
        random: Random,
        pm: PrecisionModel,
        size: Int,
        origin: Coordinate,
    ): List<List<Coordinate>> {
        val seen = ArrayList<Coordinate>()
        val cell = 1 / pm.scale
        val offGrid = random.nextBoolean()

        fun position(): Coordinate {
            val kind = random.nextInt(10)
            if (kind < 2 && seen.isNotEmpty()) return seen.random(random).copy()
            if (kind == 2 && seen.isNotEmpty()) {
                // A hair or a cell beside another one: near vertices, and pixels a line only just passes
                val by = cell * listOf(1.0, 0.5, 0.01, 0.009, 1e-4).random(random)
                return seen.random(random).let { Coordinate(it.x + by, it.y - by * random.nextInt(2)) }
            }
            if (kind == 3 && seen.size > 1) {
                // On the way between two others
                val a = seen.random(random)
                val b = seen.random(random)
                return Coordinate((a.x + b.x) / 2, (a.y + b.y) / 2)
            }
            val c =
                Coordinate(
                    origin.x + random.nextDouble(size.toDouble()) * cell,
                    origin.y + random.nextDouble(size.toDouble()) * cell,
                )
            if (!offGrid) pm.makePrecise(c)
            return c
        }
        return List(random.nextInt(1, 6)) {
            val line = List(random.nextInt(2, 30)) { position().also(seen::add) }
            if (random.nextBoolean()) line + line.first().copy() else line
        }
    }

    @Test
    fun nodesRandomLinesAsJtsDoes() {
        val random = Random(1)
        var pieces = 0
        for (n in 0 until 6_000) {
            val (pm, origin) =
                when (n % 3) {
                    0 -> Geo.PRECISION to Coordinate(8.6, 50.1)
                    1 -> ThinStrips.PRECISION to Coordinate(-300.0, -200.0)
                    else -> PrecisionModel(1.0) to Coordinate(-20.0, 0.0)
                }
            val size = listOf(6, 40, 1_000, 100_000).random(random)
            pieces += assertSame(pm, lines(random, pm, size, origin), "log $n, $size cells")
        }
        assertTrue(pieces > 100_000, "only $pieces pieces: the lines hardly cross")
    }

    @Test
    fun nodesLinesWithoutExtentAsJtsDoes() {
        val pm = Geo.PRECISION
        val p = Coordinate(8.6, 50.1)
        val near = Coordinate(8.6 + 1e-9, 50.1)
        val east = Coordinate(8.7, 50.1)
        val north = Coordinate(8.6, 50.2)
        assertSame(pm, emptyList(), "nothing")
        assertSame(pm, listOf(listOf(p, near)), "within one cell")
        assertSame(pm, listOf(listOf(p, p, east, east, p)), "repeated positions")
        assertSame(pm, listOf(listOf(p, east), listOf(east, p), listOf(Coordinate(8.65, 50.1), p)), "a row")
        assertSame(pm, listOf(listOf(p, north), listOf(north, Coordinate(8.6, 50.15))), "a column")
    }
}
