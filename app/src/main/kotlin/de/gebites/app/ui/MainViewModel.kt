package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.gebites.app.AppGraph
import de.gebites.app.BuildConfig
import de.gebites.app.LastGood
import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.guarded
import de.gebites.app.imports.HealthConnectSource
import de.gebites.app.imports.HealthSession
import de.gebites.app.imports.HealthStatus
import de.gebites.app.imports.ImportChecks
import de.gebites.app.imports.ImportError
import de.gebites.app.imports.ImportResult
import de.gebites.app.imports.ImportWarning
import de.gebites.app.imports.RoutePoint
import de.gebites.app.imports.RouteRead
import de.gebites.app.imports.RunImporter
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.ServerUrl
import de.gebites.app.net.normalizeServerUrl
import de.gebites.app.notify.JoinNotices
import de.gebites.app.notify.SharedNotices
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.ClaimState
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.StopResult
import de.gebites.app.runInOrder
import de.gebites.app.sync.DeleteOutcome
import de.gebites.app.sync.DisputeOutcome
import de.gebites.app.sync.JoinOutcome
import de.gebites.app.sync.JoinResult
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.SyncEngine
import de.gebites.app.sync.SyncStatus
import de.gebites.app.sync.SyncStore
import de.gebites.app.sync.pending
import de.gebites.app.ui.map.EMPTY_COLLECTION
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.app.ui.map.outlineFeatures
import de.gebites.app.update.UpdateNotice
import de.gebites.app.update.visibleVerdict
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.normalizeName
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.loop.LoopDetector
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.World
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import de.gebites.core.version.versionVerdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A one-shot notice: on the Map, History and Run screens in their column of notices, on the others in their layout. */
sealed interface UiMessage {
    data object TooShort : UiMessage

    /** A loop closed while recording: it added [m2] (0 inside earlier loops); the run's [count]th. */
    data class LoopClosed(
        val m2: Double,
        val count: Int,
    ) : UiMessage

    data object SaveFailed : UiMessage

    data object StartFailed : UiMessage

    /** The server did not take the new colour (offline, or an older server). */
    data object ColorChangeFailed : UiMessage

    /**
     * Land was taken while the app was open: [takers] players (or groups of a joint run) took [m2] in all; with one
     * taker, [names] are theirs (empty when the player list does not know them yet).
     */
    data class LandTaken(
        val names: List<String>,
        val m2: Double,
        val takers: Int,
    ) : UiMessage

    /** "We didn't run together" went through: both runs count as run alone. */
    data object Disputed : UiMessage

    /** Too late to dispute (24 hours after the link). */
    data object DisputeClosed : UiMessage

    /** The dispute did not go through (offline, not allowed, an older server). */
    data object DisputeFailed : UiMessage

    /** "We ran together" was sent. */
    data object JoinSent : UiMessage

    /** A join request was accepted: the runs are shared now. */
    data object JoinAccepted : UiMessage

    data object JoinDeclined : UiMessage

    /** The request was answered or expired meanwhile. */
    data object JoinClosed : UiMessage

    /** Asked already, or the runs cannot be joined (any more). */
    data object JoinNotPossible : UiMessage

    /** Offline, not allowed (too many open requests), or an older server. */
    data object JoinFailed : UiMessage

    /** The run is deleted; its land went back. */
    data object RunDeleted : UiMessage

    /** Too late to delete (7 days, or its season is over). */
    data object DeleteClosed : UiMessage

    /** Deleting needs the server: offline, nothing was deleted. */
    data object DeleteOffline : UiMessage

    data object DeleteFailed : UiMessage
}

/** An incoming "we ran together" request: [from] says my run of [myRunAtMs] was run with theirs; [overlapM2] shared. */
@Immutable
data class JoinRequestUi(
    val id: String,
    val from: OwnerUi,
    val myRunAtMs: Long,
    val overlapM2: Double,
)

/** A run of [owner] (synced at [atMs]) that may have been run together with mine: they overlap by [overlapM2]. */
@Immutable
data class JoinCandidateUi(
    val seq: Long,
    val owner: OwnerUi,
    val atMs: Long,
    val overlapM2: Double,
)

/** "Ran with someone?" for my claim [mySeq]: the [candidates], null while they are looked for. */
@Immutable
data class JoinSheet(
    val mySeq: Long,
    val candidates: List<JoinCandidateUi>?,
)

/**
 * "We didn't run together" waits for confirmation: it voids the link of claim [seq]; [keeper] keeps the overlap then
 * when that is one runner (see [overlapKeeper]), else null.
 */
@Immutable
data class DisputeConfirmUi(
    val seq: Long,
    val keeper: OwnerUi?,
)

/** A request of mine for a summary's run: to [to], one of [JoinStatus] (open, declined, expired). */
@Immutable
data class OutgoingJoinUi(
    val to: OwnerUi,
    val status: String,
)

/** Location permission is missing or only approximate; [openSettings] when asking again will not help. */
data class PermissionProblem(
    val openSettings: Boolean,
)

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
)

/** Why joining did not work. */
enum class FirstStartError {
    InvalidUrl,
    Insecure,
    Unreachable,
    WrongCode,
    RateLimited,
    NameTaken,
    BadName,
    Failed,
}

/**
 * First start: how many players use each colour on the checked server ([colorCounts] null until a check went
 * through; empty from a server without `/colors`), and progress.
 */
@Immutable
data class FirstStartState(
    val checkedUrl: String? = null,
    val colorCounts: List<Int>? = null,
    val checking: Boolean = false,
    val error: FirstStartError? = null,
    val submitting: Boolean = false,
)

/** The screen on top of the map. */
sealed interface Screen {
    data object Map : Screen

    data object Run : Screen

    data object FirstStart : Screen

    data object Leaderboard : Screen

    /** The map at a past time: a time slider, the land, badges and standings then, and "Back to now". */
    data object History : Screen

    data object Import : Screen

    data object MyRuns : Screen

    /** One run of "My runs" over the map: its track and land, its numbers, and Delete. */
    data class RunDetail(
        val detail: RunDetailUi,
    ) : Screen

    data object Settings : Screen

    /** The server no longer serves this app: nothing but Download until it is updated. */
    data object UpdateRequired : Screen

    data class Summary(
        val summary: RunSummary,
    ) : Screen
}

