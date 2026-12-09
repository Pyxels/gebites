package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.account.Identity
import de.gebites.app.guarded
import de.gebites.app.run.ClaimState
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.StopResult
import de.gebites.app.runInOrder
import de.gebites.app.sync.SyncData
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.LoopDetector
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon

/** Where a saved run stands with the server. */
sealed interface SummaryStatus {
    /** Not uploaded yet: the numbers are this phone's preview. */
    data object Pending : SummaryStatus

    /** The server's numbers. */
    data object Synced : SummaryStatus

    data class Rejected(
        val code: String,
    ) : SummaryStatus
}

/** How the run of a summary came about. */
enum class SummaryKind { Recorded, Imported }

/** What a saved run did, shown until dismissed (not persisted: the land is on the map anyway). */
@Immutable
data class RunSummary(
    val runId: String,
    val distanceM: Double,
    val durationMs: Long,
    val loops: Int,
    /** What its claim did and with whom it is shared, as in its run detail. */
    val facts: RunClaimFacts,
    /** The run's points, for the map behind. */
    val track: List<TrackPoint>,
    /** Where [track] resumed after a pause. */
    val trackSegmentStarts: List<Int> = emptyList(),
    val status: SummaryStatus,
    val kind: SummaryKind = SummaryKind.Recorded,
    /** The phone could not count the loops (geometry it cannot handle): the upload tells. */
    val loopsUnknown: Boolean = false,
    /** Its loop was closed by hand (rule 21); [loops] and [facts] count that in. */
    val closed: ClosedByHandUi? = null,
    /** "Close the loop" is offered (see [closeOffer]); only once the server took the run. */
    val close: RunCloseUi? = null,
    /** Closing it runs. */
    val closing: Boolean = false,
    /** The line back of a closed run, drawn dashed; empty when not closed. */
    val closeLine: List<TrackPoint> = emptyList(),
)

/** A saved run as stopped, with the phone's preview of its claim (null without a loop). */
private class SummaryDraft(
    val run: RecordedRun,
    /** Null: unknown (the detection failed); the server's count follows on upload. */
    val loops: Int?,
    val preview: ClaimEffect?,
    val kind: SummaryKind,
)

/** What starting a run and showing a summary do outside the run. */
interface RunSessionHooks {
    fun closeHistory()

    /** The land story, the player view and the landmark card close. */
    fun closeLand()

    fun closeJoinCandidates()

    /** The question before closing a run's loop by hand goes (the summary is gone). */
    fun cancelClose()

    /** A run was saved: it uploads. */
    fun requestSync()
}

/**
 * The run being recorded and its summary: Start, Pause, Resume and Stop go to the [recorder] one after the other in
 * the order tapped (each writes the run log, so off the main thread), so a quick Pause then Resume can never arrive
 * the other way round. A saved run (recorded or imported) shows its [summary] with the phone's preview of its claim
 * until the server's numbers come. Main thread only.
 */
