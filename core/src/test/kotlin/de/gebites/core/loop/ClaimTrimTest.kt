package de.gebites.core.loop

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.ringM
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A claim keeps only land at least 20 m wide (rule 2): [ClaimTrim], and the claims of runs with detours. */
class ClaimTrimTest {
    private fun ring(vararg corners: Pair<Double, Double>): MultiPolygon =
        Geo.clean(Geo.FACTORY.createPolygon(ringM(LAT0, LON0, corners.toList())))

    private fun rectangle(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
    ) = ring(x0 to y0, x1 to y0, x1 to y1, x0 to y1)

    private fun untrimmed(loops: List<Loop>) = Geo.unionAll(loops.map { it.geometry })

    /** Once around a 300 m square, with a detour of 200 m out and back on the same path from its right side. */
    private val withSpur =
        arrayOf(
            0.0 to 0.0,
            300.0 to 0.0,
            300.0 to 150.0,
            500.0 to 150.0,
            300.0 to 150.0,
            300.0 to 300.0,
            0.0 to 300.0,
            0.0 to 0.0,
        )

    @Test
    fun aDetourOutAndBackLeavesTheSquareOnly() {
        for (seed in 1..10) {
            val loops = LoopDetector.detect(track(*withSpur, jitterM = 3.0, seed = seed))
            // The detour is there before: slivers, or a finger at the square
            val whole = untrimmed(loops)
            assertTrue(Areas.m2(Geo.intersection(whole, rectangle(330.0, 100.0, 520.0, 200.0))) > 50.0, "seed $seed")
            val claim = LoopDetector.claimGeometry(loops)
            assertEquals(1, claim.numGeometries, "seed $seed")
            assertTrue(claim.isValid, "seed $seed")
            assertEquals(90_000.0, Areas.m2(claim), 1_500.0, "seed $seed")
            assertTrue(Areas.m2(Geo.difference(claim, rectangle(-5.0, -5.0, 325.0, 305.0))) < 1.0, "seed $seed")
            assertEquals(1, LoopCount.of(loops, claim), "seed $seed")
        }
    }

    @Test
    fun aPlainOutAndBackClaimsNothing() {
        for (seed in 1..5) {
            val loops = LoopDetector.detect(track(0.0 to 0.0, 1_000.0 to 0.0, 0.0 to 0.0, jitterM = 3.0, seed = seed))
            val claim = LoopDetector.claimGeometry(loops)
            assertTrue(claim.isEmpty, "seed $seed")
            assertEquals(0, LoopCount.of(loops, claim), "seed $seed")
        }
    }

    @Test
    fun aLoopThatIsThinEverywhereIsNone() {
        // Back 12 m beside the way out; a look into a side street on the way makes the track arrive at it again
        val path =
            arrayOf(
                0.0 to 0.0,
                1_000.0 to 0.0,
                1_000.0 to 12.0,
                500.0 to 12.0,
                500.0 to 90.0,
                500.0 to 12.0,
                0.0 to 12.0,
            )
        for (jitter in listOf(0.0, 2.0)) {
            val loops = LoopDetector.detect(track(*path, jitterM = jitter))
            assertEquals(1, loops.size, "jitter $jitter")
            assertTrue(loops.single().areaM2 > 5_000.0, "jitter $jitter")
            val claim = LoopDetector.claimGeometry(loops)
            assertTrue(claim.isEmpty, "jitter $jitter")
            assertEquals(0, LoopCount.of(loops, claim), "jitter $jitter")
        }
    }

    @Test
    fun aLongLoopThirtyMetresWideStays() {
        val claim = rectangle(0.0, 0.0, 800.0, 30.0)
        assertSame(claim, ClaimTrim.of(claim))
        val loops = LoopDetector.detect(track(0.0 to 0.0, 800.0 to 0.0, 800.0 to 60.0, 0.0 to 60.0, 0.0 to 0.0))
        assertSame(untrimmed(loops).numGeometries, LoopDetector.claimGeometry(loops).numGeometries)
        assertEquals(24_000.0, Areas.m2(ClaimTrim.of(claim)), 100.0)
    }

    @Test
    fun aPathRunTwiceBetweenTwoBlocksIsCut() {
        // Two blocks of 150 m, 200 m apart, joined by a path run there and back
        val path =
            arrayOf(
                0.0 to 0.0,
                0.0 to 150.0,
                -150.0 to 150.0,
                -150.0 to 0.0,
                0.0 to 0.0,
                200.0 to 0.0,
                200.0 to -150.0,
                350.0 to -150.0,
                350.0 to 0.0,
                200.0 to 0.0,
                0.0 to 0.0,
            )
        for (seed in 1..5) {
            val claim = LoopDetector.claimGeometry(LoopDetector.detect(track(*path, jitterM = 3.0, seed = seed)))
            assertEquals(2, claim.numGeometries, "seed $seed")
            assertEquals(45_000.0, Areas.m2(claim), 1_500.0, "seed $seed")
        }
        // A shorter neck too, on a shape made by hand
        for (length in listOf(20.0, 200.0)) {
            val joined =
                Geo.unionAll(
                    listOf(
                        rectangle(-100.0, 0.0, 0.0, 100.0),
                        rectangle(-1.0, 50.0, length + 1.0, 56.0),
                        rectangle(length, 0.0, length + 100.0, 100.0),
                    ),
                )
            assertEquals(1, joined.numGeometries)
            val cut = ClaimTrim.of(joined)
            assertEquals(2, cut.numGeometries, "$length m")
            assertEquals(20_000.0, Areas.m2(cut), 100.0, "$length m")
        }
    }

