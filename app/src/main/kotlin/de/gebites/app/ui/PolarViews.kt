package de.gebites.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.imports.ImportSource
import de.gebites.app.ui.theme.LocalGebitesColors

/**
 * The Polar section of the settings: "Connect Polar", or once connected the status with Check now and Disconnect;
 * Connect again in place of Check now when Polar stopped the checks.
 */
@Composable
fun PolarSection(
    polar: FetchUi,
    actions: FetchActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    var disconnect by rememberSaveable { mutableStateOf(false) }
    val state = polar.state
    val line = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp)
    val button = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp)
    SettingsSection(stringResource(R.string.polar_title), modifier) {
        Text(
            when {
                state == null -> stringResource(R.string.polar_load_failed)
                state.connected -> fetchStatusText(state)
                else -> stringResource(R.string.polar_intro)
            },
            line,
            style = MaterialTheme.typography.bodyMedium,
            color = if (polar.connected) colors.ink else colors.inkSecondary,
        )
        if (state?.connected == true && !state.offered) {
            Text(
                stringResource(R.string.polar_not_offered),
                Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        polar.problem?.let {
            ProblemText(
                it,
                polar.source,
                Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
            )
        }
        if (state == null) {
            SettingsActionRow(stringResource(R.string.fetch_retry), onClick = actions.onRetry)
        } else if (!state.connected) {
            BigButton(stringResource(R.string.polar_connect), actions.onConnect, button)
        } else {
            if (state.offered && state.stopped) {
                BigButton(
                    stringResource(R.string.polar_connect_again),
                    actions.onConnect,
                    button,
                    enabled = !polar.acting,
                )
            } else if (state.offered) {
                BlockDivider()
                SettingsActionRow(
                    stringResource(R.string.garmin_check_now),
                    onClick = actions.onCheckNow,
                    enabled = !polar.acting && state.canCheck(polar.nowMs),
                )
                state.checkAgainAtMs(polar.nowMs)?.let {
                    Text(
                        stringResource(R.string.fetch_check_again_at, formatClock(it)),
                        button,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                }
            }
            BlockDivider()
            SettingsActionRow(
                stringResource(R.string.polar_disconnect),
                onClick = { disconnect = true },
                enabled = !polar.acting,
                danger = true,
            )
        }
    }
    polar.connect?.let { PolarConnectDialogView(it, actions) }
    if (disconnect) {
        PolarDisconnectDialog(
            onConfirm = {
                disconnect = false
                actions.onDisconnect()
            },
            onCancel = { disconnect = false },
        )
    }
}

/** What connecting Polar means (rule 35), then on to Polar's own page in the browser, where the player allows it. */
@Composable
private fun PolarConnectDialogView(
    state: FetchConnectDialog,
    actions: FetchActions,
) {
    val colors = LocalGebitesColors.current
    AppDialog(
        title = stringResource(R.string.polar_connect),
        onDismiss = actions.onCloseConnect,
        buttons = {
            DialogButton(stringResource(R.string.cancel), actions.onCloseConnect)
            DialogButton(
                stringResource(if (state.opening) R.string.polar_opening else R.string.polar_continue),
                actions.onContinue,
            )
        },
    ) {
        for (text in CONNECT_TEXTS) {
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        }
        DialogButton(stringResource(R.string.polar_privacy), onClick = { actions.onOpenUrl(POLAR_PRIVACY_URL) })
        state.problem?.let { ProblemText(it, ImportSource.Polar) }
    }
}

private val CONNECT_TEXTS =
    listOf(
        R.string.polar_connect_fetches,
        R.string.polar_connect_land,
        R.string.polar_connect_stop,
        R.string.polar_connect_browser,
    )

/** Disconnect? The imports stop; imported runs stay. */
@Composable
private fun PolarDisconnectDialog(
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AppDialog(
        title = stringResource(R.string.polar_disconnect_title),
        onDismiss = onCancel,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onCancel)
            DialogButton(stringResource(R.string.polar_disconnect), onConfirm, danger = true)
        },
    ) {
        Text(
            stringResource(R.string.polar_disconnect_text),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalGebitesColors.current.ink,
        )
    }
}
