package de.gebites.app.ui

import de.gebites.app.LastGood
import de.gebites.app.account.Identity
import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.run.DisplayLine
import de.gebites.app.run.RunMeta
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.pending
import de.gebites.app.ui.map.EMPTY_COLLECTION
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.MapLandsMemo
import de.gebites.app.ui.map.RunsRender
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.app.ui.map.lostFeatures
import de.gebites.app.ui.map.lostOutline
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.LoopClosing
import de.gebites.core.loop.LoopCount
import de.gebites.core.loop.LoopDetector
import de.gebites.core.loop.RunClosing
import de.gebites.core.territory.Territory
import de.gebites.core.territory.agingStepsOf
import de.gebites.core.territory.nextAgingStepMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Land lost within this window shows as a dashed outline. */
const val LOST_WINDOW_MS = 7 * 24 * 60 * 60_000L

/** My land lost lately: GeoJSON for its dashed outline, and its [bounds] (west, south, east, north; null without). */
data class LostLand(
    val json: String = EMPTY_COLLECTION,
    val bounds: List<Double>? = null,
)

/** The run the home map's camera frames, and whether the runs are [loaded]. */
data class HomeRuns(
    val cameraRun: RunMeta?,
    val loaded: Boolean,
)

/**
 * The land and runs of saved runs, worked out once per run (a run file never changes): the loops and the land they
 * claim (a preview until the server's numbers come), and the geometry of synced claims, parsed once per claim seq.
 */
class RunClaimCache {
    private val claims = ConcurrentHashMap<String, MultiPolygon>()
    private val loops = ConcurrentHashMap<String, Int>()
    private val lands = ConcurrentHashMap<Long, MultiPolygon>()
    private val closings = ConcurrentHashMap<String, RunClosing>()
    private val added = ConcurrentHashMap<Pair<String, Long?>, MultiPolygon>()

    /** The claim geometry of [run]; one whose geometry fails previews nothing (cached, so it is not tried again). */
    fun claimOf(run: RecordedRun): MultiPolygon =
        claims.getOrPut(run.id) {
            guarded("Claim preview of run ${run.id}", Geo.EMPTY) {
                LoopDetector.claimGeometry(LoopDetector.detect(run.points, run.segmentStarts))
            }
        }

    /** The claim of run [runId] when known. */
    fun cachedClaim(runId: String): MultiPolygon? = claims[runId]

    /** The claim of run [runId] as the recorder or the detection worked it out. */
    fun putClaim(
        runId: String,
        claim: MultiPolygon,
    ) {
        claims[runId] = claim
    }

    /** The loop count of run [runId] when known. */
    fun cachedLoops(runId: String): Int? = loops[runId]

    /** The loop count of [run] when known, else [compute]d and kept. */
    fun loopsOf(
        run: RecordedRun,
        compute: () -> Int,
    ): Int = loops.getOrPut(run.id, compute)

    /**
     * The loop count to show for a run the server took with [stored] loops. A result kept from before small loops
     * stopped counting ([LoopCount]) still counts them: with its points on hand ([run]) it is counted again, never
     * above [stored] nor down to none. Without them, or when that fails, [stored].
     */
    fun syncedLoops(
        stored: Int,
        run: RecordedRun?,
    ): Int {
        if (stored <= 1 || run == null) return stored
        return guarded("Loops of run ${run.id}", stored) { loopsOf(run) { localClaim(run).first } }.coerceIn(1, stored)
    }

    /** The geometry of a synced [claim], parsed once per seq. */
    fun landOf(claim: ClaimDto): MultiPolygon = lands.getOrPut(claim.seq) { GeoCodec.fromCoords(claim.coordinates) }

    /**
     * [run] replayed for closing by hand (rule 21): its line back and the loops that closes, once per run. One whose
     * geometry fails has no line (cached, so it is not tried again): nothing is offered. Off the main thread.
     */
    fun closingOf(run: RecordedRun): RunClosing =
        closings.getOrPut(run.id) {
            guarded("Closing of run ${run.id}", NO_CLOSING) { LoopClosing.of(run.points, run.segmentStarts) }
        }

    /**
     * The land closing [run] by hand adds beyond its stored [claim] (seq [claimSeq], null without one), as the server
     * works it out ([LoopClosing.addedLand]); once per run and claim. Empty when the geometry fails. Off the main
     * thread.
     */
    fun addedLandOf(
        run: RecordedRun,
        claimSeq: Long?,
        claim: MultiPolygon,
    ): MultiPolygon =
        added.getOrPut(run.id to claimSeq) {
            guarded("Land closing run ${run.id} adds", Geo.EMPTY) { LoopClosing.addedLand(closingOf(run), claim) }
        }

    /** The loops of [run] and the land they claim, from the caches when known (the claim then without its loops). */
    fun localClaim(run: RecordedRun): Pair<Int, MultiPolygon> {
        val cachedLoops = loops[run.id]
        val cachedLand = claims[run.id]
        if (cachedLoops != null && cachedLand != null) return cachedLoops to cachedLand
        val detected = LoopDetector.detect(run.points, run.segmentStarts)
        val land = claims.getOrPut(run.id) { LoopDetector.claimGeometry(detected) }
        val count = LoopCount.of(detected)
        loops[run.id] = count
        return count to land
    }
}