    @Test
    fun aClaimWithoutThinPartsIsUnchanged() {
        val loops =
            LoopDetector.detect(
                track(0.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0, 0.0 to 300.0, 0.0 to 30.0, jitterM = 3.0),
            )
        // The overlay leaves specks of a square metre or two where the track wobbles over itself: only those go
        val whole = untrimmed(loops)
        val square = (0 until whole.numGeometries).map { whole.getGeometryN(it) }.maxBy { it.area }
        val claim = ClaimTrim.of(whole)
        assertTrue(claim.getGeometryN(0).equalsExact(square))
        assertEquals(1, claim.numGeometries)
        assertSame(claim, ClaimTrim.of(claim))
        // Corners of 45° and more keep their tips, and an uneven edge its bumps
        val triangle = ring(0.0 to 0.0, 200.0 to 0.0, 0.0 to 200.0)
        assertSame(triangle, ClaimTrim.of(triangle))
        val bump = Geo.union(rectangle(0.0, 0.0, 200.0, 200.0), rectangle(90.0, 199.0, 102.0, 212.0))
        assertSame(bump, ClaimTrim.of(bump))
        assertSame(Geo.EMPTY, ClaimTrim.of(Geo.EMPTY))
    }

    @Test
    fun onlyTheCutChangesCoordinates() {
        val square = rectangle(0.0, 0.0, 200.0, 200.0)
        // A finger with a small wide head: the head goes with it
        val finger =
            Geo.unionAll(
                listOf(square, rectangle(199.0, 90.0, 260.0, 95.0), rectangle(260.0, 80.0, 285.0, 105.0)),
            )
        val trimmed = ClaimTrim.of(finger)
        assertEquals(1, trimmed.numGeometries)
        // But for a stub of a few metres
        assertEquals(40_000.0, Areas.m2(trimmed), 40.0)
        val left = trimmed.coordinates.toSet()
        assertTrue(square.coordinates.all { it in left })
        // The same from the outline beside the land: a finger along it 5 m away is no uneven edge
        val along = Geo.unionAll(listOf(square, rectangle(199.0, 0.0, 212.0, 6.0), rectangle(205.0, 0.0, 212.0, 150.0)))
        assertEquals(40_000.0, Areas.m2(ClaimTrim.of(along)), 80.0)
    }

    @Test
    fun whatACutLeavesIsLookedAtAgain() {
        // A bar 14 m wide beside the square, joined by a bridge as thin: with the first cut a part of it is left
        val square = rectangle(0.0, 0.0, 80.0, 80.0)
        val claim =
            Geo.unionAll(listOf(square, rectangle(-32.0, 0.0, -18.0, 60.0), rectangle(-24.0, 36.0, 6.0, 50.0)))
        assertEquals(1, claim.numGeometries)
        val trimmed = ClaimTrim.of(claim)
        assertSame(trimmed, ClaimTrim.of(trimmed))
        assertEquals(1, trimmed.numGeometries)
        // The square and a stub of the bridge
        assertEquals(6_400.0, Areas.m2(trimmed), 150.0)
    }

    @Test
    fun piecesUnderATenthOfAHectareAreDropped() {
        val square = rectangle(0.0, 0.0, 200.0, 200.0)
        val claim = Geo.union(square, rectangle(300.0, 0.0, 330.0, 30.0))
        assertEquals(2, claim.numGeometries)
        assertEquals(1, ClaimTrim.of(claim).numGeometries)
        assertTrue(ClaimTrim.of(rectangle(300.0, 0.0, 330.0, 30.0)).isEmpty)
    }

