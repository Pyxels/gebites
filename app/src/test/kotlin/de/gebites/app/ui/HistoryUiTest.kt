package de.gebites.app.ui

import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Season
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HistoryUiTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun marksAreSeasonStartsInBerlinTimeAcrossTheYear() {
        val marks = historyMarks(Season(2026, 11).startMs, ms("2027-01-15T12:00:00Z"))
        assertEquals(listOf(Season(2026, 11), Season(2026, 12), Season(2027, 1)), marks.map { it.season })
        // Midnight in Berlin is 23:00 UTC in winter
        assertEquals(ms("2026-12-31T23:00:00Z"), marks.last().startMs)
        assertEquals(ms("2026-10-31T23:00:00Z"), marks.first().startMs)
        // Within one season: its start only
        assertEquals(1, historyMarks(Season(2026, 12).startMs, ms("2026-12-06T10:00:00Z")).size)
    }

    @Test
    fun aPickedTimeStaysInTheRangeOnAWholeMinute() {
        val start = Season(2026, 12).startMs
        val now = ms("2026-12-06T10:00:30Z")
        assertEquals(start, clampToRange(start - 1, start, now))
        assertEquals(ms("2026-12-06T10:00:00Z"), clampToRange(now + 60_000, start, now))
        assertEquals(ms("2026-12-03T08:15:00Z"), clampToRange(ms("2026-12-03T08:15:59Z"), start, now))
    }

    @Test
    fun playMovesOneStepButNotPastNow() {
        val at = ms("2026-12-01T00:00:00Z")
        assertEquals(at + PLAY_STEP_MS, playStep(at, at + 10 * PLAY_STEP_MS))
        val now = at + PLAY_STEP_MS / 2 + 30_000
        assertEquals(at + PLAY_STEP_MS / 2, playStep(at, now))
        // One day per second
        assertEquals(24 * 60 * MS_PER_MINUTE, PLAY_STEP_MS * (1000 / PLAY_FRAME_MS))
    }

    @Test
    fun releaseSnapsToTheNearestClaimWithinTheTolerance() {
        val times = listOf(ms("2026-12-02T10:00:20Z"), ms("2026-12-04T18:42:00Z"), ms("2026-12-05T07:00:00Z"))
        val minutes = times.map { it / MS_PER_MINUTE }
        val indexAt = { t: Long -> minutes.count { it <= t / MS_PER_MINUTE } }

        fun snap(
            at: Long,
            tolerance: Long,
        ) = nearestClaimTime(at, tolerance, times.size, indexAt, times::get)
        val hour = 60 * MS_PER_MINUTE
        // Before and after a claim, to its minute (so it shows)
        assertEquals(ms("2026-12-04T18:42:00Z"), snap(ms("2026-12-04T18:00:00Z"), hour))
        assertEquals(ms("2026-12-04T18:42:00Z"), snap(ms("2026-12-04T19:30:00Z"), hour))
        assertEquals(ms("2026-12-02T10:00:00Z"), snap(ms("2026-12-02T10:30:00Z"), hour))
        // The nearer of the two around
        assertEquals(ms("2026-12-05T07:00:00Z"), snap(ms("2026-12-05T02:00:00Z"), 6 * hour))
        // None near enough, none at all
        assertNull(snap(ms("2026-12-03T12:00:00Z"), hour))
        assertNull(nearestClaimTime(0, hour, 0, { 0 }, times::get))
    }
}
