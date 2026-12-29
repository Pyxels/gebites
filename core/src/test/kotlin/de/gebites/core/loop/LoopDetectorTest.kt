package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.LocalProjection
import de.gebites.core.track.RunTrack
import de.gebites.core.track.TrackFilter
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.CoordinateFilter
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.operation.polygonize.Polygonizer
import org.locationtech.jts.operation.union.UnaryUnionOp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoopDetectorTest {
    private fun assertNear(
        expected: Double,
        actual: Double,
        relative: Double,
        message: String? = null,
    ) = assertEquals(expected, actual, expected * relative, message)

    private val square200 = arrayOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 10.0)

    @Test
    fun squareLoop() {
        val loops = LoopDetector.detect(track(*square200))
        assertEquals(1, loops.size)
        assertNear(40_000.0, loops[0].areaM2, 0.01)
        assertTrue(loops[0].geometry.isValid)
    }

    @Test
    fun jitterInPlaceClaimsNothing() {
        val random = Random(7)
        val metres =
            List(120) {
                val r = 15 * sqrt(random.nextDouble())
                val a = random.nextDouble(0.0, 2 * PI)
                r * cos(a) to r * sin(a)
            }
        assertEquals(0, LoopDetector.detect(points(metres)).size)
    }

    @Test
    fun tinyLoopIsIgnored() {
        assertEquals(0, LoopDetector.detect(track(0.0 to 0.0, 25.0 to 0.0, 25.0 to 25.0, 0.0 to 25.0, 0.0 to 0.0)).size)
    }

    // Lobes of 6.75 ha each, crossing at (0, 0)
    private val lobeA = listOf(0.0 to 0.0, 150.0 to 150.0, 300.0 to 150.0, 300.0 to -150.0, 150.0 to -150.0)
    private val lobeB = listOf(0.0 to 0.0, -150.0 to 150.0, -300.0 to 150.0, -300.0 to -150.0, -150.0 to -150.0)

    @Test
    fun figureEightFromTheCrossing() {
        val loops = LoopDetector.detect(trackM(lobeA + lobeB + (0.0 to 0.0)))
        assertEquals(2, loops.size)
        // The second ring runs through the first lobe again: same union
        assertNear(67_500.0, loops[0].areaM2, 0.03)
        assertNear(135_000.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.03)
    }

    @Test
    fun figureEightFromALobe() {
        val path =
            listOf(300.0 to 0.0, 300.0 to -150.0, 150.0 to -150.0) + lobeB + listOf(0.0 to 0.0, 150.0 to 150.0) +
                listOf(300.0 to 150.0, 300.0 to 0.0)
        val loops = LoopDetector.detect(trackM(path))
        assertEquals(2, loops.size)
        assertNear(135_000.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.03)
    }

    @Test
    fun outAndBackClaimsNothing() {
        val path = arrayOf(0.0 to 0.0, 1000.0 to 0.0, 1000.0 to 4.0, 0.0 to 4.0)
        assertEquals(0, LoopDetector.detect(track(*path)).size)
        for (seed in 1..5) assertEquals(0, LoopDetector.detect(track(*path, jitterM = 3.0, seed = seed)).size)
        // Out on one street, back on a parallel one 20 m away, then a real block from the start
        val parallel = arrayOf(0.0 to 0.0, 1000.0 to 0.0, 1000.0 to 20.0, 0.0 to 20.0, 0.0 to 0.0)
        assertEquals(0, LoopDetector.detect(track(*parallel, jitterM = 2.0)).size)
        val block = arrayOf(-10.0 to 0.0, -10.0 to -200.0, -210.0 to -200.0, -210.0 to 0.0, -10.0 to 0.0)
        val loops = LoopDetector.detect(track(*parallel, *block, jitterM = 2.0))
        // The block, and the strip between the two streets: back at the start after the block, the track reaches the
        // start of the run, a part of it earlier than the block's, and that re-armed ring adds the strip
        assertNear(40_000.0 + 1000.0 * 20.0, Areas.m2(Geo.unionAll(loops.map { it.geometry })), 0.02)
        // The claim keeps the strip only where it is 20 m wide (rule 2): between streets 15 m apart nowhere
        val narrow = arrayOf(0.0 to 0.0, 1000.0 to 0.0, 1000.0 to 15.0, 0.0 to 15.0, 0.0 to 0.0)
        val beside = LoopDetector.detect(track(*narrow, *block, jitterM = 2.0))
        assertNear(40_000.0 + 1000.0 * 15.0, Areas.m2(Geo.unionAll(beside.map { it.geometry })), 0.02)
        assertNear(40_000.0, Areas.m2(LoopDetector.claimGeometry(beside)), 0.02)
    }

    @Test
    fun outAndBackSpurIntoTheStartCloses() {
        // A block that passes 55 m from the start, just too far to close, then a spur of 200 m out and back along
        // itself, which runs on to 25 m from the start. The return leg stays near the spur all the way, so only the
        // jump of the earliest near point from the spur back to the start makes the arrival
        val path =
            arrayOf(
                0.0 to 0.0,
                0.0 to -600.0,
                600.0 to -600.0,
                600.0 to 55.0,
                0.0 to 55.0,
                -200.0 to 55.0,
                -200.0 to 50.0,
                -5.0 to 50.0,
                -5.0 to 25.0,
            )
        for (jitter in listOf(0.0, 2.0)) {
            val loops = LoopDetector.detect(track(*path, jitterM = jitter))
            assertEquals(1, loops.size, "jitter $jitter")
            assertNear(600.0 * 655.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.02, "jitter $jitter")
        }
    }

    @Test
    fun spurWithALoopAtItsEndIntoTheStartCloses() {
        // As above, but the spur ends in a 70 m square loop, so the stretch back along the spur starts with an accepted
        // loop: the block closes all the same when the track reaches the start
        val path =
            arrayOf(
                0.0 to 0.0,
                0.0 to -600.0,
                600.0 to -600.0,
                600.0 to 55.0,
                0.0 to 55.0,
                -200.0 to 55.0,
                -200.0 to 125.0,
                -270.0 to 125.0,
                -270.0 to 50.0,
                -5.0 to 50.0,
                -5.0 to 25.0,
            )
        for (jitter in listOf(0.0, 2.0)) {
            val loops = LoopDetector.detect(track(*path, jitterM = jitter))
            assertNear(600.0 * 655.0 + 70.0 * 70.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.02, "jitter $jitter")
        }
    }

    @Test
    fun blockNorthAfterRunningAlongTheEdge() {
        // Block A, then along its west edge to the north west corner, block B north of A, back onto A's north edge
        val path =
            listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 0.0, 0.0 to 200.0, 0.0 to 400.0) +
                listOf(200.0 to 400.0, 200.0 to 200.0, 100.0 to 200.0)
        val loops = LoopDetector.detect(trackM(path))
        assertNear(80_000.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.02)
    }

    @Test
    fun lollipopExcludesTheStem() {
        val path =
            arrayOf(
                0.0 to 0.0,
                0.0 to 300.0,
                150.0 to 300.0,
                150.0 to 500.0,
                -150.0 to 500.0,
                -150.0 to 300.0,
                0.0 to 300.0,
                0.0 to 0.0,
            )
        val loops = LoopDetector.detect(track(*path))
        assertEquals(1, loops.size)
        assertNear(60_000.0, loops[0].areaM2, 0.01)
    }

    @Test
    fun lapsClaimOneLap() {
        val lap = listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0)
        val loops = LoopDetector.detect(trackM(lap + lap + lap + (0.0 to 10.0), jitterM = 3.0))
        assertTrue(loops.isNotEmpty())
        assertNear(40_000.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.02)
    }

    @Test
    fun adjacentBlockClosesOnTheEarlierLoop() {
        // Block A, then block C west of it, rejoining A at its north west corner, then away north
        val path =
            arrayOf(
                0.0 to 0.0,
                200.0 to 0.0,
                200.0 to 200.0,
                0.0 to 200.0,
                0.0 to 0.0,
                -200.0 to 0.0,
                -200.0 to 200.0,
                0.0 to 200.0,
                0.0 to 400.0,
            )
        val loops = LoopDetector.detect(track(*path))
        assertEquals(2, loops.size)
        assertNear(80_000.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.02)
    }

    @Test
    fun loopReturningAcrossAnEarlierLoopCloses() {
        // A 300 m square, then a 200 m block south of it, returning north across the square's south edge
        val path =
            arrayOf(
                0.0 to 0.0,
                300.0 to 0.0,
                300.0 to 300.0,
                0.0 to 300.0,
                0.0 to 0.0,
                0.0 to -200.0,
                200.0 to -200.0,
                200.0 to 0.0,
                200.0 to 100.0,
            )
        val loops = LoopDetector.detect(track(*path))
        assertEquals(2, loops.size)
        assertNear(130_000.0, Areas.m2(LoopDetector.claimGeometry(loops)), 0.02)
    }

    @Test
    fun routedLoopDoesNotClaimANotch() {
        // A C-shaped block opening east (notch x 100..300, y 100..200); loop 2 closes on its north east corner, loop 3
        // goes round both and closes at the start. No track encloses the notch, so it must stay unclaimed
        val c =
            listOf(0.0 to 0.0, 300.0 to 0.0, 300.0 to 100.0, 100.0 to 100.0, 100.0 to 200.0, 300.0 to 200.0) +
                listOf(300.0 to 300.0, 0.0 to 300.0, 0.0 to 25.0)
        val second = listOf(-100.0 to 25.0, -100.0 to 500.0, 300.0 to 500.0, 300.0 to 315.0)
        val third = listOf(300.0 to 600.0, -200.0 to 600.0, -200.0 to -50.0, 0.0 to -50.0, 0.0 to -20.0, 30.0 to -20.0)
        val points = trackM(c + second + third)
        val tracker = LoopTracker()
        points.forEach { tracker.add(it) }
        assertTrue(tracker.loops.size >= 2)
        val p = LocalProjection(LAT0, LON0)
        val notch =
            Geo.FACTORY.createPolygon(
                listOf(100.0 to 100.0, 300.0 to 100.0, 300.0 to 200.0, 100.0 to 200.0, 100.0 to 100.0)
                    .map { (x, y) -> Coordinate(p.lon(x), p.lat(y)) }
                    .toTypedArray(),
            )
        assertFalse(tracker.union.contains(Geo.FACTORY.createPoint(Coordinate(p.lon(120.0), p.lat(180.0)))))
        // Only the 25 m closing band along the notch's mouth may touch it
        assertTrue(Areas.m2(Geo.intersection(tracker.union, notch)) < 100 * 25.0)
    }

    /** A walk's own faces (what its track encloses) and claim, in metres around the origin, plus its tracker. */
    private class Walk(
        steps: List<Pair<Double, Double>>,
        closeM: Double = LoopTracker.CLOSE_M,
    ) {
        val factory = GeometryFactory()
        val track: Geometry
        val faces: Geometry
        val claim: Geometry
        val tracker = LoopTracker(closeM)

        init {
            val p = LocalProjection(LAT0, LON0)
            val points = trackM(steps, jitterM = 3.0)
            points.forEach { tracker.add(it) }
            track = factory.createLineString(points.map { Coordinate(p.x(it.lon), p.y(it.lat)) }.toTypedArray())
            val polygonizer = Polygonizer()
            polygonizer.add(track.union(factory.createPoint(track.getCoordinateN(0))))
            @Suppress("UNCHECKED_CAST")
            faces = UnaryUnionOp.union(polygonizer.polygons as Collection<Geometry>) ?: factory.createPolygon()
            claim = factory.createGeometry(tracker.union)
            claim.apply(
                object : CoordinateFilter {
                    override fun filter(c: Coordinate) {
                        val x = p.x(c.x)
                        c.y = p.y(c.y)
                        c.x = x
                    }
                },
            )
            claim.geometryChanged()
        }

        /** The track buffered by [m], in pieces: JTS runs out of memory buffering a long jittery walk by 50 m at once. */
        fun band(m: Double): Geometry =
            UnaryUnionOp.union(
                track.coordinates
                    .toList()
                    .windowed(200, 199, partialWindows = true)
                    .filter { it.size > 1 }
                    .map { factory.createLineString(it.toTypedArray()).buffer(m) },
            )
    }

    @Test
    fun streetGridClaimsOnlyEnclosedLand() {
        // The claim of a long street grid walk lies within the faces its own track encloses plus a band of the closing
        // distance. (Seed 4 claimed 780 m² outside with a straight chain link after a routed loop; a walk that ends
        // right after a loop closed by its gap would fail this check without being wrong, as that face is not closed by
        // track)
        for (closeM in listOf(25.0, LoopTracker.CLOSE_M)) {
            val walk = Walk(cityGrid(4, 200), closeM)
            assertTrue(walk.claim.area > 100_000.0)
            val outside = walk.claim.difference(walk.faces.union(walk.band(closeM + 1.0))).area
            assertTrue(outside < 10.0, "$closeM m: claimed $outside m² outside the enclosed land")
        }
    }

    @Test
    fun streetGridClaimsAllEnclosedLand() {
        // Every face the track encloses is claimed (up to 1 % at 25 m). Seed 5 lost 69,441 m² when routes that passed
        // a node twice dropped their loop. A wider closing distance closes earlier and cuts corners of the 100 m
        // blocks off (1.4 % at 50 m)
        for ((closeM, share) in listOf(25.0 to 0.01, LoopTracker.CLOSE_M to 0.02)) {
            val walk = Walk(cityGrid(5, 250), closeM)
            val unclaimed = walk.faces.difference(walk.claim.buffer(1.0)).area
            assertTrue(
                unclaimed < walk.faces.area * share,
                "$closeM m: $unclaimed m² of ${walk.faces.area} enclosed but unclaimed",
            )
            assertEquals(0, walk.tracker.guardTrips)
        }
    }

    @Test
    fun crossingYourPathClosesAtTheCrossing() {
        val points = track(0.0 to 0.0, 0.0 to 300.0, 150.0 to 300.0, 150.0 to 150.0, -150.0 to 150.0)
        val loops = LoopDetector.detect(points)
        assertEquals(1, loops.size)
        assertNear(22_500.0, loops[0].areaM2, 0.05)
        val p = LocalProjection(LAT0, LON0)
        // Loop indices refer to the filtered points
        val kept = TrackFilter.filter(points).points
        for (k in listOf(loops[0].startIndex, loops[0].endIndex)) {
            val d = hypot(p.x(kept[k].lon), p.y(kept[k].lat) - 150.0)
            assertTrue(d <= LoopTracker.CLOSE_M + 1e-6, "point $k is $d m from the crossing")
        }
    }

    @Test
    fun selfCrossingRingThroughAGpsGapKeepsBothLobes() {
        // One straight jump from (400, 0) to (0, 400) after two minutes without fixes (a tunnel: kept, as the gap is
        // over the filter's 30 s speed window and slow enough to be run)
        val before = points(polyline(listOf(0.0 to 0.0, 400.0 to 400.0, 400.0 to 0.0)))
        val after =
            points(polyline(listOf(0.0 to 400.0, 0.0 to 0.0))).map {
                it.copy(
                    tMs =
                        it.tMs + before.size * 1_000L + 120_000,
                )
            }
        val loops = LoopDetector.detect(before + after)
        assertEquals(1, loops.size)
        val g = loops[0].geometry
        assertTrue(g.isValid)
        assertEquals(2, g.numGeometries)
        // Less the corner the closing gap cuts off at the start (about 1,250 m² at 50 m)
        assertNear(80_000.0, loops[0].areaM2, 0.03)
    }

    @Test
    fun fewPointsGiveNoLoops() {
        val points = track(*square200)
        for (n in 0..2) assertEquals(0, LoopDetector.detect(points.take(n)).size)
    }

    private fun timedMs(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun longRunsAreFast() {
        // 10k points spiralling outwards, 30 laps of a 400 m block, and 30 petals from one hub (every ring runs
        // through all earlier petals; their tips 63 m apart, beyond the closing distance); loose bounds, the test also runs in the Nix sandbox
        val spiral =
            points(
                List(10_000) { k ->
                    val r = 100.0 + k * 0.01
                    val a = k * 3.0 / r
                    r * cos(a) to r * sin(a)
                },
            )
        val lap = listOf(0.0 to 0.0, 100.0 to 0.0, 100.0 to 100.0, 0.0 to 100.0)
        val laps = trackM(List(30) { lap }.flatten() + (0.0 to 0.0), jitterM = 3.0)
        val petals =
            trackM(
                (0 until 30).flatMap { k ->
                    val a0 = k * 12.0 * PI / 180
                    val a1 = (k + 1) * 12.0 * PI / 180
                    listOf(0.0 to 0.0, 300 * cos(a0) to 300 * sin(a0), 300 * cos(a1) to 300 * sin(a1))
                } + (0.0 to 0.0),
            )
        var petalLoops = emptyList<Loop>()
        val ms =
            timedMs {
                LoopDetector.detect(spiral)
                LoopDetector.detect(laps)
                petalLoops = LoopDetector.detect(petals)
            }
        assertTrue(ms < 3_000, "took $ms ms")
        assertTrue(petalLoops.size >= 15, "petal loops ${petalLoops.size}")
        // Many crossings: a 10k point random walk, and an 11k point random walk on a 100 m street grid
        val walk = randomWalk(9, 10_000)
        val walkMs = timedMs { LoopDetector.detect(walk) }
        assertTrue(walkMs < 3_000, "random walk took $walkMs ms")
        val streets = cityGrid(5, 364)
        val city = trackM(streets, jitterM = 3.0)
        val cityMs = timedMs { LoopDetector.detect(city) }
        assertTrue(cityMs < 3_000, "city grid took $cityMs ms")
    }

    @Test
    fun fixTimesDoNotMatterToTheTracker() {
        // Only the filter's spike rule looks at times; the tracker itself never does
        val points = randomWalk(3, 2_000)
        val shuffled = points.mapIndexed { k, p -> p.copy(tMs = if (k % 2 == 0) 5_000_000L - k else k.toLong()) }
        val a = LoopTracker().also { t -> points.forEach { t.add(it) } }.loops
        val b = LoopTracker().also { t -> shuffled.forEach { t.add(it) } }.loops
        assertEquals(a.map { it.startIndex to it.endIndex }, b.map { it.startIndex to it.endIndex })
        assertEquals(a.map { it.areaM2 }, b.map { it.areaM2 })
    }

    @Test
    fun incrementalEqualsFinal() {
        for (seed in 1..5) {
            val points = randomWalk(seed, 2_000)
            val track = RunTrack()
            val tracker = track.tracker!!
            val stored = ArrayList<TrackPoint>()
            val live =
                points.mapNotNull { p ->
                    track.add(p).also { if (it.kept) stored += p }.loop
                }
            val final = LoopDetector.detect(points)
            assertTrue(final.size >= 3, "seed $seed: only ${final.size} loops")
            assertSame(final, live)
            // Detection on the stored (filtered) points: the same, the filter is idempotent
            assertEquals(stored, TrackFilter.filter(stored).points)
            assertSame(final, LoopDetector.detect(stored))
            // A restored track: the first k stored points, then the rest
            val restored = RunTrack()
            stored.take(1_234).forEach { restored.add(it) }
            stored.drop(1_234).forEach { restored.add(it) }
            assertSame(final, restored.tracker!!.loops)
            // The run's claim equals the live union without its thin parts
            val whole = Geo.unionAll(final.map { it.geometry })
            assertEquals(Areas.m2(whole), tracker.unionAreaM2, 1.0)
            val claim = LoopDetector.claimGeometry(final)
            assertTrue(Areas.m2(claim.symDifference(ClaimTrim.of(tracker.union))) < 1.0, "seed $seed")
        }
    }

    private fun assertSame(
        expected: List<Loop>,
        actual: List<Loop>,
    ) {
        assertEquals(expected.size, actual.size)
        for ((e, a) in expected.zip(actual)) {
            assertEquals(e.startIndex, a.startIndex)
            assertEquals(e.endIndex, a.endIndex)
            assertEquals(e.closedAtMs, a.closedAtMs)
            assertEquals(e.areaM2, a.areaM2)
            assertTrue(
                e.geometry
                    .copy()
                    .also { it.normalize() }
                    .equalsExact(a.geometry.copy().also { it.normalize() }),
            )
        }
    }
}
