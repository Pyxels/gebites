package de.gebites.app.ui

import androidx.annotation.DrawableRes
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

internal val ImportCardShape = RoundedCornerShape(20.dp)
private val RowShape = RoundedCornerShape(14.dp)

/**
 * Import a run: from a GPX file, from Health Connect, or what the Garmin check (with a key) and the server's Polar
 * checks (when connected) found; without them "Connect Garmin" and "Connect Polar" (when the host offers it) open the
 * settings there ([onConnect]). Opaque over the map, like the leaderboard.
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.working) item(key = "working") { WorkingRow() }
            state.error?.let { error -> item(key = "error") { NoticeCard(errorMessage(error, state.noRouteApp)) } }
            item(key = "gpx") { GpxCard(enabled = !state.working, onChooseGpx) }
            item(key = "health") {
                HealthCard(state.health, !state.working, onInstallHealth, onAllowHealth, onRetryHealth, onSession)
            }
            if (!garmin.hasKey && !garmin.keyOnServer) {
                item(key = "connect") {
                    ConnectCard(
                        stringResource(R.string.import_connect_garmin),
                        onClick = { onConnect(SettingsPlace.Garmin) },
                    )
                }
            }
            if (polar.connectable) {
                item(key = "connect-polar") {
                    ConnectCard(
                        stringResource(R.string.polar_connect),
                        onClick = { onConnect(SettingsPlace.Polar) },
                    )
                }
            }
            if (garmin.hasKey) {
                item(key = "garmin") {
                    GarminCard(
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
                    FetchCard(garminServer, enabled = !state.working, garminServerActions)
                }
            }
            if (polar.connected) {
                item(key = "polar") { FetchCard(polar, enabled = !state.working, polarActions) }
            }
        }
    }
}

/** A back button and a title, as at the top of the opaque screens; [action] (a [HeaderButton]) sits at the end. */
@Composable
fun ScreenHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderButton(R.drawable.ic_back, stringResource(R.string.back), onBack)
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        action?.invoke()
    }
}

/** A round white 44 dp button with an icon, as in the header of the opaque screens. */
@Composable
fun HeaderButton(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(44.dp)
            .boardCard(colors, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(22.dp),
            tint = colors.ink,
        )
    }
}

/** How runs get in by themselves: a row that opens where a watch is connected ([label], "Connect Garmin"). */
@Composable
private fun ConnectCard(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .boardCard(colors, ImportCardShape)
            .clip(ImportCardShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_import), contentDescription = null, Modifier.size(22.dp), tint = colors.ink)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = colors.ink)
        Icon(
            painterResource(R.drawable.ic_chevron_end),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = colors.ink,
        )
    }
}

@Composable
private fun WorkingRow(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = colors.primary, strokeWidth = 3.dp)
        Text(stringResource(R.string.import_working), style = MaterialTheme.typography.titleMedium, color = colors.ink)
    }
}

@Composable
private fun GpxCard(
    enabled: Boolean,
    onChoose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, ImportCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CardTitle(R.drawable.ic_file, stringResource(R.string.import_gpx_title))
        // An action, so a button in the primary colour, as on the Health Connect card and in the web app
        PrimaryPillButton(stringResource(R.string.import_gpx_choose), onChoose, enabled = enabled, compact = true)
    }
}

@Composable
private fun HealthCard(
    health: HealthUi,
    enabled: Boolean,
    onInstall: () -> Unit,
    onAllow: () -> Unit,
    onRetry: () -> Unit,
    onSession: (HealthSession) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, ImportCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CardTitle(R.drawable.ic_heart, stringResource(R.string.health_title))
        when (health) {
            HealthUi.Checking -> {
                SecondaryText(stringResource(R.string.health_checking))
            }

            HealthUi.Unavailable -> {
                SecondaryText(stringResource(R.string.health_unavailable))
            }

            HealthUi.NeedsInstall -> {
                PrimaryPillButton(stringResource(R.string.health_install), onInstall, enabled = enabled, compact = true)
            }

            HealthUi.NeedsPermission -> {
                SecondaryText(stringResource(R.string.health_allow_hint))
                PrimaryPillButton(stringResource(R.string.health_allow), onAllow, enabled = enabled, compact = true)
            }

            HealthUi.Failed -> {
                SecondaryText(stringResource(R.string.health_failed))
                PrimaryPillButton(stringResource(R.string.health_retry), onRetry, enabled = enabled, compact = true)
            }

            is HealthUi.Sessions -> {
                if (health.sessions.isEmpty()) SecondaryText(stringResource(R.string.health_empty))
                health.sessions.forEach { SessionRow(it, enabled, onClick = { onSession(it.session) }) }
            }
        }
    }
}

