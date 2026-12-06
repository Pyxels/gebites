package de.gebites.app.ui

import de.gebites.app.run.claimOf
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.World
import de.gebites.core.territory.WorldHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryControllerTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private val minute = 60_000L
    private val t0 = ms("2026-12-02T10:00:00Z")

    private fun historyOf(vararg times: Long): WorldHistory =
        World
            .replay(
                times.mapIndexed { i, t -> claimOf(i + 1L, acceptedAtMs = t) },
                checkpoints = CheckpointPolicy(),
            ).history()

    private fun CoroutineScope.controller(
        history: () -> WorldHistory,
        now: Long,
        canPlay: () -> Boolean = { true },
        frameMs: Long = 1,
    ) = HistoryController(this, { now }, history, canPlay, frameMs)

    @Test
    fun playRunsToTheEndAndStopsThere() =
        runBlocking {
            val h = historyOf(t0, t0 + minute)
            val now = t0 + 2 * 24 * 60 * minute + 30_000
            val c = controller({ h }, now)
            c.open()
            assertEquals(t0 + 2 * 24 * 60 * minute, c.at.value)
            // At the end, Play starts over from the season start
            c.togglePlay()
            assertTrue(c.playing.value)
            withTimeout(10_000) { c.playing.first { !it } }
            assertEquals(floorMinute(now), c.at.value)
        }

    @Test
    fun playStopsOnCloseAndWhenNotOnScreen() =
        runBlocking {
            val h = historyOf(t0)
            val now = t0 + 10 * 24 * 60 * minute
            var onScreen = true
            val c = controller({ h }, now, canPlay = { onScreen }, frameMs = 20)
            c.open()
            c.scrubTo(0)
            c.togglePlay()
            delay(70)
            c.close()
            assertFalse(c.playing.value)
            assertFalse(c.open.value)
            val at = c.at.value
            delay(60)
            assertEquals(at, c.at.value)

            c.open()
            c.scrubTo(0)
            c.togglePlay()
            onScreen = false
            withTimeout(5_000) { c.playing.first { !it } }
            assertTrue(c.at.value < floorMinute(now))
        }

    @Test
    fun anEmptiedLogClosesHistory() =
        runBlocking {
            var h = historyOf(t0)
            val c = controller({ h }, t0 + minute)
            c.open()
            c.logChanged(h)
            assertTrue(c.open.value)
            h = WorldHistory.EMPTY
            c.logChanged(h)
            assertFalse(c.open.value)
            // Nothing to open
            c.open()
            assertFalse(c.open.value)
        }

    @Test
    fun aClockBehindTheServerStillReachesTheLastClaim() =
        runBlocking {
            val h = historyOf(t0, t0 + 3 * 60 * minute + 20_000)
            val c = controller({ h }, t0 + 30_000)
            c.open()
            assertEquals(t0 + 3 * 60 * minute, c.at.value)
            assertEquals(2, h.indexAt(c.at.value))
            c.scrubTo(Long.MAX_VALUE)
            assertEquals(t0 + 3 * 60 * minute, c.at.value)
        }

    @Test
    fun snappingLandsWhereTheClaimShowsWithAClockThatWentBack() =
        runBlocking {
            // The second claim's clock went back ten minutes: it shows from the first one's minute
            val h = historyOf(t0, t0 - 10 * minute, t0 + 120 * minute)
            val c = controller({ h }, t0 + 240 * minute)
            c.open()
            c.scrubEnd(t0 - 12 * minute, 15 * minute)
            assertEquals(t0, c.at.value)
            assertTrue(h.indexAt(c.at.value) >= 2)
            // Every claim snapped to from right before the minute it shows from
            for (i in 0 until h.size) {
                c.scrubEnd(h.shownFrom(i) - minute, 3 * minute)
                assertTrue(h.indexAt(c.at.value) > i, "claim $i")
            }
        }
}
