package de.gebites.app.ui

import android.os.SystemClock
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.run.RecordingState
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import kotlinx.coroutines.delay

private const val TICK_MS = 1_000L

/**
 * The overlay while recording: distance and moving time, GPS notices, recenter, Pause or Resume, and Stop with a
 * confirmation.
 */
@Composable
fun RunScreen(
    run: RecordingState.Recording,
    message: UiMessage?,
    permissionProblem: PermissionProblem?,
    follow: Boolean,
    onRecenter: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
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
            StatCard(run, waiting = run.points.isEmpty() && !run.paused)
            when {
                permissionProblem != null -> PermissionCard(permissionProblem, onOpenAppSettings)
                run.gpsOff -> GpsOffCard(onTurnOnLocation)
            }
            if (run.logFailing) NoticeCard(stringResource(R.string.run_log_failing))
            if (run.loopPreviewOff) NoticeCard(stringResource(R.string.loop_preview_off))
            if (run.full) NoticeCard(stringResource(R.string.run_full))
            if (!run.canPause && !run.paused) NoticeCard(stringResource(R.string.pause_limit))
            message?.let { MessageCard(it) }
        }
        if (!follow) {
            RecenterButton(onRecenter, Modifier.align(Alignment.BottomEnd).padding(bottom = 140.dp))
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (run.paused) {
                RoundActionButton(
                    label = stringResource(R.string.resume),
                    color = colors.primary,
                    shadow = colors.primary.copy(alpha = 0.35f),
                    onClick = onResume,
                )
            } else if (run.canPause) {
                // White like the cards: the secondary action beside the ink Stop
                RoundActionButton(
                    label = stringResource(R.string.pause),
                    color = colors.surface,
                    shadow = colors.ink.copy(alpha = 0.18f),
                    onClick = onPause,
                    labelColor = colors.ink,
                )
            }
            RoundActionButton(
                label = stringResource(R.string.stop),
                color = colors.ink,
                shadow = colors.ink.copy(alpha = 0.35f),
                onClick = { confirmStop = true },
            )
        }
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

/**
 * "Run interrupted": the run stopped recording a while ago (the process died), so the app asks before it records on.
 * Continue is for a run still going on: it records on, and the way since counts by the gap rule (a straight line when
 * it could have been run). Finish run ends the run at its last fix. Back and a tap outside leave it open: nothing
 * records until one of the two is chosen. How long ago recording stopped follows the clock while it is open.
 */
@Composable
fun InterruptedRunDialog(
    question: InterruptedRunUi,
    onContinue: () -> Unit,
    onFinish: () -> Unit,
) {
    val agoMs by produceState(System.currentTimeMillis() - question.stoppedAtMs, question.stoppedAtMs) {
        while (true) {
            value = System.currentTimeMillis() - question.stoppedAtMs
            delay(TICK_MS)
        }
    }
    AppDialog(
        stringResource(R.string.interrupted_title),
        onDismiss = {},
        buttons = {
            DialogButton(stringResource(R.string.interrupted_finish), onFinish)
            DialogButton(stringResource(R.string.interrupted_continue), onContinue)
        },
    ) {
        Text(
            stringResource(
                R.string.interrupted_ask_text,
                formatClock(question.stoppedAtMs),
                formatAge(agoMs),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalGebitesColors.current.ink,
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
    // Moving time: frozen while paused, so it only ticks while running
    val movingMs by produceState(
        run.movingMs(System.currentTimeMillis()),
        run.startedAtMs,
        run.pausedAtMs,
        run.pausedMs,
    ) {
        while (true) {
            value = run.movingMs(System.currentTimeMillis())
            if (run.paused) break
            delay(TICK_MS)
        }
    }
    // No fix for a while: how long, on the clock of the fixes' arrival
    val lostMs by produceState(
        gpsLostForMs(run, SystemClock.elapsedRealtime()),
        run.lastFixAtMs,
        run.paused,
        run.gpsOff,
    ) {
        while (true) {
            value = gpsLostForMs(run, SystemClock.elapsedRealtime())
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
            Stat(formatDuration(movingMs), stringResource(R.string.stat_time), alignment = Alignment.End)
        }
        if (run.paused) PausedPill()
        lostMs?.let { GpsLostPill(it) }
        // Without the live detection there is nothing to count; the notice says so
        if (!run.loopPreviewOff) {
            Text(
                pluralStringResource(R.plurals.loops_stat, run.loopCount, run.loopCount, formatHa(run.loopAreaM2)),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
        }
        if (waiting) {
            Text(
                stringResource(R.string.waiting_for_gps),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
    }
}

/** "Paused": fixes are ignored until Resume. */
@Composable
private fun PausedPill(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.paused),
        modifier
            .background(colors.ink, CircleShape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.surface,
    )
}

/**
 * "GPS lost · no fix for 25 s": fixes stopped coming (indoors, a tunnel). Announced once as "GPS lost" when it
 * appears, not at every second it counts.
 */
@Composable
private fun GpsLostPill(
    lostMs: Long,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val seconds = lostMs / MS_PER_SECOND
    val age =
        if (seconds < SECONDS_PER_MINUTE) {
            stringResource(R.string.gps_lost_seconds, seconds)
        } else {
            stringResource(R.string.gps_lost_minutes, seconds / SECONDS_PER_MINUTE)
        }
    val announced = stringResource(R.string.gps_lost)
    Text(
        stringResource(R.string.gps_lost_for, age),
        modifier
            .background(colors.danger, CircleShape)
            .clearAndSetSemantics {
                contentDescription = announced
                liveRegion = LiveRegionMode.Polite
            }.padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.surface,
    )
}

private const val MS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L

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
