package de.gebites.app.run

import de.gebites.app.run.RecordingNotices.NOTICE_INTERVAL_MS
import de.gebites.core.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordingNoticesTest {
    private val now = 1_700_000_000_000L
    private val ok = BackgroundStatus(batteryOptimized = false, backgroundRestricted = false)
    private val optimized = BackgroundStatus(batteryOptimized = true, backgroundRestricted = false)
    private val restricted = BackgroundStatus(batteryOptimized = false, backgroundRestricted = true)

    private fun recording(
        lastFixMs: Long? = now - 60_000,
        paused: Boolean = false,
    ) = RecordingState.Recording(
        id = "run-1",
        startedAtMs = now - 600_000,
        points = listOfNotNull(lastFixMs?.let { TrackPoint(50.1, 8.6, it) }),
        distanceM = 0.0,
        pausedAtMs = if (paused) now - 1_000 else null,
    )

    @Test
    fun noticeShowsBeforeTheFirstRunEvenWhenAllIsWell() {
        assertTrue(RecordingNotices.backgroundNoticeDue(ok, BackgroundNoticeMemo(), now))
        assertFalse(RecordingNotices.backgroundNoticeDue(ok, BackgroundNoticeMemo(seen = true), now))
    }

    @Test
    fun noticeRepeatsOncePerDayWhileTheProblemPersists() {
        val shownAt = now - NOTICE_INTERVAL_MS + 1
        val memo = BackgroundNoticeMemo(seen = true, lastShownMs = shownAt)
        assertFalse(RecordingNotices.backgroundNoticeDue(optimized, memo, now))
        assertTrue(RecordingNotices.backgroundNoticeDue(optimized, memo, now + 1))
        assertTrue(RecordingNotices.backgroundNoticeDue(restricted, memo, now + 1))
        // A clock set back does not hold it off
        assertTrue(RecordingNotices.backgroundNoticeDue(optimized, memo, shownAt - 1))
    }

    @Test
    fun dontShowAgainWins() {
        val memo = BackgroundNoticeMemo(seen = true, never = true)
        assertFalse(RecordingNotices.backgroundNoticeDue(optimized, memo, now))
        assertFalse(RecordingNotices.backgroundNoticeDue(ok, BackgroundNoticeMemo(never = true), now))
    }

    @Test
    fun interruptedRunNotifiesOncePerInterruption() {
        val run = recording()
        val key = RecordingNotices.interruptToNotify(run, serviceRunning = false, foreground = false, null)
        assertEquals("run-1@${now - 60_000}", key)
        assertNull(RecordingNotices.interruptToNotify(run, serviceRunning = false, foreground = false, key))
        // Resumed and cut off again later: a new fix time, a new notice
        val later = recording(lastFixMs = now)
        assertEquals("run-1@$now", RecordingNotices.interruptToNotify(later, false, false, key))
        // No fix yet: keyed by the start
        assertEquals("run-1@${now - 600_000}", RecordingNotices.interruptToNotify(recording(null), false, false, null))
    }

    @Test
    fun aClearedKeyNotifiesTheSameFixAgain() {
        // Notified, then the service started (the key is cleared) and died again before a new fix came
        val run = recording()
        val key = RecordingNotices.interruptToNotify(run, false, false, null)
        assertNull(RecordingNotices.interruptToNotify(run, serviceRunning = true, foreground = false, key))
        assertEquals(key, RecordingNotices.interruptToNotify(run, false, false, lastNotified = null))
    }

    @Test
    fun noInterruptWhileTheServiceRunsOrTheAppIsOpen() {
        assertNull(RecordingNotices.interruptToNotify(recording(), serviceRunning = true, foreground = false, null))
        assertNull(RecordingNotices.interruptToNotify(recording(), serviceRunning = false, foreground = true, null))
        assertNull(RecordingNotices.interruptToNotify(recording(paused = true), false, false, null))
        assertNull(RecordingNotices.interruptToNotify(RecordingState.Idle, false, false, null))
    }

    /** A run started a day ago whose last fix came at [lastFixMs]. */
    private fun dayOld(lastFixMs: Long) = recording(lastFixMs).copy(startedAtMs = now - 24 * 60 * 60_000L)

    @Test
    fun anInterruptedRunIsStaleMoreThanThirtyMinutesAfterItsLastFix() {
        assertEquals(30 * 60_000L, STALE_RUN_MS)
        // Exactly at the limit it still records on unasked; a millisecond later it asks
        assertFalse(RecordingNotices.interruptedRunStale(dayOld(now - STALE_RUN_MS), now))
        assertTrue(RecordingNotices.interruptedRunStale(dayOld(now - STALE_RUN_MS - 1), now))
        assertFalse(RecordingNotices.interruptedRunStale(dayOld(now - 60_000), now))
        assertTrue(RecordingNotices.interruptedRunStale(dayOld(now - 14 * 60 * 60_000L), now))
        // The newest fix counts, wherever it stands in the list (a fix time can jump back)
        val jumped = dayOld(now - 60_000).let { it.copy(points = it.points + TrackPoint(50.1, 8.6, now - 3_600_000)) }
        assertEquals(now - 60_000, jumped.recordedUntilMs)
        assertFalse(RecordingNotices.interruptedRunStale(jumped, now))
        // A clock set back since: not stale
        assertFalse(RecordingNotices.interruptedRunStale(dayOld(now - 60_000), now - 3_600_000))
    }

    @Test
    fun anInterruptedRunWithoutAFixIsStaleByItsStart() {
        val run = recording(lastFixMs = null).copy(startedAtMs = now - STALE_RUN_MS)
        assertEquals(now - STALE_RUN_MS, run.recordedUntilMs)
        assertFalse(RecordingNotices.interruptedRunStale(run, now))
        assertTrue(RecordingNotices.interruptedRunStale(run, now + 1))
        // A fix dated before the start (a GNSS time that is off) counts as the start
        val early = recording(lastFixMs = now - 3 * STALE_RUN_MS).copy(startedAtMs = now - STALE_RUN_MS)
        assertEquals(now - STALE_RUN_MS, early.recordedUntilMs)
        assertFalse(RecordingNotices.interruptedRunStale(early, now))
        assertTrue(RecordingNotices.interruptedRunStale(early, now + 1))
    }

    @Test
    fun aRunWhoseServiceWasStartedCountsAsRecordingFromThen() {
        // Last fix 14 hours ago, but the service was started for it a second ago and is not up yet: not asked about
        val run = dayOld(now - 14 * 60 * 60_000L)
        assertTrue(RecordingNotices.interruptedRunStale(run, now))
        assertFalse(RecordingNotices.interruptedRunStale(run, now, serviceStartedAtMs = now - 1_000))
        // A service that never came up: stale again by the same limit
        assertFalse(RecordingNotices.interruptedRunStale(run, now, serviceStartedAtMs = now - STALE_RUN_MS))
        assertTrue(RecordingNotices.interruptedRunStale(run, now, serviceStartedAtMs = now - STALE_RUN_MS - 1))
        // A start before the last fix changes nothing
        val fresh = dayOld(now - 60_000)
        assertFalse(RecordingNotices.interruptedRunStale(fresh, now, serviceStartedAtMs = now - 3_600_000))
        val old = dayOld(now - 3_600_000)
        assertTrue(RecordingNotices.interruptedRunStale(old, now, serviceStartedAtMs = now - 2 * 3_600_000))
    }

    @Test
    fun aPausedRunIsNeverStale() {
        // It takes no fixes, and resuming it starts a new segment: nothing to ask
        val paused = dayOld(now - 14 * 60 * 60_000L).copy(pausedAtMs = now - 13 * 60 * 60_000L)
        assertFalse(RecordingNotices.interruptedRunStale(paused, now))
        assertTrue(RecordingNotices.interruptedRunStale(paused.copy(pausedAtMs = null), now))
    }
}
