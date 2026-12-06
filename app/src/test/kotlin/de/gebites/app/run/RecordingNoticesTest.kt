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
}
