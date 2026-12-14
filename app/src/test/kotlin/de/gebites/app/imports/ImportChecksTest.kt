package de.gebites.app.imports

import de.gebites.app.run.RunMeta
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.test.Test
import kotlin.test.assertEquals

/** The questions and skip reasons of an import; the rules themselves are tested with `RunChecks` in core. */
class ImportChecksTest {
    private val projection = LocalProjection(50.0, 8.0)

    /** Points going east at [mps], one every second. */
    private fun east(
        mps: Double,
        n: Int,
    ): List<TrackPoint> = (0 until n).map { i -> TrackPoint(projection.lat(0.0), projection.lon(mps * i), i * 1_000L) }

    private fun run(
        points: List<TrackPoint>,
        id: String = "new",
    ) = RecordedRun(id, points.first().tMs, points.last().tMs, 0.0, points)

    private fun window(
        id: String,
        startMs: Long,
        endMs: Long,
    ) = RecordedRun(id, startMs, endMs, 0.0, emptyList())

    @Test
    fun noMovingStepNoWarning() {
        val still = (0 until 10).map { TrackPoint(50.0, 8.0, it * 1_000L) }
        assertEquals(emptyList(), ImportChecks.warnings(run(still), emptyList()))
    }

    @Test
    fun theDuplicateChecksGoByTheTimesAloneSoAMetaDoes() {
        val new = run(east(3.0, 3_600), id = "new")
        // What the list keeps of a run on this phone: its times, none of its points
        val mine = RunMeta.of(window("mine", 600_000, 3_000_000))
        val short = RunMeta.of(window("short", 0, 600_000))
        assertEquals(0, mine.pointCount)
        assertEquals(listOf(ImportWarning.Duplicate(600_000)), ImportChecks.warnings(new, listOf(short, mine)))
        assertEquals(listOf(ImportWarning.Duplicate(600_000)), ImportChecks.skipReasons(new, listOf(short, mine)))
        assertEquals(emptyList(), ImportChecks.skipReasons(new, listOf(short)))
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
    fun aShortRunOnThePhoneInsideALongImportIsAQuestionButNoSkip() {
        // An hour on the watch; the phone recorded one minute of it (started and stopped again)
        val watch = window("new", 0, 60 * MINUTE)
        val short = window("phone", 10 * MINUTE, 11 * MINUTE)
        assertEquals(emptyList(), ImportChecks.skipReasons(watch, listOf(short)))
        assertEquals(listOf(ImportWarning.Duplicate(10 * MINUTE)), ImportChecks.warnings(watch, listOf(short)))
    }

    @Test
    fun aMuchLongerRunOnThePhoneThatContainsTheImportIsASkip() {
        // Ten minutes on the watch inside four hours on the phone
        val watch = window("new", 60 * MINUTE, 70 * MINUTE)
        val long = window("phone", 0, 4 * 60 * MINUTE)
        assertEquals(listOf(ImportWarning.Duplicate(0)), ImportChecks.skipReasons(watch, listOf(long)))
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
