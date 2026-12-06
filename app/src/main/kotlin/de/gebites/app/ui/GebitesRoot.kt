package de.gebites.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.gebites.app.run.RecordingState
import de.gebites.app.ui.map.BoardMap
import de.gebites.app.ui.map.BoardMapState

/** One map underneath; on top the Run screen while recording, else the Map screen. */
@Composable
fun GebitesRoot(
    ui: UiState,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onTurnOnLocation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val run = ui.recording as? RecordingState.Recording
    // Every run starts following the position
    var follow by rememberSaveable(run?.id) { mutableStateOf(true) }
    val mapState =
        remember(run?.points, ui.runs) {
            BoardMapState(track = run?.points.orEmpty(), savedRuns = ui.runs, recording = run != null)
        }
    Box(modifier.fillMaxSize()) {
        BoardMap(mapState, follow, onGesture = { follow = false }, Modifier.fillMaxSize())
        if (run != null) {
            RunScreen(
                run = run,
                message = ui.message,
                permissionProblem = ui.permissionProblem,
                follow = follow,
                onRecenter = { follow = true },
                onStop = onStop,
                onTurnOnLocation = onTurnOnLocation,
                onOpenAppSettings = onOpenAppSettings,
            )
        } else {
            MapScreen(ui, onRun, onOpenAppSettings)
        }
    }
}