    @Test
    fun closingByHandDoesNotBringTheDetourBack() {
        // A block that closes on its own, with a detour, then on around a square the line back closes
        val path =
            arrayOf(
                0.0 to 0.0,
                200.0 to 0.0,
                200.0 to 100.0,
                400.0 to 100.0,
                200.0 to 100.0,
                200.0 to 200.0,
                0.0 to 200.0,
                0.0 to 0.0,
                0.0 to -300.0,
                300.0 to -300.0,
                300.0 to -120.0,
            )
        for (seed in 1..10) {
            val closing = LoopClosing.of(track(*path, jitterM = 3.0, seed = seed))
            val own = LoopDetector.claimGeometry(closing.loops)
            assertEquals(1, own.numGeometries, "seed $seed")
            val added = LoopClosing.addedLand(closing, own)
            assertEquals(1, added.numGeometries, "seed $seed")
            assertTrue(Areas.m2(Geo.intersection(added, own)) < 1.0, "seed $seed")
            // Nothing of the detour in either (up to 50 m of it can lie in a corner a closing gap cuts off, rule 2)
            val detour = rectangle(250.0, 60.0, 420.0, 140.0)
            assertTrue(Areas.m2(Geo.intersection(Geo.union(own, added), detour)) < 1.0, "seed $seed")
        }
        // The square itself is closed by hand and holds the detour: it goes there too
        val late =
            arrayOf(
                91.0 to 0.0,
                300.0 to 0.0,
                300.0 to 150.0,
                500.0 to 150.0,
                300.0 to 150.0,
                300.0 to 300.0,
                0.0 to 300.0,
                0.0 to 0.0,
            )
        for (seed in 1..10) {
            val closing = LoopClosing.of(track(*late, jitterM = 3.0, seed = seed))
            val own = LoopDetector.claimGeometry(closing.loops)
            val added = LoopClosing.addedLand(closing, own)
            assertEquals(1, added.numGeometries, "seed $seed")
            assertEquals(90_000.0, Areas.m2(added), 1_500.0, "seed $seed")
        }
        // A street up and back 15 m apart instead: a thin loop of the run, and a finger of over 0.1 ha at the square
        val look = arrayOf(420.0 to 165.0, 420.0 to 240.0, 420.0 to 165.0)
        val street = arrayOf(300.0 to 150.0, 620.0 to 150.0, 620.0 to 165.0, *look, 300.0 to 165.0)
        val around = arrayOf(91.0 to 0.0, 300.0 to 0.0, *street, 300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0)
        val closing = LoopClosing.of(track(*around))
        assertEquals(1, closing.loops.size)
        val own = LoopDetector.claimGeometry(closing.loops)
        assertTrue(own.isEmpty)
        val finger = rectangle(306.0, 140.0, 630.0, 250.0)
        assertTrue(Areas.m2(Geo.intersection(untrimmed(closing.closingLoops), finger)) > 1_500.0)
        val added = LoopClosing.addedLand(closing, own)
        assertEquals(1, added.numGeometries)
        assertTrue(Areas.m2(Geo.intersection(added, finger)) < 1.0)
        assertEquals(90_000.0, Areas.m2(added), 500.0)
    }

    @Test
    fun theLineBackOfARunWithOnlyThinLoopsBringsItsFirstLoop() {
        val thin = ring(0.0 to 0.0, 500.0 to 0.0, 500.0 to 12.0, 0.0 to 12.0)
        val wide = rectangle(0.0, 0.0, 90.0, 90.0)
        val own = Loop(0, 1, 0, thin, 6_000.0, 6_000.0)
        val line = Loop(0, 2, 0, wide, 8_100.0, 7_000.0)
        assertEquals(1, RunClosing(listOf(own), null, listOf(line)).closingLoopCount)
        // As much of 1 ha and more, which would count beside a wide one
        val long = ring(0.0 to 0.0, 1_000.0 to 0.0, 1_000.0 to 12.0, 0.0 to 12.0)
        val square = rectangle(0.0, 0.0, 300.0, 300.0)
        val thinLoop = Loop(0, 1, 0, long, 12_000.0, 12_000.0)
        val closed = RunClosing(listOf(thinLoop), null, listOf(Loop(0, 2, 0, square, 90_000.0, 86_400.0)))
        assertEquals(1, closed.closingLoopCount)
        val wideLoop = Loop(0, 1, 0, rectangle(-200.0, 0.0, 0.0, 200.0), 40_000.0, 40_000.0)
        assertEquals(2, LoopCount.of(listOf(wideLoop, thinLoop)))
    }

    @Test
    fun trimmingIsDeterministicAndTwiceIsOnce() {
        for (seed in 1..10) {
            val claim = untrimmed(LoopDetector.detect(randomWalk(seed, 3_000)))
            val trimmed = ClaimTrim.of(claim)
            val copy = GeoCodec.fromCoords(GeoCodec.toCoords(claim))
            assertEquals(GeoCodec.toCoords(trimmed), GeoCodec.toCoords(ClaimTrim.of(copy)), "seed $seed")
            assertEquals(GeoCodec.toCoords(trimmed), GeoCodec.toCoords(ClaimTrim.of(trimmed)), "seed $seed")
        }
        val spur = LoopDetector.detect(track(*withSpur, jitterM = 3.0))
        val claim = LoopDetector.claimGeometry(spur)
        assertEquals(GeoCodec.toCoords(claim), GeoCodec.toCoords(LoopDetector.claimGeometry(spur)))
        assertSame(claim, ClaimTrim.of(claim))
    }
}
