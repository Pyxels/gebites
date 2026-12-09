package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.ringM
import org.locationtech.jts.geom.MultiPolygon
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Closing a run's loop by hand (rule 21): [LoopTracker.closeToStart] and [LoopClosing]. */
class LoopClosingTest {
    /** A 300 m square whose recording started 91 m after the real start: it ends 91 m from where it began. */
    private val lateStart = arrayOf(91.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0)

    private fun rectangle(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
    ): MultiPolygon =
        Geo.clean(Geo.FACTORY.createPolygon(ringM(LAT0, LON0, listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1))))

    /** Points of [parts] in order, each later part shifted in time to follow on, and the indices where parts start. */
    private fun segments(vararg parts: List<TrackPoint>): Pair<List<TrackPoint>, List<Int>> {
        val points = ArrayList<TrackPoint>()
        val starts = ArrayList<Int>()
        for (part in parts) {
            if (points.isNotEmpty()) starts += points.size
            val shift = if (points.isEmpty()) 0 else points.last().tMs + 60_000 - part.first().tMs
            points += part.map { it.copy(tMs = it.tMs + shift) }
        }
        return points to starts
    }

    @Test
    fun aLateStartClosesWithTheLineBack() {
        val points = track(*lateStart)
        val closing = LoopClosing.of(points)
        assertEquals(0, closing.loops.size)
        val line = assertNotNull(closing.line)
        assertEquals(91.0, line.lengthM, 0.5)
        assertEquals(points.first(), line.to)
        assertEquals(points.last(), line.from)
        assertEquals(1, closing.closingLoops.size)
        val added = LoopClosing.addedLand(closing, Geo.EMPTY)
        assertEquals(90_000.0, Areas.m2(added), 900.0)
        assertTrue(added.isValid)
    }

    @Test
    fun endingAtTheStartHasNothingToClose() {
        val closing = LoopClosing.of(track(40.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0))
        assertEquals(1, closing.loops.size)
        assertNull(closing.line)
        assertEquals(emptyList(), closing.closingLoops)
        assertTrue(LoopClosing.addedLand(closing, LoopDetector.claimGeometry(closing.loops)).isEmpty)
    }

    @Test
    fun theAddedLandLiesBesideTheRunsOwnClaim() {
        // A 100 m block in the corner of the square closes on its own; the run then goes round the square and ends
        // 91 m from its start
        val points =
            track(
                91.0 to 0.0,
                91.0 to 100.0,
                191.0 to 100.0,
                191.0 to 0.0,
                130.0 to 0.0,
                300.0 to 0.0,
                300.0 to 300.0,
                0.0 to 300.0,
                0.0 to 0.0,
            )
        val closing = LoopClosing.of(points)
        assertEquals(1, closing.loops.size)
        val own = LoopDetector.claimGeometry(closing.loops)
        assertEquals(10_000.0, Areas.m2(own), 200.0)
        assertTrue(closing.closingLoops.isNotEmpty())
        val added = LoopClosing.addedLand(closing, own)
        assertTrue(Areas.m2(Geo.intersection(added, own)) < 1.0)
        assertEquals(90_000.0, Areas.m2(Geo.union(added, own)), 900.0)
    }

    @Test
    fun theLineGoesToTheStartOfTheLastPart() {
        // Paused at a corner and resumed in place: the line goes to the run's start
        val (inPlace, inPlaceStarts) =
            segments(
                track(91.0 to 0.0, 300.0 to 0.0, 300.0 to 300.0),
                track(300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0),
            )
        val closing = LoopClosing.of(inPlace, inPlaceStarts)
        assertEquals(inPlace.first(), assertNotNull(closing.line).to)
        assertEquals(90_000.0, Areas.m2(LoopClosing.addedLand(closing, Geo.EMPTY)), 900.0)
        // Resumed 500 m away: the line goes to where the second part began, and nothing reaches into the first
        val (away, awayStarts) = segments(track(-500.0 to 0.0, -300.0 to 0.0), track(*lateStart))
        val second = LoopClosing.of(away, awayStarts)
        assertEquals(away[awayStarts.single()], assertNotNull(second.line).to)
        assertEquals(1, second.closingLoops.size)
        assertTrue(second.closingLoops.all { it.startIndex >= awayStarts.single() })
        assertEquals(90_000.0, Areas.m2(LoopClosing.addedLand(second, Geo.EMPTY)), 900.0)
    }

    @Test
    fun aLineCrossingTheTrackClosesThereToo() {
        // A spiral out from the start; the line back from its end crosses the second leg
        val points =
            track(
                0.0 to 0.0,
                150.0 to 0.0,
                150.0 to 150.0,
                -150.0 to 150.0,
                -150.0 to -150.0,
                300.0 to -150.0,
                300.0 to 250.0,
            )
        val closing = LoopClosing.of(points)
        assertEquals(0, closing.loops.size)
        assertTrue(closing.closingLoops.size >= 2, "${closing.closingLoops.size}")
        val coords = GeoCodec.toCoords(LoopClosing.addedLand(closing, Geo.EMPTY))
        // Deterministic, also with another run worked out in between
        val other = LoopClosing.of(track(*lateStart))
        LoopClosing.addedLand(other, Geo.EMPTY)
        assertEquals(coords, GeoCodec.toCoords(LoopClosing.addedLand(LoopClosing.of(points), Geo.EMPTY)))
        assertEquals(coords, GeoCodec.toCoords(LoopClosing.addedLand(closing, Geo.EMPTY)))
    }

    @Test
    fun aLineAlongTheLastLegStillClosesAtTheStart() {
        // The line back runs within 50 m of the last leg all the way, so it never arrives anywhere before the start
        val closing =
            LoopClosing.of(
                track(
                    0.0 to 0.0,
                    300.0 to 0.0,
                    300.0 to 300.0,
                    -300.0 to 300.0,
                    -300.0 to 40.0,
                    -60.0 to 40.0,
                    -60.0 to -200.0,
                ),
            )
        assertEquals(0, closing.loops.size)
        assertEquals(208.8, assertNotNull(closing.line).lengthM, 0.5)
        assertTrue(closing.closingLoops.isNotEmpty())
        assertEquals(176_400.0, Areas.m2(LoopClosing.addedLand(closing, Geo.EMPTY)), 1_800.0)
        // The last leg passes the start within 50 m (a loop of its own), then the line runs back along it
        val variant =
            LoopClosing.of(
                track(
                    0.0 to 0.0,
                    300.0 to 0.0,
                    300.0 to 300.0,
                    -300.0 to 300.0,
                    -300.0 to 40.0,
                    -40.0 to 40.0,
                    -40.0 to -300.0,
                ),
            )
        val own = LoopDetector.claimGeometry(variant.loops)
        val added = LoopClosing.addedLand(variant, own)
        assertTrue(Areas.m2(Geo.intersection(added, own)) < 1.0)
        assertEquals(175_600.0, Areas.m2(Geo.union(added, own)), 1_800.0)
    }

    @Test
    fun aStoredClaimGivesTheSameAddedLand() {
        val closing = LoopClosing.of(track(*lateStart))
        val claim = rectangle(40.0, -10.0, 310.0, 310.0)
        val stored = GeoCodec.fromCoords(GeoCodec.toCoords(claim))
        assertEquals(
            GeoCodec.toCoords(LoopClosing.addedLand(closing, claim)),
            GeoCodec.toCoords(LoopClosing.addedLand(closing, stored)),
        )
    }

    @Test
    fun aLastPartOfOnePointHasNoLine() {
        // Resumed 500 m away and stopped right after: the current segment is that one point
        val (points, starts) = segments(track(*lateStart), track(800.0 to 0.0).take(1))
        val closing = LoopClosing.of(points, starts)
        assertNull(closing.line)
        assertEquals(emptyList(), closing.closingLoops)
    }

    @Test
    fun aLongLineIsWalkedInSteps() {
        val points = track(0.0 to 0.0, 4_995.0 to 0.0)
        var added = 0
        val tracker =
            object : LoopTracker() {
                override fun add(p: TrackPoint): Loop? {
                    added++
                    return super.add(p)
                }
            }
        points.forEach { tracker.add(it) }
        val line = assertNotNull(tracker.closingLine())
        assertEquals(4_995.0, line.lengthM, 0.5)
        added = 0
        tracker.closeToStart()
        assertEquals(ceil(4_995.0 / 10).toInt(), added)
        assertEquals(0, tracker.loops.size)
    }

    @Test
    fun tooFewPointsHaveNoLine() {
        assertNull(LoopClosing.of(emptyList()).line)
        assertNull(LoopClosing.of(track(0.0 to 0.0).take(1)).line)
        assertEquals(emptyList(), LoopClosing.of(track(0.0 to 0.0).take(1)).closingLoops)
    }

    @Test
    fun closingIsTerminalAndKeepsTheStructureSound() {
        val tracker = LoopTracker()
        val points = track(*lateStart)
        points.forEach { tracker.add(it) }
        val loops = tracker.closeToStart()
        assertEquals(1, loops.size)
        assertEquals(loops, tracker.loops)
        assertNull(tracker.checkInvariants())
        assertEquals(0, tracker.guardTrips)
        assertFailsWith<IllegalStateException> { tracker.add(points.first()) }
        assertFailsWith<IllegalStateException> { tracker.closeToStart() }
        // A pause pending at the end does not split the line off
        val paused = LoopTracker()
        points.forEach { paused.add(it) }
        paused.breakSegment()
        assertEquals(1, paused.closeToStart().size)
    }

    @Test
    fun aTinyAdditionClaimsNothing() {
        val closing = LoopClosing.of(track(*lateStart))
        // A stored claim that leaves only a 2 m strip (600 m²) along the west side
        val claim = rectangle(2.0, -10.0, 310.0, 310.0)
        assertTrue(LoopClosing.addedLand(closing, claim).isEmpty)
        // A 40 m strip stays
        assertEquals(12_000.0, Areas.m2(LoopClosing.addedLand(closing, rectangle(40.0, -10.0, 310.0, 310.0))), 300.0)
    }
}
