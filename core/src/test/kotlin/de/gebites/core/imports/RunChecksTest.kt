package de.gebites.core.imports

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RunChecksTest {
    private val projection = LocalProjection(50.0, 8.0)

    /** Points going east at [mps], one every [stepS] seconds, from [startS]. */
    private fun east(
        mps: Double,
        n: Int,
        stepS: Long = 1,
        startS: Long = 0,
        x0: Double = 0.0,
    ): List<TrackPoint> =
        (0 until n).map { i ->
            TrackPoint(projection.lat(0.0), projection.lon(x0 + mps * stepS * i), (startS + i * stepS) * 1_000)
        }

    private fun run(
        points: List<TrackPoint>,
        segmentStarts: List<Int> = emptyList(),
    ) = RecordedRun("new", points.first().tMs, points.last().tMs, 0.0, points, segmentStarts = segmentStarts)

    private fun window(
        id: String,
        startMs: Long,
        endMs: Long,
    ) = RecordedRun(id, startMs, endMs, 0.0, emptyList())

    @Test
    fun aRunIsNotFast() {
        // 3 m/s, about 11 km/h
        val r = run(east(3.0, 600))
        assertEquals(3.0, RunChecks.medianMovingSpeedMps(r)!!, 0.05)
        assertNull(RunChecks.fastKmh(r))
    }

    @Test
    fun aRideIsFast() {
        // 6.4 m/s: 23 km/h
        assertEquals(23, RunChecks.fastKmh(run(east(6.4, 600))))
    }

    @Test
    fun standingAndPausesDoNotSlowARideDown() {
        // A ride with a long stop at the lights (fixes on the spot) and a pause of 10 minutes (one long step)
        val ride = east(6.4, 300)
        val stop = (1..200).map { ride.last().copy(tMs = ride.last().tMs + it * 1_000L) }
        val after = east(6.4, 300, startS = stop.last().tMs / 1_000 + 600, x0 = 6.4 * 299 + 10)
        assertEquals(23, RunChecks.fastKmh(run(ride + stop + after)))
    }

    @Test
    fun theWayAcrossASegmentBreakDoesNotCount() {
        // A run, then (after a break) more running: the jump between them would be a fast step
        val first = east(3.0, 100)
        val second = east(3.0, 100, startS = 100, x0 = 5_000.0)
        assertNull(RunChecks.fastKmh(run(first + second, segmentStarts = listOf(100))))
        // Without the break, the one jump is a single second among 199: the median stays a run's
        assertNull(RunChecks.fastKmh(run(first + second)))
    }

    @Test
    fun weightedByTimeNotByPoints() {
        // 20 minutes at 3 m/s with a fix every 10 s, then 2 minutes at 7 m/s with a fix every second
        val slow = east(3.0, 121, stepS = 10)
        val fast = east(7.0, 120, startS = 1_201, x0 = 3_600.0)
        assertNull(RunChecks.fastKmh(run(slow + fast)))
    }

    @Test
    fun noMovingStepNoSpeed() {
        val still = (0 until 10).map { TrackPoint(50.0, 8.0, it * 1_000L) }
        assertNull(RunChecks.medianMovingSpeedMps(run(still)))
        assertNull(RunChecks.fastKmh(run(still)))
    }

    @Test
    fun overlapOfHalfTheShorterRunIsADuplicate() {
        val new = window("new", 0, 3_600_000)
        // Half of the shorter (a 40 min run, 20 min of it inside)
        val half = window("a", 3_600_000 - 1_200_000, 3_600_000 + 1_200_000)
        assertEquals(half, RunChecks.overlappingRun(new, listOf(half)))
        // Less than half
        val less = window("b", 3_600_000 - 1_100_000, 3_600_000 + 1_300_000)
        assertNull(RunChecks.overlappingRun(new, listOf(less)))
        // Inside a longer one: all of the shorter
        val inside = window("c", 600_000, 1_200_000)
        assertEquals(inside, RunChecks.overlappingRun(new, listOf(inside)))
        // Touching only, or the same run
        assertNull(RunChecks.overlappingRun(new, listOf(window("d", 3_600_000, 4_000_000))))
        assertNull(RunChecks.overlappingRun(new, listOf(window("new", 0, 3_600_000))))
    }

    @Test
    fun theMostOverlappingRunIsNamed() {
        val new = window("new", 0, 3_600_000)
        val some = window("a", 1_800_000, 5_400_000)
        val most = window("b", 0, 3_000_000)
        assertEquals(most, RunChecks.overlappingRun(new, listOf(some, most)))
    }

    @Test
    fun aShortRunInsideALongImportDoesNotCoverItButOverlapsIt() {
        // An hour on the watch; the phone recorded one minute of it (started and stopped again)
        val watch = window("new", 0, 60 * MINUTE)
        val short = window("phone", 10 * MINUTE, 11 * MINUTE)
        assertNull(RunChecks.coveringRun(watch, listOf(short)))
        // The question asked by hand keeps its rule: all of the shorter one is inside
        assertEquals(short, RunChecks.overlappingRun(watch, listOf(short)))
    }

    @Test
    fun aRunCoveringHalfOfTheImportCoversIt() {
        val watch = window("new", 0, 60 * MINUTE)
        // Exactly half of the import, at its start or reaching over its end
        val firstHalf = window("a", 0, 30 * MINUTE)
        assertEquals(firstHalf, RunChecks.coveringRun(watch, listOf(firstHalf)))
        val secondHalf = window("b", 30 * MINUTE, 3 * 60 * MINUTE)
        assertEquals(secondHalf, RunChecks.coveringRun(watch, listOf(secondHalf)))
        // One millisecond less than half
        assertNull(RunChecks.coveringRun(watch, listOf(window("c", 0, 30 * MINUTE - 1))))
        assertNull(RunChecks.coveringRun(watch, listOf(window("d", 30 * MINUTE + 1, 3 * 60 * MINUTE))))
        // All of it
        val all = window("e", 0, 60 * MINUTE)
        assertEquals(all, RunChecks.coveringRun(watch, listOf(all)))
        // Touching only, the same run, or an import without a duration
        assertNull(RunChecks.coveringRun(watch, listOf(window("f", 60 * MINUTE, 90 * MINUTE))))
        assertNull(RunChecks.coveringRun(watch, listOf(window("new", 0, 60 * MINUTE))))
        assertNull(RunChecks.coveringRun(window("g", 5 * MINUTE, 5 * MINUTE), listOf(all)))
    }

    @Test
    fun aMuchLongerRunThatContainsTheImportCoversIt() {
        // Ten minutes on the watch inside four hours on the phone
        val watch = window("new", 60 * MINUTE, 70 * MINUTE)
        val long = window("phone", 0, 4 * 60 * MINUTE)
        assertEquals(long, RunChecks.coveringRun(watch, listOf(long)))
    }

    @Test
    fun theRunCoveringTheMostIsNamed() {
        val watch = window("new", 0, 60 * MINUTE)
        val some = window("a", 30 * MINUTE, 90 * MINUTE)
        val most = window("b", 0, 50 * MINUTE)
        val short = window("c", 55 * MINUTE, 56 * MINUTE)
        assertEquals(most, RunChecks.coveringRun(watch, listOf(some, most, short)))
    }

    @Test
    fun theSameActivityImportedAnotherWayIsFound() {
        val gpx = window("new", 0, 60 * MINUTE).copy(imported = true)

        fun other(
            startMs: Long,
            endMs: Long,
            id: String = "other",
        ) = window(id, startMs, endMs).copy(imported = true)
        // The identical track, and one off by 5 s at both ends
        for (same in listOf(other(0, 60 * MINUTE), other(-5_000, 60 * MINUTE + 5_000))) {
            assertEquals(same, RunChecks.sameImport(gpx, listOf(same)))
        }
        // One end further off
        assertNull(RunChecks.sameImport(gpx, listOf(other(5_001, 60 * MINUTE), other(0, 60 * MINUTE - 5_001))))
        // The run itself
        assertNull(RunChecks.sameImport(gpx, listOf(other(0, 60 * MINUTE, id = "new"))))
        // The closest one is named
        val near = other(1_000, 60 * MINUTE, "near")
        assertEquals(near, RunChecks.sameImport(gpx, listOf(other(2_000, 60 * MINUTE + 2_000), near)))
    }

    @Test
    fun aRunRecordedByThePhoneIsNoSameImport() {
        val recorded = window("phone", 0, 60 * MINUTE)
        val gpx = window("new", 0, 60 * MINUTE).copy(imported = true)
        assertNull(RunChecks.sameImport(gpx, listOf(recorded)))
        assertNull(RunChecks.sameImport(recorded, listOf(gpx)))
    }

    @Test
    fun runsWithoutADurationAreNoSameImport() {
        val none = window("new", 0, 0).copy(imported = true)
        val short = window("a", 0, 1_000).copy(imported = true)
        val negative = window("b", 1_000, 0).copy(imported = true)
        assertNull(RunChecks.sameImport(none, listOf(short, negative)))
        assertNull(RunChecks.sameImport(short, listOf(none, negative)))
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
