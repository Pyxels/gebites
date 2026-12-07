package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.BuildConfig
import de.gebites.app.R
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
import de.gebites.core.score.Season
import de.gebites.core.version.Verdict

private val LandCardShape = RoundedCornerShape(20.dp)
private val StripCardShape = RoundedCornerShape(18.dp)

/**
 * The home overlay on the map: the standings strip, the season pill, notices, and the bottom bar; while a land story
 * is open its card instead of the bottom bar.
 */
@Composable
fun MapScreen(
    ui: UiState,
    score: ScoreUi,
    onRun: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onSyncTap: () -> Unit,
    onJoinAgain: () -> Unit,
    onChangeColor: () -> Unit,
    onAcceptJoin: (String) -> Unit,
    onDeclineJoin: (String) -> Unit,
    onDownloadUpdate: () -> Unit,
    onLaterUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRun: (String) -> Unit = {},
    onCloseLand: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
) {
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StandingsStrip(score.strip, onChangeColor)
            Row(
                Modifier.align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SeasonPill(score.current.season)
                HistoryPill(enabled = ui.historyAvailable, onClick = onOpenHistory)
            }
            SyncChip(ui.syncStatus, ui.pendingCount, onSyncTap, Modifier.align(Alignment.CenterHorizontally))
            if (ui.syncStatus == SyncStatus.Unauthorized) UnauthorizedCard(onJoinAgain)
            (ui.update as? Verdict.UpdateAvailable)?.let {
                UpdateCard(it.latest, BuildConfig.VERSION_NAME, onDownloadUpdate, onLaterUpdate)
            }
            ui.permissionProblem?.let { PermissionCard(it, onOpenAppSettings) }
            ui.message?.let { MessageCard(it) }
            ui.joinRequests.forEach { r ->
                JoinRequestCard(r, onAccept = { onAcceptJoin(r.id) }, onDecline = { onDeclineJoin(r.id) })
            }
        }
        val story = ui.landStory
        if (story != null) {
            LandStoryCard(
                story,
                onOpenRun = onOpenRun,
                onClose = onCloseLand,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        // As high as the bottom bar, clear of the map's attribution
                        .padding(start = 14.dp, end = 14.dp, bottom = 26.dp),
            )
        } else {
            BottomBar(ui.territory.myAreaM2, onRun, onOpenLeaderboard, onOpenImport)
        }
    }
}

/** Land, Run and Standings, with Import stacked above Standings. */
@Composable
private fun BoxScope.BottomBar(
    myAreaM2: Double,
    onRun: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenImport: () -> Unit,
) {
    Row(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LandCard(myAreaM2)
        RunButton(onRun)
        StandingsButton(onOpenLeaderboard)
    }
    // Stacked 10 dp above the Standings button (centred in the 96 dp row 26 dp up, so its top is 106 dp up)
    ImportPill(
        onOpenImport,
        Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 18.dp, bottom = 116.dp),
    )
}

private val ImportPillShape = RoundedCornerShape(20.dp)

/** "Import": opens the Import screen. */
@Composable
private fun ImportPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .size(width = 104.dp, height = 40.dp)
            .boardCard(colors, ImportPillShape)
            .clip(ImportPillShape)
            .clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_import),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = colors.ink,
        )
        Text(stringResource(R.string.import_button), style = boardText(12.sp, FontWeight.W800), color = colors.ink)
    }
}

private const val STRIP_SLOTS = 3