class RunSessionController(
    private val scope: CoroutineScope,
    private val recorder: RunRecorder,
    private val claimLog: StateFlow<ClaimState>,
    syncData: StateFlow<SyncData>,
    owners: StateFlow<Owners>,
    private val identity: StateFlow<Identity?>,
    private val clock: () -> Long,
    private val cache: RunClaimCache,
    private val messages: MessageController,
    private val hooks: RunSessionHooks,
    /** Runs whose loop is being closed by hand (see [CloseLoopController.closing]). */
    closingIds: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
) {
    private val draft = MutableStateFlow<SummaryDraft?>(null)
    private val recorderOps = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var stopping = false

    /** The summary of the saved run, as it stands; null when none shows. */
    val summary: Flow<RunSummary?> =
        combine(draft, syncData, owners, claimLog, closingIds) { draft, data, owners, claims, closingNow ->
            // Deleted on another phone and forgotten by a sync: dismissed, as after a delete here
            if (draft != null && data.results[draft.run.id]?.deleted == true) {
                this.draft.compareAndSet(draft, null)
                return@combine null
            }
            draft?.let {
                guarded("Summary", null) { it.toSummary(data, owners, claims, clock(), cache, it.run.id in closingNow) }
            }
        }.flowOn(Dispatchers.Default)

    init {
        // A loop closed while recording: said on the Run screen (the service gives the haptic); gone with the run,
        // so it does not show on the summary
        scope.launch {
            var before: RecordingState? = null
            recorder.state.collect { now ->
                loopClosed(before, now)?.let { messages.show(it, LAND_MESSAGE_MS) }
                if (now !is RecordingState.Recording) messages.clear { it is UiMessage.LoopClosed }
                before = now
            }
        }
        // The recorder calls, in order
        scope.launch { recorderOps.runInOrder() }
    }

    /** Queues [op] behind the recorder calls tapped before it. */
    private fun onRecorder(op: suspend () -> Unit) {
        recorderOps.trySend(op)
    }

    /** Starts a run; once it records, [onStarted] (on the main thread) starts the location service. */
    fun startRun(onStarted: () -> Unit) {
        messages.clearPermissionProblem()
        hooks.closeHistory()
        hooks.closeLand()
        onRecorder {
            val started = withContext(Dispatchers.IO) { recorder.start() }
            if (started) {
                onStarted()
            } else if (recorder.state.value == RecordingState.Idle) {
                messages.show(UiMessage.StartFailed)
            }
        }
    }

    fun pauseRun() {
        onRecorder { withContext(Dispatchers.IO) { recorder.pause() } }
    }

    fun resumeRun() {
        onRecorder { withContext(Dispatchers.IO) { recorder.resume() } }
    }

    fun stopRun() {
        if (stopping) return
        stopping = true
        onRecorder {
            val result = withContext(Dispatchers.IO) { recorder.stop() }
            stopping = false
            when (result) {
                is StopResult.Saved -> {
                    if (result.loopsUnknown) {
                        // The live detection had failed: the loops are found again, as for an import (guarded)
                        showImported(result.run, SummaryKind.Recorded)
                    } else {
                        showSummary(result.run, result.loops.size, result.claim, SummaryKind.Recorded)
                    }
                }

                StopResult.Discarded -> {
                    messages.show(UiMessage.TooShort)
                }

                StopResult.Failed -> {
                    messages.show(UiMessage.SaveFailed)
                }
            }
        }
    }

    /** Shows the summary of a saved [run] with the preview of its [claim], and syncs. */
    private suspend fun showSummary(
        run: RecordedRun,
        loops: Int?,
        claim: MultiPolygon,
        kind: SummaryKind,
    ) {
        cache.putClaim(run.id, claim)
        val preview = withContext(Dispatchers.Default) { previewOf(run.id, claim) }
        hooks.closeLand()
        draft.value = SummaryDraft(run, loops, preview, kind)
        hooks.requestSync()
    }

    /**
     * [showSummary] for a run that comes without its loops (imports): they are detected here. Geometry that fails
     * leaves them unknown: the summary says the upload works them out.
     */
    suspend fun showImported(
        run: RecordedRun,
        kind: SummaryKind,
    ) {
        val (loops, claim) =
            withContext(Dispatchers.Default) {
                guarded<Pair<Int?, MultiPolygon>>("Loops of run ${run.id}", null to Geo.EMPTY) {
                    val loops = LoopDetector.detect(run.points, run.segmentStarts)
                    loops.size to (cache.cachedClaim(run.id) ?: LoopDetector.claimGeometry(loops))
                }
            }
        showSummary(run, loops, claim, kind)
    }

    /** What the run's claim would do on top of the land as this phone knows it: the summary until the sync. */
    private fun previewOf(
        runId: String,
        claim: MultiPolygon,
    ): ClaimEffect? {
        val me = identity.value?.playerId ?: return null
        if (claim.isEmpty) return null
        return try {
            val state = claimLog.value
            val claims = state.claims
            val seq = (claims.lastOrNull()?.seq ?: 0) + 1
            // Solo: only the server can match a joint run
            World
                .replay(claims, state.links)
                .apply(ClaimDto(seq, me, runId, clock(), GeoCodec.toCoords(claim)))
        } catch (_: RuntimeException) {
            // Geometry trouble: no preview, the server's numbers follow
            null
        }
    }

    fun dismissSummary() {
        draft.value = null
        hooks.closeJoinCandidates()
        hooks.cancelClose()
    }

    /** Run [runId] was deleted: its summary, if it shows, goes too. */
    fun runDeleted(runId: String) {
        if (draft.value?.run?.id == runId) dismissSummary()
    }
}

/**
 * The summary as it stands: the claim facts as in [runClaimFacts], the run's own numbers, how it went up, and closing
 * it by hand once the server took it (worked out through the [cache]; [closingNow] while it runs).
 */
private fun SummaryDraft.toSummary(
    data: SyncData,
    owners: Owners,
    claims: ClaimState,
    nowMs: Long,
    cache: RunClaimCache,
    closingNow: Boolean,
): RunSummary {
    val result = data.results[run.id]
    val rejected = data.rejected[run.id]
    val status =
        when {
            result != null -> SummaryStatus.Synced
            rejected != null -> SummaryStatus.Rejected(rejected)
            else -> SummaryStatus.Pending
        }
    val facts = runClaimFacts(run.id, data, owners, claims, nowMs, preview)
    val (closing, addedM2) = closingInputs(run, data, claims, owners.meId, cache, nowMs)
    val close = runCloseState(run, data, claims, facts, nowMs, closing, addedM2)
    return RunSummary(
        runId = run.id,
        distanceM = run.distanceM,
        durationMs = run.movingMs,
        loops = (result?.loops ?: loops ?: 0) + close.loops,
        loopsUnknown = result == null && loops == null,
        facts = facts,
        track = run.points,
        trackSegmentStarts = run.segmentStarts,
        status = status,
        kind = kind,
        closed = close.closed,
        close = close.offer,
        closing = closingNow,
        closeLine = close.line,
    )
}
