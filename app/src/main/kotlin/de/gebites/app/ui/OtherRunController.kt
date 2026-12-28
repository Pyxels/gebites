package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.core.RunInfo
import de.gebites.core.geo.GeoCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon

/** The track of run [runId] as it stands. */
private data class TrackOf(
    val runId: String,
    val track: OtherTrackUi,
)

/**
 * The detail of another player's run open in [nav] ([detail], see [RunTarget.Other]) and a tap on land while any run's
 * detail shows ([tap]). The run's facts come from the claim log; its track from [tracks] (none without), loaded when the
 * detail opens: the detail shows at once and gets the track's numbers once it is there.
 */
class OtherRunController(
    private val scope: CoroutineScope,
    private val claimLog: StateFlow<ClaimState>,
    private val owners: StateFlow<Owners>,
    private val runs: StateFlow<List<RunInfo>>,
    /** My runs not uploaded yet, each with the land it would claim. */
    pendingClaims: Flow<List<Pair<RunInfo, MultiPolygon>>>,
    private val syncData: StateFlow<SyncData>,
    clock: () -> Long,
    private val nav: NavigationController,
    private val tracks: PlayerTracks? = null,
    /** My runs being deleted (see [RunsController.deletingIds]). */
    private val deletingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** Runs whose loop is being closed by hand (see [CloseLoopController.closing]). */
    private val closingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val cache: RunClaimCache = RunClaimCache(),
) {
    private val pending: StateFlow<List<Pair<RunInfo, MultiPolygon>>> =
        pendingClaims.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val shownId: Flow<String?> = nav.state.map { it.otherRunId }.distinctUntilChanged()

    /** The track of the run shown, loaded when another run shows; null when none shows. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val track: Flow<TrackOf?> =
        combine(shownId, claimLog, owners, syncData) { id, claims, owners, data ->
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

    /**
     * The detail of the other player's run open, as it stands: null when none is open or no claim of its run counts
     * any more (deleted); then the detail is forgotten too. My run only on the server has its "My runs" row along
     * ([serverRunRow]): where it came from and Delete, and "Close the loop" ([serverRunClose]). One of mine that
     * claimed no land shows by its row alone.
     */
    val detail: Flow<OtherRunUi?> =
        combine(
            shownId,
            claimLog,
            owners,
            combine(minuteTicks(clock), track, ::Pair),
            combine(syncData, deletingIds, closingIds, ::Triple),
        ) { id, claims, owners, (now, track), (data, busy, closing) ->
            id ?: return@combine null
            val shown = track?.takeIf { it.runId == id }?.track ?: OtherTrackUi.Loading
            val run =
                guarded("Run detail of $id", null) {
                    val row = serverRunRow(id, runs.value, data, claims, owners, now, busy)
                    val known =
                        buildOtherRun(id, claims, owners, now, shown)?.copy(mine = row)
                            ?: owners.meId?.let { me -> row?.let { buildUnclaimedRun(it, me, owners, shown) } }
                    known?.copy(
                        close = serverRunClose(known, data, claims, now, cache),
                        closing = id in closing,
                    )
                }
            // Only by the log as it is now: opened from a notification at start-up, this may still see it empty
            if (run == null && claims === claimLog.value &&
                data === syncData.value
            ) {
                nav.forgetRunDetail(RunTarget.Other(id))
            }
            run
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * A tap on the map at ([lon], [lat]) while a run's detail shows: the run that took the land there for its holders
     * now replaces it (see [runAt]); land nobody holds, or of the run shown, changes nothing.
     */
    fun tap(
        lon: Double,
        lat: Double,
    ) {
        scope.launch {
            val target =
                withContext(Dispatchers.Default) {
                    guarded("Run at a tap", null) {
                        val claims = claimLog.value
                        val mine = runs.value
                        runAt(
                            claims.history.pointHistory(lon, lat),
                            claims,
                            mine,
                            owners.value.meId,
                            lon,
                            lat,
                            pending.value + unsyncedLand(mine, syncData.value, claims),
                            nav.state.value.runDetail,
                        )
                    }
                } ?: return@launch
            nav.hopToRun(target)
        }
    }

    /** My runs the server took whose claim the claim log does not have yet, each with that claim's land. */
    private fun unsyncedLand(
        runs: List<RunInfo>,
        data: SyncData,
        claims: ClaimState,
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
