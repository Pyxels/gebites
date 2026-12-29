package de.gebites.app.ui

import de.gebites.app.LastGood
import de.gebites.app.guarded
import de.gebites.app.sync.DeleteOutcome
import de.gebites.app.sync.SyncData
import de.gebites.app.world.ServerViews
import de.gebites.app.world.ServerWorld
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.geo.Geo
import de.gebites.core.geo.LandGeometry
import de.gebites.core.loop.RunClosing
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.locationtech.jts.geom.MultiPolygon

/** What a run detail shows apart from the time and a running delete (see [buildRunDetail]). */
private class DetailBase(
    val run: RunInfo,
    /** The run with its points; null when its file could not be read. */
    val route: RecordedRun?,
    val data: SyncData,
    val claims: ServerWorld,
    val owners: Owners,
    val loops: Int,
    val land: MultiPolygon,
    val heldNowM2: Double?,
    /** Closing it by hand (see [closingInputs]). */
    val closing: RunClosing?,
    val addedM2: Double,
    /** The landmarks its land holds now (see [landmarksHeldByRun]). */
    val landmarkIds: Set<String> = emptySet(),
)

/** The run whose detail is open: what the list knows of it ([meta], null when it is gone) and its [route]. */
private class OpenRun(
    val id: String,
    val meta: RunInfo?,
    /** The run with its points as read for this detail; null when its file could not be read. */
    val route: RecordedRun?,
)

/**
 * "My runs" ([myRuns]), the run detail open in [nav] ([runDetail]) and Delete with its question (also for my runs only
 * on the server, from their detail). A delete that went through calls [onDeleted] (a summary of the run goes too); a
 * notice says how it went.
 *
 * The list works on what the runs say without their points ([runs]). Only the open detail has a run's points: they
 * are read from its file ([loadRun], blocking, on [io]) when the detail opens, and let go of when it closes. An old
 * run whose points the phone gave up has them from the server instead ([serverRoute]).
 */
