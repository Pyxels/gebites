package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.map.outlineFeatures
import de.gebites.core.PlayerPalette
import de.gebites.core.api.LandmarkDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season
import de.gebites.core.story.boundsOf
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
import kotlinx.coroutines.flow.transform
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
 * Each move that passes or lands on a claim sets [reached] to it. Main thread only.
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
    private val mutableReached = MutableStateFlow<ReachedClaim?>(null)
    private var playJob: Job? = null

    /** The last reach id; from the clock, so a new process never repeats one the map remembers as played. */
    private var reachId = clock()

    val open: StateFlow<Boolean> = mutableOpen.asStateFlow()
    val at: StateFlow<Long> = mutableAt.asStateFlow()
    val playing: StateFlow<Boolean> = mutablePlaying.asStateFlow()

    /** The claim the last move reached (see [claimReached]), for the map to outline; null when opened or closed. */
    val reached: StateFlow<ReachedClaim?> = mutableReached.asStateFlow()

    /** Opens at the end (now); nothing without a claim. */
    fun open() {
        val h = history()
        if (h.size == 0) return
        mutableAt.value = historyEndOf(h, clock())
        mutableReached.value = null
        mutableOpen.value = true
    }

    /** Back to now: Play stops. */
    fun close() {
        stop()
        mutableReached.value = null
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
        moveTo(h, clampToRange(ms, start, historyEndOf(h, clock())))
    }

    /** Previous change: to the latest claim before the time shown; Play stops. Nothing when none is before. */
    fun previousChange() {
        val h = history()
        changeBefore(mutableAt.value, h::indexAt, h::shownFrom)?.let(::scrubTo)
    }

    /** Next change: to the first claim after the time shown; Play stops. Nothing when none is after. */
    fun nextChange() {
        val h = history()
        changeAfter(mutableAt.value, h.size, h::indexAt, h::shownFrom)?.let(::scrubTo)
    }

    /** Shows [ms] of [h], and the claim it passed or landed on as [reached]. */
    private fun moveTo(
        h: WorldHistory,
        ms: Long,
    ) {
        val from = mutableAt.value
        mutableAt.value = ms
        claimReached(from, ms, h::indexAt, h::shownFrom)?.let { mutableReached.value = ReachedClaim(++reachId, h, it) }
    }

    /**
     * To claim [seq] (a row of Recent runs): the minute it shows from, with it as [reached] (outlined, and framed by
     * the map), whatever else shows from that minute; Play stops. Nothing when the history does not have it (deleted
     * meanwhile).
     */
    fun showClaim(seq: Long) {
        stop()
        val h = history()
        val index = h.indexOf(seq)
        if (index < 0 || !mutableOpen.value) return
        mutableAt.value = h.shownFrom(index)
        mutableReached.value = ReachedClaim(++reachId, h, index, picked = true)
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
                    val h = history()
                    val end = historyEndOf(h, clock())
                    moveTo(h, playStep(mutableAt.value, end))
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

/** The claim reached is outlined at most this often while Play runs or a drag goes on. */
private const val OUTLINE_GAP_MS = 300L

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
    /** The landmarks as of the last sync (proposals among them). */
    landmarks: Flow<List<LandmarkDto>>,
    owners: StateFlow<Owners>,
    /** The next render version (shared with the live map's, so each render is new to it). */
    version: () -> Long,
    clock: () -> Long,
) {
    /** The time history shows. */
    val at: StateFlow<Long> = controller.at

    /** History is open and has claims to show. */
    val shown: StateFlow<Boolean> =
        combine(controller.open, claimLog) { open, state -> open && state.history.size > 0 }
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** The log's history with the landmarks, anew for each new history or landmark list. */
    private val landmarkHistory: Flow<LandmarkHistory> =
        combine(claimLog.map { it.history }.distinctUntilChanged { a, b -> a === b }, landmarks, ::LandmarkHistory)

    /** The landmark whose card is open in history, by id. */
    private val openLandmark = MutableStateFlow<String?>(null)

    init {
        // Out of history the card goes
        scope.launch { shown.collect { if (!it) openLandmark.value = null } }
    }

    /** A tap on landmark [id] in history: its card as it was then. */
    fun openLandmark(id: String) {
        openLandmark.value = id
    }

    /** Close, Back and a tap elsewhere close the card. */
    fun closeLandmark() {
        openLandmark.value = null
    }

    /** Whether a landmark's card is open in history. */
    val landmarkOpen: Boolean get() = openLandmark.value != null

    /**
     * The card of the landmark open in history: its holder at the time shown and the photo of that holding then; null
     * while none is open or it was not approved yet then.
     */
    private val landmarkCard: Flow<LandmarkUi?> =
        combine(openLandmark, landmarkHistory, controller.at, owners) { id, lh, at, owners ->
            id ?: return@combine null
            guarded("History landmark", null) {
                val l = lh.approved.firstOrNull { it.id == id } ?: return@guarded null
                val index = lh.history.indexAt(at)
                buildLandmarks(listOf(l), owners, atMs = at) { lh.holderAt(it, index) }.firstOrNull()
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * The land (and the landmarks) at the history time, null out of history. Made off the main thread and only when the claim count at
     * that time changes (quiet days cost nothing); nothing is made while history is closed (see [historyFrames]).
     */
    val frame: StateFlow<HistoryFrame?> =
        historyFrames(
            shown,
            combine(landmarkHistory, controller.at, owners) { lh, at, owners ->
                FrameKey(lh.history, lh.history.indexAt(at), owners, lh, lh.shownAt(at), lh.photosAt(at))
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

    /** Every claim as a change on the slider, made off the main thread while history is open (empty while closed). */
    private val changes: Flow<List<ClaimMark>> =
        combine(shown, claimLog, owners) { open, state, owners ->
            if (open) guarded("History changes", emptyList()) { historyChanges(state, owners) } else emptyList()
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .conflate()

    /** Every run that claimed land as a row of Recent runs, made off the main thread while history is open. */
    private val runs: Flow<List<RecentRunUi>> =
        combine(shown, claimLog, owners) { open, state, owners ->
            if (open) guarded("Recent runs", emptyList()) { recentRuns(state, owners) } else emptyList()
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .conflate()

    /**
     * The land of the claim last reached as GeoJSON, made off the main thread at most every [OUTLINE_GAP_MS] (the
     * newest reach then), so Play and drags do not redraw it every frame; null while closed or before a move reaches
     * one. Made again (on a new collection) it keeps its reach id, so the map does not play it again.
     */
    private val outline: Flow<HistoryOutline?> =
        combine(shown, controller.reached) { open, reached -> reached?.takeIf { open } }
            .distinctUntilChanged()
            .conflate()
            .transform { reached ->
                emit(
                    reached?.let { r ->
                        guarded("History outline", null) { outlineOf(r, claimLog.value, owners.value) }
                    },
                )
                if (reached != null) delay(OUTLINE_GAP_MS)
            }.flowOn(Dispatchers.Default)

    /** The map in history, null when it shows now. */
    val ui: Flow<HistoryUi?> =
        combine(
            shown,
            combine(controller.at, controller.playing, ::Pair),
            range,
            combine(frame, standings, landmarkCard, ::Triple),
            combine(changes, outline, runs, ::Triple),
        ) { open, (at, play), range, (frame, strip, card), (changes, outline, runs) ->
            if (!open || range == null) {
                null
            } else {
                HistoryUi(
                    at,
                    range.startMs,
                    maxOf(range.nowMs, at),
                    range.marks,
                    play,
                    frame?.render,
                    strip,
                    changes,
                    outline,
                    frame?.landmarks,
                    runs,
                    card,
                )
            }
        }

    /** There is history to look at (the log has a claim). */
    val available: Flow<Boolean> = claimLog.map { it.history.size > 0 }.distinctUntilChanged()
}

/** The land of [reached] in its claimer's colour, from [state]; null when the log changed since it was reached. */
private fun outlineOf(
    reached: ReachedClaim,
    state: ClaimState,
    owners: Owners,
): HistoryOutline? {
    if (reached.history !== state.history || reached.index !in 0 until state.history.size) return null
    val claim = state.claimsBySeq[state.history.seqAt(reached.index)] ?: return null
    val color = PlayerPalette[owners.resolve(claim.playerId).colorIndex.mod(PlayerPalette.size)]
    val land = GeoCodec.fromCoords(claim.coordinates)
    return HistoryOutline(
        reached.id,
        outlineFeatures(land, color).toJson(),
        bounds = if (reached.picked) boundsOf(listOf(land)) else null,
    )
}
