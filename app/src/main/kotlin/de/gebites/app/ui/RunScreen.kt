package de.gebites.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.run.RecordingState
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import kotlinx.coroutines.delay

private const val TICK_MS = 1_000L

/** The overlay while recording: distance and time, GPS notices, recenter, and Stop with a confirmation. */
@Composable
fun RunScreen(
    run: RecordingState.Recording,
    message: UiMessage?,
    permissionProblem: PermissionProblem?,
    follow: Boolean,
    onRecenter: () -> Unit,
    onStop: () -> Unit,
    onTurnOnLocation: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard(run, waiting = run.points.isEmpty())
            when {
                permissionProblem != null -> PermissionCard(permissionProblem, onOpenAppSettings)
                run.gpsOff -> GpsOffCard(onTurnOnLocation)
            }
            message?.let { MessageCard(it) }
        }
        if (!follow) {
            RecenterButton(onRecenter, Modifier.align(Alignment.BottomEnd).padding(bottom = 44.dp))
        }
        RoundActionButton(
            label = stringResource(R.string.stop),
            color = colors.ink,
            shadow = colors.ink.copy(alpha = 0.35f),
            onClick = { confirmStop = true },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
        )
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    onStop()
                }) { Text(stringResource(R.string.stop)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.keep_running)) }
            },
            title = { Text(stringResource(R.string.stop_confirm_title)) },
            containerColor = colors.surface,
        )
    }
}

@Composable
private fun StatCard(
    run: RecordingState.Recording,
    waiting: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val startedAtMs = run.startedAtMs
    val elapsedMs by produceState(System.currentTimeMillis() - startedAtMs, startedAtMs) {
        while (true) {
            value = System.currentTimeMillis() - startedAtMs
            delay(TICK_MS)
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Stat(stringResource(R.string.km_value, formatKm(run.distanceM)), stringResource(R.string.stat_distance))
            Stat(formatDuration(elapsedMs), stringResource(R.string.stat_time), alignment = Alignment.End)
        }
        Text(
            pluralStringResource(R.plurals.loops_stat, run.loopCount, run.loopCount, formatHa(run.loopAreaM2)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.primary,
        )
        if (waiting) {
            Text(
                stringResource(R.string.waiting_for_gps),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun Stat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
) {
    val colors = LocalGebitesColors.current
    Column(modifier, horizontalAlignment = alignment) {
        Text(value, style = MaterialTheme.typography.headlineLarge, color = colors.ink)
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.inkSecondary)
    }
}

@Composable
private fun GpsOffCard(
    onTurnOnLocation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(stringResource(R.string.gps_off), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        TextButton(onClick = onTurnOnLocation, Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.turn_on_location), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun RecenterButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(56.dp)
            .boardCard(colors, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_recenter),
            contentDescription = stringResource(R.string.recenter),
            tint = colors.primary,
        )
    }
}
