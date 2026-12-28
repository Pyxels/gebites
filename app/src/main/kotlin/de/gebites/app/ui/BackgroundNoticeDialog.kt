package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
 * Why the app must be allowed to run in the background, what stands in the way now (as check and warning rows), the
 * one-tap Allow, and under "More options" the settings to change it.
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
    val status = notice.status
    AppDialog(
        stringResource(R.string.background_title),
        onDismiss,
        buttons = {
            if (notice.beforeRun) {
                DialogButton(stringResource(R.string.background_never), onNeverAgain)
                DialogButton(stringResource(R.string.background_start_run), onContinue, look = ButtonLook.MAIN)
            } else {
                DialogButton(stringResource(R.string.close), onContinue)
            }
        },
    ) {
        var more by rememberSaveable { mutableStateOf(false) }
        DialogText(stringResource(R.string.background_text))
        // What stands in the way now, as the You screen shows it: a check or a warning per fact
        BackgroundStatusRows(status)
        if (status.batteryOptimized) {
            SmallButton(
                stringResource(R.string.background_allow),
                onAllow,
                Modifier.fillMaxWidth(),
                look = if (notice.beforeRun) ButtonLook.TINT else ButtonLook.MAIN,
            )
        }
        if (more) {
            Column {
                TextAction(stringResource(R.string.background_battery_settings), onBatterySettings)
                if (status.backgroundRestricted) {
                    TextAction(stringResource(R.string.background_app_settings), onAppSettings)
                }
                TextAction(stringResource(R.string.background_help), onHelp)
            }
        } else {
            TextAction(stringResource(R.string.background_more), onClick = { more = true })
        }
    }
}
