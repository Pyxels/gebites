package de.gebites.core.story

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.squareM
import de.gebites.core.loop.LAT0
import de.gebites.core.loop.LON0
import de.gebites.core.loop.LoopClosing
import de.gebites.core.loop.LoopDetector
import de.gebites.core.loop.trackM
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a run's playback stamps in, loop by loop (Look > Motion). */
class RunPlaybackTest {
    // Lobes of 6.75 ha each, crossing at (0, 0): the figure eight closes two loops
    private val lobeA = listOf(0.0 to 0.0, 150.0 to 150.0, 300.0 to 150.0, 300.0 to -150.0, 150.0 to -150.0)
    private val lobeB = listOf(0.0 to 0.0, -150.0 to 150.0, -300.0 to 150.0, -300.0 to -150.0, -150.0 to -150.0)
    private val eight = trackM(lobeA + lobeB + (0.0 to 0.0))
    private val eightLand = LoopDetector.claimGeometry(LoopDetector.detect(eight))

    private fun square(
        side: Double,
        x: Double,
        y: Double,
    ): MultiPolygon = Geo.clean(squareM(LAT0, LON0, side, x, y))

    private fun assertDisjointAndWhole(
        loops: List<PlaybackLand>,
        land: MultiPolygon,
    ) {
        val parts = loops.map { it.land }
        val sum = parts.sumOf { Areas.m2(it) }
        assertEquals(Areas.m2(land), sum, Areas.m2(land) * 0.001)
        assertEquals(Areas.m2(land), Areas.m2(Geo.unionAll(parts)), Areas.m2(land) * 0.001)
    }

    @Test
    fun eachLoopStampsInWhereTheDotClosesIt() {
        val loops = playbackLandsOf(eight, emptyList(), false, eightLand)
        assertEquals(2, loops.size)
        assertTrue(loops[0].index < loops[1].index)
        assertTrue(loops[1].index < eight.size)
        assertEquals(67_500.0, Areas.m2(loops[0].land), 67_500.0 * 0.03)
        assertEquals(67_500.0, Areas.m2(loops[1].land), 67_500.0 * 0.03)
        assertDisjointAndWhole(loops, eightLand)
    }

    @Test
    fun landNoLoopAddedGoesWithTheLast() {
        // A strip beside the first lobe the claim moved by rule 33
        val runLand = Geo.union(eightLand, square(40.0, 300.0, -20.0))
        val loops = playbackLandsOf(eight, emptyList(), false, runLand)
        assertEquals(2, loops.size)
        assertEquals(67_500.0 + 1_600.0, Areas.m2(loops[1].land), 67_500.0 * 0.03)
        assertDisjointAndWhole(loops, runLand)
    }

    @Test
    fun theLineBackOfARunClosedByHandClosesAtItsEnd() {
        val u = trackM(listOf(0.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0, 0.0 to 300.0))
        val land = Geo.unionAll(LoopClosing.of(u).closingLoops.map { it.geometry })
        assertTrue(Areas.m2(land) > 80_000)
        val loops = playbackLandsOf(u, emptyList(), true, land)
        assertEquals(listOf(u.size), loops.map { it.index })
        assertDisjointAndWhole(loops, land)
        // Not closed by hand: the land still plays, at the end
        assertEquals(listOf(u.size), playbackLandsOf(u, emptyList(), false, land).map { it.index })
    }

    @Test
    fun nothingWithoutPointsOrLand() {
        assertTrue(playbackLandsOf(emptyList(), emptyList(), false, eightLand).isEmpty())
        assertTrue(playbackLandsOf(eight, emptyList(), false, Geo.EMPTY).isEmpty())
    }
}
