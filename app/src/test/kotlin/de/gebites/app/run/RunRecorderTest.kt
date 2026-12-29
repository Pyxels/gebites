package de.gebites.app.run

import de.gebites.app.ui.TrackStatsUi
import de.gebites.app.ui.trackStatsOf
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.geo.Areas
import de.gebites.core.haversineM
import de.gebites.core.loop.Loop
import de.gebites.core.loop.LoopDetector
import de.gebites.core.loop.LoopTracker
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.locationtech.jts.geom.TopologyException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val MIN = 60_000L

class RunRecorderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000L

    private fun recorder(dir: File = tmp.root) = RunRecorder(dir, RunStore(dir), { now })

    // About 11 m apart, 1 s apart: what the track filter keeps
    private val a = TrackPoint(50.0, 8.0, 2_000, 5f)
    private val b = TrackPoint(50.0001, 8.0, 3_000)
    private val c = TrackPoint(50.0002, 8.0, 4_000)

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
    fun fixesWhilePausedKeepTheGpsFreshButAddNoPoints() {
        val r = recorder()
        r.start()
        r.fix(a)
        assertTrue(r.pause())
        r.fix(b)
        assertEquals(listOf(a), r.recording().points)
        assertEquals(3_000L, r.recording().lastFixAtMs)
        // Resumed: the fix during the pause counts, so no "GPS lost" at once
        assertTrue(r.resume())
        assertEquals(3_000L, r.recording().lastFixAtMs)
    }

    @Test
    fun lastFixTimeNeverGoesBack() {
        val r = recorder()
        r.start()
        r.fix(b)
        // An older fix (dropped) does not turn the time back
        r.fix(a)
        assertEquals(3_000L, r.recording().lastFixAtMs)
        r.fix(c)
        assertEquals(4_000L, r.recording().lastFixAtMs)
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
    fun resumedRunStoppedWithinTheHourEndsNow() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        // The process dies; Stop is tapped up to an hour after the last fix: the end is the tap, as before
        now = b.tMs + 60 * 60 * 1000L
        val second = recorder()
        second.restore()
        assertEquals(now, assertIs<StopResult.Saved>(second.stop()).run.endedAtMs)
    }

    @Test
    fun finishedAtItsLastFixWhateverItsAge() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        // The process dies; 40 minutes later (a Stop would still end it now) the run is finished, not recorded on
        now = b.tMs + 40 * 60 * 1000L
        val second = recorder()
        second.restore()
        val run = assertIs<StopResult.Saved>(second.stop(atLastFix = true)).run
        assertEquals(1_000L, run.startedAtMs)
        assertEquals(b.tMs, run.endedAtMs)
        assertEquals(2_000, run.movingMs)
        assertEquals(listOf(a, b), run.points)
        assertEquals(RecordingState.Idle, second.state.value)
        assertFalse(File(tmp.root, "current-run.ndjson").exists())
        // Days later too, and for a run of this process (its service died alone)
        val third = recorder()
        third.start()
        val startedAt = now
        third.fix(a.copy(tMs = now + 1_000))
        third.fix(b.copy(tMs = now + 2_000))
        now += 8 * 24 * 60 * 60 * 1000L
        val later = assertIs<StopResult.Saved>(third.stop(atLastFix = true)).run
        assertEquals(startedAt + 2_000, later.endedAtMs)
    }

    @Test
    fun finishedAtItsLastFixNeverEndsBeforeItsStartAndDropsARunTooShort() {
        // Fix times behind the phone's clock: the run ends at its start, not before it
        now = 10_000
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        now = 40 * 60 * 1000L
        assertEquals(10_000L, assertIs<StopResult.Saved>(r.stop(atLastFix = true)).run.endedAtMs)
        // One fix only: dropped as by Stop
        val short = recorder()
        short.start()
        short.fix(a)
        assertEquals(StopResult.Discarded, short.stop(atLastFix = true))
        assertEquals(RecordingState.Idle, short.state.value)
    }

    @Test
    fun finishedAtItsLastFixCountsThePausesUpToItOnly() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        // Paused and resumed after the last fix; the process dies before the next one
        now = 5_000
        first.pause()
        now = 65_000
        first.resume()
        now = b.tMs + 40 * 60 * 1000L
        val second = recorder()
        second.restore()
        assertFalse(second.recording().paused)
        val run = assertIs<StopResult.Saved>(second.stop(atLastFix = true)).run
        assertEquals(b.tMs, run.endedAtMs)
        assertEquals(0, run.pausedMs)
        assertEquals(2_000, run.movingMs)
        // A pause before the last fix counts in full, from the fix before it (4 s) to the one after it (1 s); one left
        // on after the last fix not at all
        val r = recorder()
        r.start()
        val startedAt = now
        r.fix(a.copy(tMs = now + 1_000))
        now += 5_000
        r.pause()
        now += 60_000
        r.resume()
        val last = b.copy(tMs = now + 1_000)
        r.fix(last)
        now += 4_000
        r.pause()
        now += 40 * 60 * 1000L
        val paused = assertIs<StopResult.Saved>(r.stop(atLastFix = true)).run
        assertEquals(last.tMs, paused.endedAtMs)
        assertEquals(65_000, paused.pausedMs)
        assertEquals(last.tMs - startedAt - 65_000, paused.movingMs)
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
    fun smallLoopsCloseButAreNotCounted() {
        val r = recorder()
        r.start()
        squareWithSmallLoop().forEach { r.fix(it) }
        val s = r.recording()
        // Both close (each buzzes) and claim, one is shown; the same after a restart
        assertEquals(2, s.loopCount)
        assertEquals(1, s.shownLoops)
        assertEquals(43_600.0, s.loopAreaM2, 600.0)
        val second = recorder()
        second.restore()
        assertEquals(2, second.recording().loopCount)
        assertEquals(1, second.recording().shownLoops)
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
    fun aDetourOutAndBackIsNoPartOfTheClaim() {
        val r = recorder()
        r.start()
        squareWithDetour().forEach { r.fix(it) }
        // Live the slivers of the detour still show; the run's claim is the square, as the server takes it
        val live = assertIs<RecordingState.Recording>(r.state.value).loopUnion
        assertTrue(live.numGeometries > 1)
        val saved = assertIs<StopResult.Saved>(r.stop())
        assertEquals(1, saved.claim.numGeometries)
        assertEquals(40_000.0, saved.claimM2, 500.0)
        assertEquals(saved.claimM2, Areas.m2(saved.claim), 1e-6)
        val claim = LoopDetector.claimGeometry(LoopDetector.detect(saved.run.points))
        assertEquals(0.0, Areas.m2(claim.symDifference(saved.claim)), 1.0)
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

    @Test
    fun filteredFixesAreNotStoredOrCounted() {
        val r = recorder()
        r.start()
        r.fix(a)
        // Too inaccurate, standing still, a spike: all dropped
        r.fix(b.copy(acc = 45f))
        r.fix(a.copy(lat = a.lat + 0.00001, tMs = 2_500))
        r.fix(TrackPoint(50.01, 8.0, 3_200))
        // Its monotonic time after the dropped ones (dropped fixes still count for the ordering)
        r.onFix(b, 4_000_000_000)
        val s = r.recording()
        assertEquals(listOf(a, b), s.points)
        assertEquals(haversineM(a, b), s.distanceM, 1e-9)
        assertEquals(listOf(a, b), recorder().also { it.restore() }.recording().points)
    }

    @Test
    fun pauseIgnoresFixesAndResumeStartsASegment() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        now = 5_000
        assertTrue(r.pause())
        assertFalse(r.pause())
        r.fix(c)
        assertEquals(listOf(a, b), r.recording().points)
        assertTrue(r.recording().paused)
        now = 65_000
        assertTrue(r.resume())
        assertFalse(r.resume())
        // Far away after the pause: kept (the filter starts over), not counted as distance
        val far = TrackPoint(50.01, 8.0, 66_000)
        r.fix(far)
        val s = r.recording()
        assertEquals(listOf(a, b, far), s.points)
        assertEquals(listOf(2), s.segmentStarts)
        assertEquals(60_000, s.pausedMs)
        assertEquals(haversineM(a, b), s.distanceM, 1e-9)
        // Moving time: 4 s before the pause, 5 s after it
        assertEquals(9_000, s.movingMs(70_000))
        now = 70_000
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(listOf(2), run.segmentStarts)
        // Saved, the pause goes from the last fix before it (2 s) to the first one after it (1 s), as others see it
        assertEquals(63_000, run.pausedMs)
        assertEquals(6_000, run.movingMs)
        assertEquals(RecordedRun.VERSION, run.version)
    }

    @Test
    fun stoppedWhilePausedCountsThePauseToTheEnd() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        now = 5_000
        r.pause()
        now = 20_000
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(15_000, run.pausedMs)
        assertEquals(4_000, run.movingMs)
        assertEquals(emptyList(), run.segmentStarts)
    }

    @Test
    fun aStopWithoutPauseIsPausedTimeOnceTheRunIsSaved() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        // Ten minutes standing, no Pause tapped: the next kept fix is 11 m on
        r.fix(c.copy(tMs = b.tMs + 600_000))
        now = b.tMs + 601_000
        // While recording nothing changes
        assertEquals(0, r.recording().pausedMs)
        assertEquals(now - 1_000, r.recording().movingMs(now))
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(600_000, run.pausedMs)
        assertEquals(3_000, run.movingMs)
        assertEquals(emptyList(), run.segmentStarts)
    }

    /** 900 fixes, one every 2 s and 6 m apart from [startMs] + 2 s on: a steady run of half an hour. */
    private fun steady(startMs: Long) =
        (1..900).map { TrackPoint(50.0 + it * 6.0 / 111_195.0, 8.0, startMs + it * 2_000L, 5f) }

    /** Later by [ms] from fix [from] on. */
    private fun List<TrackPoint>.later(
        from: Int,
        ms: Long,
    ) = mapIndexed { k, p -> if (k < from) p else p.copy(tMs = p.tMs + ms) }

    /**
     * [fixes] recorded with the phone's clock at [startMs] when it starts and at [endMs] when it stops. The run as its
     * owner has it, and the numbers others work out from its track.
     */
    private fun record(
        fixes: List<TrackPoint>,
        startMs: Long,
        endMs: Long,
    ): Pair<RecordedRun, TrackStatsUi> {
        val r = recorder(tmp.newFolder())
        now = startMs
        r.start()
        // In the order they came, whatever their own times say
        fixes.forEachIndexed { k, p -> r.onFix(p, (k + 1) * 2_000_000_000L) }
        now = endMs
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(fixes, run.points)
        assertEquals(emptyList(), run.segmentStarts)
        return run to trackStatsOf(run.points, run.segmentStarts, run.startedAtMs, run.endedAtMs)
    }

    private fun assertPaused(
        pausedMs: Long,
        movingMs: Long,
        recorded: Pair<RecordedRun, TrackStatsUi>,
        what: String,
    ) {
        val (run, others) = recorded
        assertEquals(
            listOf(pausedMs to movingMs, pausedMs to movingMs),
            listOf(run.pausedMs to run.movingMs, others.pausedMs to others.movingMs),
            what,
        )
    }

    @Test
    fun fixesWithAWrongTimeAreNoStop() {
        val start = 1_796_558_400_000L
        val half = 30 * MIN
        val good = steady(start)

        fun wrong(
            fixes: IntRange,
            byMs: Long,
            of: List<TrackPoint> = good,
        ) = of.mapIndexed { k, p -> if (k in fixes) p.copy(tMs = p.tMs + byMs) else p }
        val cases =
            mapOf(
                "none" to good,
                "one an hour ahead" to wrong(99..99, 60 * MIN),
                "the first 1024 weeks old" to wrong(0..0, -1024 * 7 * 24 * 60 * MIN),
                "the first three 10 min behind" to wrong(0..2, -10 * MIN),
                "one 15 min behind" to wrong(600..600, -15 * MIN),
                "the last an hour ahead" to wrong(899..899, 60 * MIN),
                "some ahead" to wrong(100..149, 10 * MIN),
            )
        for ((what, fixes) in cases) assertPaused(0, half, record(fixes, start, start + half), what)
        // Ten minutes standing before fix 450 are found all the same, also right beside the wrong fix
        val stopped = good.later(450, 10 * MIN)
        for (k in listOf(0, 99, 449, 450, 600, 899)) {
            for (by in listOf(60 * MIN, -60 * MIN)) {
                val (run, others) = record(wrong(k..k, by, stopped), start, start + half + 10 * MIN)
                assertEquals(run.pausedMs, others.pausedMs, "fix $k by $by")
                // The gap is the stop and the 2 s to the next fix, 4 s when that is the wrong one
                assertTrue(run.pausedMs - 10 * MIN in 2_000L..4_000L, "fix $k by $by: ${run.pausedMs}")
            }
        }
    }

    @Test
    fun aPhoneClockThatIsOffLeavesTheStopsWhole() {
        val gnss = 1_796_558_400_000L
        // Ten minutes standing up to the last few fixes
        val fixes = steady(gnss).later(890, 10 * MIN)
        for (off in listOf(0L, -5 * MIN, 5 * MIN, -90 * MIN, 90 * MIN)) {
            val start = gnss + off
            assertPaused(10 * MIN + 2_000, 30 * MIN - 2_000, record(fixes, start, start + 40 * MIN), "off by $off")
        }
    }

    @Test
    fun aPauseResumedInPlaceCountsOnce() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        now = 5_000
        r.pause()
        now = 605_000
        r.resume()
        r.fix(c.copy(tMs = 606_000))
        now = 607_000
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(listOf(2), run.segmentStarts)
        // With the 2 s before and the 1 s after the pause
        assertEquals(603_000, run.pausedMs)
        assertEquals(3_000, run.movingMs)
    }

    @Test
    fun aPauseWhoseResumeTheLogLostCountsOnce() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        now = 5_000
        first.pause()
        now = 305_000
        first.resume()
        first.fix(c.copy(tMs = 305_000))
        // The disk failed at the resume line: the log has the pause, the fix after it and no segment start
        val log = File(tmp.root, "current-run.ndjson")
        log.writeText(log.readLines().filter { "resumedAtMs" !in it }.joinToString("") { "$it\n" })
        now = 400_000
        val second = recorder()
        second.restore()
        assertEquals(5_000L, second.recording().pausedAtMs)
        assertEquals(emptyList(), second.recording().segmentStarts)
        val run = assertIs<StopResult.Saved>(second.stop()).run
        // The pause lasts to the end, the stop is a part of it
        assertEquals(395_000, run.pausedMs)
        assertEquals(4_000, run.movingMs)
    }

    /**
     * Ten fixes, then standing from the last one on for [standMs], paused from [pauseMs] to [resumeMs] after it by
     * the phone's clock, which is [offMs] off; then ten more, the first of them [wrongMs] off, and Stop.
     */
    private fun standing(
        standMs: Long,
        pauseMs: Long,
        resumeMs: Long,
        offMs: Long = 0,
        wrongMs: Long = 0,
    ): Pair<RecordedRun, TrackStatsUi> {
        val start = 1_796_558_400_000L
        val fixes = steady(start).take(20).later(10, standMs)
        val last = fixes[9].tMs
        val r = recorder(tmp.newFolder())
        now = start + offMs
        r.start()
        fixes.take(10).forEach { r.fix(it) }
        now = last + pauseMs + offMs
        r.pause()
        now = last + resumeMs + offMs
        r.resume()
        fixes.drop(10).forEachIndexed { k, p ->
            r.onFix(if (k == 0) p.copy(tMs = p.tMs + wrongMs) else p, p.tMs * 1_000_000)
        }
        now = fixes.last().tMs + offMs
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(listOf(10), run.segmentStarts)
        return run to trackStatsOf(run.points, run.segmentStarts, run.startedAtMs, run.endedAtMs)
    }

    @Test
    fun standingWithAPauseTappedForAPartOfItIsAllPausedTime() {
        // 20 fixes 2 s apart are 40 s, 2 of them in the gap
        val whole = 20 * MIN + 2_000
        for (off in listOf(0L, -5 * MIN, 90 * MIN)) {
            // Tapped for the last minute only, at once and for a second only, in the middle, for all of it
            val taps = listOf(19 * MIN to 20 * MIN, 0L to 1_000L, 9 * MIN to 10 * MIN, 0L to 20 * MIN)
            for ((from, to) in taps) {
                assertPaused(whole, 38_000, standing(20 * MIN, from, to, off), "$from to $to, off by $off")
            }
        }
    }

    @Test
    fun aWrongTimeRightAfterAResumeDoesNotMakeThePause() {
        for (wrong in listOf(60 * MIN, -60 * MIN, -1024 * 7 * 24 * 60 * MIN)) {
            // Tapped for all of it, and for a minute of it. The gap goes on to the next fix with a right time, 4 s on
            for (to in listOf(5 * MIN, MIN)) {
                assertPaused(5 * MIN + 4_000, 36_000, standing(5 * MIN, 0, to, wrongMs = wrong), "$to, $wrong")
            }
        }
    }

    @Test
    fun aRideWithoutAPauseTappedIsPausedTimeAsOthersSeeIt() {
        // Ten minutes in a tram, 6 km on, or one, 600 m on: the gap starts a segment by itself
        val start = 1_796_558_400_000L
        for (minutes in listOf(10, 1)) {
            val fixes =
                steady(start).take(20).later(10, minutes * MIN).mapIndexed { k, p ->
                    if (k < 10) p else p.copy(lat = p.lat + 0.0054 * minutes)
                }
            val r = recorder(tmp.newFolder())
            now = start
            r.start()
            fixes.forEach { r.fix(it) }
            now = fixes.last().tMs
            val run = assertIs<StopResult.Saved>(r.stop()).run
            assertEquals(listOf(10), run.segmentStarts)
            val others = trackStatsOf(run.points, run.segmentStarts, run.startedAtMs, run.endedAtMs)
            assertPaused(minutes * MIN + 2_000, 38_000, run to others, "$minutes min")
        }
    }

    @Test
    fun pausesBeforeTheFirstFixAndAtTheEndComeOnTopOfTheTracks() {
        val r = recorder()
        r.start()
        // A minute before the first fix, then ten minutes standing and 3 minutes at the end
        r.pause()
        now += MIN
        r.resume()
        r.fix(a.copy(tMs = a.tMs + MIN))
        r.fix(b.copy(tMs = b.tMs + MIN))
        r.fix(c.copy(tMs = b.tMs + 11 * MIN))
        now = b.tMs + 11 * MIN + 1_000
        r.pause()
        now += 3 * MIN
        val run = assertIs<StopResult.Saved>(r.stop()).run
        assertEquals(emptyList(), run.segmentStarts)
        assertEquals(14 * MIN, run.pausedMs)
        assertEquals(3_000, run.movingMs)
        // Read, saved as read and read again it stays
        val store = RunStore(tmp.root)
        store.refresh()
        repeat(2) {
            assertEquals(run, store.load(run.id))
            assertEquals(14 * MIN, store.meta(run.id)?.pausedMs)
            store.save(assertNotNull(store.load(run.id)))
        }
        // Others see only what lies between its points
        val others = trackStatsOf(run.points, run.segmentStarts, run.startedAtMs, run.endedAtMs)
        assertEquals(10 * MIN, others.pausedMs)
    }

    @Test
    fun restoredPausedAndResumedLater() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        now = 5_000
        first.pause()
        // The process dies while paused
        val second = recorder()
        second.restore()
        val restored = second.recording()
        assertEquals(5_000L, restored.pausedAtMs)
        second.fix(c)
        assertEquals(listOf(a, b), second.recording().points)
        now = 8_000
        second.resume()
        second.fix(c)
        assertEquals(listOf(2), second.recording().segmentStarts)
        assertEquals(3_000, second.recording().pausedMs)
        // And again, after the resume: the segment survives
        val third = recorder()
        third.restore()
        assertEquals(listOf(2), third.recording().segmentStarts)
        assertEquals(3_000, third.recording().pausedMs)
        assertFalse(third.recording().paused)
    }

    @Test
    fun noLoopAcrossAPauseLiveOrFinal() {
        // The square, paused at its last corner and resumed 60 m from it: the rest is a segment of its own
        val (square, corner) = squareResumedAway()
        val r = recorder()
        r.start()
        square.take(corner).forEach { r.fix(it) }
        r.pause()
        // The process dies after the resume, before the next fix
        r.resume()
        val second = recorder()
        second.restore()
        square.drop(corner).forEach { second.fix(it) }
        val s = second.recording()
        assertEquals(0, s.loopCount)
        assertEquals(listOf(corner), s.segmentStarts)
        val saved = assertIs<StopResult.Saved>(second.stop())
        assertEquals(0, saved.loops.size)
        assertEquals(0, LoopDetector.detect(saved.run.points, saved.run.segmentStarts).size)
        // Without the pause the same fixes close the loop
        assertEquals(1, LoopDetector.detect(saved.run.points).size)
    }

    @Test
    fun pausesAfterAResumedRunsLastFixDoNotCount() {
        val first = recorder()
        first.start()
        first.fix(a)
        first.fix(b)
        // The process dies; much later the app opens, the run is paused, resumed and stopped without a fix
        now = 10 * 60 * 60 * 1000L
        val second = recorder()
        second.restore()
        second.pause()
        now += 60_000
        second.resume()
        now += 60_000
        second.pause()
        now += 60_000
        val run = assertIs<StopResult.Saved>(second.stop()).run
        assertEquals(b.tMs, run.endedAtMs)
        assertEquals(0, run.pausedMs)
        assertEquals(2_000, run.movingMs)
    }

    @Test
    fun pausesStopAtTheSegmentLimit() {
        val r = recorder()
        r.start()
        var t = 2_000L

        fun next() {
            t += 1_000
            r.fix(TrackPoint(50.0 + t * 1e-7, 8.0, t))
        }
        next()
        repeat(ApiLimits.MAX_SEGMENTS) {
            assertTrue(r.pause())
            assertTrue(r.resume())
            // A pause before any new point joins the pending break
            assertTrue(r.pause())
            assertTrue(r.resume())
            next()
        }
        val s = r.recording()
        assertEquals(ApiLimits.MAX_SEGMENTS, s.segmentStarts.size)
        assertFalse(s.canPause)
        assertFalse(r.pause())
        assertFalse(recorder().also { it.restore() }.recording().canPause)
    }

    /** A loop detection whose geometry throws from the [after]th point on, as JTS can on data it cannot handle. */
    private class FailingTracker(
        private val after: Int,
    ) : LoopTracker() {
        private var n = 0

        override fun add(p: TrackPoint): Loop? {
            if (++n >= after) throw TopologyException("test")
            return super.add(p)
        }
    }

    private fun failingRecorder(after: Int) =
        RunRecorder(tmp.root, RunStore(tmp.root), { now }) { FailingTracker(after) }

    @Test
    fun failingGeometryRecordsOnWithoutTheLoopPreview() {
        val r = failingRecorder(after = 3)
        r.start()
        r.fix(a)
        r.fix(b)
        assertFalse(r.recording().loopPreviewOff)
        r.fix(c)
        // The point that made it fail is kept all the same, and recording goes on
        val s = r.recording()
        assertTrue(s.loopPreviewOff)
        assertEquals(listOf(a, b, c), s.points)
        r.fix(TrackPoint(50.0003, 8.0, 5_000))
        assertEquals(4, r.recording().points.size)
        assertEquals(0, r.recording().loopCount)
        val saved = assertIs<StopResult.Saved>(r.stop())
        assertTrue(saved.loopsUnknown)
        assertEquals(4, saved.run.points.size)
    }

    @Test
    fun failingGeometryOnRestoreBringsTheRunBackWithoutThePreview() {
        val first = recorder()
        first.start()
        squareLoop().forEach { first.fix(it) }
        val before = first.recording()
        val second = failingRecorder(after = 10)
        second.restore()
        val after = second.recording()
        assertEquals(before.id, after.id)
        assertEquals(before.points, after.points)
        assertTrue(after.loopPreviewOff)
    }

    @Test
    fun aLogThatCannotBeRestoredIsSavedAsItIsSetAsideAndTheAppStarts() {
        val r = recorder()
        r.start()
        r.fix(a)
        r.fix(b)
        // Ten minutes standing: paused time in this run too
        val on = c.copy(tMs = b.tMs + 600_000)
        r.fix(on)
        // Any trouble in the replay (here the detection cannot even be made) would otherwise fail every start
        var made = 0
        val broken =
            RunRecorder(tmp.root, RunStore(tmp.root), { now }) {
                if (++made > 1) throw IllegalStateException("test") else LoopTracker()
            }
        broken.restore()
        assertEquals(RecordingState.Idle, broken.state.value)
        assertTrue(broken.isRestored.value)
        assertFalse(File(tmp.root, "current-run.ndjson").exists())
        assertTrue(File(tmp.root, "current-run.ndjson.corrupt-1000").isFile)
        // The points are not lost: saved as a run, its loops left to the upload
        val saved = RunStore(tmp.root).loadAll().single()
        assertEquals(listOf(a, b, on), saved.points)
        assertEquals(on.tMs, saved.endedAtMs)
        assertEquals(600_000, saved.pausedMs)
        // And a new run starts
        made = 0
        assertTrue(broken.start())
    }

    @Test
    fun failedLogWriteIsShownAndClearedOnceItWorksAgain() {
        val first = recorder()
        first.start()
        first.fix(a)
        // Restored: the log is opened again at the next write
        val r = recorder()
        r.restore()
        val log = File(tmp.root, "current-run.ndjson")
        val kept = log.readText()
        // The log turns into a directory: the write fails
        log.delete()
        log.mkdir()
        r.fix(b)
        assertTrue(r.recording().logFailing)
        assertEquals(listOf(a, b), r.recording().points)
        log.delete()
        log.writeText(kept)
        r.fix(c)
        assertFalse(r.recording().logFailing)
        assertEquals(listOf(a, b, c), r.recording().points)
    }

    @Test
    fun anUnreadableLogIsSetAsideNotDeleted() {
        File(tmp.root, "current-run.ndjson").writeText("not a log\n")
        val r = recorder()
        r.restore()
        assertEquals(RecordingState.Idle, r.state.value)
        assertTrue(File(tmp.root, "current-run.ndjson.corrupt-1000").isFile)
    }
}
