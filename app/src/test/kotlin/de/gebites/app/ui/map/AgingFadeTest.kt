package de.gebites.app.ui.map

import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.argbToHex
import de.gebites.core.PlayerPalette
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.AgedLand
import de.gebites.core.territory.LandPiece
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.Coordinate
import org.maplibre.geojson.LineString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Aging (Look > Motion), timed as on the web (web/src/aging.test.ts). */
class AgingFadeTest {
    private val w = 8.0
    private val s = 50.0
    private val e = 8.0014
    private val n = 50.0009

    /** About 100 m of land that went from [from] to [to], its east side its new border. */
    private fun aged(
        from: Int = 100,
        to: Int = 75,
        dx: Double = 0.0,
    ): AgedLand {
        val ring = listOf(listOf(w + dx, s), listOf(e + dx, s), listOf(e + dx, n), listOf(w + dx, n), listOf(w + dx, s))
        val edge = Geo.FACTORY.createLineString(arrayOf(Coordinate(e + dx, s), Coordinate(e + dx, n)))
        return AgedLand(
            OwnerSet.solo("ann"),
            GeoCodec.fromCoords(listOf(listOf(ring))),
            from,
            to,
            Geo.FACTORY.createMultiLineString(arrayOf(edge)),
        )
    }

    private val ann = OwnerGroupUi("ann", listOf(OwnerUi("ann", "Ann", 0, true)))
    private val us = OwnerGroupUi("ann+bob", listOf(OwnerUi("ann", "Ann", 0, true), OwnerUi("bob", "Bob", 1, false)))

    @Test
    fun theOldLookGivesWayAndTheBorderDrawsIn() {
        assertNull(agingFrame(-1))
        val first = assertNotNull(agingFrame(0))
        assertEquals(1.0, first.old, 1e-9)
        assertEquals(0.0, first.drawn, 1e-9)
        // Ease out: more than half way at half time
        assertTrue(assertNotNull(agingFrame(AGING_MS / 2)).drawn > 0.5)
        assertTrue(assertNotNull(agingFrame(AGING_MS - 1)).old < 0.01)
        assertNull(agingFrame(AGING_MS))
    }

    @Test
    fun noMarkOnlySetsItALaterTimeFades() {
        assertEquals(AgingStep.Mark(7), agingStep(null, 7))
        assertEquals(AgingStep.None, agingStep(7, 7))
        assertEquals(AgingStep.None, agingStep(7, 4))
        assertEquals(AgingStep.Fade(sinceMs = 7, atMs = 9), agingStep(7, 9))
    }

    @Test
    fun theWhiteOfEachStep() {
        assertEquals(listOf(0.0, 0.34, 0.56, 0.73, 0.86), listOf(100, 75, 50, 25, 10).map(::agingWhite))
        assertEquals("#FFFFFF", lighten(0xFF000000, 1.0))
        assertEquals("#808080", lighten(0xFF000000, 0.5))
        assertEquals("#123456", lighten(0xFF123456, 0.0))
    }

    @Test
    fun theOldLookFadesAllAtOnceAndTheCoverGivesWayFromItsStart() {
        val shapes = listOf(agingShapeOf(aged(), ann), agingShapeOf(aged(75, 50, dx = 0.01), us))
        assertNull(shapes[0].pattern)
        assertEquals(stripeImage(us, 75), shapes[1].pattern)
        assertEquals(argbToHex(PlayerPalette[0].pastel), shapes[0].pastel)
        assertEquals(agedPastel(PlayerPalette[0], 75), shapes[1].pastel)
        val start = assertNotNull(agingFeatures(shapes, 0)).features()!!
        // Both lands and both covers at once
        assertEquals(4, start.size)
        val lands = start.filter { !it.hasProperty("cover") }
        assertEquals(listOf(0.88, 0.88), lands.map { it.getNumberProperty("o").toDouble() })
        val cover = start.first { it.hasProperty("cover") }.geometry() as LineString
        assertEquals(s, cover.coordinates().first().latitude(), 1e-9)
        // Half way the cover is left only towards its end
        val half = assertNotNull(agingFeatures(shapes, AGING_MS / 2)).features()!!
        val rest = half.first { it.hasProperty("cover") }.geometry() as LineString
        assertTrue(rest.coordinates().first().latitude() > s + (n - s) / 2)
        assertEquals(n, rest.coordinates().last().latitude(), 1e-9)
        assertNull(agingFeatures(shapes, AGING_MS))
    }

    @Test
    fun allInViewFadesNoMore() {
        val lands = listOf(aged(), aged(dx = 0.0005), aged(dx = 1.0))
        assertEquals(2, agingInView(lands, w - 0.01, s - 0.01, e + 0.01, n + 0.01).size)
    }

    @Test
    fun aCoverDrawnInIsGone() {
        val line = Geo.FACTORY.createLineString(arrayOf(Coordinate(0.0, 0.0), Coordinate(0.0, 1.0)))
        assertEquals(line, trimmed(line, 0.0))
        assertNull(trimmed(line, 1.0))
        assertEquals(0.25, assertNotNull(trimmed(line, 0.75)).length, 1e-9)
    }

    @Test
    fun onlyAStepSinceTheMarkIsWorkedOut() {
        val step = Aging.STEP_MINUTES * MS_PER_MINUTE
        val land = aged().land
        val pieces = listOf(LandPiece(1, OwnerSet.solo("ann"), 0, land, 100.0))
        // Within the first step, and after: nothing, then the step down
        assertFalse(agingChanged(pieces, step / 3, step / 2))
        assertTrue(agingChanged(pieces, step / 2, step + 1))
        assertFalse(agingChanged(pieces, step + 1, step + 2))
        // A piece newer than the mark (a strip's host, say) counts too
        val newer = LandPiece(2, OwnerSet.solo("bob"), step, land, 100.0)
        assertTrue(agingChanged(listOf(newer), step / 2, 2 * step + 1))
        assertFalse(agingChanged(emptyList(), 0, 10 * step))
    }

    @Test
    fun theBoundsHoldTheViewAndABitAround() {
        val bounds = agingBounds(w, s, e, n)
        assertTrue(bounds.minX < w && bounds.maxX > e && bounds.minY < s && bounds.maxY > n)
        assertEquals((e - w) * 1.5, bounds.width, 1e-9)
    }
}