@Composable
private fun SessionRow(
    item: HealthSessionUi,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val s = item.session
    val start = formatClock(s.startMs)
    val end = formatClock(s.endMs)
    val minutes = ((s.endMs - s.startMs) / MS_PER_MINUTE).toInt()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RowShape)
            .background(colors.ground, RowShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.session_row, stringResource(typeLabel(s.type)), start, end, minutes),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Text(
                s.source,
                style = boardText(12.sp, FontWeight.W700),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.imported || item.deleted) {
            Text(
                stringResource(if (item.deleted) R.string.health_deleted else R.string.health_imported),
                Modifier
                    .background(colors.surface, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = boardText(12.sp, FontWeight.W800),
                color = colors.inkSecondary,
            )
        } else {
            Icon(
                painterResource(R.drawable.ic_chevron_end),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.ink,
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
private fun GarminCard(
    garmin: GarminUi,
    enabled: Boolean,
    onAnyway: (Long) -> Unit,
    onAgain: (Long) -> Unit,
    onOpenRun: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, ImportCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CardTitle(R.drawable.ic_import, stringResource(R.string.garmin_title))
        SecondaryText(garminStatusText(garmin))
        if (garmin.rows.isEmpty()) SecondaryText(stringResource(R.string.garmin_card_empty))
        garmin.rows.forEach { row ->
            FetchedRowView(
                stringResource(garminTypeLabel(row.typeKey)),
                row.startMs,
                row.endMs,
                row.distanceM,
                garminOutcomeText(row),
                enabled,
                onAnyway = { onAnyway(row.id) }.takeIf { row.canImportAnyway },
                onAgain = { onAgain(row.id) }.takeIf { row.canImportAgain },
                onOpen = row.runId?.takeIf { row.outcome == GarminOutcome.Imported }?.let { { onOpenRun(it) } },
            )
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
    val colors = LocalGebitesColors.current
    val start = formatRunTime(startMs)
    val end = formatClock(endMs)
    val title =
        distanceM?.let { stringResource(R.string.garmin_row_distance, type, start, end, formatKm(it)) }
            ?: stringResource(R.string.garmin_row, type, start, end)
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RowShape)
            .background(colors.ground, RowShape)
            .then(
                if (onOpen != null) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
                } else {
                    Modifier
                },
            ).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                Text(
                    outcome,
                    style = boardText(12.sp, FontWeight.W700),
                    color = colors.inkSecondary,
                )
            }
            if (onOpen != null) {
                Icon(
                    painterResource(R.drawable.ic_chevron_end),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.ink,
                )
            }
        }
        if (onAnyway != null) {
            PrimaryPillButton(
                stringResource(R.string.garmin_import_anyway),
                onAnyway,
                enabled = enabled,
                compact = true,
            )
        }
        if (onAgain != null) {
            PrimaryPillButton(
                stringResource(R.string.garmin_import_again),
                onAgain,
                enabled = enabled,
                compact = true,
            )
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

@Composable
internal fun CardTitle(
    icon: Int,
    title: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.ink)
        Text(title, style = boardText(17.sp, FontWeight.W900), color = colors.ink)
    }
}

@Composable
internal fun SecondaryText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodyLarge,
        color = LocalGebitesColors.current.inkSecondary,
    )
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
    val colors = LocalGebitesColors.current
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
    AlertDialog(
        onDismissRequest = onCancel,
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.import_button)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
        title = { Text(text) },
        containerColor = colors.surface,
    )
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
