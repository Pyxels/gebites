package de.gebites.app.ui

import de.gebites.app.LastGood
import de.gebites.app.account.Identity
import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.pending
import de.gebites.app.ui.map.EMPTY_COLLECTION
import de.gebites.app.ui.map.LandmarkRender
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
import de.gebites.core.loop.LoopDetector
import de.gebites.core.loop.RunClosing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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

/** The runs the home map draws ([mapRuns]), the one its camera frames, and whether they are [loaded]. */
data class HomeRuns(
    val mapRuns: List<RecordedRun>,
    val cameraRun: RecordedRun?,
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

    /** The loop count of [run] when known, else [compute]d and kept. */
    fun loopsOf(
        run: RecordedRun,
        compute: () -> Int,
    ): Int = loops.getOrPut(run.id, compute)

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
        loops[run.id] = detected.size
        return detected.size to land
    }
}

/** A run whose closing could not be worked out: no line, nothing to offer. */
private val NO_CLOSING = RunClosing(emptyList(), null, emptyList())

/**
 * What the map shows of now, worked out from the claim log, the sync file and the runs: the [owners], the
 * [territory], the [landmarks], the runs not uploaded yet with their land, the home runs, my land lost lately and the live [score].
 * Each falls back to the last value made well when making it fails (see [LastGood]).
 */
class BoardData(
    scope: CoroutineScope,
    claimLog: StateFlow<ClaimState>,
    syncData: StateFlow<SyncData>,
    runs: StateFlow<List<RecordedRun>>,
    identity: StateFlow<Identity?>,
    /** Whether the claim log, the sync file and the runs are loaded from disk (false at first after a cold start). */
    loaded: Flow<Boolean>,
    clock: () -> Long,
    val claimCache: RunClaimCache,
) {
    private val lastTerritory = LastGood<TerritoryRender>()
    private val lastScore = LastGood<ScoreUi>()
    private val lastLandmarks = LastGood<List<LandmarkUi>>()
    private val lastHomeRuns = LastGood<HomeRuns>()
    private val renderVersion = AtomicLong()

    /** The next version of a render (the map redraws a new one). */
    fun nextVersion(): Long = renderVersion.incrementAndGet()

    /** The server's players as of the last sync, for the colour picker. */
    val players: Flow<List<PlayerDto>> = syncData.map { it.players }.distinctUntilChanged()

    val owners: StateFlow<Owners> =
        combine(players, identity) { players, me ->
            Owners(players, me?.let { PlayerDto(it.playerId, it.name, it.colorIndex) })
        }.stateIn(scope, SharingStarted.Eagerly, Owners.EMPTY)

    /** The land for the map; the empty render (version below 1) until the claim log is loaded. */
    val territory: StateFlow<TerritoryRender> =
        combine(claimLog, owners, loaded) { state, owners, ready ->
            if (ready) {
                lastTerritory.of("Territory", { TerritoryRender.EMPTY }) {
                    TerritoryRender.of(state.territory, owners, nextVersion())
                }
            } else {
                TerritoryRender.EMPTY
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, TerritoryRender.EMPTY)

    /** The landmarks as of the last sync, for history (pending and expired proposals among them). */
    val landmarkData: Flow<List<LandmarkDto>> = syncData.map { it.landmarks }.distinctUntilChanged()

    /**
     * The approved landmarks, each with its holder now as scoring counts it (see [ClaimState.landmarkHolders]). One
     * approved since the claim log was last replayed waits for that replay (it is not drawn unheld meanwhile).
     */
    val landmarks: StateFlow<List<LandmarkUi>> =
        combine(claimLog, landmarkData, owners) { state, landmarks, owners ->
            lastLandmarks.of("Landmarks", { emptyList() }) {
                liveLandmarks(state, landmarks, owners)
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The landmarks for the map. */
    val landmarkRender: Flow<LandmarkRender> =
        landmarks.map(LandmarkRender::of).distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Saved runs not yet uploaded. */
    val pendingRuns: Flow<List<RecordedRun>> =
        combine(
            runs,
            syncData,
        ) { runs, data -> data.pending(runs) }.distinctUntilChanged()

    /** The runs not uploaded yet, each with the land it would claim (a preview). */
    val pendingClaims: Flow<List<Pair<RecordedRun, MultiPolygon>>> =
        pendingRuns
            .map { runs -> runs.map { run -> run to claimCache.claimOf(run) } }
            .flowOn(Dispatchers.Default)

    /** Their land, as a preview. */
    val pendingLand: Flow<List<MultiPolygon>> = pendingClaims.map { claims -> claims.map { it.second } }

    /** The runs the home map draws, the one its camera frames, and whether they are loaded. */
    val homeRuns: Flow<HomeRuns> =
        combine(runs, syncData, claimLog, loaded) { runs, data, claims, ready ->
            lastHomeRuns.of("Home runs", { HomeRuns(emptyList(), null, ready) }) {
                HomeRuns(mapRuns(runs, data, claims), cameraRun(runs, data, claims), ready)
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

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
                buildScoreUi(state.timeline, now, owners.meId, owners::resolve, owners.ids)
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(
                scope,
                SharingStarted.WhileSubscribed(5_000),
                buildScoreUi(emptyList(), clock(), null, Owners.EMPTY::resolve),
            )
}
