package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.imports.HealthSession
import de.gebites.app.imports.ImportError
import de.gebites.app.imports.ImportWarning
import de.gebites.app.imports.SessionType
import de.gebites.app.imports.garmin.GarminOutcome
import de.gebites.app.imports.garmin.GarminRow
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

/**
 * Import a run: from a GPX file, from Health Connect, or what the Garmin check (with a key) and the server's Polar
 * checks (when connected) found; without them "Connect Garmin" and "Connect Polar" (when the host offers it) open the
 * settings there ([onConnect]).
 */
@Composable
fun ImportScreen(
    state: ImportUi,
    garmin: GarminUi,
    onBack: () -> Unit,
    onChooseGpx: () -> Unit,
    onInstallHealth: () -> Unit,
    onAllowHealth: () -> Unit,
    onRetryHealth: () -> Unit,
    onSession: (HealthSession) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onGarminAnyway: (Long) -> Unit,
    onGarminAgain: (Long) -> Unit,
    onOpenRun: (String) -> Unit,
    onConnect: (SettingsPlace) -> Unit,
    polar: FetchUi,
    polarActions: FetchActions,
    garminServer: FetchUi,
    garminServerActions: FetchActions,
    modifier: Modifier = Modifier,
) {
    state.confirm?.let { ImportConfirmDialog(it, onConfirm, onCancel) }
    for ((fetch, actions) in listOf(polar to polarActions, garminServer to garminServerActions)) {
        if (fetch.confirmAgain != null) {
            ImportConfirmDialog(ImportWarning.DeletedBefore, actions.onConfirmAgain, actions.onCancelAgain)
        }
    }
    HeaderedScreen(stringResource(R.string.import_title), onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (state.working) item(key = "working") { WorkingRow() }
            state.error?.let { error -> item(key = "error") { NoticeCard(errorMessage(error, state.noRouteApp)) } }
            item(key = "gpx") {
                BigButton(
                    stringResource(R.string.import_gpx_choose),
                    onChooseGpx,
                    Modifier.fillMaxWidth(),
                    icon = R.drawable.ic_file,
                    enabled = !state.working,
                )
            }
            item(key = "health") {
                HealthSection(state.health, !state.working, onInstallHealth, onAllowHealth, onRetryHealth, onSession)
            }
            val connectGarmin = !garmin.hasKey && !garmin.keyOnServer
            if (connectGarmin || polar.connectable) {
                item(key = "connect") {
                    Block {
                        if (connectGarmin) {
                            item { ConnectRow(R.string.import_connect_garmin) { onConnect(SettingsPlace.Garmin) } }
                        }
                        if (polar.connectable) {
                            item { ConnectRow(R.string.polar_connect) { onConnect(SettingsPlace.Polar) } }
                        }
                    }
                }
            }
            if (garmin.hasKey) {
                item(key = "garmin") {
                    GarminSection(
                        garmin,
                        enabled = !state.working && !garmin.busy,
                        onGarminAnyway,
                        onGarminAgain,
                        onOpenRun,
                    )
                }
            }
            // My Garmin key on the server: what it found, in place of this phone's own checks
            if (garmin.keyOnServer && garminServer.connected) {
                item(key = "garmin-server") {
                    FetchSection(garminServer, enabled = !state.working, garminServerActions)
                }
            }
            if (polar.connected) {
                item(key = "polar") { FetchSection(polar, enabled = !state.working, polarActions) }
            }
        }
    }
}

/** How runs get in by themselves: a row that opens where a watch is connected ([label], "Connect Garmin"). */
@Composable
private fun ConnectRow(
    @StringRes label: Int,
    onClick: () -> Unit,
) = BlockRow(stringResource(label), icon = R.drawable.ic_import, onClick = onClick, chevron = true)

@Composable
private fun WorkingRow(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = colors.primary, strokeWidth = 3.dp)
        Text(stringResource(R.string.import_working), style = boardText(16.sp, FontWeight.W800), color = colors.ink)
    }
}

