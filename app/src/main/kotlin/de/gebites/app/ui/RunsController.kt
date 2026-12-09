package de.gebites.app.ui

import de.gebites.app.LastGood
import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.DeleteOutcome
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.loop.RunClosing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.locationtech.jts.geom.MultiPolygon

/** What a run detail shows apart from the time and a running delete (see [buildRunDetail]). */
private class DetailBase(
    val run: RecordedRun,
    val data: SyncData,
    val claims: ClaimState,
    val owners: Owners,
    val loops: Int,
    val land: MultiPolygon,
    val heldNowM2: Double?,
    /** Closing it by hand (see [closingInputs]). */
    val closing: RunClosing?,
    val addedM2: Double,
)

/**
 * "My runs" ([myRuns]), the run detail open in [nav] ([runDetail]) and Delete with its question. A delete that went
 * through calls [onDeleted] (a summary of the run goes too); a notice says how it went.
 */
class RunsController(
    private val scope: CoroutineScope,
    runs: StateFlow<List<RecordedRun>>,
    syncData: StateFlow<SyncData>,
    claimLog: StateFlow<ClaimState>,
    owners: StateFlow<Owners>,
    clock: () -> Long,
    private val cache: RunClaimCache,
    private val nav: NavigationController,
    private val messages: MessageController,
    private val deleteRun: suspend (String) -> DeleteOutcome,
    private val onDeleted: (String) -> Unit,
    /** Runs whose loop is being closed by hand (see [CloseLoopController.closing]). */
    private val closingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
) {
    private val lastMyRuns = LastGood<List<MyRunUi>>()
    private val deleteConfirm = MutableStateFlow<String?>(null)

    /** Runs being deleted: a second delete is ignored until the call ends. */
    private val deleting = InFlight()

    /** "My runs": the saved runs, newest first, with their status, and the delete question. */
    val myRuns: StateFlow<MyRunsUi> =
        combine(
            runs,
            syncData,
            claimLog,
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
     * The parts of the open run detail that do not change with the time: its run, loops, land and the part still mine,
     * and what closing it by hand would add (worked out here, off the main thread).
     * Null when none is open or its run file is gone (it was deleted); then the detail is forgotten too.
     */
    private val runDetailBase: Flow<DetailBase?> =
        combine(
            nav.state.map { it.runDetailId }.distinctUntilChanged(),
            runs,
            syncData,
            claimLog,
            owners,
        ) { id, runs, data, claims, owners ->
            id ?: return@combine null
            val run = runs.firstOrNull { it.id == id }
            if (run == null) {
                nav.forgetRunDetail(id)
                return@combine null
            }
            guarded("Run detail of ${run.id}", null) {
                val loops = data.results[run.id]?.loops ?: cache.loopsOf(run) { cache.localClaim(run).first }
                val land =
                    runLand(run, data, claims, synced = cache::landOf, meId = owners.meId) {
                        cache.localClaim(run).second
                    }
                val (closing, addedM2) = closingInputs(run, data, claims, owners.meId, cache, clock())
                DetailBase(
                    run,
                    data,
                    claims,
                    owners,
                    loops,
                    land,
                    heldNowM2(run, data, claims, owners, land),
                    closing,
                    addedM2,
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
        ) { base, now, (busy, closingNow), again ->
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
                    ).copy(alreadyImported = again == it.run.id)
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
            if (outcome == DeleteOutcome.Ok && nav.state.value.runDetailId == runId) nav.closeRunDetail()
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