/** The standings strip: three cards; my own changes my colour on a tap when [onChangeColor] is given. */
@Composable
fun StandingsStrip(
    strip: List<StandingUi>,
    onChangeColor: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(STRIP_SLOTS) { i ->
            val standing = strip.getOrNull(i)
            if (standing != null) {
                StandingCard(standing, onChangeColor, Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** One player in the strip: rank, name and compact points; my own card has a blue border (and changes my colour). */
@Composable
private fun StandingCard(
    standing: StandingUi,
    onChangeColor: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val me = standing.owner.isMe
    val shadow = if (me) colors.primary.copy(alpha = 0.30f) else colors.ink.copy(alpha = 0.10f)
    Row(
        modifier
            .flatShadow(3.dp, shadow, StripCardShape)
            .background(colors.surface, StripCardShape)
            .blocksMap()
            .then(if (me) Modifier.border(2.dp, colors.primary, StripCardShape) else Modifier)
            .then(
                if (me && onChangeColor != null) {
                    Modifier
                        .clip(StripCardShape)
                        .clickable(
                            onClickLabel = stringResource(R.string.change_color),
                            role = Role.Button,
                            onClick = onChangeColor,
                        )
                } else {
                    Modifier
                },
            ).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RankCircle(standing.rank, standing.owner)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                ownerName(standing.owner),
                style = boardText(12.sp, FontWeight.W700),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatPointsCompact(standing.pointsTenths),
                style = boardText(17.sp, FontWeight.W900),
                color = colors.ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun SeasonPill(
    season: Season,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.season_pill, formatMonth(season)),
        modifier
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(colors.surface, CircleShape)
            .blocksMap()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/**
 * "History": opens the map's history; greyed out while there is no claim to look back on. In history it shows
 * [selected] (filled in ink) in the same place, and a tap closes history again.
 */
@Composable
fun HistoryPill(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val tint =
        when {
            selected -> colors.surface
            enabled -> colors.ink
            else -> colors.inkSecondary.copy(alpha = 0.5f)
        }
    Row(
        modifier
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(if (selected) colors.ink else colors.surface, CircleShape)
            .blocksMap()
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (selected) Modifier.semantics { this.selected = true } else Modifier)
            .padding(start = 10.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_history), contentDescription = null, Modifier.size(15.dp), tint = tint)
        Text(stringResource(R.string.history), style = boardText(12.sp, FontWeight.W800), color = tint)
    }
}

/** The sync state, only when there is something to say; a tap syncs now. */
@Composable
private fun SyncChip(
    status: SyncStatus,
    pending: Int,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val text =
        when {
            status == SyncStatus.Running -> {
                stringResource(R.string.sync_running)
            }

            status is SyncStatus.Offline && pending > 0 -> {
                pluralStringResource(R.plurals.sync_offline_pending, pending, pending)
            }

            status is SyncStatus.Offline -> {
                stringResource(R.string.sync_offline)
            }

            status == SyncStatus.Idle && pending > 0 -> {
                pluralStringResource(R.plurals.sync_pending, pending, pending)
            }

            else -> {
                return
            }
        }
    Text(
        text,
        modifier
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(colors.surface, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.ink,
    )
}

/** The server answered 401: this phone's account is gone there. */
@Composable
private fun UnauthorizedCard(
    onJoinAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(stringResource(R.string.unauthorized), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        TextButton(onClick = onJoinAgain, Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.join_again), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** My land now, for example "186 ha / your land". */
@Composable
private fun LandCard(
    areaM2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .size(width = 104.dp, height = 64.dp)
            .boardCard(colors, LandCardShape),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.ha_value, formatHa(areaM2)),
            style = boardText(19.sp, FontWeight.W900),
            color = colors.ink,
            maxLines = 1,
        )
        Text(stringResource(R.string.your_land), style = boardText(12.sp, FontWeight.W700), color = colors.inkSecondary)
    }
}

@Composable
private fun StandingsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .size(width = 104.dp, height = 64.dp)
            .boardCard(colors, LandCardShape)
            .clip(LandCardShape)
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(R.drawable.ic_standings),
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = colors.ink,
        )
        Text(stringResource(R.string.standings), style = boardText(12.sp, FontWeight.W800), color = colors.ink)
    }
}

/** Location permission is missing; with "Open settings" when asking again will not help. */
@Composable
fun PermissionCard(
    problem: PermissionProblem,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(
            stringResource(R.string.permission_precise),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        if (problem.openSettings) {
            TextButton(onClick = onOpenAppSettings, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.open_settings), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** A one-shot notice card. */
@Composable
fun MessageCard(
    message: UiMessage,
    modifier: Modifier = Modifier,
) {
    val text =
        when (message) {
            UiMessage.TooShort -> {
                stringResource(R.string.run_too_short)
            }

            UiMessage.SaveFailed -> {
                stringResource(R.string.run_save_failed)
            }

            UiMessage.StartFailed -> {
                stringResource(R.string.run_start_failed)
            }

            UiMessage.ColorChangeFailed -> {
                stringResource(R.string.error_color_change)
            }

            is UiMessage.LandTaken -> {
                if (message.takers == 1) {
                    val pairFormat = stringResource(R.string.names_pair)
                    val names =
                        joinNames(message.names) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
                    stringResource(
                        R.string.land_taken_by,
                        names.ifEmpty { stringResource(R.string.land_taken_someone) },
                        formatHa(message.m2),
                    )
                } else {
                    pluralStringResource(
                        R.plurals.land_taken_many,
                        message.takers,
                        message.takers,
                        formatHa(message.m2),
                    )
                }
            }

            UiMessage.Disputed -> {
                stringResource(R.string.disputed_message)
            }

            UiMessage.DisputeClosed -> {
                stringResource(R.string.dispute_closed_message)
            }

            UiMessage.RunDeleted -> {
                stringResource(R.string.run_deleted_message)
            }

            UiMessage.DeleteClosed -> {
                stringResource(R.string.delete_closed_message)
            }

            UiMessage.DeleteOffline -> {
                stringResource(R.string.delete_offline_message)
            }

            UiMessage.DisputeFailed, UiMessage.JoinFailed, UiMessage.DeleteFailed -> {
                stringResource(R.string.dispute_failed_message)
            }

            UiMessage.JoinSent -> {
                stringResource(R.string.join_sent_message)
            }

            UiMessage.JoinAccepted -> {
                stringResource(R.string.join_accepted_message)
            }

            UiMessage.JoinDeclined -> {
                stringResource(R.string.join_declined_message)
            }

            UiMessage.JoinClosed -> {
                stringResource(R.string.join_closed_message)
            }

            UiMessage.JoinNotPossible -> {
                stringResource(R.string.join_not_possible_message)
            }
        }
    NoticeCard(text, modifier)
}

/** A white card with one notice. */
@Composable
fun NoticeCard(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        style = MaterialTheme.typography.titleMedium,
        color = colors.ink,
    )
}

/** The big round button of the Board look: Run in primary blue, Stop in ink. */
@Composable
fun RoundActionButton(
    label: String,
    color: Color,
    shadow: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelColor: Color = LocalGebitesColors.current.surface,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(96.dp)
            .flatShadow(6.dp, shadow, CircleShape)
            .background(color, CircleShape)
            .border(5.dp, colors.surface, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ButtonTextStyle, color = labelColor)
    }
}

@Composable
private fun RunButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    RoundActionButton(
        label = stringResource(R.string.run),
        color = colors.primary,
        shadow = colors.primary.copy(alpha = 0.35f),
        onClick = onClick,
        modifier = modifier,
    )
}