/** The runs, walks and hikes other apps put into Health Connect, or the way to them. */
@Composable
private fun HealthSection(
    health: HealthUi,
    enabled: Boolean,
    onInstall: () -> Unit,
    onAllow: () -> Unit,
    onRetry: () -> Unit,
    onSession: (HealthSession) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.health_title))
        Block {
            when (health) {
                HealthUi.Checking -> {
                    item { SectionNote(stringResource(R.string.health_checking)) }
                }

                HealthUi.Unavailable -> {
                    item { SectionNote(stringResource(R.string.health_unavailable)) }
                }

                HealthUi.NeedsInstall -> {
                    item { WayRow(null, R.string.health_install, onInstall, enabled) }
                }

                HealthUi.NeedsPermission -> {
                    item { WayRow(R.string.health_allow_hint, R.string.health_allow, onAllow, enabled) }
                }

                HealthUi.Failed -> {
                    item { WayRow(R.string.health_failed, R.string.health_retry, onRetry, enabled) }
                }

                is HealthUi.Sessions -> {
                    if (health.sessions.isEmpty()) item { SectionNote(stringResource(R.string.health_empty)) }
                    health.sessions.forEach { session ->
                        item { SessionRow(session, enabled, onClick = { onSession(session.session) }) }
                    }
                }
            }
        }
    }
}

/** A line of a block that only says something. */
@Composable
internal fun SectionNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
        style = boardText(16.sp, FontWeight.W600),
        color = LocalGebitesColors.current.inkSecondary,
    )
}

/** What stands before the sessions ([text]) and the button that goes on ([action]). */
@Composable
private fun WayRow(
    @StringRes text: Int?,
    @StringRes action: Int,
    onAction: () -> Unit,
    enabled: Boolean,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        text?.let {
            Text(
                stringResource(it),
                style = boardText(16.sp, FontWeight.W600),
                color = LocalGebitesColors.current.inkSecondary,
            )
        }
        SmallButton(stringResource(action), onAction, enabled = enabled)
    }
}

@Composable
private fun SessionRow(
    item: HealthSessionUi,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val s = item.session
    val minutes = ((s.endMs - s.startMs) / MS_PER_MINUTE).toInt()
    val gone = item.imported || item.deleted
    BlockRow(
        stringResource(
            R.string.session_row,
            stringResource(typeLabel(s.type)),
            formatClock(s.startMs),
            formatClock(s.endMs),
            minutes,
        ),
        text = s.source,
        onClick = onClick,
        enabled = enabled,
        chevron = !gone,
    ) {
        if (gone) {
            RunPill(
                stringResource(if (item.deleted) R.string.health_deleted else R.string.health_imported),
                onPale = true,
            )
        }
    }
}

private const val MS_PER_MINUTE = 60_000L

/**
 * What the Garmin check found in the last 8 days: imported (a tap opens the run), skipped with Import anyway, or
 * why it was not imported. The status line on top as in the settings.
 */
@Composable
private fun GarminSection(
    garmin: GarminUi,
    enabled: Boolean,
    onAnyway: (Long) -> Unit,
    onAgain: (Long) -> Unit,
    onOpenRun: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.garmin_title))
        Block {
            item { SectionNote(garminStatusText(garmin)) }
            if (garmin.rows.isEmpty()) item { SectionNote(stringResource(R.string.garmin_card_empty)) }
            garmin.rows.forEach { row ->
                item {
                    FetchedRowView(
                        stringResource(garminTypeLabel(row.typeKey)),
                        row.startMs,
                        row.endMs,
                        row.distanceM,
                        garminOutcomeText(row),
                        enabled,
                        onAnyway = { onAnyway(row.id) }.takeIf { row.canImportAnyway },
                        onAgain = { onAgain(row.id) }.takeIf { row.canImportAgain },
                        onOpen =
                            row.runId?.takeIf { row.outcome == GarminOutcome.Imported }?.let { { onOpenRun(it) } },
                    )
                }
            }
        }
    }
}

/**
 * A run fetched from a watch maker's service ([type]: run, walk or hike) with what became of it ([outcome]); a tap
 * opens its run ([onOpen]), and Import anyway or Import again show when they are possible.
 */
@Composable
internal fun FetchedRowView(
    type: String,
    startMs: Long,
    endMs: Long,
    distanceM: Double?,
    outcome: String,
    enabled: Boolean,
    onAnyway: (() -> Unit)?,
    onAgain: (() -> Unit)?,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val start = formatRunTime(startMs)
    val end = formatClock(endMs)
    val title =
        distanceM?.let { stringResource(R.string.garmin_row_distance, type, start, end, formatKm(it)) }
            ?: stringResource(R.string.garmin_row, type, start, end)
    Column(modifier.fillMaxWidth()) {
        BlockRow(title, text = outcome, onClick = onOpen, enabled = enabled || onOpen == null, chevron = onOpen != null)
        for ((label, action) in listOf(
            R.string.garmin_import_anyway to onAnyway,
            R.string.garmin_import_again to onAgain,
        )) {
            action?.let {
                SmallButton(
                    stringResource(label),
                    it,
                    Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
                    enabled = enabled,
                )
            }
        }
    }
}

