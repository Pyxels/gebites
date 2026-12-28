package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.ui.map.outlineFeatures
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.ServerWorld
import de.gebites.app.world.orNull
import de.gebites.core.PlayerPalette
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.StandingDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season
import de.gebites.core.story.HistoryIndex
import de.gebites.core.story.boundsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where history begins: the start of the first claim's season; null without claims. */
fun historyStartOf(history: HistoryIndex): Long? =
    if (history.size ==
        0
    ) {
        null
    } else {
        Season.of(history.shownFrom(0)).startMs
    }

/**
 * Where history ends: now, or the minute the last claim shows from when this phone's clock is behind the server's,
 * so the end looks like the live map and every claim can be reached.
 */
fun historyEndOf(
    history: HistoryIndex,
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
    private val history: () -> HistoryIndex,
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

    /** The world changed: one without claims leaves nothing to look back on, so history closes. */
    fun logChanged(h: HistoryIndex) {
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
        h: HistoryIndex,
        ms: Long,
    ) {
        val from = mutableAt.value
        mutableAt.value = ms
        claimReached(from, ms, h::indexAt, h::shownFrom)?.let {
            mutableReached.value =
                ReachedClaim(++reachId, h.seqAt(it))
        }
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
        mutableReached.value = ReachedClaim(++reachId, seq, picked = true)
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

/** While Play runs, the land of this many claims ahead is asked for. */
private const val PREFETCH = 3

/** The standings of the time shown are asked for once it rested this long, and at most every [EXACT_GAP_MS]. */
private const val EXACT_REST_MS = 250L
private const val EXACT_GAP_MS = 750L

/** After no answer the land of the time shown is asked for again this much later. */
internal const val RETRY_MS = 5_000L

/** The claim reached is outlined at most this often while Play runs or a drag goes on. */
private const val OUTLINE_GAP_MS = 300L

/** The history slider's span, from [startMs] to [nowMs], with its season [marks]. */
private class HistoryRange(
    val startMs: Long,
    val nowMs: Long,
    val marks: List<SeasonMark>,
)

/** The standings at the time [atMs] after claim [seq], when they are not those at the claim. */
private class ExactStandings(
    val seq: Long,
    val atMs: Long,
    val rows: List<StandingDto>,
)

/**
 * What history shows at the time of [controller]: whether it is [shown], the land as a [frame] and the whole [ui]
 * (slider, Play, land and standings then); and whether there is any history ([available]). The slider, its marks and
 * Recent runs come from what the phone knows of the claims; the land and the standings of a moment only the server
 * knows ([views]). Without an answer the map stays as it was and a message says so ([onOffline]), once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryView(
    private val scope: CoroutineScope,
    private val controller: HistoryController,
    private val world: StateFlow<ServerWorld>,
    /** The landmarks as of the last sync (proposals among them). */
    landmarks: Flow<List<LandmarkDto>>,
    private val owners: StateFlow<Owners>,
    private val views: ServerViews,
    /** The next render version (shared with the live map's, so each render is new to it). */
    private val version: () -> Long,
    private val onOffline: () -> Unit = {},
    clock: () -> Long,
) {
    /** The time history shows. */
    val at: StateFlow<Long> = controller.at

    /** History is open and has claims to show. */
    val shown: StateFlow<Boolean> =
        combine(controller.open, world) { open, state -> open && state.historyIndex.size > 0 }
            .stateIn(scope, SharingStarted.Eagerly, false)

    private val landmarkPast: Flow<LandmarkPast> = landmarks.map(::LandmarkPast)

    /** The world while its claims and links stay the same: a map aged by the clock changes nothing in the past. */
    private val past: Flow<ServerWorld> =
        world.distinctUntilChanged { a, b ->
            a.known == b.known && a.lastSeq == b.lastSeq && a.lastLinkSeq == b.lastLinkSeq
        }

    private val frames = FrameCache(scope, views)

    /** Counts up to ask again after no answer. */
    private val retry = MutableStateFlow(0)

    /** Without an answer the last time: the land, the standings. Said once until both have one again. */
    private var frameMissing = false
    private var standingsMissing = false
    private var retryJob: Job? = null

    /** Whether the app looks at history ([ui] is collected): nothing is asked for again behind its back. */
    private val watched = MutableStateFlow(false)

    /** The outline made last, for a new collection. */
    @Volatile
    private var lastOutline: HistoryOutline? = null

    /** The landmark whose card is open in history, by id. */
    private val openLandmark = MutableStateFlow<String?>(null)

    init {
        // Out of history the card goes
        scope.launch {
            shown.collect {
                if (!it) {
                    openLandmark.value = null
                    lastOutline = null
                    frames.clear()
                    forgetMissing()
                }
            }
        }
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
    private val landmarkCard: Flow<LandmarkUi?> by lazy {
        combine(openLandmark, landmarkPast, controller.at, owners, frame) { id, past, at, owners, frame ->
            if (id == null || frame == null) return@combine null
            guarded("History landmark", null) {
                val l = past.approved.firstOrNull { it.id == id } ?: return@guarded null
                buildLandmarks(listOf(l), owners, atMs = at) { frame.holders[it.id] }.firstOrNull()
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    /**
     * The land (and the landmarks) at the history time, null out of history and until the first one is there. Asked
     * for only when the time passes a claim (or an approval), so quiet days cost nothing; the newest time wins while
     * an answer is on its way.
     */
    val frame: StateFlow<HistoryFrame?> =
        shown
            .flatMapLatest { open ->
                if (!open) {
                    flowOf(null)
                } else {
                    past.flatMapLatest { w -> framesOf(w) }.onStart { emit(null) }
                }
            }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, null)

    private fun framesOf(w: ServerWorld): Flow<HistoryFrame?> {
        frames.clear()
        val history = w.historyIndex
        var made: FrameKey? = null
        return combine(landmarkPast, controller.at, owners, retry) { past, at, owners, n ->
            FrameKey(FrameSpot.of(history, past, at), owners, past, past.shownAt(at), past.photosAt(at)) to n
        }.distinctUntilChanged()
            .conflate()
            .transform { (key, _) ->
                // Asked again for the standings only: this land is there
                if (key == made) {
                    answered(frame = true)
                    return@transform
                }
                if (controller.playing.value) askAhead(history, key.spot)
                val land = frames.get(key.spot)
                answered(frame = land is Fetched.Ok)
                if (land is Fetched.Ok) {
                    guarded("History frame", null) { HistoryFrame.of(key, land.value, version()) }?.let { emit(it) }
                    made = key
                    delay(FRAME_GAP_MS)
                }
            }
    }

    private fun askAhead(
        history: HistoryIndex,
        spot: FrameSpot,
    ) {
        val next = history.indexOf(spot.seq) + 1
        for (i in next until minOf(next + PREFETCH, history.size)) frames.ask(FrameSpot(history.seqAt(i)))
    }

    /**
     * Whether the server answered for the land ([frame]) or the [standings]: the first time it does not is said, and
     * it is asked again a little later, while history is looked at.
     */
    @Synchronized
    private fun answered(
        frame: Boolean = !frameMissing,
        standings: Boolean = !standingsMissing,
    ) {
        val before = frameMissing || standingsMissing
        frameMissing = !frame
        standingsMissing = !standings
        // One at a time, however many moments a drag asked for in vain
        retryJob?.cancel()
        if (!frameMissing && !standingsMissing) return
        if (!before) onOffline()
        retryJob =
            scope.launch {
                delay(RETRY_MS)
                watched.first { it }
                retry.update { it + 1 }
            }
    }

    /** History closed: without an answer the next opening says so again. */
    @Synchronized
    private fun forgetMissing() {
        retryJob?.cancel()
        frameMissing = false
        standingsMissing = false
    }

    /**
     * The standings of the time shown itself: between claims points go on growing, so they are asked for once the
     * time rests (and now and then while it moves). Null until then: those at the last claim stand in (see
     * [standings]).
     */
    private val exact: Flow<ExactStandings?> =
        shown
            .flatMapLatest { open ->
                if (!open) {
                    flowOf(null)
                } else {
                    // With the world they are of: a run deleted earlier changes them, though not the last claim
                    var had: Pair<ServerWorld, ExactStandings>? = null
                    combine(past, controller.at, retry, ::Triple)
                        .conflate()
                        .transform<Triple<ServerWorld, Long, Int>, ExactStandings?> { (w, _) ->
                            // Of a past that changed since: the frame's stand in again
                            if (had != null && had?.first !== w) {
                                had = null
                                emit(null)
                            }
                            delay(EXACT_REST_MS)
                            // The time as it is by now
                            val at = controller.at.value
                            val h = w.historyIndex
                            val index = h.indexAt(at)
                            if (index == 0 || h.shownFrom(index - 1) == floorMinute(at)) {
                                answered(standings = true)
                                return@transform
                            }
                            val seq = h.seqAt(index - 1)
                            // Asked again for the land only: these are there
                            if (had?.let { (of, it) -> of === w && it.seq == seq && it.atMs == at } == true) {
                                answered(standings = true)
                                return@transform
                            }
                            val rows = views.standingsAt(seq, at).orNull()
                            answered(standings = rows != null)
                            if (rows != null) {
                                val told = ExactStandings(seq, at, rows)
                                had = w to told
                                emit(told)
                            }
                            delay(EXACT_GAP_MS)
                        }.onStart { emit(null) }
                }
            }

    /** The standings at the history time: who had land or points then, and always me; empty while they are not known. */
    private val standings: Flow<List<StandingUi>> =
        combine(frame, exact, controller.at, owners) { frame, exact, at, owners ->
            frame ?: return@combine emptyList()
            val season = Season.of(at)
            val rows =
                when {
                    floorMinute(frame.atMs) == floorMinute(at) -> frame.standings

                    // While the time moves on: points only grow until the next claim, so never those of a later time
                    exact?.seq == frame.seq && exact.atMs <= at && Season.of(exact.atMs) == season -> exact.rows

                    Season.of(frame.atMs) == season -> frame.standings

                    // Another month's points would be wrong: none until those of this one are there
                    else -> emptyList()
                }
            rows.map { standingUi(it, owners::resolve) }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** The slider's span: from the first claim's season to now (see [historyEndOf]), with the season marks. */
    private val range: Flow<HistoryRange?> =
        combine(past.map { it.historyIndex }, minuteTicks(clock)) { history, now ->
            historyStartOf(history)?.let {
                val end = historyEndOf(history, now)
                HistoryRange(it, end, historyMarks(it, end))
            }
        }

    /** Every claim as a change on the slider, made off the main thread while history is open (empty while closed). */
    private val changes: Flow<List<ClaimMark>> =
        combine(shown, past, owners) { open, state, owners ->
            if (open) guarded("History changes", emptyList()) { historyChanges(state, owners) } else emptyList()
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .conflate()

    /** Every run that claimed land as a row of Recent runs, made off the main thread while history is open. */
    private val runs: Flow<List<RecentRunUi>> =
        combine(shown, past, owners) { open, state, owners ->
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
        shown
            .flatMapLatest { open ->
                // Closing drops the answer waited for, also when history opens again before it comes
                if (open) outlines() else flowOf(null)
            }.onStart { emit(lastOutline?.takeIf { it.id == controller.reached.value?.id }) }
            .flowOn(Dispatchers.Default)

    /** The map in history, null when it shows now. */
    val ui: Flow<HistoryUi?> =
        combine(
            shown,
            combine(controller.at, controller.playing, ::Pair),
            range,
            combine(frame, standings, landmarkCard, ::Triple),
            combine(changes, outline, runs, ::Triple),
        ) { open, (at, play), range, (frame, rows, card), (changes, outline, runs) ->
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
                    rows,
                    changes,
                    outline,
                    frame?.landmarks,
                    runs,
                    card,
                )
            }
        }.onStart { watched.value = true }
            .onCompletion { watched.value = false }

    /** There is history to look at (the log has a claim). */
    val available: Flow<Boolean> = world.map { it.historyIndex.size > 0 }.distinctUntilChanged()

    /** The outlines of the claims reached while history stays open. */
    private fun outlines(): Flow<HistoryOutline?> =
        controller.reached
            .transform { reached ->
                val held = lastOutline
                if (reached == null) {
                    emit(null)
                } else if (held?.id == reached.id) {
                    emit(held)
                } else {
                    val outline = outlineOf(reached)
                    // The server took its time. Play going on to the next claim still shows this one, or a slow
                    // connection would show none; a row picked before or since does not (the camera goes to it)
                    val now = controller.reached.value
                    if (now == null || (now.id != reached.id && (now.picked || reached.picked))) return@transform
                    lastOutline = outline
                    emit(outline)
                    delay(OUTLINE_GAP_MS)
                }
            }

    /** The land of [reached] in its claimer's colour; null when it does not count any more, or without an answer. */
    private suspend fun outlineOf(reached: ReachedClaim): HistoryOutline? {
        val claim = views.claim(reached.seq).orNull() ?: return null
        return guarded("History outline", null) {
            val color =
                PlayerPalette[
                    owners.value
                        .resolve(claim.playerId)
                        .colorIndex
                        .mod(PlayerPalette.size),
                ]
            val land = GeoCodec.fromCoords(claim.coordinates)
            HistoryOutline(
                reached.id,
                outlineFeatures(land, color).toJson(),
                bounds = if (reached.picked) boundsOf(listOf(land)) else null,
            )
        }
    }
}
