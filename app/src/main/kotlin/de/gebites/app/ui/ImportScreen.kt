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
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val ImportCardShape = RoundedCornerShape(20.dp)
private val RowShape = RoundedCornerShape(14.dp)

/** Import a run: from a GPX file or from Health Connect. Opaque over the map, like the leaderboard. */
@Composable
fun ImportScreen(
    state: ImportUi,
    onBack: () -> Unit,
    onChooseGpx: () -> Unit,
    onInstallHealth: () -> Unit,
    onAllowHealth: () -> Unit,
    onRetryHealth: () -> Unit,
    onSession: (HealthSession) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    state.confirm?.let { ImportConfirmDialog(it, onConfirm, onCancel) }
    HeaderedScreen(stringResource(R.string.import_title), onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "hint") {
                Text(
                    stringResource(R.string.import_hint),
                    Modifier
                        .fillMaxWidth()
                        .boardCard(colors)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                )
            }
            if (state.working) item(key = "working") { WorkingRow() }
            state.error?.let { error -> item(key = "error") { NoticeCard(errorMessage(error, state.noRouteApp)) } }
            item(key = "gpx") { GpxCard(enabled = !state.working, onChooseGpx) }
            item(key = "health") {
                HealthCard(state.health, !state.working, onInstallHealth, onAllowHealth, onRetryHealth, onSession)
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
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RowShape)
                .background(colors.ground, RowShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onChoose)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.import_gpx_choose),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_end),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.ink,
            )
        }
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
                PillButton(stringResource(R.string.health_install), enabled, onInstall)
            }

            HealthUi.NeedsPermission -> {
                SecondaryText(stringResource(R.string.health_allow_hint))
                PillButton(stringResource(R.string.health_allow), enabled, onAllow)
            }

            HealthUi.Failed -> {
                SecondaryText(stringResource(R.string.health_failed))
                PillButton(stringResource(R.string.health_retry), enabled, onRetry)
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

@Composable
private fun CardTitle(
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
private fun SecondaryText(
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

/** A primary blue pill button. */
@Composable
fun PillButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(colors.primary)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = colors.surface)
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
    }
