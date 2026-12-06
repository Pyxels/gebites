package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.gebites.app.AppGraph
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.StopResult
import de.gebites.core.RecordedRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A one-shot notice on the map screen. */
sealed interface UiMessage {
    data class Saved(
        val distanceM: Double,
    ) : UiMessage

    data object TooShort : UiMessage

    data object SaveFailed : UiMessage

    data object StartFailed : UiMessage
}

/** Location permission is missing or only approximate; [openSettings] when asking again will not help. */
data class PermissionProblem(
    val openSettings: Boolean,
)

/** Everything the screens show. Recording shows the Run screen, Idle the Map screen. */
@Immutable
data class UiState(
    val recording: RecordingState = RecordingState.Idle,
    val runs: List<RecordedRun> = emptyList(),
    val message: UiMessage? = null,
    val permissionProblem: PermissionProblem? = null,
)

private const val MESSAGE_MS = 3_000L

class MainViewModel(
    private val recorder: RunRecorder,
    runStore: RunStore,
) : ViewModel() {
    private val message = MutableStateFlow<UiMessage?>(null)
    private val permissionProblem = MutableStateFlow<PermissionProblem?>(null)
    private var messageJob: Job? = null
    private var stopping = false

    val ui: StateFlow<UiState> =
        combine(recorder.state, runStore.runs, message, permissionProblem, ::UiState)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                UiState(recorder.state.value, runStore.runs.value),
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
            show(
                when (result) {
                    is StopResult.Saved -> UiMessage.Saved(result.run.distanceM)
                    StopResult.Discarded -> UiMessage.TooShort
                    StopResult.Failed -> UiMessage.SaveFailed
                },
            )
        }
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
            viewModelFactory { initializer { MainViewModel(graph.recorder, graph.runStore) } }
    }
}
