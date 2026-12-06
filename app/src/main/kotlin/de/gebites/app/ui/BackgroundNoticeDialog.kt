package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.ui.theme.LocalGebitesColors

/** The battery and background notice: before a run ([beforeRun]: it starts on Continue), or just to read. */
data class BackgroundNoticeUi(
    val status: BackgroundStatus,
    val beforeRun: Boolean,
)

/**
 * Why the app must be allowed to run in the background, what stands in the way now, and the settings to change it.
 * Before a run, "Start run" and "Don't show again" both start it; dismissing starts nothing. While battery optimisation
 * is on, [onAllow] (the system's one-tap prompt) is the main way out; the battery settings stay as the second.
 */
@Composable
fun BackgroundNoticeDialog(
    notice: BackgroundNoticeUi,
    onContinue: () -> Unit,
    onNeverAgain: () -> Unit,
    onDismiss: () -> Unit,
    onAllow: () -> Unit,
    onBatterySettings: () -> Unit,
    onAppSettings: () -> Unit,
    onHelp: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val status = notice.status
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onContinue) {
                Text(stringResource(if (notice.beforeRun) R.string.background_start_run else R.string.close))
            }
        },
        dismissButton =
            if (notice.beforeRun) {
                { TextButton(onClick = onNeverAgain) { Text(stringResource(R.string.background_never)) } }
            } else {
                null
            },
        title = { Text(stringResource(R.string.background_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.background_text), style = MaterialTheme.typography.bodyMedium)
                val lines =
                    buildList {
                        if (status.batteryOptimized) add(R.string.background_battery_optimized)
                        if (status.backgroundRestricted) add(R.string.background_restricted)
                        if (status.ok) add(R.string.background_ok)
                    }
                lines.forEach {
                    Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = colors.ink)
                }
                if (status.batteryOptimized) {
                    PillButton(stringResource(R.string.background_allow), enabled = true, onClick = onAllow)
                }
                TextButton(onClick = onBatterySettings) { Text(stringResource(R.string.background_battery_settings)) }
                if (status.backgroundRestricted) {
                    TextButton(onClick = onAppSettings) { Text(stringResource(R.string.background_app_settings)) }
                }
                TextButton(onClick = onHelp) { Text(stringResource(R.string.background_help)) }
            }
        },
        containerColor = colors.surface,
    )
}
