package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.PolarStatus
import de.gebites.core.imports.FetchOutcomes

/** "Checked Dec 7, 21:47 · 3 imported, 1 skipped", or what is wrong and when the server tries again. */
@Composable
private fun polarStatusText(state: PolarStateDto): String {
    val next = state.nextCheckMs?.let { formatClock(it) }
    return when {
        state.checking -> {
            stringResource(R.string.polar_status_checking)
        }

        state.status == PolarStatus.OK -> {
            stringResource(
                R.string.garmin_status_checked,
                state.lastCheckedMs?.let { formatRunTime(it) }.orEmpty(),
                pluralStringResource(R.plurals.garmin_imported_count, state.importedCount, state.importedCount),
                pluralStringResource(R.plurals.garmin_skipped_count, state.skippedCount, state.skippedCount),
            )
        }

        state.status == PolarStatus.REVOKED -> {
            stringResource(R.string.polar_status_revoked)
        }

        state.status == PolarStatus.CONSENTS -> {
            stringResource(R.string.polar_status_consents)
        }

        state.status == PolarStatus.RATE_LIMITED -> {
            next?.let { stringResource(R.string.polar_status_busy_until, it) }
                ?: stringResource(R.string.polar_status_busy)
        }

        state.status == PolarStatus.FAILING -> {
            next?.let { stringResource(R.string.polar_status_failing_until, it) }
                ?: stringResource(R.string.polar_status_failing)
        }

        else -> {
            stringResource(R.string.polar_status_not_checked)
        }
    }
}

private fun problemText(problem: PolarProblem): Int =
    when (problem) {
        PolarProblem.Offline -> R.string.polar_error_offline
        PolarProblem.Off -> R.string.polar_error_off
        PolarProblem.Connected -> R.string.polar_error_connected
        PolarProblem.NotConnected -> R.string.polar_error_not_connected
        PolarProblem.TooSoon -> R.string.polar_error_too_soon
        PolarProblem.NoActivity -> R.string.polar_error_no_activity
        PolarProblem.TooOld -> R.string.polar_error_too_old
        PolarProblem.NotImportable -> R.string.polar_error_not_importable
        PolarProblem.Failed -> R.string.polar_error_failed
        PolarProblem.Busy -> R.string.polar_error_busy
        PolarProblem.Other -> R.string.polar_error_other
    }

/** Why it did not work, read out when it appears. */
@Composable
private fun ProblemText(
    problem: PolarProblem,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(problemText(problem)),
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = LocalGebitesColors.current.danger,
    )
}

/**
 * The Polar section of the settings: "Connect Polar", or once connected the status with Check now and Disconnect;
 * Connect again in place of Check now when Polar stopped the checks.
 */
@Composable
fun PolarSection(
    polar: PolarUi,
    actions: PolarActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    var disconnect by rememberSaveable { mutableStateOf(false) }
    val state = polar.state
    val line = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp)
    val button = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
    SettingsSection(stringResource(R.string.polar_title), modifier) {
        Text(
            when {
                state == null -> stringResource(R.string.polar_load_failed)
                state.connected -> polarStatusText(state)
                else -> stringResource(R.string.polar_intro)
            },
            line,
            style = MaterialTheme.typography.bodyMedium,
            color = if (polar.connected) colors.ink else colors.inkSecondary,
        )
        if (state?.connected == true && !state.offered) {
            Text(
                stringResource(R.string.polar_not_offered),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        polar.problem?.let { ProblemText(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) }
        if (state == null) {
            SettingsActionRow(stringResource(R.string.polar_retry), onClick = actions.onRetry)
        } else if (!state.connected) {
            PrimaryPillButton(stringResource(R.string.polar_connect), actions.onConnect, button, compact = true)
        } else {
            if (state.offered && state.stopped) {
                PrimaryPillButton(
                    stringResource(R.string.polar_connect_again),
                    actions.onConnect,
                    button,
                    enabled = !polar.acting,
                    compact = true,
                )
            } else if (state.offered) {
                SettingsDivider()
                SettingsActionRow(
                    stringResource(R.string.polar_check_now),
                    onClick = actions.onCheckNow,
                    enabled = !polar.acting && state.canCheck(polar.nowMs),
                )
                state.checkAgainAtMs(polar.nowMs)?.let {
                    Text(
                        stringResource(R.string.polar_check_again_at, formatClock(it)),
                        button,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                }
            }
            SettingsDivider()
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
    state: PolarConnectDialog,
    actions: PolarActions,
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
        state.problem?.let { ProblemText(it) }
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

/** The "From Polar" card of the Import screen: the status and what the server's checks found in the last 8 days. */
@Composable
fun PolarCard(
    polar: PolarUi,
    enabled: Boolean,
    actions: PolarActions,
    modifier: Modifier = Modifier,
) {
    val state = polar.state ?: return
    val usable = enabled && polar.importing == null
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(LocalGebitesColors.current, ImportCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CardTitle(R.drawable.ic_import, stringResource(R.string.run_origin_polar))
        SecondaryText(
            if (polar.importing != null) stringResource(R.string.polar_importing) else polarStatusText(state),
        )
        if (!state.offered) SecondaryText(stringResource(R.string.polar_not_offered_import))
        polar.importProblem?.let { ProblemText(it) }
        if (polar.rows.isEmpty()) SecondaryText(stringResource(R.string.polar_card_empty))
        polar.rows.forEach { row ->
            FetchedRowView(
                stringResource(sportLabel(row.sport)),
                row.startMs,
                row.endMs,
                row.distanceM,
                polarOutcomeText(row),
                usable,
                onAnyway = { actions.onAnyway(row.id) }.takeIf { row.canImportAnyway },
                onAgain = { actions.onAgain(row.id) }.takeIf { row.canImportAgain },
                onOpen = row.openRunId?.let { id -> { actions.onOpenRun(id) } },
            )
        }
    }
}

/** Run, walk or hike for Polar's sport of an exercise (the check takes only these). */
private fun sportLabel(sport: String): Int =
    when {
        sport.contains("WALKING", ignoreCase = true) -> R.string.session_walk
        sport.uppercase() in HIKES -> R.string.session_hike
        else -> R.string.session_run
    }

private val HIKES = setOf("HIKING", "MOUNTAINEERING")

@Composable
private fun polarOutcomeText(row: PolarRow): String =
    when (row.outcome) {
        FetchOutcomes.IMPORTED -> {
            stringResource(R.string.garmin_outcome_imported)
        }

        FetchOutcomes.SKIPPED_FAST -> {
            row.kmh?.let { stringResource(R.string.garmin_outcome_fast, it) }
                ?: stringResource(R.string.garmin_outcome_fast_plain)
        }

        FetchOutcomes.SKIPPED_DUPLICATE -> {
            row.overlapStartMs?.let { stringResource(R.string.garmin_outcome_duplicate, formatRunTime(it)) }
                ?: stringResource(R.string.polar_outcome_duplicate_plain)
        }

        FetchOutcomes.NO_GPS -> {
            stringResource(R.string.garmin_outcome_no_gps)
        }

        FetchOutcomes.STALE -> {
            stringResource(R.string.garmin_outcome_stale)
        }

        FetchOutcomes.UNREADABLE -> {
            stringResource(R.string.garmin_outcome_unreadable)
        }

        FetchOutcomes.DELETED -> {
            stringResource(R.string.garmin_outcome_deleted)
        }

        // NOT_IMPORTABLE, and whatever a newer server says
        else -> {
            stringResource(R.string.garmin_outcome_not_importable)
        }
    }