/** Everything the screens show. */
@Immutable
data class UiState(
    val recording: RecordingState = RecordingState.Idle,
    val runs: List<RecordedRun> = emptyList(),
    val message: UiMessage? = null,
    val permissionProblem: PermissionProblem? = null,
    /** The runs the home map draws (see [mapRuns]). */
    val mapRuns: List<RecordedRun> = emptyList(),
    /** The run the home camera frames (see [cameraRun]). */
    val cameraRun: RecordedRun? = null,
    /** The runs on the phone are loaded (see [homeReady]). */
    val homeLoaded: Boolean = false,
    val summary: RunSummary? = null,
    val territory: TerritoryRender = TerritoryRender.EMPTY,
    val leaderboardOpen: Boolean = false,
    /** Settings, opened from the leaderboard. */
    val settingsOpen: Boolean = false,
    /** "My runs", opened from the settings. */
    val myRunsOpen: Boolean = false,
    /** The run detail open (from "My runs"), null when none or its run is gone. */
    val runDetail: RunDetailUi? = null,
    val importOpen: Boolean = false,
    val identity: Identity? = null,
    val syncStatus: SyncStatus = SyncStatus.Idle,
    /** Saved runs not yet uploaded. */
    val pendingCount: Int = 0,
    /** Their land, as a preview. */
    val pendingLand: List<MultiPolygon> = emptyList(),
    /** The server's players as of the last sync, for the colour picker. */
    val players: List<PlayerDto> = emptyList(),
    /** "We didn't run together" waits for confirmation. */
    val disputeConfirm: DisputeConfirmUi? = null,
    /** Incoming open join requests, oldest first. */
    val joinRequests: List<JoinRequestUi> = emptyList(),
    /** The request a notification opened: accept or decline it. */
    val joinPrompt: JoinRequestUi? = null,
    /** "Ran with someone?" is open. */
    val joinSheet: JoinSheet? = null,
    /** What to say about this app's version: an update card on the map, or the block (Later already applied). */
    val update: Verdict = Verdict.Ok,
    /** The story of the land tapped on the map, null when none is open. */
    val landStory: LandStoryUi? = null,
    /** My land lost in the last [LOST_WINDOW_MS], as GeoJSON for its dashed outline. */
    val lostJson: String = EMPTY_COLLECTION,
    /** Their bounds (west, south, east, north), for "X took land from you"; null without. */
    val lostBounds: List<Double>? = null,
    /** The map in history, null when it shows now. */
    val history: HistoryUi? = null,
    /** There is history to look at (the log has a claim). */
    val historyAvailable: Boolean = false,
) {
    /** The runs and the land are loaded, so the home camera can decide where to look. */
    val homeReady: Boolean get() = homeLoaded && territory.version > 0

    /**
     * Recording shows the Run screen; else First start until registered; else a pending summary; else "Update
     * required" while the server no longer serves this app; else the open Import screen; else a run's detail; else "My
     * runs"; else the settings; else the open leaderboard; else history; else the Map. Each closes back to the next
     * one open, so Back from "My runs" opened in the settings returns there, and Back from a run's detail to "My runs"
     * (or to history, when it was opened from a land story there). A run being recorded comes before the block, and so
     * does its summary: it is saved on the phone and uploads after the update.
     */
    val screen: Screen
        get() =
            when {
                recording is RecordingState.Recording -> Screen.Run
                identity == null -> Screen.FirstStart
                summary != null -> Screen.Summary(summary)
                update is Verdict.UpdateRequired -> Screen.UpdateRequired
                importOpen -> Screen.Import
                runDetail != null -> Screen.RunDetail(runDetail)
                myRunsOpen -> Screen.MyRuns
                settingsOpen -> Screen.Settings
                leaderboardOpen -> Screen.Leaderboard
                history != null -> Screen.History
                else -> Screen.Map
            }

    /** The union of the loops closed so far in the recording run. */
    val liveLoops: MultiPolygon get() = (recording as? RecordingState.Recording)?.loopUnion ?: Geo.EMPTY
}

/** A saved run as stopped, with the phone's preview of its claim (null without a loop). */
private class SummaryDraft(
    val run: RecordedRun,
    /** Null: unknown (the detection failed); the server's count follows on upload. */
    val loops: Int?,
    val preview: ClaimEffect?,
    val kind: SummaryKind,
)

/** A Health Connect session as listed: [imported] when its run is saved already, [deleted] when the player deleted it. */
@Immutable
data class HealthSessionUi(
    val session: HealthSession,
    val imported: Boolean,
    val deleted: Boolean = false,
)

/** The Health Connect card of the Import screen. */
sealed interface HealthUi {
    data object Checking : HealthUi

    data object Unavailable : HealthUi

    data object NeedsInstall : HealthUi

    data object NeedsPermission : HealthUi

    data class Sessions(
        val sessions: List<HealthSessionUi>,
    ) : HealthUi

    data object Failed : HealthUi
}

/** The Import screen: progress, the last error, and the Health Connect card. */
@Immutable
data class ImportUi(
    val working: Boolean = false,
    val error: ImportError? = null,
    val health: HealthUi = HealthUi.Checking,
    /** With [ImportError.NoRoute]: the label of the app that wrote the session, null when unknown. */
    val noRouteApp: String? = null,
    /** The question before the run is saved (a ride? a run I have?): Import or Cancel. */
    val confirm: ImportWarning? = null,
)

private const val MESSAGE_MS = 3_000L

/** Land lost within this window shows as a dashed outline. */
const val LOST_WINDOW_MS = 7 * 24 * 60 * 60_000L

/** A tapped point on the map. */
private data class LngLat(
    val lon: Double,
    val lat: Double,
)

/** History frames come at most this often (about 15 a second). */
private const val FRAME_GAP_MS = 66L

/** Land taken is news worth a longer look. */
private const val LAND_MESSAGE_MS = 6_000L

