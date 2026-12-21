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
    fun aRecentRunMovesToItsClaimAndOutlinesIt() =
        runBlocking {
            // Two claims in the same minute: the first one picked is the one outlined, not the later
            val h = historyOf(t0, t0 + 1_000, t0 + 5 * minute)
            val c = controller({ h }, t0 + 10 * minute)
            c.showClaim(1)
            // Closed: nothing moves
            assertEquals(null, c.reached.value)
            c.open()
            c.togglePlay()
            c.showClaim(1)
            assertFalse(c.playing.value)
            assertEquals(t0, c.at.value)
            assertEquals(0, c.reached.value?.index)
            val first = c.reached.value?.id
            c.showClaim(1)
            // Picked again: outlined again
            assertTrue(c.reached.value?.id != first)
            // The map goes to a run picked, not to a claim reached by another move
            assertEquals(true, c.reached.value?.picked)
            c.nextChange()
            assertEquals(false, c.reached.value?.picked)
            c.showClaim(3)
            assertEquals(t0 + 5 * minute, c.at.value)
            assertEquals(2, c.reached.value?.index)
            // A claim the history does not have leaves it where it is
            c.showClaim(99)
            assertEquals(t0 + 5 * minute, c.at.value)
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

    @Test
    fun previousAndNextGoFromClaimToClaimAndStopAtTheEnds() =
        runBlocking {
            val h = historyOf(t0, t0 + 30_000, t0 + 60 * minute)
            val c = controller({ h }, t0 + 120 * minute)
            c.open()
            c.previousChange()
            assertEquals(t0 + 60 * minute, c.at.value)
            // The first two show from the same minute: one stop
            c.previousChange()
            assertEquals(t0, c.at.value)
            c.previousChange()
            assertEquals(t0, c.at.value)
            c.nextChange()
            assertEquals(t0 + 60 * minute, c.at.value)
            c.nextChange()
            assertEquals(t0 + 60 * minute, c.at.value)
        }

    @Test
    fun aMoveReachesTheLastClaimItPassedOrLandedOn() =
        runBlocking {
            val h = historyOf(t0, t0 + 10 * minute, t0 + 20 * minute)
            val c = controller({ h }, t0 + 60 * minute)
            c.open()
            assertEquals(null, c.reached.value)
            // Back past all three: the first one taken back
            c.scrubTo(t0 - minute)
            assertEquals(0, c.reached.value?.index)
            // On past the first two in one go: only the second
            c.scrubTo(t0 + 15 * minute)
            assertEquals(1, c.reached.value?.index)
            // Between claims nothing new is reached
            val before = c.reached.value
            c.scrubTo(t0 + 16 * minute)
            assertTrue(before === c.reached.value)
            // A step on lands on the third claim, a step back on the second
            c.nextChange()
            assertEquals(2, c.reached.value?.index)
            c.previousChange()
            assertEquals(1, c.reached.value?.index)
            c.close()
            assertEquals(null, c.reached.value)
        }
}