/** Whether [a] and [b] draw the same lines on the map: the same runs in the same order (see [DisplayLine.same]). */
internal fun sameLines(
    a: List<RunMeta>,
    b: List<RunMeta>,
): Boolean = a.size == b.size && a.indices.all { DisplayLine.same(a[it], b[it]) }

/** The land is drawn again this long after a piece of it stepped down, so the new minute has begun. */
private const val AGING_SLACK_MS = 1_000L

/** The land's age is looked at again after at most this long, so a clock put forward or back shows within it. */
private const val AGING_MAX_WAIT_MS = 60 * 60_000L

/**
 * [render] of [territory] aged as of now, and again whenever a piece of it steps down (rule 30): only when what a piece
 * earns changed, so a clock put back by a minute draws nothing new. It waits for the next step, but at most
 * [AGING_MAX_WAIT_MS] at a time ([wait]: `delay`, or a test's), so a step missed while the phone slept or a clock put
 * back shows within that.
 */
internal fun <T> agingRenders(
    territory: Territory,
    clock: () -> Long,
    wait: suspend (Long) -> Unit = { delay(it) },
    render: (Long) -> T,
): Flow<T> =
    flow {
        var drawn: List<Int>? = null
        while (true) {
            val now = clock()
            val steps = agingStepsOf(territory, now)
            if (steps != drawn) {
                emit(render(now))
                drawn = steps
            }
            val next = nextAgingStepMs(territory, now)
            wait(if (next == null) AGING_MAX_WAIT_MS else (next - now + AGING_SLACK_MS).coerceIn(1, AGING_MAX_WAIT_MS))
        }
    }

/** A run whose closing could not be worked out: no line, nothing to offer. */
private val NO_CLOSING = RunClosing(emptyList(), null, emptyList())

/**
 * What the map shows of now, worked out from the claim log, the sync file and the runs: the [owners], the
 * [territory], the [landmarks], the runs not uploaded yet with their land, the home runs and their lines
 * ([runsRender]), my land lost lately and the live [score].
 * Each falls back to the last value made well when making it fails (see [LastGood]).
 *
 * Of the runs it has their metas only ([runs]): the lines and the camera come from those. The points of a run are
 * read ([loadRun], blocking) for one thing alone, the land a run not uploaded yet would claim, once per run and one
 * run at a time; none are kept.
 */