class MainViewModel(
    private val recorder: RunRecorder,
    private val runStore: RunStore,
    private val claimLog: ClaimLog,
    private val syncStore: SyncStore,
    private val identityStore: IdentityStore,
    private val sync: SyncEngine,
    private val apiFor: (String, String?) -> GebitesApi,
    private val clock: () -> Long,
    private val importer: RunImporter,
    private val health: HealthConnectSource,
    /** This app's version; null never shows an update. */
    private val appVersion: AppVersion?,
    private val updateNotice: UpdateNotice,
    private val allowHttp: Boolean = BuildConfig.DEBUG,
    /** Whether the claim log, the sync file and the runs are loaded from disk (false at first after a cold start). */
    private val loaded: Flow<Boolean> = flowOf(true),
) : ViewModel() {
    /** The last land, score, runs and "My runs" made well: what shows when making them fails (see [LastGood]). */
    private val lastTerritory = LastGood<TerritoryRender>()
    private val lastScore = LastGood<ScoreUi>()
    private val lastHomeRuns = LastGood<HomeRuns>()
    private val lastMyRuns = LastGood<List<MyRunUi>>()
    private val message = MutableStateFlow<UiMessage?>(null)
    private val permissionProblem = MutableStateFlow<PermissionProblem?>(null)
    private val summaryDraft = MutableStateFlow<SummaryDraft?>(null)
    private val leaderboardOpen = MutableStateFlow(false)
    private val settingsOpen = MutableStateFlow(false)
    private val myRunsOpen = MutableStateFlow(false)
    private val deleteConfirm = MutableStateFlow<String?>(null)

    /** The run whose detail is open. */
    private val runDetailId = MutableStateFlow<String?>(null)

    /** The run whose detail was opened by importing it again: the detail says "Already imported". */
    private val alreadyImportedId = MutableStateFlow<String?>(null)

    /** The land tapped on the map whose story is open; kept while a run detail opened from it shows. */
    private val landTap = MutableStateFlow<LngLat?>(null)

    /** Runs being deleted: a second delete is ignored until the call ends. */
    private val deleting = InFlight()
    private val importOpen = MutableStateFlow(false)
    private val disputeConfirm = MutableStateFlow<Long?>(null)
    private val joinPromptId = MutableStateFlow<String?>(null)
    private val joinSheet = MutableStateFlow<JoinSheet?>(null)

    /** Join requests being accepted or declined: their card and prompt are hidden, a second answer is ignored. */
    private val answering = InFlight()
    private var candidatesJob: Job? = null

    /** The "shared" notification the dispute waiting for confirmation came from. */
    private var disputeNotice: Long? = null
    private val mutableImport = MutableStateFlow(ImportUi())
    private val consentRequests = Channel<String>(Channel.BUFFERED)
    private val joinedEvents = Channel<Unit>(Channel.CONFLATED)

    /** One event per successful Join (kept until the activity, maybe a recreated one, collects it). */
    val joined: Flow<Unit> = joinedEvents.receiveAsFlow()
    private var healthJob: Job? = null

    /** The session waiting for Health Connect's route consent. Main thread only. */
    private var consentSession: HealthSession? = null

    /** An import built but not saved, with the questions still to ask ([ImportUi.confirm] shows the first). */
    private var importDraft: Pair<RecordedRun, List<ImportWarning>>? = null

    /** The Import screen's state. */
    val importUi: StateFlow<ImportUi> = mutableImport

    /** Session ids whose route needs Health Connect's consent dialog; the activity launches it. */
    val routeConsentRequests: Flow<String> = consentRequests.receiveAsFlow()
    private val mutableFirstStart = MutableStateFlow(FirstStartState())
    private var messageJob: Job? = null
    private var checkJob: Job? = null
    private var stopping = false

    /**
     * Start, Pause, Resume and Stop, one after the other in the order tapped (each writes the run log, so off the main
     * thread): a quick Pause then Resume can never arrive at the recorder the other way round.
     */
    private val recorderOps = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    /**
     * The registration id sent with Join, kept while server, name and colour stay the same: a retry after a lost
     * response then gets the same player back instead of burning the name. Main thread only.
     */
    private var registration: Pair<Triple<String, String, Int>, String>? = null

    /** First start's progress and the checked server's players. */
    val firstStart: StateFlow<FirstStartState> = mutableFirstStart

    private val owners: StateFlow<Owners> =
        combine(syncStore.state.map { it.players }.distinctUntilChanged(), identityStore.identity) { players, me ->
            Owners(players, me?.let { PlayerDto(it.playerId, it.name, it.colorIndex) })
        }.stateIn(viewModelScope, SharingStarted.Eagerly, Owners.EMPTY)

    private val renderVersion = AtomicLong()

    /** The land for the map; the empty render (version below 1) until the claim log is loaded. */
    private val territory =
        combine(claimLog.state, owners, loaded) { state, owners, ready ->
            if (ready) {
                lastTerritory.of("Territory", { TerritoryRender.EMPTY }) {
                    TerritoryRender.of(state.territory, owners, renderVersion.incrementAndGet())
                }
            } else {
                TerritoryRender.EMPTY
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, TerritoryRender.EMPTY)

    /** History's time and Play; Play runs only while history is on screen. */
    private val history =
        HistoryController(
            viewModelScope,
            clock,
            history = { claimLog.state.value.history },
            canPlay = { ui.value.screen == Screen.History },
        )

    /** History is open and has claims to show. */
    private val historyShown: StateFlow<Boolean> =
        combine(history.open, claimLog.state) { open, state -> open && state.history.size > 0 }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * The land at the history time, null out of history. Made off the main thread and only when the claim count at
     * that time changes (quiet days cost nothing); nothing is made while history is closed (see [historyFrames]).
     */
    private val historyFrame: StateFlow<HistoryFrame?> =
        historyFrames(
            historyShown,
            combine(claimLog.state, history.at, owners) { state, at, owners ->
                FrameKey(state.history, state.history.indexAt(at), owners)
            },
            version = renderVersion::incrementAndGet,
            gapMs = FRAME_GAP_MS,
        ).flowOn(Dispatchers.Default)
            .conflate()
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The standings strip at the history time, every player with a row as on the live map (empty out of history). */
    private val historyStandings: Flow<List<StandingUi>> =
        combine(historyShown, history.at, claimLog.state, owners) { open, at, state, owners ->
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
    private val historyRange: Flow<HistoryRange?> =
        combine(claimLog.state.map { it.history }.distinctUntilChanged(), minuteTicks(clock)) { history, now ->
            historyStartOf(history)?.let {
                val end = historyEndOf(history, now)
                HistoryRange(it, end, historyMarks(it, end))
            }
        }

    private val historyUi: Flow<HistoryUi?> =
        combine(
            historyShown,
            combine(history.at, history.playing, ::Pair),
            historyRange,
            historyFrame,
            historyStandings,
        ) { open, (at, play), range, frame, strip ->
            if (!open || range == null) {
                null
            } else {
                HistoryUi(at, range.startMs, maxOf(range.nowMs, at), range.marks, play, frame?.render, strip)
            }
        }

    /** The claim geometry of each saved run, computed once per run id (a run file never changes). */
    private val claimCache = ConcurrentHashMap<String, MultiPolygon>()

    private val pendingRuns =
        combine(runStore.runs, syncStore.state) { runs, data -> data.pending(runs) }.distinctUntilChanged()

    /** The runs not uploaded yet, each with the land it would claim (a preview). */
    private val pendingClaims =
        pendingRuns
            .map { runs ->
                runs.map { run ->
                    // One run whose geometry fails previews nothing (cached, so it is not tried again)
                    run to
                        claimCache.getOrPut(run.id) {
                            guarded("Claim preview of run ${run.id}", Geo.EMPTY) {
                                LoopDetector.claimGeometry(LoopDetector.detect(run.points, run.segmentStarts))
                            }
                        }
                }
            }.flowOn(Dispatchers.Default)

    private val pendingLand = pendingClaims.map { claims -> claims.map { it.second } }

    private val summary =
        combine(summaryDraft, syncStore.state, owners, claimLog.state) { draft, data, owners, claims ->
            // Deleted on another phone and forgotten by a sync: dismissed, as after a delete here
            if (draft != null && data.results[draft.run.id]?.deleted == true) {
                summaryDraft.compareAndSet(draft, null)
                return@combine null
            }
            draft?.let { guarded("Summary", null) { it.toSummary(data, owners, claims, clock()) } }
        }.flowOn(Dispatchers.Default)

    private val joinRequests =
        combine(syncStore.state, claimLog.state, owners, minuteTicks(clock)) { data, claims, owners, now ->
            val me = owners.meId ?: return@combine emptyList()
            JoinNotices.incoming(data.joinRequests, me, now).map { r ->
                JoinRequestUi(
                    r.id,
                    owners.resolve(r.fromPlayerId),
                    claims.claimsBySeq[r.toClaimSeq]?.acceptedAtMs ?: r.createdAtMs,
                    guarded("Join request overlap", 0.0) { JoinNotices.overlapM2(claims, r) },
                )
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    private val joinPart =
        combine(joinRequests, joinPromptId, joinSheet, answering.ids) { all, promptId, sheet, busy ->
            val requests = all.filter { it.id !in busy }
            JoinPart(requests, requests.firstOrNull { it.id == promptId }, sheet)
        }

    /** Loop counts of saved runs not uploaded, computed once per run id (a run file never changes). */
    private val loopCache = ConcurrentHashMap<String, Int>()

    /** The geometry of synced claims shown in a run detail, parsed once per claim seq. */
    private val landCache = ConcurrentHashMap<Long, MultiPolygon>()

    /**
     * The parts of the open run detail that do not change with the time: its run, loops, land and the part still mine.
     * Null when none is open or its run file is gone (it was deleted); then the detail is forgotten too.
     */
    private val runDetailBase: Flow<DetailBase?> =
        combine(runDetailId, runStore.runs, syncStore.state, claimLog.state, owners) { id, runs, data, claims, owners ->
            id ?: return@combine null
            val run = runs.firstOrNull { it.id == id }
            if (run == null) {
                runDetailId.compareAndSet(id, null)
                return@combine null
            }
            guarded("Run detail of ${run.id}", null) {
                val loops = data.results[run.id]?.loops ?: loopCache.getOrPut(run.id) { localClaim(run).first }
                val land =
                    runLand(
                        run,
                        data,
                        claims,
                        synced = { claim -> landCache.getOrPut(claim.seq) { GeoCodec.fromCoords(claim.coordinates) } },
                    ) { localClaim(run).second }
                DetailBase(run, data, claims, owners, loops, land, heldNowM2(run, data, claims, owners, land))
            }
        }.flowOn(Dispatchers.Default)

    /** The open run detail, as it stands: null when none is open or its run file is gone (it was deleted). */
    private val runDetail: Flow<RunDetailUi?> =
        combine(runDetailBase, minuteTicks(clock), deleting.ids, alreadyImportedId) { base, now, busy, again ->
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
                    ).copy(alreadyImported = again == it.run.id)
                }
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * The story of the land tapped, as it stands: null when none is tapped or nobody holds it now. Then the tap is
     * forgotten too, so the card never shows up later on its own.
     */
    private val landStory: Flow<LandStoryUi?> =
        combine(
            landTap,
            claimLog.state,
            owners,
            runStore.runs,
            combine(pendingClaims, historyFrame, historyShown, ::Triple),
        ) { tap, claims, owners, runs, (pending, shownFrame, open) ->
            tap ?: return@combine null
            // A frame is used only while history shows; its claims may briefly be older than [claims] after a sync
            // (the next frame follows within a frame gap), which only shows in names and areas looked up by seq
            val frame = shownFrame?.takeIf { open }
            val story =
                guarded("Land story", null) {
                    if (frame != null) {
                        // In history: the story up to the time shown, on the land shown
                        val holdings = frame.history.pointHistory(tap.lon, tap.lat, frame.index)
                        buildLandStory(holdings, claims, runs, owners, frame.render.territory, tap.lon, tap.lat)
                    } else {
                        val holdings = claims.history.pointHistory(tap.lon, tap.lat)
                        buildLandStory(holdings, claims, runs, owners, claims.territory, tap.lon, tap.lat, pending)
                    }
                }
            if (story == null) landTap.compareAndSet(tap, null)
            story
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * My land lost lately (land my runs not uploaded yet cover again is not lost), recomputed on each change of the
     * log, my colour or those runs, and every hour.
     */
    private val lostLand: Flow<LostLand> =
        combine(claimLog.state, owners, pendingLand, hourTicks(clock)) { claims, owners, pending, now ->
            val me = owners.meId ?: return@combine LostLand()
            guarded("Land lost", LostLand()) {
                val lost = claims.history.lostLand(me, now - LOST_WINDOW_MS, claims.territory, pending)
                if (lost.isEmpty) {
                    LostLand()
                } else {
                    val env = lost.envelopeInternal
                    LostLand(
                        outlineFeatures(lost, owners.resolve(me).color).toJson(),
                        listOf(env.minX, env.minY, env.maxX, env.maxY),
                    )
                }
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** The loops of [run] and the land they claim, from the caches when known (the claim then without its loops). */
    private fun localClaim(run: RecordedRun): Pair<Int, MultiPolygon> {
        val cachedLoops = loopCache[run.id]
        val cachedLand = claimCache[run.id]
        if (cachedLoops != null && cachedLand != null) return cachedLoops to cachedLand
        val loops = LoopDetector.detect(run.points, run.segmentStarts)
        val land = claimCache.getOrPut(run.id) { LoopDetector.claimGeometry(loops) }
        loopCache[run.id] = loops.size
        return loops.size to land
    }

    /** The runs the home map draws, the one its camera frames, and whether they are loaded. */
    private val homeRuns: Flow<HomeRuns> =
        combine(runStore.runs, syncStore.state, claimLog.state, loaded) { runs, data, claims, ready ->
            lastHomeRuns.of("Home runs", { HomeRuns(emptyList(), null, ready) }) {
                HomeRuns(mapRuns(runs, data, claims), cameraRun(runs, data, claims), ready)
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** The version verdict against the server's last answer, an update put off with Later hidden. */
    private val update =
        combine(syncStore.state.map { it.serverVersion }.distinctUntilChanged(), updateNotice.dismissed) { dto, later ->
            appVersion?.let { visibleVerdict(versionVerdict(it, dto), later) } ?: Verdict.Ok
        }.distinctUntilChanged()

    val ui: StateFlow<UiState> =
        combine(
            combine(recorder.state, runStore.runs, message, permissionProblem, homeRuns) { rec, runs, msg, perm, home ->
                UiState(
                    rec,
                    runs,
                    msg,
                    perm,
                    mapRuns = home.mapRuns,
                    cameraRun = home.cameraRun,
                    homeLoaded = home.loaded,
                )
            },
            combine(
                summary,
                territory,
                combine(leaderboardOpen, settingsOpen, myRunsOpen, ::Triple),
                importOpen,
                identityStore.identity,
                ::SummaryPart,
            ),
            combine(
                sync.status,
                pendingRuns,
                pendingLand,
                syncStore.state.map { it.players }.distinctUntilChanged(),
                combine(disputeConfirm, claimLog.state, owners) { seq, claims, who ->
                    seq?.let { DisputeConfirmUi(it, overlapKeeper(claims, it)?.let(who::resolve)) }
                },
                ::SyncPart,
            ),
            joinPart,
            combine(
                update,
                runDetail,
                landStory,
                lostLand,
                combine(historyUi, claimLog.state.map { it.history.size > 0 }.distinctUntilChanged(), ::Pair),
                ::DetailPart,
            ),
        ) { state, part, syncPart, joins, detail ->
            state.copy(
                summary = part.summary,
                territory = part.territory,
                leaderboardOpen = part.opens.first,
                settingsOpen = part.opens.second,
                myRunsOpen = part.opens.third,
                importOpen = part.importOpen,
                identity = part.identity,
                syncStatus = syncPart.status,
                pendingCount = syncPart.pending.size,
                pendingLand = syncPart.land,
                players = syncPart.players,
                disputeConfirm = syncPart.disputeConfirm,
                joinRequests = joins.requests,
                joinPrompt = joins.prompt,
                joinSheet = joins.sheet,
                update = detail.update,
                runDetail = detail.runDetail,
                landStory = detail.landStory,
                lostJson = detail.lostLand.json,
                lostBounds = detail.lostLand.bounds,
                history = detail.history.first,
                historyAvailable = detail.history.second,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            UiState(recorder.state.value, runStore.runs.value, identity = identityStore.identity.value),
        )

    init {
        // A loop closed while recording: said on the Run screen (the service gives the haptic); gone with the run,
        // so it does not show on the summary
        viewModelScope.launch {
            var before: RecordingState? = null
            recorder.state.collect { now ->
                loopClosed(before, now)?.let { show(it, LAND_MESSAGE_MS) }
                if (now !is RecordingState.Recording) clearMessage { it is UiMessage.LoopClosed }
                before = now
            }
        }
        // The recorder calls, in order
        viewModelScope.launch { recorderOps.runInOrder() }
        // An emptied log (another server, a reset) leaves no history to show
        viewModelScope.launch { claimLog.state.collect { history.logChanged(it.history) } }
        // Land taken while the app is open: a notice on the map instead of a notification
        viewModelScope.launch {
            sync.takenWhileOpen.collect { totals -> landTakenMessage(totals)?.let { show(it, LAND_MESSAGE_MS) } }
        }
    }

    private fun landTakenMessage(totals: Map<String, Double>): UiMessage.LandTaken? {
        val top = totals.maxByOrNull { it.value } ?: return null
        // A taker key is a player id, or the ids of a joint run's owners
        val names =
            OwnerSet
                .parse(top.key)
                .ids
                .map { owners.value.resolve(it).name }
        val known = if (names.any { it == null || it == UNKNOWN_NAME }) emptyList() else names.filterNotNull()
        return UiMessage.LandTaken(known, totals.values.sum(), totals.size)
    }

    /**
     * "We didn't run together" for the link of claim [seq] (summary, or the notification of claim [noticeSeq]): asks
     * to confirm first. When the log already shows the window closed (a summary left open for long), says so instead.
     */
    fun requestDispute(
        seq: Long,
        noticeSeq: Long? = null,
    ) {
        val state = claimLog.state.value
        if (state.linkedAt[seq] != null && !SharedNotices.isDisputable(state, seq, clock())) {
            show(UiMessage.DisputeClosed, LAND_MESSAGE_MS)
            return
        }
        disputeNotice = noticeSeq
        disputeConfirm.value = seq
    }

    fun cancelDispute() {
        disputeConfirm.value = null
        disputeNotice = null
    }

    /** Confirmed: voids the link on the server; a notice says how it went. */
    fun confirmDispute() {
        val seq = disputeConfirm.value ?: return
        val notice = disputeNotice
        disputeConfirm.value = null
        disputeNotice = null
        viewModelScope.launch {
            val message =
                when (sync.dispute(seq, notice)) {
                    DisputeOutcome.Ok -> UiMessage.Disputed
                    DisputeOutcome.Closed -> UiMessage.DisputeClosed
                    DisputeOutcome.NotAllowed, DisputeOutcome.Failed -> UiMessage.DisputeFailed
                }
            show(message, LAND_MESSAGE_MS)
        }
    }

    /**
     * A join request notification was tapped (or its Accept or Decline): asks in the app. A request no longer open
     * says so instead and its notification goes.
     */
    fun promptJoin(id: String) {
        val me = identityStore.identity.value?.playerId ?: return
        val open = JoinNotices.incoming(syncStore.state.value.joinRequests, me, clock()).any { it.id == id }
        if (open) {
            joinPromptId.value = id
        } else {
            sync.forgetJoinRequest(id)
            show(UiMessage.JoinClosed, LAND_MESSAGE_MS)
        }
    }

    fun dismissJoinPrompt() {
        joinPromptId.value = null
    }

    /** Accepts join request [id] (map card or prompt): the runs count as run together. */
    fun acceptJoin(id: String) = answerJoin(id, accept = true)

    fun declineJoin(id: String) = answerJoin(id, accept = false)

    private fun answerJoin(
        id: String,
        accept: Boolean,
    ) {
        if (joinPromptId.value == id) joinPromptId.value = null
        if (!answering.begin(id)) return
        viewModelScope.launch {
            val outcome =
                try {
                    if (accept) sync.acceptJoin(id) else sync.declineJoin(id)
                } finally {
                    answering.end(id)
                }
            val message =
                when (outcome) {
                    JoinOutcome.Ok -> if (accept) UiMessage.JoinAccepted else UiMessage.JoinDeclined
                    JoinOutcome.Closed -> UiMessage.JoinClosed
                    JoinOutcome.NotAllowed, JoinOutcome.Failed -> UiMessage.JoinFailed
                }
            show(message, LAND_MESSAGE_MS)
        }
    }

    /**
     * "Ran with someone?" for my claim [mySeq]: looks for runs of others it may have been run with, but not of those I
     * said "we didn't run together" to about it (they still can ask).
     */
    fun openJoinCandidates(mySeq: Long) {
        joinSheet.value = JoinSheet(mySeq, null)
        candidatesJob?.cancel()
        candidatesJob =
            viewModelScope.launch {
                val state = claimLog.state.value
                val owners = owners.value
                val list =
                    withContext(Dispatchers.Default) {
                        val disputed = owners.meId?.let { disputedPartners(state, mySeq, it) }.orEmpty()
                        JoinCandidates
                            .of(state.claims, state::rootOf, mySeq, clock(), state.retracted)
                            .filter { it.playerId !in disputed }
                            .map { JoinCandidateUi(it.seq, owners.resolve(it.playerId), it.acceptedAtMs, it.overlapM2) }
                    }
                joinSheet.update { if (it?.mySeq == mySeq) it.copy(candidates = list) else it }
            }
    }

    fun closeJoinCandidates() {
        candidatesJob?.cancel()
        joinSheet.value = null
    }

    /** Asks the owner of claim [toSeq] whether we ran together. */
    fun proposeJoin(toSeq: Long) {
        val sheet = joinSheet.value ?: return
        closeJoinCandidates()
        viewModelScope.launch {
            val message =
                when (sync.proposeJoin(sheet.mySeq, toSeq)) {
                    JoinOutcome.Ok -> UiMessage.JoinSent
                    JoinOutcome.Closed -> UiMessage.JoinNotPossible
                    JoinOutcome.NotAllowed, JoinOutcome.Failed -> UiMessage.JoinFailed
                }
            show(message, LAND_MESSAGE_MS)
        }
    }

    /** The live score, recomputed on each new claim, player change and minute; apart from [ui] for the tick. */
    val score: StateFlow<ScoreUi> =
        combine(claimLog.state, owners, minuteTicks(clock)) { state, owners, now ->
            lastScore.of("Score", { buildScoreUi(emptyList(), now, owners.meId, owners::resolve) }) {
                buildScoreUi(state.timeline, now, owners.meId, owners::resolve, owners.ids)
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                buildScoreUi(emptyList(), clock(), null, Owners.EMPTY::resolve),
            )

    /** First start fields: the last server, name and colour, else the build's server address. */
    val prefill =
        identityStore.prefill().let { it.copy(serverUrl = it.serverUrl ?: BuildConfig.SERVER_URL.ifEmpty { null }) }

    private val mutableBackgroundNotice = MutableStateFlow<BackgroundNoticeUi?>(null)

    /** The battery and background notice on screen (kept across a configuration change), null when none. */
    val backgroundNotice: StateFlow<BackgroundNoticeUi?> = mutableBackgroundNotice.asStateFlow()

    /** Shows the notice with [status]; [beforeRun]: the run starts once it is passed. */
    fun showBackgroundNotice(
        status: BackgroundStatus,
        beforeRun: Boolean,
    ) {
        mutableBackgroundNotice.value = BackgroundNoticeUi(status, beforeRun)
    }

    /** The settings may have changed meanwhile (back from them): the notice shows [status]. */
    fun refreshBackgroundNotice(status: BackgroundStatus) {
        mutableBackgroundNotice.update { it?.copy(status = status) }
    }

    fun closeBackgroundNotice() {
        mutableBackgroundNotice.value = null
    }

    /** Queues [op] behind the recorder calls tapped before it. */
    private fun onRecorder(op: suspend () -> Unit) {
        recorderOps.trySend(op)
    }

    /** Starts a run; once it records, [onStarted] (on the main thread) starts the location service. */
    fun startRun(onStarted: () -> Unit) {
        permissionProblem.value = null
        closeHistory()
        closeLand()
        onRecorder {
            val started = withContext(Dispatchers.IO) { recorder.start() }
            if (started) {
                onStarted()
            } else if (recorder.state.value == RecordingState.Idle) {
                show(UiMessage.StartFailed)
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
                    show(UiMessage.TooShort)
                }

                StopResult.Failed -> {
                    show(UiMessage.SaveFailed)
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
        claimCache[run.id] = claim
        val preview = withContext(Dispatchers.Default) { previewOf(run.id, claim) }
        closeLand()
        summaryDraft.value = SummaryDraft(run, loops, preview, kind)
        sync.requestSync()
    }

    /**
     * [showSummary] for a run that comes without its loops (imports): they are detected here. Geometry that fails
     * leaves them unknown: the summary says the upload works them out.
     */
    private suspend fun showImported(
        run: RecordedRun,
        kind: SummaryKind,
    ) {
        val (loops, claim) =
            withContext(Dispatchers.Default) {
                guarded<Pair<Int?, MultiPolygon>>("Loops of run ${run.id}", null to Geo.EMPTY) {
                    val loops = LoopDetector.detect(run.points, run.segmentStarts)
                    loops.size to (claimCache[run.id] ?: LoopDetector.claimGeometry(loops))
                }
            }
        showSummary(run, loops, claim, kind)
    }

    /** What the run's claim would do on top of the land as this phone knows it: the summary until the sync. */
    private fun previewOf(
        runId: String,
        claim: MultiPolygon,
    ): ClaimEffect? {
        val me = identityStore.identity.value?.playerId ?: return null
        if (claim.isEmpty) return null
        return try {
            val state = claimLog.state.value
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

    fun openLeaderboard() {
        leaderboardOpen.value = true
        closeLand()
    }

    fun closeLeaderboard() {
        leaderboardOpen.value = false
    }

    /** The settings, opened from the leaderboard; Back returns there. */
    fun openSettings() {
        settingsOpen.value = true
    }

    fun closeSettings() {
        settingsOpen.value = false
    }

    /** "My runs": the saved runs, newest first, with their status and Delete. */
    val myRuns: StateFlow<MyRunsUi> =
        combine(
            runStore.runs,
            syncStore.state,
            claimLog.state,
            minuteTicks(clock),
            combine(deleteConfirm, deleting.ids, owners, ::Triple),
        ) { runs, data, claims, now, (confirm, busy, who) ->
            MyRunsUi(
                lastMyRuns.of("My runs", { emptyList() }) { buildMyRuns(runs, data, claims, now, busy, who) },
                confirm,
            )
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MyRunsUi())

    fun openMyRuns() {
        myRunsOpen.value = true
        closeLand()
    }

    fun closeMyRuns() {
        myRunsOpen.value = false
        deleteConfirm.value = null
        runDetailId.value = null
    }

    /**
     * A tap on the map at ([lon], [lat]): on the Map screen it opens the story of the land there; when nobody holds
     * it the story resolves to none and closes. Elsewhere it is ignored (taps can reach the map under other screens).
     */
    fun tapLand(
        lon: Double,
        lat: Double,
    ) {
        val screen = ui.value.screen
        if (screen != Screen.Map && screen != Screen.History) return
        landTap.value = LngLat(lon, lat)
    }

    /** History from the map: it starts at now; nothing without a claim. */
    fun openHistory() {
        if (claimLog.state.value.history.size == 0) return
        closeLand()
        history.open()
    }

    /** "Back to now" and Back: Play stops, the land story closes, and the map shows now again. */
    fun closeHistory() {
        val wasOpen = history.open.value
        history.close()
        if (wasOpen) closeLand()
    }

    /** The slider moved to [ms]: history shows that minute (within its span); Play stops. */
    fun scrubTo(ms: Long) = history.scrubTo(ms)

    /** The slider let go at [ms]: to the nearest claim within [toleranceMs] (one is easy to hit), else at [ms]. */
    fun scrubEnd(
        ms: Long,
        toleranceMs: Long,
    ) = history.scrubEnd(ms, toleranceMs)

    /** Play (one day per second, from the start when at the end) or Pause; Play stops at the end. */
    fun togglePlay() = history.togglePlay()

    /** The app went to the background: Play pauses. */
    fun onBackground() = history.stop()

    /** Closes the land story; also on the way to any screen but a run detail opened from it. */
    fun closeLand() {
        landTap.value = null
    }

    /**
     * A run's detail, from "My runs" or a land story: Back returns there. From an import of a run imported already it
     * says so ([alreadyImported]).
     */
    fun openRunDetail(
        runId: String,
        alreadyImported: Boolean = false,
    ) {
        history.stop()
        alreadyImportedId.value = runId.takeIf { alreadyImported }
        runDetailId.value = runId
    }

    fun closeRunDetail() {
        runDetailId.value = null
        alreadyImportedId.value = null
        deleteConfirm.value = null
        closeJoinCandidates()
    }

    /** Delete on a run of "My runs": asks to confirm first. */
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
        viewModelScope.launch {
            val outcome =
                try {
                    sync.deleteRun(runId)
                } finally {
                    deleting.end(runId)
                }
            if (outcome == DeleteOutcome.Ok && summaryDraft.value?.run?.id == runId) dismissSummary()
            if (outcome == DeleteOutcome.Ok && runDetailId.value == runId) closeRunDetail()
            val message =
                when (outcome) {
                    DeleteOutcome.Ok -> UiMessage.RunDeleted
                    DeleteOutcome.Closed -> UiMessage.DeleteClosed
                    DeleteOutcome.Offline -> UiMessage.DeleteOffline
                    DeleteOutcome.Failed -> UiMessage.DeleteFailed
                }
            show(message, LAND_MESSAGE_MS)
        }
    }

    /** Opens the Import screen and looks at Health Connect. */
    fun openImport() {
        importOpen.value = true
        closeLand()
        mutableImport.update { it.copy(error = null, noRouteApp = null) }
        refreshHealth()
    }

    /** Back in the app (for example from installing Health Connect): its state may have changed. */
    fun onResume() {
        if (importOpen.value) refreshHealth()
    }

    fun closeImport() {
        importOpen.value = false
        healthJob?.cancel()
        // A question left open: that import is cancelled
        if (importDraft != null) cancelImport()
    }

    /** Imports the GPX file [open] gives (read on IO, at most [RunImporter.MAX_GPX_BYTES]). */
    fun importGpx(open: () -> InputStream?) {
        val me = identityStore.identity.value?.playerId ?: return
        if (mutableImport.value.working) return
        mutableImport.update { it.copy(working = true, error = null, noRouteApp = null) }
        viewModelScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    try {
                        val bytes = open()?.use { RunImporter.readCapped(it) ?: TOO_LARGE }
                        when {
                            bytes == null -> ImportResult.Failed(ImportError.ReadFailed)
                            bytes === TOO_LARGE -> ImportResult.Failed(ImportError.TooLarge)
                            else -> importer.prepareGpx(bytes, me)
                        }
                    } catch (_: IOException) {
                        ImportResult.Failed(ImportError.ReadFailed)
                    } catch (_: RuntimeException) {
                        // A provider's SecurityException, or any parser bug: an error, never a crash
                        ImportResult.Failed(ImportError.ReadFailed)
                    }
                }
            finishImport(result)
        }
    }

    /** Reads Health Connect's state and, with access, the sessions of the last 24 hours. */
    fun refreshHealth() {
        healthJob?.cancel()
        healthJob =
            viewModelScope.launch {
                val me = identityStore.identity.value?.playerId
                val state =
                    withContext(Dispatchers.IO) {
                        try {
                            when (health.status()) {
                                HealthStatus.Unavailable -> {
                                    HealthUi.Unavailable
                                }

                                HealthStatus.NeedsInstall -> {
                                    HealthUi.NeedsInstall
                                }

                                HealthStatus.Available -> {
                                    if (!health.hasPermission()) {
                                        HealthUi.NeedsPermission
                                    } else {
                                        val sessions = health.recentSessions(clock())
                                        HealthUi.Sessions(
                                            sessions.map { s ->
                                                val imported =
                                                    me != null && importer.importedHealthRun(s.id, me) != null
                                                val deleted = me != null && importer.isDeletedHealth(s.id, me)
                                                HealthSessionUi(s, imported && !deleted, deleted)
                                            },
                                        )
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Health Connect throws RemoteException, SecurityException, IllegalStateException and more
                            HealthUi.Failed
                        }
                    }
                mutableImport.update { it.copy(health = state) }
            }
    }

    /** A tapped session: its run detail when imported already, else its route is read (asking consent if needed). */
    fun importHealthSession(session: HealthSession) {
        val me = identityStore.identity.value?.playerId ?: return
        if (mutableImport.value.working) return
        mutableImport.update { it.copy(working = true, error = null, noRouteApp = null) }
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { importer.isDeletedHealth(session.id, me) }
            if (deleted) return@launch finishImport(ImportResult.Failed(ImportError.Deleted))
            val already = withContext(Dispatchers.IO) { importer.importedHealthRun(session.id, me) }
            if (already != null) return@launch finishImport(ImportResult.AlreadyImported(already))
            val route =
                withContext(Dispatchers.IO) {
                    try {
                        health.route(session.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            when (route) {
                is RouteRead.Points -> {
                    importRoute(session, route.points, me)
                }

                RouteRead.NeedsConsent -> {
                    consentSession = session
                    consentRequests.send(session.id)
                }

                // Garmin Connect, for one, writes sessions without their route: the text says what to do instead
                RouteRead.NoRoute -> {
                    finishImport(ImportResult.Failed(ImportError.NoRoute), session)
                }

                null -> {
                    finishImport(ImportResult.Failed(ImportError.HealthFailed))
                }
            }
        }
    }

    /** Health Connect's consent dialog answered: the route's points, or null when it was not allowed. */
    fun onRouteConsent(points: List<RoutePoint>?) {
        val session = consentSession ?: return
        consentSession = null
        val me = identityStore.identity.value?.playerId ?: return
        if (points == null) {
            mutableImport.update { it.copy(working = false, error = ImportError.RouteDenied) }
            return
        }
        viewModelScope.launch { importRoute(session, points, me) }
    }

    private suspend fun importRoute(
        session: HealthSession,
        points: List<RoutePoint>,
        me: String,
    ) {
        val result =
            withContext(Dispatchers.IO) {
                try {
                    importer.prepareHealth(session.id, points, me)
                } catch (_: RuntimeException) {
                    ImportResult.Failed(ImportError.HealthFailed)
                }
            }
        finishImport(result, session)
    }

    /** Import on the question shown: the next question, or the run is saved. */
    fun confirmImport() {
        val (run, warnings) = importDraft ?: return
        val rest = warnings.drop(1)
        if (rest.isNotEmpty()) {
            importDraft = run to rest
            mutableImport.update { it.copy(confirm = rest.first()) }
            return
        }
        importDraft = null
        mutableImport.update { it.copy(confirm = null) }
        viewModelScope.launch { saveImport(run) }
    }

    /** Cancel on the question shown: the run is not saved. */
    fun cancelImport() {
        importDraft = null
        mutableImport.update { it.copy(working = false, confirm = null) }
    }

    private suspend fun saveImport(run: RecordedRun) {
        val saved =
            withContext(Dispatchers.IO) {
                try {
                    importer.save(run)
                } catch (_: RuntimeException) {
                    ImportResult.Failed(ImportError.SaveFailed)
                }
            }
        finishImport(saved)
    }

    /** [result] of importing (from [session] when it came from Health Connect). */
    private suspend fun finishImport(
        result: ImportResult,
        session: HealthSession? = null,
    ) {
        when (result) {
            // Built: asks first when it looks like a ride or like a run on this phone, else saves
            is ImportResult.Ready -> {
                val warnings =
                    withContext(Dispatchers.Default) {
                        guarded("Import checks", emptyList()) { ImportChecks.warnings(result.run, runStore.runs.value) }
                    }
                // Import was left meanwhile: nothing is saved behind the player's back
                if (!importOpen.value) {
                    importDraft = null
                    mutableImport.update { it.copy(working = false, confirm = null) }
                    return
                }
                if (warnings.isEmpty()) {
                    saveImport(result.run)
                } else {
                    importDraft = result.run to warnings
                    mutableImport.update { it.copy(confirm = warnings.first()) }
                }
            }

            is ImportResult.Imported -> {
                showImported(result.run, SummaryKind.Imported)
                mutableImport.update { it.copy(working = false) }
                importOpen.value = false
            }

            // Nothing new happened: its detail tells what it did back then
            is ImportResult.AlreadyImported -> {
                mutableImport.update { it.copy(working = false) }
                importOpen.value = false
                closeLand()
                openRunDetail(result.run.id, alreadyImported = true)
            }

            is ImportResult.Failed -> {
                val app = session?.appLabel.takeIf { result.error == ImportError.NoRoute }
                mutableImport.update { it.copy(working = false, error = result.error, noRouteApp = app) }
            }
        }
    }

    fun dismissSummary() {
        summaryDraft.value = null
        closeJoinCandidates()
    }

    fun showPermissionProblem(openSettings: Boolean) {
        permissionProblem.value = PermissionProblem(openSettings)
    }

    fun clearPermissionProblem() {
        permissionProblem.value = null
    }

    /** Later on the update card: nothing more about this version. */
    fun dismissUpdate() {
        (ui.value.update as? Verdict.UpdateAvailable)?.let { updateNotice.dismiss(it.latest) }
    }

    /** The sync chip or a pull on the leaderboard: everything, the version and the players included. */
    fun requestSync() {
        sync.requestSync(full = true)
    }

    /** Changes this player's colour; a notice says so when the server did not take it. */
    fun changeColor(colorIndex: Int) {
        viewModelScope.launch {
            if (!sync.changeColor(colorIndex)) show(UiMessage.ColorChangeFailed)
        }
    }

    /** "Join again" after the server forgot this phone: back to First start, prefilled. */
    fun rejoin() {
        viewModelScope.launch {
            sync.rejoin()
            mutableFirstStart.value = FirstStartState()
        }
    }

    /** Checks the server address on First start and loads its colour counts, for the suggested colour. */
    fun checkServer(raw: String) {
        val url =
            when (val checked = normalizeServerUrl(raw, allowHttp)) {
                is ServerUrl.Ok -> checked.url
                ServerUrl.Insecure -> return firstStartError(FirstStartError.Insecure)
                ServerUrl.Invalid -> return firstStartError(FirstStartError.InvalidUrl)
            }
        val current = mutableFirstStart.value
        if (current.checkedUrl == url && current.colorCounts != null && current.error == null) return
        checkJob?.cancel()
        mutableFirstStart.update { it.copy(checking = true, error = null) }
        checkJob =
            viewModelScope.launch {
                val counts = loadColorCounts(url)
                mutableFirstStart.update {
                    it.copy(
                        checkedUrl = url,
                        colorCounts = counts,
                        checking = false,
                        error = if (counts == null) FirstStartError.Unreachable else null,
                    )
                }
            }
    }

    /** Joins the server; on success the identity is saved and the screens move on by themselves. */
    fun join(
        rawUrl: String,
        rawName: String,
        colorIndex: Int,
        inviteCode: String,
    ) {
        if (mutableFirstStart.value.submitting) return
        val url =
            when (val checked = normalizeServerUrl(rawUrl, allowHttp)) {
                is ServerUrl.Ok -> checked.url
                ServerUrl.Insecure -> return firstStartError(FirstStartError.Insecure)
                ServerUrl.Invalid -> return firstStartError(FirstStartError.InvalidUrl)
            }
        val name = normalizeName(rawName) ?: return firstStartError(FirstStartError.BadName)
        checkJob?.cancel()
        val attempt = Triple(url, name, colorIndex)
        val registrationId =
            registration?.takeIf { it.first == attempt }?.second
                ?: UUID.randomUUID().toString().also { registration = attempt to it }
        mutableFirstStart.update { it.copy(submitting = true, checking = false, error = null) }
        viewModelScope.launch {
            val result = sync.register(url, name, colorIndex, inviteCode.trim(), registrationId)
            val error =
                when (result) {
                    JoinResult.Joined -> null
                    JoinResult.LocalFailure -> FirstStartError.Failed
                    is JoinResult.Failed -> errorOf(result.error)
                }
            if (result == JoinResult.Joined) joinedEvents.trySend(Unit)
            // The id belongs to an earlier attempt the server took: the next try starts afresh
            if ((result as? JoinResult.Failed)?.error.let {
                    it is ApiError.Http && it.code == "registration_conflict"
                }
            ) {
                registration = null
            }
            mutableFirstStart.update { it.copy(submitting = false, error = error) }
        }
    }

    private fun firstStartError(e: FirstStartError) {
        checkJob?.cancel()
        mutableFirstStart.update { it.copy(checking = false, error = e) }
    }

    /**
     * The colour counts of the server at [url]: null when it is no (reachable) gebites server, empty when it answers
     * health but has no `/colors` (an older server).
     */
    private suspend fun loadColorCounts(url: String): List<Int>? =
        withContext(Dispatchers.IO) {
            val api = apiFor(url, null)
            try {
                api.health()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiError) {
                return@withContext null
            }
            try {
                api.colors().counts
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiError) {
                emptyList()
            }
        }

    private fun errorOf(e: ApiError): FirstStartError =
        when {
            e is ApiError.Network -> FirstStartError.Unreachable
            e !is ApiError.Http -> FirstStartError.Failed
            e.code == "bad_invite" -> FirstStartError.WrongCode
            e.code == "rate_limited" -> FirstStartError.RateLimited
            e.code == "name_taken" -> FirstStartError.NameTaken
            e.code == "bad_name" -> FirstStartError.BadName
            e.status >= SERVER_ERROR -> FirstStartError.Unreachable
            else -> FirstStartError.Failed
        }

    /** Takes the message down now if it is one of [which]. */
    private fun clearMessage(which: (UiMessage) -> Boolean) {
        val current = message.value ?: return
        if (!which(current)) return
        messageJob?.cancel()
        message.value = null
    }

    private fun show(
        m: UiMessage,
        ms: Long = MESSAGE_MS,
    ) {
        messageJob?.cancel()
        message.value = m
        messageJob =
            viewModelScope.launch {
                delay(ms)
                message.value = null
            }
    }

    companion object {
        private const val SERVER_ERROR = 500

        /** Marks a file over the size cap (compared by identity). */
        private val TOO_LARGE = ByteArray(0)

        fun factory(graph: AppGraph): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    MainViewModel(
                        graph.recorder,
                        graph.runStore,
                        graph.claimLog,
                        graph.syncStore,
                        graph.identity,
                        graph.sync,
                        graph.apiFor,
                        graph.clock,
                        graph.importer,
                        graph.health,
                        graph.appVersion,
                        graph.updateNotice,
                        loaded =
                            flow {
                                emit(false)
                                graph.ready.await()
                                emit(true)
                            },
                    )
                }
            }
    }
}

/** My land lost lately: GeoJSON for its dashed outline, and its [bounds] (west, south, east, north; null without). */
private data class LostLand(
    val json: String = EMPTY_COLLECTION,
    val bounds: List<Double>? = null,
)

/** The runs the home map draws ([mapRuns]), the one its camera frames, and whether they are [loaded]. */
private data class HomeRuns(
    val mapRuns: List<RecordedRun>,
    val cameraRun: RecordedRun?,
    val loaded: Boolean,
)

private class SummaryPart(
    val summary: RunSummary?,
    val territory: TerritoryRender,
    /** The leaderboard, the settings and "My runs" open. */
    val opens: Triple<Boolean, Boolean, Boolean>,
    val importOpen: Boolean,
    val identity: Identity?,
)

private class DetailPart(
    val update: Verdict,
    val runDetail: RunDetailUi?,
    val landStory: LandStoryUi?,
    val lostLand: LostLand,
    /** History as shown (null out of it), and whether there is any. */
    val history: Pair<HistoryUi?, Boolean>,
)

/** The history slider's span, from [startMs] to [nowMs], with its season [marks]. */
private class HistoryRange(
    val startMs: Long,
    val nowMs: Long,
    val marks: List<SeasonMark>,
)

private class JoinPart(
    val requests: List<JoinRequestUi>,
    val prompt: JoinRequestUi?,
    val sheet: JoinSheet?,
)

private class SyncPart(
    val status: SyncStatus,
    val pending: List<RecordedRun>,
    val land: List<MultiPolygon>,
    val players: List<PlayerDto>,
    val disputeConfirm: DisputeConfirmUi?,
)

/** What a run detail shows apart from the time and a running delete (see [buildRunDetail]). */
private class DetailBase(
    val run: RecordedRun,
    val data: SyncData,
    val claims: ClaimState,
    val owners: Owners,
    val loops: Int,
    val land: MultiPolygon,
    val heldNowM2: Double?,
)

/** The summary as it stands: the claim facts as in [runClaimFacts], the run's own numbers, and how it went up. */
private fun SummaryDraft.toSummary(
    data: SyncData,
    owners: Owners,
    claims: ClaimState,
    nowMs: Long,
): RunSummary {
    val result = data.results[run.id]
    val rejected = data.rejected[run.id]
    val status =
        when {
            result != null -> SummaryStatus.Synced
            rejected != null -> SummaryStatus.Rejected(rejected)
            else -> SummaryStatus.Pending
        }
    return RunSummary(
        runId = run.id,
        distanceM = run.distanceM,
        durationMs = run.movingMs,
        loops = result?.loops ?: loops ?: 0,
        loopsUnknown = result == null && loops == null,
        facts = runClaimFacts(run.id, data, owners, claims, nowMs, preview),
        track = run.points,
        trackSegmentStarts = run.segmentStarts,
        status = status,
        kind = kind,
    )
}
