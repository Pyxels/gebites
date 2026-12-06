package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.gebites.app.AppGraph
import de.gebites.app.BuildConfig
import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.ServerUrl
import de.gebites.app.net.normalizeServerUrl
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.StopResult
import de.gebites.app.sync.JoinResult
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.SyncEngine
import de.gebites.app.sync.SyncStatus
import de.gebites.app.sync.SyncStore
import de.gebites.app.sync.pending
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.normalizeName
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.LoopDetector
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.World
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A one-shot notice on the map screen. */
sealed interface UiMessage {
    data object TooShort : UiMessage

    data object SaveFailed : UiMessage

    data object StartFailed : UiMessage
}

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

/** What a saved run did, shown until dismissed (not persisted: the land is on the map anyway). */
@Immutable
data class RunSummary(
    val runId: String,
    val distanceM: Double,
    val durationMs: Long,
    val loops: Int,
    val claimM2: Double,
    /** New land, land taken from others included. */
    val gainedM2: Double,
    /** The part of the claim that was yours already. */
    val alreadyOwnedM2: Double,
    val takenFrom: List<Pair<OwnerUi, Double>>,
    /** The run's points, for the map behind. */
    val track: List<TrackPoint>,
    val status: SummaryStatus,
)

/** Why joining did not work. */
enum class FirstStartError {
    InvalidUrl,
    Insecure,
    Unreachable,
    WrongCode,
    RateLimited,
    NameTaken,
    ColorTaken,
    BadName,
    Failed,
}

/** First start: the players of the checked server ([players] null until a check went through), and progress. */
@Immutable
data class FirstStartState(
    val checkedUrl: String? = null,
    val players: List<PlayerDto>? = null,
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
    val summary: RunSummary? = null,
    val territory: TerritoryRender = TerritoryRender.EMPTY,
    val leaderboardOpen: Boolean = false,
    val identity: Identity? = null,
    val syncStatus: SyncStatus = SyncStatus.Idle,
    /** Saved runs not yet uploaded. */
    val pendingCount: Int = 0,
    /** Their land, as a preview. */
    val pendingLand: List<MultiPolygon> = emptyList(),
) {
    /**
     * Recording shows the Run screen; else First start until registered; else a pending summary; else the open
     * leaderboard; else the Map.
     */
    val screen: Screen
        get() =
            when {
                recording is RecordingState.Recording -> Screen.Run
                identity == null -> Screen.FirstStart
                summary != null -> Screen.Summary(summary)
                leaderboardOpen -> Screen.Leaderboard
                else -> Screen.Map
            }

    /** The union of the loops closed so far in the recording run. */
    val liveLoops: MultiPolygon get() = (recording as? RecordingState.Recording)?.loopUnion ?: Geo.EMPTY
}

/** A saved run as stopped, with the phone's preview of its claim (null without a loop). */
private class SummaryDraft(
    val run: RecordedRun,
    val loops: Int,
    val preview: ClaimEffect?,
)

private const val MESSAGE_MS = 3_000L

