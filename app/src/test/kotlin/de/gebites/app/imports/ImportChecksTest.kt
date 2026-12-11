package de.gebites.app.imports

import de.gebites.app.run.RunMeta
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImportChecksTest {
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
        id: String = "new",
    ) = RecordedRun(id, points.first().tMs, points.last().tMs, 0.0, points, segmentStarts = segmentStarts)

    private fun window(
        id: String,
        startMs: Long,
        endMs: Long,
    ) = RecordedRun(id, startMs, endMs, 0.0, emptyList())

    @Test
    fun aRunIsNotFast() {
        // 3 m/s, about 11 km/h
        val r = run(east(3.0, 600))
        assertEquals(3.0, ImportChecks.medianMovingSpeedMps(r)!!, 0.05)
        assertNull(ImportChecks.fastKmh(r))
    }

    @Test
    fun aRideIsFast() {
        // 6.4 m/s: 23 km/h
        assertEquals(23, ImportChecks.fastKmh(run(east(6.4, 600))))
    }

    @Test
    fun standingAndPausesDoNotSlowARideDown() {
        // A ride with a long stop at the lights (fixes on the spot) and a pause of 10 minutes (one long step)
        val ride = east(6.4, 300)
        val stop = (1..200).map { ride.last().copy(tMs = ride.last().tMs + it * 1_000L) }
        val after = east(6.4, 300, startS = stop.last().tMs / 1_000 + 600, x0 = 6.4 * 299 + 10)
        assertEquals(23, ImportChecks.fastKmh(run(ride + stop + after)))
    }

    @Test
    fun theWayAcrossASegmentBreakDoesNotCount() {
        // A run, then (after a break) more running: the jump between them would be a fast step
        val first = east(3.0, 100)
        val second = east(3.0, 100, startS = 100, x0 = 5_000.0)
        assertNull(ImportChecks.fastKmh(run(first + second, segmentStarts = listOf(100))))
        // Without the break, the one jump is a single second among 199: the median stays a run's
        assertNull(ImportChecks.fastKmh(run(first + second)))
    }

    @Test
    fun weightedByTimeNotByPoints() {
        // 20 minutes at 3 m/s with a fix every 10 s, then 2 minutes at 7 m/s with a fix every second
        val slow = east(3.0, 121, stepS = 10)
        val fast = east(7.0, 120, startS = 1_201, x0 = 3_600.0)
        assertNull(ImportChecks.fastKmh(run(slow + fast)))
    }

    @Test
    fun noMovingStepNoSpeed() {
        val still = (0 until 10).map { TrackPoint(50.0, 8.0, it * 1_000L) }
        assertNull(ImportChecks.medianMovingSpeedMps(run(still)))
        assertEquals(emptyList(), ImportChecks.warnings(run(still), emptyList()))
    }

    @Test
    fun overlapOfHalfTheShorterRunIsADuplicate() {
        val new = window("new", 0, 3_600_000)
        // Half of the shorter (a 40 min run, 20 min of it inside)
        val half = window("a", 3_600_000 - 1_200_000, 3_600_000 + 1_200_000)
        assertEquals(half, ImportChecks.overlappingRun(new, listOf(half)))
        // Less than half
        val less = window("b", 3_600_000 - 1_100_000, 3_600_000 + 1_300_000)
        assertNull(ImportChecks.overlappingRun(new, listOf(less)))
        // Inside a longer one: all of the shorter
        val inside = window("c", 600_000, 1_200_000)
        assertEquals(inside, ImportChecks.overlappingRun(new, listOf(inside)))
        // Touching only, or the same run
        assertNull(ImportChecks.overlappingRun(new, listOf(window("d", 3_600_000, 4_000_000))))
        assertNull(ImportChecks.overlappingRun(new, listOf(window("new", 0, 3_600_000))))
    }

    @Test
    fun theDuplicateChecksGoByTheTimesAloneSoAMetaDoes() {
        val new = run(east(3.0, 3_600), id = "new")
        // What the list keeps of a run on this phone: its times, none of its points
        val mine = RunMeta.of(window("mine", 600_000, 3_000_000))
        val short = RunMeta.of(window("short", 0, 600_000))
        assertEquals(0, mine.pointCount)
        assertEquals(mine, ImportChecks.overlappingRun(new, listOf(short, mine)))
        assertEquals(mine, ImportChecks.coveringRun(new, listOf(short, mine)))
        assertNull(ImportChecks.coveringRun(new, listOf(short)))
        assertEquals(listOf(ImportWarning.Duplicate(600_000)), ImportChecks.warnings(new, listOf(short, mine)))
        assertEquals(listOf(ImportWarning.Duplicate(600_000)), ImportChecks.skipReasons(new, listOf(short, mine)))
        assertEquals(emptyList(), ImportChecks.skipReasons(new, listOf(short)))
    }

    @Test
    fun theMostOverlappingRunIsNamed() {
        val new = window("new", 0, 3_600_000)
        val some = window("a", 1_800_000, 5_400_000)
        val most = window("b", 0, 3_000_000)
        assertEquals(most, ImportChecks.overlappingRun(new, listOf(some, most)))
    }

    @Test
    fun warningsFastFirstThenDuplicate() {
        val ride = run(east(6.4, 600))
        val mine = window("mine", 60_000, 500_000)
        assertEquals(
            listOf(ImportWarning.Fast(23), ImportWarning.Duplicate(60_000)),
            ImportChecks.warnings(ride, listOf(mine)),
        )
    }

    @Test
    fun aShortRunOnThePhoneInsideALongImportDoesNotCoverIt() {
        // An hour on the watch; the phone recorded one minute of it (started and stopped again)
        val watch = window("new", 0, 60 * MINUTE)
        val short = window("phone", 10 * MINUTE, 11 * MINUTE)
        assertNull(ImportChecks.coveringRun(watch, listOf(short)))
        assertEquals(emptyList(), ImportChecks.skipReasons(watch, listOf(short)))
        // The question asked by hand keeps its rule: all of the shorter one is inside
        assertEquals(short, ImportChecks.overlappingRun(watch, listOf(short)))
        assertEquals(listOf(ImportWarning.Duplicate(10 * MINUTE)), ImportChecks.warnings(watch, listOf(short)))
    }

    @Test
    fun aRunOnThePhoneCoveringHalfOfTheImportCoversIt() {
        val watch = window("new", 0, 60 * MINUTE)
        // Exactly half of the import, at its start or reaching over its end
        val firstHalf = window("a", 0, 30 * MINUTE)
        assertEquals(firstHalf, ImportChecks.coveringRun(watch, listOf(firstHalf)))
        val secondHalf = window("b", 30 * MINUTE, 3 * 60 * MINUTE)
        assertEquals(secondHalf, ImportChecks.coveringRun(watch, listOf(secondHalf)))
        // One millisecond less than half
        assertNull(ImportChecks.coveringRun(watch, listOf(window("c", 0, 30 * MINUTE - 1))))
        assertNull(ImportChecks.coveringRun(watch, listOf(window("d", 30 * MINUTE + 1, 3 * 60 * MINUTE))))
        // All of it
        val all = window("e", 0, 60 * MINUTE)
        assertEquals(all, ImportChecks.coveringRun(watch, listOf(all)))
        // Touching only, the same run, or an import without a duration
        assertNull(ImportChecks.coveringRun(watch, listOf(window("f", 60 * MINUTE, 90 * MINUTE))))
        assertNull(ImportChecks.coveringRun(watch, listOf(window("new", 0, 60 * MINUTE))))
        assertNull(ImportChecks.coveringRun(window("g", 5 * MINUTE, 5 * MINUTE), listOf(all)))
    }

    @Test
    fun aMuchLongerRunOnThePhoneThatContainsTheImportCoversIt() {
        // Ten minutes on the watch inside four hours on the phone
        val watch = window("new", 60 * MINUTE, 70 * MINUTE)
        val long = window("phone", 0, 4 * 60 * MINUTE)
        assertEquals(long, ImportChecks.coveringRun(watch, listOf(long)))
        assertEquals(listOf(ImportWarning.Duplicate(0)), ImportChecks.skipReasons(watch, listOf(long)))
    }

    @Test
    fun theRunCoveringTheMostIsNamed() {
        val watch = window("new", 0, 60 * MINUTE)
        val some = window("a", 30 * MINUTE, 90 * MINUTE)
        val most = window("b", 0, 50 * MINUTE)
        val short = window("c", 55 * MINUTE, 56 * MINUTE)
        assertEquals(most, ImportChecks.coveringRun(watch, listOf(some, most, short)))
    }

    @Test
    fun skipReasonsFastFirstThenDuplicate() {
        // A ride of 599 seconds
        val ride = run(east(6.4, 600))
        val mine = window("mine", 60_000, 500_000)
        assertEquals(
            listOf(ImportWarning.Fast(23), ImportWarning.Duplicate(60_000)),
            ImportChecks.skipReasons(ride, listOf(mine)),
        )
        // A minute on the phone inside it: only the speed is left
        val short = window("short", 60_000, 120_000)
        assertEquals(listOf(ImportWarning.Fast(23)), ImportChecks.skipReasons(ride, listOf(short)))
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