/** Run, walk or hike for a Garmin activity type (the check takes only these). */
private fun garminTypeLabel(typeKey: String): Int =
    when {
        typeKey.contains("walk") -> R.string.session_walk
        typeKey == "hiking" || typeKey == "mountaineering" -> R.string.session_hike
        else -> R.string.session_run
    }

@Composable
private fun garminOutcomeText(row: GarminRow): String =
    when (row.outcome) {
        GarminOutcome.Imported -> {
            stringResource(R.string.garmin_outcome_imported)
        }

        GarminOutcome.SkippedFast -> {
            row.kmh?.let { stringResource(R.string.garmin_outcome_fast, it) }
                ?: stringResource(R.string.garmin_outcome_fast_plain)
        }

        GarminOutcome.SkippedDuplicate -> {
            row.overlapStartMs?.let { stringResource(R.string.garmin_outcome_duplicate, formatRunTime(it)) }
                ?: stringResource(R.string.garmin_outcome_duplicate_plain)
        }

        GarminOutcome.NoGps -> {
            stringResource(R.string.garmin_outcome_no_gps)
        }

        GarminOutcome.Stale -> {
            stringResource(R.string.garmin_outcome_stale)
        }

        GarminOutcome.Unreadable -> {
            stringResource(R.string.garmin_outcome_unreadable)
        }

        GarminOutcome.NotImportable -> {
            stringResource(R.string.garmin_outcome_not_importable)
        }

        GarminOutcome.Deleted -> {
            stringResource(R.string.garmin_outcome_deleted)
        }
    }

private fun typeLabel(type: SessionType): Int =
    when (type) {
        SessionType.Run -> R.string.session_run
        SessionType.Walk -> R.string.session_walk
        SessionType.Hike -> R.string.session_hike
    }

/** Import or Cancel for a run that looks like a ride, or like a run of mine already on the phone. */
@Composable
private fun ImportConfirmDialog(
    warning: ImportWarning,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val text =
        when (warning) {
            is ImportWarning.Fast -> {
                stringResource(R.string.import_fast_confirm, warning.kmh)
            }

            is ImportWarning.Duplicate -> {
                stringResource(
                    R.string.import_duplicate_confirm,
                    formatRunTime(warning.startedAtMs),
                )
            }

            ImportWarning.DeletedBefore -> {
                stringResource(R.string.import_deleted_confirm)
            }
        }
    AppDialog(
        stringResource(R.string.import_title),
        onCancel,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onCancel)
            DialogButton(stringResource(R.string.import_button), onConfirm, look = ButtonLook.MAIN)
        },
    ) { DialogText(text) }
}

/** The text for [error]; no route names the app that wrote the session ([app]) when known. */
@Composable
private fun errorMessage(
    error: ImportError,
    app: String?,
): String =
    when {
        error != ImportError.NoRoute -> stringResource(errorText(error))
        app != null -> stringResource(R.string.import_error_no_route_app, app)
        else -> stringResource(R.string.import_error_no_route)
    }

private fun errorText(error: ImportError): Int =
    when (error) {
        ImportError.TooLarge -> R.string.import_error_too_large
        ImportError.NotGpx -> R.string.import_error_not_gpx
        ImportError.NoTrack -> R.string.import_error_no_track
        ImportError.NoTimes -> R.string.import_error_no_times
        ImportError.TooFewPoints -> R.string.import_error_too_few
        ImportError.TooManyPoints -> R.string.import_error_too_many
        ImportError.TooManySegments -> R.string.import_error_too_many_segments
        ImportError.OutOfRange -> R.string.import_error_out_of_range
        ImportError.TooLong -> R.string.import_error_too_long
        ImportError.Stale -> R.string.stale_import
        ImportError.FromFuture -> R.string.import_error_future
        ImportError.ReadFailed -> R.string.import_error_read
        ImportError.SaveFailed -> R.string.import_error_save
        ImportError.NoRoute -> R.string.import_error_no_route
        ImportError.RouteDenied -> R.string.import_error_route_denied
        ImportError.HealthFailed -> R.string.import_error_health
        ImportError.Deleted -> R.string.import_error_deleted
        ImportError.DeletePending -> R.string.import_error_delete_pending
        ImportError.NotFit -> R.string.import_error_not_fit
        ImportError.GarminFailed -> R.string.import_error_garmin
    }
