package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.gebites.app.AppGraph
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.LOCAL_PLAYER_ID
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.StopResult
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.locationtech.jts.geom.MultiPolygon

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
)

/** The screen on top of the map. */
sealed interface Screen {
    data object Map : Screen

    data object Run : Screen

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
) {
    /** Recording shows the Run screen; otherwise a pending summary; otherwise the open leaderboard; else the Map. */
    val screen: Screen
        get() =
            when {
                recording is RecordingState.Recording -> Screen.Run
                summary != null -> Screen.Summary(summary)
                leaderboardOpen -> Screen.Leaderboard
                else -> Screen.Map
            }

    /** The union of the loops closed so far in the recording run. */
    val liveLoops: MultiPolygon get() = (recording as? RecordingState.Recording)?.loopUnion ?: Geo.EMPTY
}

private const val MESSAGE_MS = 3_000L

class MainViewModel(
    private val recorder: RunRecorder,
    runStore: RunStore,
    claimLog: ClaimLog,
    clock: () -> Long,
) : ViewModel() {
    private val message = MutableStateFlow<UiMessage?>(null)
    private val permissionProblem = MutableStateFlow<PermissionProblem?>(null)
    private val summary = MutableStateFlow<RunSummary?>(null)
    private val leaderboardOpen = MutableStateFlow(false)
    private var messageJob: Job? = null
    private var stopping = false

    private val territory =
        claimLog.state
            .map(TerritoryRender::of)
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, TerritoryRender.EMPTY)

    val ui: StateFlow<UiState> =
        combine(
            combine(recorder.state, runStore.runs, message, permissionProblem, ::UiState),
            summary,
            territory,
            leaderboardOpen,
        ) { state, summary, territory, leaderboardOpen ->
            state.copy(summary = summary, territory = territory, leaderboardOpen = leaderboardOpen)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            UiState(recorder.state.value, runStore.runs.value),
        )

    /** The live score, recomputed on each new claim and each minute; apart from [ui] so the tick leaves it alone. */
    val score: StateFlow<ScoreUi> =
        combine(claimLog.state, minuteTicks(clock)) { state, now ->
            buildScoreUi(state.timeline, now, LOCAL_PLAYER_ID, Owners::resolve)
        }.flowOn(Dispatchers.Default)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                buildScoreUi(claimLog.state.value.timeline, clock(), LOCAL_PLAYER_ID, Owners::resolve),
            )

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
                is StopResult.Saved -> summary.value = result.toSummary()
                StopResult.Discarded -> show(UiMessage.TooShort)
                StopResult.Failed -> show(UiMessage.SaveFailed)
            }
        }
    }

    fun openLeaderboard() {
        leaderboardOpen.value = true
    }

    fun closeLeaderboard() {
        leaderboardOpen.value = false
    }

    fun dismissSummary() {
        summary.value = null
    }

    fun showPermissionProblem(openSettings: Boolean) {
        permissionProblem.value = PermissionProblem(openSettings)
    }

    fun clearPermissionProblem() {
        permissionProblem.value = null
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
        fun factory(graph: AppGraph): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    MainViewModel(
                        graph.recorder,
                        graph.runStore,
                        graph.claimLog,
                        graph.clock,
                    )
                }
            }
    }
}

private fun StopResult.Saved.toSummary(): RunSummary {
    val claimM2 = effect?.claimM2 ?: 0.0
    val gainedM2 = effect?.gainedM2 ?: 0.0
    return RunSummary(
        runId = run.id,
        distanceM = run.distanceM,
        durationMs = run.durationMs,
        loops = loops,
        claimM2 = claimM2,
        gainedM2 = gainedM2,
        // Land taken from others is part of the gain, so what was yours already is the rest of the claim
        alreadyOwnedM2 = (claimM2 - gainedM2).coerceAtLeast(0.0),
        takenFrom = effect?.takenFrom.orEmpty().map { (id, m2) -> Owners.resolve(id) to m2 },
        track = run.points,
    )
}
