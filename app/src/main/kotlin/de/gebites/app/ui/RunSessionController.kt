package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.account.Identity
import de.gebites.app.guarded
import de.gebites.app.run.RecordingNotices
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.StopResult
import de.gebites.app.runInOrder
import de.gebites.app.sync.SyncData
import de.gebites.app.world.ServerWorld
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.LoopCount
import de.gebites.core.loop.LoopDetector
import de.gebites.core.story.ClaimFacts
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.Territory
import de.gebites.core.territory.World
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    /** The time spent moving, without [pausedMs]. */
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
    /** The time paused, with the stops nobody paused for: the live time still had those. */
    val pausedMs: Long = 0,
)

/**
 * "Run interrupted": the run on screen stopped recording when the process died, too long ago to record on unasked
 * (see [RunSessionController.askOrRecordOn]); Continue or Finish run.
 */
data class InterruptedRunUi(
    /** Up to when the run is recorded: its last fix, its start before the first. */
    val stoppedAtMs: Long,
)

/** The location service was started for run [runId] at [atMs] (by the session's clock). */
private class ServiceStart(
    val runId: String,
    val atMs: Long,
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
 * until the server's numbers come. A run found recording without its location service long after its last fix is not
 * recorded on unasked: [interrupted] asks first. Main thread only.
 */
class RunSessionController(
    private val scope: CoroutineScope,
    private val recorder: RunRecorder,
    private val world: StateFlow<ServerWorld>,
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
    private val mutableInterrupted = MutableStateFlow<InterruptedRunUi?>(null)

    /** The question before a stale interrupted run records on (see [askOrRecordOn]); null when none is open. */
    val interrupted: StateFlow<InterruptedRunUi?> = mutableInterrupted.asStateFlow()

    /**
     * The start of the location service that [askOrRecordOn] (unasked, for a fresh run) or [continueInterrupted] last
     * let happen. The service is up only a moment later, so its run counts as recording from then
     * ([RecordingNotices.interruptedRunStale]) and is not asked about meanwhile.
     */
    private var serviceStart: ServiceStart? = null

    /** The summary of the saved run, as it stands; null when none shows. */
    val summary: Flow<RunSummary?> =
        combine(draft, syncData, owners, world, closingIds) { draft, data, owners, claims, closingNow ->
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
                if (now !is RecordingState.Recording) {
                    messages.clear { it is UiMessage.LoopClosed }
                    // No run, nothing left to ask about
                    mutableInterrupted.value = null
                }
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

    /**
     * The app came on screen while a run records, with its location service running or not ([serviceRunning]; it is
     * gone after the process died). Either the run records on: true, and the caller starts (or touches) the service.
     * Or, for a stale run without one ([RecordingNotices.interruptedRunStale]), the question opens: false, and
     * [interrupted] asks, since the next fix would join the run by a straight line from wherever the phone is by now.
     * It is asked anew each time the app comes on screen until [continueInterrupted] or [finishInterrupted] answers;
     * nothing records meanwhile. Also false, without a question, when there is no run or it is being saved.
     */
    fun askOrRecordOn(serviceRunning: Boolean): Boolean {
        val run = recorder.state.value as? RecordingState.Recording ?: return false
        // Being saved: neither recorded on nor asked about
        if (stopping) return false
        val now = clock()
        val started = serviceStart?.takeIf { it.runId == run.id }
        if (serviceRunning || !RecordingNotices.interruptedRunStale(run, now, started?.atMs)) {
            mutableInterrupted.value = null
            // Only the first unasked start of a run counts: a service that keeps failing to come up cannot put the
            // question off for good
            if (!serviceRunning && started == null) serviceStart = ServiceStart(run.id, now)
            return true
        }
        mutableInterrupted.value = InterruptedRunUi(run.recordedUntilMs)
        return false
    }

    /**
     * Continue on the question: [onContinue] starts the location service and the run records on. The gap rule decides
     * whether the way since its last fix splits the track.
     */
    fun continueInterrupted(onContinue: () -> Unit) {
        if (mutableInterrupted.value == null) return
        mutableInterrupted.value = null
        val run = recorder.state.value as? RecordingState.Recording ?: return
        // Answered: not asked again while the service comes up
        serviceStart = ServiceStart(run.id, clock())
        onContinue()
    }

    /**
     * Finish run on the question: the run is stopped as by [stopRun], but ends at its last fix, not now; once it is
     * over (saved, or too short and dropped) [onFinished] is called on the main thread. A run that could not be saved
     * is still there and still not recording: the question comes back.
     */
    fun finishInterrupted(onFinished: () -> Unit) {
        val question = mutableInterrupted.value ?: return
        if (stopping) return
        mutableInterrupted.value = null
        stop(atLastFix = true) { over ->
            if (over) onFinished() else mutableInterrupted.value = question
        }
    }

    fun stopRun() {
        stop(atLastFix = false)
    }

    /** Stops the run ([RunRecorder.stop]) and shows what came of it; [onDone] is told whether the run is over. */
    private fun stop(
        atLastFix: Boolean,
        onDone: (over: Boolean) -> Unit = {},
    ) {
        if (stopping) return
        stopping = true
        onRecorder {
            val result = withContext(Dispatchers.IO) { recorder.stop(atLastFix) }
            stopping = false
            onDone(result != StopResult.Failed)
            when (result) {
                is StopResult.Saved -> {
                    if (result.loopsUnknown) {
                        // The live detection had failed: the loops are found again, as for an import (guarded)
                        showImported(result.run, SummaryKind.Recorded)
                    } else {
                        showSummary(
                            result.run,
                            LoopCount.of(result.loops, result.claim),
                            result.claim,
                            SummaryKind.Recorded,
                        )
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
                    val claim = cache.cachedClaim(run.id) ?: LoopDetector.claimGeometry(loops)
                    LoopCount.of(loops, claim) to claim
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
            val state = world.value
            val seq = (state.claims.lastOrNull()?.seq ?: 0) + 1
            // Solo: only the server can match a joint run
            World.preview(
                Territory.ofLands(state.lands.lands),
                ClaimDto(seq, me, runId, clock(), GeoCodec.toCoords(claim)),
            )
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
    claims: ClaimFacts,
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
        loops = (result?.let { cache.syncedLoops(it.loops, run) } ?: loops ?: 0) + close.loops,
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
        pausedMs = run.pausedMs,
    )
}
