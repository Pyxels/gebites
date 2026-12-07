package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.core.score.Season
import de.gebites.core.territory.WorldHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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

/** History frames come at most this often (about 15 a second). */
private const val FRAME_GAP_MS = 66L

/** The history slider's span, from [startMs] to [nowMs], with its season [marks]. */
private class HistoryRange(
    val startMs: Long,
    val nowMs: Long,
    val marks: List<SeasonMark>,
)

/**
 * What history shows at the time of [controller]: whether it is [shown], the land as a [frame] and the whole [ui]
 * (slider, Play, land and standings then); and whether there is any history ([available]).
 */
class HistoryView(
    scope: CoroutineScope,
    controller: HistoryController,
    claimLog: StateFlow<ClaimState>,
    owners: StateFlow<Owners>,
    /** The next render version (shared with the live map's, so each render is new to it). */
    version: () -> Long,
    clock: () -> Long,
) {
    /** History is open and has claims to show. */
    val shown: StateFlow<Boolean> =
        combine(controller.open, claimLog) { open, state -> open && state.history.size > 0 }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * The land at the history time, null out of history. Made off the main thread and only when the claim count at
     * that time changes (quiet days cost nothing); nothing is made while history is closed (see [historyFrames]).
     */
    val frame: StateFlow<HistoryFrame?> =
        historyFrames(
            shown,
            combine(claimLog, controller.at, owners) { state, at, owners ->
                FrameKey(state.history, state.history.indexAt(at), owners)
            },
            version = version,
            gapMs = FRAME_GAP_MS,
        ).flowOn(Dispatchers.Default)
            .conflate()
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** The standings strip at the history time, every player with a row as on the live map (empty out of history). */
    private val standings: Flow<List<StandingUi>> =
        combine(shown, controller.at, claimLog, owners) { open, at, state, owners ->
            if (open) {
                guarded("History standings", emptyList()) {
                    historyStrip(state.timeline, at, owners.meId, owners::resolve, owners.ids)
                }
            } else {
                emptyList()
            }
        }.flowOn(Dispatchers.Default)
            .conflate()

    /** The slider's span: from the first claim's season to now (see [historyEndOf]), with the season marks. */
    private val range: Flow<HistoryRange?> =
        combine(claimLog.map { it.history }.distinctUntilChanged(), minuteTicks(clock)) { history, now ->
            historyStartOf(history)?.let {
                val end = historyEndOf(history, now)
                HistoryRange(it, end, historyMarks(it, end))
            }
        }

    /** The map in history, null when it shows now. */
    val ui: Flow<HistoryUi?> =
        combine(
            shown,
            combine(controller.at, controller.playing, ::Pair),
            range,
            frame,
            standings,
        ) { open, (at, play), range, frame, strip ->
            if (!open || range == null) {
                null
            } else {
                HistoryUi(at, range.startMs, maxOf(range.nowMs, at), range.marks, play, frame?.render, strip)
            }
        }

    /** There is history to look at (the log has a claim). */
    val available: Flow<Boolean> = claimLog.map { it.history.size > 0 }.distinctUntilChanged()
}