class RunsController(
    private val scope: CoroutineScope,
    runs: StateFlow<List<RunInfo>>,
    /** The saved run of an id with its points, read from its file; null when it cannot be read. */
    private val loadRun: (String) -> RecordedRun?,
    syncData: StateFlow<SyncData>,
    world: StateFlow<ServerWorld>,
    owners: StateFlow<Owners>,
    clock: () -> Long,
    private val cache: RunClaimCache,
    private val nav: NavigationController,
    private val messages: MessageController,
    private val deleteRun: suspend (String) -> DeleteOutcome,
    private val onDeleted: (String) -> Unit,
    /** Runs whose loop is being closed by hand (see [CloseLoopController.closing]). */
    private val closingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /**
     * The route of a run [loadRun] has none for, from the server: for a run whose points the phone gave up (see
     * `OldRunPoints`); null for any other, and when there is no answer (offline).
     */
    private val serverRoute: suspend (RunInfo) -> RecordedRun? = { null },
    /** The approved landmarks now, with their holders and photos: those the run's land holds show on its detail. */
    landmarks: Flow<List<LandmarkUi>> = flowOf(emptyList()),
    /** The land of my run of the open detail as the server counts it; what this phone holds of it shows until then. */
    views: ServerViews = ServerViews.NONE,
) {
    private val lastMyRuns = LastGood<List<MyRunUi>>()
    private val deleteConfirm = MutableStateFlow<String?>(null)

    /** Runs being deleted: a second delete is ignored until the call ends. */
    private val deleting = InFlight()

    /** The ids of my runs being deleted. */
    val deletingIds: StateFlow<Set<String>> get() = deleting.ids

    /** "My runs": the saved runs, newest first, with their status, and the delete question. */
    val myRuns: StateFlow<MyRunsUi> =
        combine(
            runs,
            syncData,
            world,
            minuteTicks(clock),
            combine(deleteConfirm, deleting.ids, owners, ::Triple),
        ) { runs, data, claims, now, (confirm, busy, who) ->
            MyRunsUi(
                lastMyRuns.of("My runs", { emptyList() }) { buildMyRuns(runs, data, claims, now, busy, who) },
                confirm,
            )
        }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), MyRunsUi())

    /**
     * The run of the open detail with its points: read from its file once when the detail opens, and again only when
     * the run itself changes (saved anew under its id), never with a sync or a claim. While another run's detail
     * opens, the one before stays until the new one is read. A run without its points on the phone is asked from the
     * server ([serverRoute]); without an answer it shows like a run whose file cannot be read. Null when no detail is
     * open.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val openRun: Flow<OpenRun?> =
        combine(nav.state.map { it.runDetailId }.distinctUntilChanged(), runs) { id, runs ->
            id?.let { it to runs.firstOrNull { run -> run.id == it } }
        }.distinctUntilChanged()
            .mapLatest { open ->
                open?.let { (id, meta) -> OpenRun(id, meta, meta?.let { loadRun(id) ?: serverRoute(it) }) }
            }.flowOn(io)

    /** The land of the run of the open detail from the server, with its id; null until it is there. */
    private val toldLand: Flow<Pair<String, MultiPolygon>?> =
        runLands(openUploaded(syncData), world, views)
            .map { told -> told?.let { (id, polygons) -> id to LandGeometry.of(polygons) } }

    /** The run of the open detail once the server took it with a claim: only then it knows its land. */
    private fun openUploaded(syncData: Flow<SyncData>): Flow<String?> =
        combine(nav.state.map { it.runDetailId }.distinctUntilChanged(), syncData) { id, data ->
            id?.takeIf { data.results[it]?.claim != null || it in data.closes }
        }.distinctUntilChanged()

    /**
     * The parts of the open run detail that do not change with the time: its run, loops, land and the part still mine,
     * and what closing it by hand would add (worked out here, off the main thread).
     * Null when none is open or its run file is gone (it was deleted); then the detail is forgotten too. A run whose
     * file is there but cannot be read keeps its detail, with what is known without its points: the server's numbers
     * and land once it took the run, no loops and no preview before.
     */
    private val runDetailBase: Flow<DetailBase?> =
        combine(openRun, syncData, world, owners, toldLand) { open, data, claims, owners, told ->
            open ?: return@combine null
            val run = open.meta
            if (run == null) {
                nav.forgetRunDetail(open.id)
                return@combine null
            }
            val route = open.route
            guarded("Run detail of ${run.id}", null) {
                val loops =
                    data.results[run.id]?.let { cache.syncedLoops(it.loops, route) }
                        ?: route?.let { cache.loopsOf(it) { cache.localClaim(it).first } }
                        ?: cache.cachedLoops(run.id)
                        ?: 0
                val uploaded = statusOf(run, data, claims) == RunStatus.Uploaded
                val toldHere = told?.takeIf { uploaded && it.first == run.id }?.second
                val known = {
                    runLand(
                        run,
                        data,
                        claims,
                        synced = cache::landOf,
                        meId = owners.meId,
                    ) {
                        route?.let { cache.localClaim(it).second } ?: cache.cachedClaim(run.id) ?: Geo.EMPTY
                    }
                }
                // Closed on this phone: the answer to it has land the server's detail may not have told yet. Once it
                // has, only the server's counts: a server update may have cut thin parts off both claims (rule 2)
                val closed = data.closes[run.id]?.claim
                val land =
                    when {
                        toldHere == null -> known()
                        closed != null && !tellsClosing(toldHere, cache.landOf(closed)) -> Geo.union(toldHere, known())
                        else -> toldHere
                    }
                val (closing, addedM2) =
                    route?.let { closingInputs(it, data, claims, owners.meId, cache, clock()) } ?: (null to 0.0)
                DetailBase(
                    run,
                    route,
                    data,
                    claims,
                    owners,
                    loops,
                    land,
                    heldNowM2(run, data, claims, owners, land),
                    closing,
                    addedM2,
                    landmarksHeldByRun(run, land, data, claims, owners),
                )
            }
        }.flowOn(Dispatchers.Default)

    /** The open run detail, as it stands: null when none is open or its run file is gone (it was deleted). */
    val runDetail: Flow<RunDetailUi?> =
        combine(
            runDetailBase,
            minuteTicks(clock),
            combine(deleting.ids, closingIds, ::Pair),
            nav.state.map { it.alreadyImportedId }.distinctUntilChanged(),
            landmarks,
        ) { base, now, (busy, closingNow), again, marks ->
            base?.let {
                val deleting = it.run.id in busy
                guarded("Run detail of ${it.run.id}", null) {
                    buildRunDetail(
                        it.run,
                        it.data,
                        it.claims,
                        it.owners,
                        now,
                        deleting,
                        it.loops,
                        it.land,
                        it.heldNowM2,
                        it.closing,
                        it.addedM2,
                        it.run.id in closingNow,
                        it.route,
                    ).copy(
                        alreadyImported = again == it.run.id,
                        landmarks = marks.filter { l -> l.id in it.landmarkIds },
                    )
                }
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** Delete on a run: asks to confirm first. */
    fun requestDelete(runId: String) {
        deleteConfirm.value = runId
    }

    fun cancelDelete() {
        deleteConfirm.value = null
    }

    /** Confirmed: deletes the run (on the server first when it was uploaded); a notice says how it went. */
    fun confirmDelete() {
        val runId = deleteConfirm.value ?: return
        deleteConfirm.value = null
        if (!deleting.begin(runId)) return
        scope.launch {
            val outcome =
                try {
                    deleteRun(runId)
                } finally {
                    deleting.end(runId)
                }
            if (outcome == DeleteOutcome.Ok) onDeleted(runId)
            // Its own detail, or that of my run only on the server
            if (outcome == DeleteOutcome.Ok && nav.state.value.runDetail
                    ?.id == runId
            ) {
                nav.closeRunDetail()
            }
            val message =
                when (outcome) {
                    DeleteOutcome.Ok -> UiMessage.RunDeleted
                    DeleteOutcome.Closed -> UiMessage.DeleteClosed
                    DeleteOutcome.Offline -> UiMessage.DeleteOffline
                    DeleteOutcome.Failed -> UiMessage.DeleteFailed
                }
            messages.show(message, LAND_MESSAGE_MS)
        }
    }
}
