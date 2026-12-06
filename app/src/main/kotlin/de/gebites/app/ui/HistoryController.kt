package de.gebites.app.ui

import de.gebites.core.score.Season
import de.gebites.core.territory.WorldHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where history begins: the start of the first claim's season; null without claims. */
fun historyStartOf(history: WorldHistory): Long? = if (history.size == 0) null else Season.of(history.timeAt(0)).startMs

/**
 * Where history ends: now, or the minute the last claim shows from when this phone's clock is behind the server's,
 * so the end looks like the live map and every claim can be reached.
 */
fun historyEndOf(
    history: WorldHistory,
    nowMs: Long,
): Long = if (history.size == 0) floorMinute(nowMs) else maxOf(floorMinute(nowMs), history.shownFrom(history.size - 1))

/**
 * History's time and Play: [open], the time shown ([at], a whole minute within the span of [history] at [clock])
 * and [playing]. Play moves one step every [frameMs] while [canPlay] (history is on screen) and stops at the end.
 * Main thread only.
 */
class HistoryController(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val history: () -> WorldHistory,
    private val canPlay: () -> Boolean,
    private val frameMs: Long = PLAY_FRAME_MS,
) {
    private val mutableOpen = MutableStateFlow(false)
    private val mutableAt = MutableStateFlow(0L)
    private val mutablePlaying = MutableStateFlow(false)
    private var playJob: Job? = null

    val open: StateFlow<Boolean> = mutableOpen.asStateFlow()
    val at: StateFlow<Long> = mutableAt.asStateFlow()
    val playing: StateFlow<Boolean> = mutablePlaying.asStateFlow()

    /** Opens at the end (now); nothing without a claim. */
    fun open() {
        val h = history()
        if (h.size == 0) return
        mutableAt.value = historyEndOf(h, clock())
        mutableOpen.value = true
    }

    /** Back to now: Play stops. */
    fun close() {
        stop()
        mutableOpen.value = false
    }

    /** The log changed: an empty one leaves nothing to look back on, so history closes. */
    fun logChanged(h: WorldHistory) {
        if (h.size == 0) close()
    }

    /** Shows [ms] (within the span, on its minute); Play stops. */
    fun scrubTo(ms: Long) {
        stop()
        val h = history()
        val start = historyStartOf(h) ?: return
        mutableAt.value = clampToRange(ms, start, historyEndOf(h, clock()))
    }

    /** Let go at [ms]: on the claim nearest within [toleranceMs] (from the minute it shows), else at [ms]. */
    fun scrubEnd(
        ms: Long,
        toleranceMs: Long,
    ) {
        val h = history()
        scrubTo(nearestClaimTime(ms, toleranceMs, h.size, h::indexAt, h::shownFrom) ?: ms)
    }

    /** Play (from the start when at the end) or Pause. */
    fun togglePlay() {
        if (mutablePlaying.value) {
            stop()
            return
        }
        val h = history()
        val start = historyStartOf(h) ?: return
        if (!mutableOpen.value) return
        if (mutableAt.value >= historyEndOf(h, clock())) mutableAt.value = start
        mutablePlaying.value = true
        playJob =
            scope.launch {
                while (true) {
                    delay(frameMs)
                    if (!canPlay() || !mutableOpen.value) break
                    val end = historyEndOf(history(), clock())
                    mutableAt.value = playStep(mutableAt.value, end)
                    if (mutableAt.value >= end) break
                }
                mutablePlaying.value = false
            }
    }

    /** Pause, also when history leaves the screen (the app goes to the background, another screen covers it). */
    fun stop() {
        playJob?.cancel()
        playJob = null
        mutablePlaying.value = false
    }
}