class MainViewModel(
    private val recorder: RunRecorder,
    runStore: RunStore,
    private val claimLog: ClaimLog,
    syncStore: SyncStore,
    private val identityStore: IdentityStore,
    private val sync: SyncEngine,
    private val apiFor: (String, String?) -> GebitesApi,
    private val clock: () -> Long,
    private val allowHttp: Boolean = BuildConfig.DEBUG,
) : ViewModel() {
    private val message = MutableStateFlow<UiMessage?>(null)
    private val permissionProblem = MutableStateFlow<PermissionProblem?>(null)
    private val summaryDraft = MutableStateFlow<SummaryDraft?>(null)
    private val leaderboardOpen = MutableStateFlow(false)
    private val mutableFirstStart = MutableStateFlow(FirstStartState())
    private var messageJob: Job? = null
    private var checkJob: Job? = null
    private var stopping = false

    /**
     * The registration id sent with Join, kept while server, name and colour stay the same: a retry after a lost
     * response then gets the same player back instead of burning the name and colour. Main thread only.
     */
    private var registration: Pair<Triple<String, String, Int>, String>? = null

    /** First start's progress and the checked server's players. */
    val firstStart: StateFlow<FirstStartState> = mutableFirstStart

    private val owners: StateFlow<Owners> =
        combine(syncStore.state.map { it.players }.distinctUntilChanged(), identityStore.identity) { players, me ->
            Owners(players, me?.let { PlayerDto(it.playerId, it.name, it.colorIndex) })
        }.stateIn(viewModelScope, SharingStarted.Eagerly, Owners.EMPTY)

    private val renderVersion = AtomicLong()

    private val territory =
        combine(claimLog.state, owners) { state, owners ->
            TerritoryRender.of(state, owners, renderVersion.incrementAndGet())
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, TerritoryRender.EMPTY)

    /** The claim geometry of each saved run, computed once per run id (a run file never changes). */
    private val claimCache = ConcurrentHashMap<String, MultiPolygon>()

    private val pendingRuns =
        combine(runStore.runs, syncStore.state) { runs, data -> data.pending(runs) }.distinctUntilChanged()

    private val pendingLand =
        pendingRuns
            .map { runs ->
                runs.map { run ->
                    claimCache.getOrPut(run.id) { LoopDetector.claimGeometry(LoopDetector.detect(run.points)) }
                }
            }.flowOn(Dispatchers.Default)

    private val summary =
        combine(summaryDraft, syncStore.state, owners) { draft, data, owners -> draft?.toSummary(data, owners) }

    val ui: StateFlow<UiState> =
        combine(
            combine(recorder.state, runStore.runs, message, permissionProblem, ::UiState),
            combine(summary, territory, leaderboardOpen, identityStore.identity, ::SummaryPart),
            combine(sync.status, pendingRuns, pendingLand, ::SyncPart),
        ) { state, part, syncPart ->
            state.copy(
                summary = part.summary,
                territory = part.territory,
                leaderboardOpen = part.leaderboardOpen,
                identity = part.identity,
                syncStatus = syncPart.status,
                pendingCount = syncPart.pending.size,
                pendingLand = syncPart.land,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            UiState(recorder.state.value, runStore.runs.value, identity = identityStore.identity.value),
        )

    /** The live score, recomputed on each new claim, player change and minute; apart from [ui] for the tick. */
    val score: StateFlow<ScoreUi> =
        combine(claimLog.state, owners, minuteTicks(clock)) { state, owners, now ->
            buildScoreUi(state.timeline, now, owners.meId, owners::resolve, owners.ids)
        }.flowOn(Dispatchers.Default)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                buildScoreUi(emptyList(), clock(), null, Owners.EMPTY::resolve),
            )

    /** First start fields: the last server, name and colour, else the build's server address. */
    val prefill =
        identityStore.prefill().let { it.copy(serverUrl = it.serverUrl ?: BuildConfig.SERVER_URL.ifEmpty { null }) }

    /** Starts a run; true when it records now, so the caller starts the location service. */
    fun startRun(): Boolean {
        permissionProblem.value = null
        val started = recorder.start()
        if (!started && recorder.state.value == RecordingState.Idle) show(UiMessage.StartFailed)
        return started
    }

    fun stopRun() {
        if (stopping) return
        stopping = true
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { recorder.stop() }
            stopping = false
            when (result) {
                is StopResult.Saved -> {
                    claimCache[result.run.id] = result.claim
                    val preview = withContext(Dispatchers.Default) { previewOf(result) }
                    summaryDraft.value = SummaryDraft(result.run, result.loops.size, preview)
                    sync.requestSync()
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

    /** What the run's claim would do on top of the land as this phone knows it: the summary until the sync. */
    private fun previewOf(saved: StopResult.Saved): ClaimEffect? {
        val me = identityStore.identity.value?.playerId ?: return null
        if (saved.claim.isEmpty) return null
        return try {
            val claims = claimLog.state.value.claims
            val seq = (claims.lastOrNull()?.seq ?: 0) + 1
            World
                .replay(claims)
                .apply(ClaimDto(seq, me, saved.run.id, clock(), GeoCodec.toCoords(saved.claim)))
        } catch (_: RuntimeException) {
            // Geometry trouble: no preview, the server's numbers follow
            null
        }
    }

    fun openLeaderboard() {
        leaderboardOpen.value = true
    }

    fun closeLeaderboard() {
        leaderboardOpen.value = false
    }

    fun dismissSummary() {
        summaryDraft.value = null
    }

    fun showPermissionProblem(openSettings: Boolean) {
        permissionProblem.value = PermissionProblem(openSettings)
    }

    fun clearPermissionProblem() {
        permissionProblem.value = null
    }

    /** The sync chip or a pull on the leaderboard. */
    fun requestSync() {
        sync.requestSync()
    }

    /** "Join again" after the server forgot this phone: back to First start, prefilled. */
    fun rejoin() {
        viewModelScope.launch {
            sync.rejoin()
            mutableFirstStart.value = FirstStartState()
        }
    }

    /** Checks the server address on First start and loads its players, for the taken colours. */
    fun checkServer(raw: String) {
        val url =
            when (val checked = normalizeServerUrl(raw, allowHttp)) {
                is ServerUrl.Ok -> checked.url
                ServerUrl.Insecure -> return firstStartError(FirstStartError.Insecure)
                ServerUrl.Invalid -> return firstStartError(FirstStartError.InvalidUrl)
            }
        val current = mutableFirstStart.value
        if (current.checkedUrl == url && current.players != null && current.error == null) return
        checkJob?.cancel()
        mutableFirstStart.update { it.copy(checking = true, error = null) }
        checkJob =
            viewModelScope.launch {
                val players = loadPlayers(url)
                mutableFirstStart.update {
                    it.copy(
                        checkedUrl = url,
                        players = players,
                        checking = false,
                        error = if (players == null) FirstStartError.Unreachable else null,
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
            // The id belongs to an earlier attempt the server took: the next try starts afresh
            if ((result as? JoinResult.Failed)?.error.let {
                    it is ApiError.Http && it.code == "registration_conflict"
                }
            ) {
                registration = null
            }
            // A colour someone just took: show the new state of the chips
            val players = if (error == FirstStartError.ColorTaken) loadPlayers(url) else null
            mutableFirstStart.update {
                it.copy(
                    submitting = false,
                    error = error,
                    checkedUrl = if (players != null) url else it.checkedUrl,
                    players = players ?: it.players,
                )
            }
        }
    }

    private fun firstStartError(e: FirstStartError) {
        checkJob?.cancel()
        mutableFirstStart.update { it.copy(checking = false, error = e) }
    }

    private suspend fun loadPlayers(url: String): List<PlayerDto>? =
        withContext(Dispatchers.IO) {
            try {
                apiFor(url, null).players()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiError) {
                null
            }
        }

    private fun errorOf(e: ApiError): FirstStartError =
        when {
            e is ApiError.Network -> FirstStartError.Unreachable
            e !is ApiError.Http -> FirstStartError.Failed
            e.code == "bad_invite" -> FirstStartError.WrongCode
            e.code == "rate_limited" -> FirstStartError.RateLimited
            e.code == "name_taken" -> FirstStartError.NameTaken
            e.code == "color_taken" -> FirstStartError.ColorTaken
            e.code == "bad_name" -> FirstStartError.BadName
            e.status >= SERVER_ERROR -> FirstStartError.Unreachable
            else -> FirstStartError.Failed
        }

    private fun show(m: UiMessage) {
        messageJob?.cancel()
        message.value = m
        messageJob =
            viewModelScope.launch {
                delay(MESSAGE_MS)
                message.value = null
            }
    }

    companion object {
        private const val SERVER_ERROR = 500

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
                    )
                }
            }
    }
}

private class SummaryPart(
    val summary: RunSummary?,
    val territory: TerritoryRender,
    val leaderboardOpen: Boolean,
    val identity: Identity?,
)

private class SyncPart(
    val status: SyncStatus,
    val pending: List<RecordedRun>,
    val land: List<MultiPolygon>,
)

/** The summary as it stands: the server's numbers once it took the run, else the preview. */
private fun SummaryDraft.toSummary(
    data: SyncData,
    owners: Owners,
): RunSummary {
    val result = data.results[run.id]
    val rejected = data.rejected[run.id]
    val status =
        when {
            result != null -> SummaryStatus.Synced
            rejected != null -> SummaryStatus.Rejected(rejected)
            else -> SummaryStatus.Pending
        }
    val claimM2 = result?.claimM2 ?: preview?.claimM2 ?: 0.0
    val gainedM2 = result?.gainedM2 ?: preview?.gainedM2 ?: 0.0
    val takenFrom = result?.takenFrom ?: preview?.takenFrom.orEmpty()
    return RunSummary(
        runId = run.id,
        distanceM = run.distanceM,
        durationMs = run.durationMs,
        loops = result?.loops ?: loops,
        claimM2 = claimM2,
        gainedM2 = gainedM2,
        // Land taken from others is part of the gain, so what was yours already is the rest of the claim
        alreadyOwnedM2 = (claimM2 - gainedM2).coerceAtLeast(0.0),
        takenFrom = takenFrom.map { (id, m2) -> owners.resolve(id) to m2 },
        track = run.points,
        status = status,
    )
}
