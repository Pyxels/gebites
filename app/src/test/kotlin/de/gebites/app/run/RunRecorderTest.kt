package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.haversineM
import de.gebites.core.loop.LoopDetector
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RunRecorderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000L

    private fun recorder(dir: File = tmp.root) = RunRecorder(dir, RunStore(dir)) { now }

    private val a = TrackPoint(50.0, 8.0, 2_000, 5f)
    private val b = TrackPoint(50.001, 8.0, 3_000)
    private val c = TrackPoint(50.002, 8.0, 4_000)

    /** A fix whose monotonic time follows its own time, as normally. */
    private fun RunRecorder.fix(p: TrackPoint) = onFix(p, p.tMs * 1_000_000)

    private fun RunRecorder.recording() = assertIs<RecordingState.Recording>(state.value)

    @Test
    fun startRecords() {
        val r = recorder()
        assertTrue(r.start())
        val s = r.recording()
        assertEquals(1_000, s.startedAtMs)
        assertEquals(emptyList(), s.points)
        assertFalse(r.start())
    }

    @Test
    fun fixesGrowPointsAndDistance() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        val s = r.recording()
        assertEquals(listOf(a, b), s.points)
        assertEquals(haversineM(a, b), s.distanceM, 1e-9)
    }

    @Test
    fun fixWhileIdleIsIgnored() {
        val r = recorder()
        r.fix(a)
        assertEquals(RecordingState.Idle, r.state.value)
    }

    @Test
    fun nonIncreasingTimeIsDropped() {
        val r = recorder()
        r.start()
        r.fix(b)
        r.fix(b)
        r.fix(a)
        assertEquals(listOf(b), r.recording().points)
    }

    @Test
    fun orderFollowsMonotonicTimeNotFixTime() {
        val r = recorder()
        r.start()
        val future = TrackPoint(50.0, 8.0, 99_000_000)
        r.onFix(future, 1)
        // Fix time goes back, monotonic time goes on: kept
        r.onFix(b, 2)
        // Monotonic time not newer: dropped
        r.onFix(c, 2)
        assertEquals(listOf(future, b), r.recording().points)
    }

    @Test
    fun stopSavesRunAndDeletesLog() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        now = 9_000
        val result = assertIs<StopResult.Saved>(r.stop())
        assertEquals(8_000, result.run.durationMs)
        assertTrue(File(tmp.root, "runs/${result.run.id}.json").isFile)
        assertFalse(File(tmp.root, "current-run.ndjson").exists())
        assertEquals(RecordingState.Idle, r.state.value)
        assertEquals(listOf(result.run), RunStore(tmp.root).loadAll())
    }

    @Test
    fun stopWithOnePointDiscards() {
        val r = recorder()
        r.start()
        r.fix(a)
        assertEquals(StopResult.Discarded, r.stop())
        assertFalse(File(tmp.root, "runs").exists())
        assertFalse(File(tmp.root, "current-run.ndjson").exists())
        assertEquals(RecordingState.Idle, r.state.value)
    }

    @Test
    fun saveFailureKeepsRecordingAndLog() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        // A file where the runs directory should be
        File(tmp.root, "runs").writeText("")
        assertEquals(StopResult.Failed, r.stop())
        assertTrue(File(tmp.root, "current-run.ndjson").isFile)
        r.fix(c)
        assertEquals(listOf(a, b, c), r.recording().points)
        assertEquals(listOf(a, b, c), recorder().also { it.restore() }.recording().points)
    }

    @Test
    fun restoreBringsBackTheRun() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        val before = first.recording()
        val second = recorder()
        second.restore()
        val after = second.recording()
        assertEquals(before.id, after.id)
        assertEquals(before.points, after.points)
        assertEquals(before.distanceM, after.distanceM, 1e-9)
        // And it keeps appending to the same log
        second.fix(c)
        assertEquals(listOf(a, b, c), recorder().also { it.restore() }.recording().points)
    }

    @Test
    fun resumedRunStoppedMuchLaterEndsAtItsLastFix() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        // The process dies; days later the app opens again and the run is stopped
        now = 8 * 24 * 60 * 60 * 1000L
        val second = recorder()
        second.restore()
        val run = assertIs<StopResult.Saved>(second.stop()).run
        assertEquals(1_000L, run.startedAtMs)
        assertEquals(b.tMs, run.endedAtMs)
    }

    @Test
    fun resumedRunStillRecordingEndsNow() {
        val first = recorder()
        first.start()
        first.fix(a)
        now = 10_000L
        val second = recorder()
        second.restore()
        second.fix(b)
        val run = assertIs<StopResult.Saved>(second.stop()).run
        assertEquals(10_000L, run.endedAtMs)
        // A fresh run ends at the Stop tap however old its fixes are
        val third = recorder()
        third.start()
        third.fix(a)
        third.fix(b)
        now = 8 * 24 * 60 * 60 * 1000L
        assertEquals(now, assertIs<StopResult.Saved>(third.stop()).run.endedAtMs)
    }

    @Test
    fun restoreSkipsTruncatedTail() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        File(tmp.root, "current-run.ndjson").appendText("{\"lat\":50.0,\"lo")
        val second = recorder()
        second.restore()
        assertEquals(listOf(a, b), second.recording().points)
    }

    @Test
    fun fixAfterRestoreWithTruncatedTailSurvives() {
        val first = recorder()
        first.start()
        first.fix(a)
        File(tmp.root, "current-run.ndjson").appendText("{\"lat\":50.0,\"lo")
        val second = recorder()
        second.restore()
        second.fix(b)
        assertEquals(listOf(a, b), recorder().also { it.restore() }.recording().points)
    }

    @Test
    fun restoreDeletesBrokenLog() {
        val log = File(tmp.root, "current-run.ndjson")
        log.writeText("garbage\n")
        val r = recorder()
        r.restore()
        assertEquals(RecordingState.Idle, r.state.value)
        assertFalse(log.exists())
    }

    @Test
    fun liveLoopsFillDuringFixes() {
        val r = recorder()
        r.start()
        squareLoop().forEach { r.fix(it) }
        val s = r.recording()
        assertEquals(1, s.loopCount)
        assertEquals(s.loopAreaM2, Areas.m2(s.loopUnion), 1e-6)
        assertEquals(40_000.0, s.loopAreaM2, 400.0)
    }

    @Test
    fun restoreRebuildsTheLoops() {
        val first = recorder()
        first.start()
        squareLoop().forEach { first.fix(it) }
        val before = first.recording()
        val second = recorder()
        second.restore()
        val after = second.recording()
        assertEquals(1, after.loopCount)
        assertEquals(before.loopAreaM2, after.loopAreaM2)
        assertTrue(before.loopUnion.equalsExact(after.loopUnion))
    }

    @Test
    fun stopCarriesTheLoopsAndClaimsNothing() {
        val r = recorder()
        r.start()
        squareLoop().forEach { r.fix(it) }
        val saved = assertIs<StopResult.Saved>(r.stop())
        assertEquals(1, saved.loops.size)
        assertEquals(40_000.0, saved.claimM2, 400.0)
        assertEquals(saved.claimM2, Areas.m2(saved.claim), 1e-6)
        // Final detection on the saved points (what the server runs) gives the same
        val final = LoopDetector.detect(saved.run.points)
        assertEquals(saved.loops.size, final.size)
        assertEquals(saved.claimM2, Areas.m2(LoopDetector.claimGeometry(final)), 1.0)
        // The phone no longer claims: the land comes from the server
        assertFalse(File(tmp.root, "claims.json").exists())
    }

    @Test
    fun startBeforeRestoreBringsBackTheLeftRun() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        val id = first.recording().id
        val second = recorder()
        assertFalse(second.isRestored.value)
        // Run tapped before the background restore got to it: the left run wins, its log is not overwritten
        assertFalse(second.start())
        assertTrue(second.isRestored.value)
        assertEquals(id, second.recording().id)
        assertEquals(listOf(a, b), second.recording().points)
    }

    @Test
    fun crashAfterSaveFinishesTheRunOnRestore() {
        val first = recorder()
        first.start()
        squareLoop().forEach { first.fix(it) }
        val s = first.recording()
        // The process dies after saving, before the log is deleted
        val run = RecordedRun(s.id, s.startedAtMs, now, s.distanceM, s.points)
        RunStore(tmp.root).save(run)
        val second = recorder()
        second.restore()
        assertEquals(RecordingState.Idle, second.state.value)
        assertFalse(File(tmp.root, "current-run.ndjson").exists())
        assertEquals(listOf(run), RunStore(tmp.root).loadAll())
    }
}
