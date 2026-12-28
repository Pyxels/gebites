package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.sync.SyncData
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.ServerWorld
import de.gebites.app.world.orNull
import de.gebites.core.RunInfo
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LandGeometry
import de.gebites.core.story.ClaimFacts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon
import java.util.concurrent.atomic.AtomicReference

/** What the detail shows besides the claims, as it stands. */
private data class RunParts(
    val nowMs: Long,
    val track: TrackOf?,
    val land: LandOf?,
    val claimed: LandOf?,
)

/** The land of run [runId], empty until the server told it. */
private class LandOf(
    val runId: String,
    val land: MultiPolygon,
)

/** The track of run [runId] as it stands. */
private data class TrackOf(
    val runId: String,
    val track: OtherTrackUi,
)

/**
 * The detail of another player's run open in [nav] ([detail], see [RunTarget.Other]) and a tap on land while any run's
 * detail shows ([tap]). The run's facts come from what the claims did; its land from the server ([views]) and its track from [tracks] (none without), loaded when the
 * detail opens: the detail shows at once and gets the track's numbers once it is there.
 */
class OtherRunController(
    private val scope: CoroutineScope,
    private val world: StateFlow<ServerWorld>,
    private val owners: StateFlow<Owners>,
    private val runs: StateFlow<List<RunInfo>>,
    /** My runs not uploaded yet, each with the land it would claim. */
    pendingClaims: Flow<List<Pair<RunInfo, MultiPolygon>>>,
    private val syncData: StateFlow<SyncData>,
    clock: () -> Long,
    private val nav: NavigationController,
    private val views: ServerViews = ServerViews.NONE,
    private val tracks: PlayerTracks? = null,
    /** My runs being deleted (see [RunsController.deletingIds]). */
    private val deletingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** Runs whose loop is being closed by hand (see [CloseLoopController.closing]). */
    private val closingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val cache: RunClaimCache = RunClaimCache(),
    /** The land tapped could not be asked for: said on the map. */
    private val onOffline: () -> Unit = {},
) {
    private val pending: StateFlow<List<Pair<RunInfo, MultiPolygon>>> =
        pendingClaims.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val shownId: Flow<String?> = nav.state.map { it.otherRunId }.distinctUntilChanged()

    /** The track of the run shown, loaded when another run shows; null when none shows. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val track: Flow<TrackOf?> =
        combine(shownId, world, owners, syncData) { id, claims, owners, data ->
            id?.let {
                guarded("Track of run $id", null) {
                    otherTrackRunOf(it, claims, owners) ?: unclaimedTrackRunOf(it, data, owners)
                }
            }
        }.distinctUntilChanged()
            .transformLatest { run ->
                if (run == null) {
                    emit(null)
                    return@transformLatest
                }
                val loader = tracks
                if (loader == null) {
                    emit(TrackOf(run.runId, OtherTrackUi.Missing))
                    return@transformLatest
                }
                val known = guarded("Track of run ${run.runId}", null) { loader.known(run) }
                if (known == null) {
                    emit(TrackOf(run.runId, OtherTrackUi.Loading))
                }
                val loaded = known ?: guarded("Track of run ${run.runId}", null) { loader.load(run) }
                emit(TrackOf(run.runId, loaded?.let(::loadedOf) ?: OtherTrackUi.Missing))
            }.flowOn(Dispatchers.Default)

    /** The land of the run shown, asked for again when the claims change; null when none shows. */
    private val land: Flow<LandOf?> =
        runLands(shownId, world, views).map { told ->
            told?.let { (id, polygons) -> LandOf(id, LandGeometry.of(polygons)) }
        }

    /**
     * The loop my run shown claimed by itself, which closing it by hand adds to: without the land rule 33 moved,
     * which [land] has too. Null until it is there, and for others' runs.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val claimed: Flow<LandOf?> =
        combine(shownId, world, owners) { id, claims, owners ->
            claims.claims
                .lastOrNull { it.runId == id && it.playerId == owners.meId && !it.closing && claims.counts(it) }
                ?.let { it.runId to it.seq }
        }.distinctUntilChanged()
            .transformLatest { claim ->
                emit(null)
                val (id, seq) = claim ?: return@transformLatest
                views.claim(seq).orNull()?.let { emit(LandOf(id, GeoCodec.fromCoords(it.coordinates))) }
            }

    /**
     * The detail of the other player's run open, as it stands: null when none is open or no claim of its run counts
     * any more (deleted); then the detail is forgotten too. My run only on the server has its "My runs" row along
     * ([serverRunRow]): where it came from and Delete, and "Close the loop" ([serverRunClose]). One of mine that
     * claimed no land shows by its row alone.
     */
    val detail: Flow<OtherRunUi?> =
        combine(
            shownId,
            world,
            owners,
            combine(minuteTicks(clock), track, land, claimed, ::RunParts),
            combine(syncData, deletingIds, closingIds, ::Triple),
        ) { id, claims, owners, (now, track, land, claimed), (data, busy, closing) ->
            id ?: return@combine null
            val shown = track?.takeIf { it.runId == id }?.track ?: OtherTrackUi.Loading
            val run =
                guarded("Run detail of $id", null) {
                    val row = serverRunRow(id, runs.value, data, claims, owners, now, busy)
                    val known =
                        buildOtherRun(
                            id,
                            claims,
                            owners,
                            now,
                            shown,
                            land?.takeIf { it.runId == id }?.land ?: Geo.EMPTY,
                        )?.copy(mine = row)
                            ?: owners.meId?.let { me -> row?.let { buildUnclaimedRun(it, me, owners, shown) } }
                    known?.copy(
                        close = serverRunClose(known, claimed?.takeIf { it.runId == id }?.land, now, cache),
                        closing = id in closing,
                    )
                }
            // Only by what is known now: opened from a notification at start-up, this may still see nothing
            if (run == null && claims === world.value && data === syncData.value) {
                nav.forgetRunDetail(RunTarget.Other(id))
            }
            run
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    private var tapping: Job? = null

    /**
     * A tap on the map at ([lon], [lat]) while a run's detail shows: the run that took the land there for its holders
     * now replaces it (see [runAt]); land nobody holds, or of the run shown, changes nothing.
     */
    fun tap(
        lon: Double,
        lat: Double,
    ) {
        val open = nav.state.value.runDetail
        // The last tap counts, whichever answer comes first
        tapping?.cancel()
        tapping =
            scope.launch {
                val claims = world.value
                val mine = runs.value
                val waiting =
                    withContext(Dispatchers.Default) {
                        guarded("Run at a tap", null) {
                            pendingRunAt(pending.value + unsyncedLand(mine, syncData.value, claims), lon, lat)
                        }
                    }
                val target =
                    waiting ?: when (val told = views.landStory(lon, lat)) {
                        is Fetched.Ok -> told.value?.let { runAt(it, claims, mine, owners.value.meId, open) }
                        Fetched.Failed -> null.also { onOffline() }
                    }
                // The detail may have closed, or shown another run, while the server was asked
                if (target != null && nav.state.value.runDetail == open) nav.hopToRun(target)
            }
    }

    /** My runs the server took whose claim is not synced yet, each with that claim's land. */
    private fun unsyncedLand(
        runs: List<RunInfo>,
        data: SyncData,
        claims: ClaimFacts,
    ): List<Pair<RunInfo, MultiPolygon>> =
        runs.mapNotNull { run ->
            val claim = data.results[run.id]?.claim ?: return@mapNotNull null
            if (claim.seq in claims.claimsBySeq || claim.retracted) return@mapNotNull null
            run to GeoCodec.fromCoords(claim.coordinates)
        }

    /** My run [runId] on the server without land, whose track its detail draws; null when it is not listed. */
    private fun unclaimedTrackRunOf(
        runId: String,
        data: SyncData,
        owners: Owners,
    ): PlayerTrackRun? {
        val me = owners.meId ?: return null
        if (data.serverRuns?.unclaimed?.any { it.runId == runId } != true) return null
        return PlayerTrackRun(runId, me, owners.resolve(me).colorIndex)
    }

    private fun loadedOf(track: PlayerTrackUi): OtherTrackUi.Loaded {
        val start = track.startedAtMs.takeIf { it > 0 } ?: track.points.first().tMs
        val end = track.endedAtMs.takeIf { it > 0 } ?: track.points.last().tMs
        return OtherTrackUi.Loaded(track, trackStatsOf(track.points, track.segmentStarts, start, end))
    }
}

/**
 * The land (as polygons) of the run [shown] with its id, from the server: asked for when it opens and again when the
 * claims or links of [world] change, and a little later when there is no answer; none until it is there. Null when no
 * run shows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun runLands(
    shown: Flow<String?>,
    world: Flow<ServerWorld>,
    views: ServerViews,
): Flow<Pair<String, List<List<List<List<Double>>>>>?> {
    // For a new collection too: the app comes back with the detail open
    val held = AtomicReference<Pair<String, List<List<List<List<Double>>>>>?>()
    return combine(
        shown,
        world.map { it.lastSeq to it.lastLinkSeq }.distinctUntilChanged(),
        ::Pair,
    ).distinctUntilChanged()
        .transformLatest { (id, _) ->
            val told =
                id?.let {
                    var answer = views.run(it)
                    while (answer !is Fetched.Ok) {
                        delay(RETRY_MS)
                        answer = views.run(it)
                    }
                    it to answer.value.land
                }
            held.set(told)
            emit(told)
        }.onStart { emit(held.get()) }
}