class BoardData(
    scope: CoroutineScope,
    claimLog: StateFlow<ClaimState>,
    syncData: StateFlow<SyncData>,
    runs: StateFlow<List<RunMeta>>,
    identity: StateFlow<Identity?>,
    /** Whether the claim log, the sync file and the runs are loaded from disk (false at first after a cold start). */
    loaded: Flow<Boolean>,
    clock: () -> Long,
    val claimCache: RunClaimCache,
    /** My landmark photo changes waiting for the sync, by landmark: they show at once. */
    pendingPhotos: Flow<Map<String, PendingPhoto>> = flowOf(emptyMap()),
    /** The saved run of an id with its points, read from its file; null when it cannot be read. */
    private val loadRun: (String) -> RecordedRun?,
) {
    private val lastTerritory = LastGood<TerritoryRender>()
    private val lastScore = LastGood<ScoreUi>()
    private val lastLandmarks = LastGood<List<LandmarkUi>>()
    private val lastHomeRuns = LastGood<HomeRuns>()
    private val lastMapRuns = LastGood<List<RunMeta>>()
    private val lastRunsRender = LastGood<RunsRender>()
    private val renderVersion = AtomicLong()
    private val landsMemo = MapLandsMemo()

    /** The next version of a render (the map redraws a new one). */
    fun nextVersion(): Long = renderVersion.incrementAndGet()

    /** The server's players as of the last sync, for the colour picker. */
    val players: Flow<List<PlayerDto>> = syncData.map { it.players }.distinctUntilChanged()

    val owners: StateFlow<Owners> =
        combine(players, identity) { players, me ->
            Owners(players, me?.let { PlayerDto(it.playerId, it.name, it.colorIndex) })
        }.stateIn(scope, SharingStarted.Eagerly, Owners.EMPTY)

    /**
     * The land for the map, aged as of now and drawn again whenever a piece of it steps down (rule 30); the empty
     * render (version below 1) until the claim log is loaded.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val territory: StateFlow<TerritoryRender> =
        combine(claimLog, owners, loaded) { state, owners, ready -> Triple(state, owners, ready) }
            .transformLatest { (state, owners, ready) ->
                if (!ready) {
                    emit(TerritoryRender.EMPTY)
                    return@transformLatest
                }
                emitAll(
                    agingRenders(state.territory, clock) { now ->
                        lastTerritory.of("Territory", { TerritoryRender.EMPTY }) {
                            TerritoryRender.of(
                                state.territory,
                                owners,
                                nextVersion(),
                                now,
                                landsMemo,
                                fromClaims = state.claims.isNotEmpty(),
                                history = state.history,
                            )
                        }
                    },
                )
            }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, TerritoryRender.EMPTY)

    /** The landmarks as of the last sync, for history (pending and expired proposals among them). */
    val landmarkData: Flow<List<LandmarkDto>> = syncData.map { it.landmarks }.distinctUntilChanged()

    /**
     * The approved landmarks, each with its holder now as scoring counts it (see [ClaimState.landmarkHolders]). One
     * approved since the claim log was last replayed waits for that replay (it is not drawn unheld meanwhile).
     */
    val landmarks: StateFlow<List<LandmarkUi>> =
        combine(claimLog, landmarkData, owners, pendingPhotos) { state, landmarks, owners, pending ->
            lastLandmarks.of("Landmarks", { emptyList() }) {
                liveLandmarks(state, landmarks, owners, pending)
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The landmarks for the map. */
    val landmarkRender: Flow<LandmarkRender> =
        landmarks.map(LandmarkRender::of).distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Saved runs not yet uploaded. */
    val pendingRuns: Flow<List<RunMeta>> =
        combine(
            runs,
            syncData,
        ) { runs, data -> data.pending(runs) }.distinctUntilChanged()

    /**
     * The runs not uploaded yet, each with the land it would claim (a preview). Made once for all who look at it, and
     * anew only when the runs waiting change: the land of a run comes from the [claimCache], and a run it does not
     * know yet is read from its file for it, then let go of again. A run whose file cannot be read previews nothing
     * and is left out (it is tried again when the runs waiting change).
     */
    val pendingClaims: SharedFlow<List<Pair<RunMeta, MultiPolygon>>> =
        pendingRuns
            .map { runs -> runs.mapNotNull { run -> pendingClaimOf(run)?.let { run to it } } }
            .flowOn(Dispatchers.Default)
            .shareIn(scope, SharingStarted.Eagerly, replay = 1)

    private suspend fun pendingClaimOf(run: RunMeta): MultiPolygon? =
        claimCache.cachedClaim(run.id)
            ?: withContext(Dispatchers.IO) { loadRun(run.id) }?.let(claimCache::claimOf)

    /** Their land, as a preview. */
    val pendingLand: Flow<List<MultiPolygon>> = pendingClaims.map { claims -> claims.map { it.second } }

    /** The run the home map's camera frames, and whether the runs are loaded. */
    val homeRuns: Flow<HomeRuns> =
        combine(runs, syncData, claimLog, loaded) { runs, data, claims, ready ->
            lastHomeRuns.of("Home runs", { HomeRuns(null, ready) }) {
                HomeRuns(cameraRun(runs, data, claims), ready)
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * The lines of the runs the home map draws (see [mapRuns]), simplified ([DisplayLine]) and ready for the map. They
     * come from the metas (the line the index keeps for each run), so no run's points are read for them. Made anew,
     * with a new version, only when the runs drawn or their lines change: not with every sync or claim, which leave
     * them as they are. All of it off the main thread: the work grows with every run made.
     */
    val runsRender: StateFlow<RunsRender> =
        combine(runs, syncData, claimLog) { runs, data, claims ->
            lastMapRuns.of("Runs on the map", { emptyList() }) { mapRuns(runs, data, claims) }
        }.distinctUntilChanged(::sameLines)
            .map { shown ->
                lastRunsRender.of("Run lines", { RunsRender.EMPTY }) {
                    RunsRender.of(shown.map { DisplayLine.of(it) }, nextVersion())
                }
            }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, RunsRender.EMPTY)

    /**
     * My land lost lately (land my runs not uploaded yet cover again is not lost), recomputed on each change of the
     * log, my colour or those runs, and every hour.
     */
    val lostLand: Flow<LostLand> =
        combine(claimLog, owners, pendingLand, hourTicks(clock)) { claims, owners, pending, now ->
            val me = owners.meId ?: return@combine LostLand()
            guarded("Land lost", LostLand()) {
                val lost = claims.history.lostLand(me, now - LOST_WINDOW_MS, claims.territory, pending)
                if (lost.isEmpty) {
                    LostLand()
                } else {
                    val env = lost.envelopeInternal
                    LostLand(
                        lostFeatures(lostOutline(lost, claims.territory), owners.resolve(me).color).toJson(),
                        listOf(env.minX, env.minY, env.maxX, env.maxY),
                    )
                }
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** The live score, recomputed on each new claim, player change and minute; apart from the UI state for the tick. */
    val score: StateFlow<ScoreUi> =
        combine(claimLog, owners, minuteTicks(clock)) { state, owners, now ->
            lastScore.of("Score", { buildScoreUi(emptyList(), now, owners.meId, owners::resolve) }) {
                buildScoreUi(
                    state.timeline,
                    now,
                    owners.meId,
                    owners::resolve,
                    owners.ids,
                    fromClaims = state.claims.isNotEmpty(),
                    joinedAt = owners::joinedAt,
                )
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(
                scope,
                SharingStarted.WhileSubscribed(5_000),
                buildScoreUi(emptyList(), clock(), null, Owners.EMPTY::resolve),
            )
}
