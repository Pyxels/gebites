package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.flatShadow

/** Between the map's cards and the sides of the screen. */
val CARD_SIDES = 12.dp

/**
 * The home overlay on the map (concept, Look > Dock): the header with the month, my badge ([onYou]) and the scores (a
 * score opens that player's view through [onOpenPlayer], or the standings for a player without land), below them one
 * line each for a failed sync, runs waiting, last month's end (its standings through [onOpenSeason]) and land about to
 * age; the notices (the most important one, the rest behind "+N"; the first card for a new player last); and the
 * [Dock]. While a player view, a landmark card, a land story or land about to age is open its card takes the dock's place.
 * [onNoticesBottom] gets the room the header and the notices take from the top of the screen, [onHeaderBottom] that of
 * the header alone.
 */
@Composable
fun MapScreen(
    ui: UiState,
    score: ScoreUi,
    onOpenRunMenu: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onSyncTap: () -> Unit,
    notices: NoticeActions,
    modifier: Modifier = Modifier,
    onYou: () -> Unit = {},
    onOpenRun: (RunTarget) -> Unit = {},
    onCloseLand: () -> Unit = {},
    onCloseLandmark: () -> Unit = {},
    onProposeLandmark: () -> Unit = {},
    onOpenLandmarks: () -> Unit = {},
    onLandmarkCardSpace: (Dp) -> Unit = {},
    player: PlayerViewActions = PlayerViewActions(),
    onOpenHistory: () -> Unit = {},
    onOpenPlayer: (String) -> Unit = {},
    onOpenSeason: (String) -> Unit = {},
    onHowItWorks: () -> Unit = {},
    onMyLocation: (lon: Double, lat: Double) -> Unit = { _, _ -> },
    onOpenAging: () -> Unit = {},
    aging: AgingCardActions = AgingCardActions(),
    onNoticesBottom: (Dp) -> Unit = {},
    onHeaderBottom: (Dp) -> Unit = {},
) {
    val density = LocalDensity.current
    Box(modifier.fillMaxSize()) {
        Column(Modifier.onGloballyPositioned { onNoticesBottom(with(density) { it.boundsInRoot().bottom.toDp() }) }) {
            MapHeader(
                season = score.current.season,
                nowMs = score.nowMs,
                rows = score.current.rows,
                me = ui.me,
                myName = ui.identity?.name.orEmpty(),
                live = true,
                onYou = onYou,
                onHowItWorks = onHowItWorks,
                modifier =
                    Modifier.onGloballyPositioned { onHeaderBottom(with(density) { it.boundsInRoot().bottom.toDp() }) },
                onOpen = { if (scoreOpensPlayer(it)) onOpenPlayer(it.owner.id) else onOpenLeaderboard() },
                syncing = ui.syncStatus == SyncStatus.Running,
                loading = ui.scoresLoading(score),
            ) {
                MapLines(ui, score, onSyncTap, onOpenSeason, onOpenAging)
            }
            NoticeStack(
                mapNotices(
                    unauthorized = ui.syncStatus == SyncStatus.Unauthorized,
                    update = ui.update,
                    permission = ui.permissionProblem,
                    joinRequests = ui.joinRequests,
                    message = ui.message,
                    monthStart = ui.monthStart,
                    welcome = ui.showsWelcome,
                    news = ui.news,
                    whatsNew = ui.whatsNew,
                ),
                notices,
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = CARD_SIDES),
            )
        }
        val story = ui.landStory
        val playerView = ui.playerView
        val landmark = ui.landmarkView
        // In the dock's place, over the gutter with the map's attribution
        val card =
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = CARD_SIDES, end = CARD_SIDES, bottom = DOCK_GUTTER)
        if (landmark != null) {
            LandmarkViewCard(
                landmark,
                onClose = onCloseLandmark,
                onPropose = onProposeLandmark,
                onCardSpace = onLandmarkCardSpace,
                modifier = card,
            )
        } else if (playerView != null) {
            PlayerViewCard(
                playerView,
                standing = standingOf(score, playerView.player.id),
                actions = player,
                following = ui.follows?.takeIf { !playerView.player.isMe }?.contains(playerView.player.id),
                modifier = card,
            )
        } else if (story != null) {
            LandStoryCard(story, onOpenRun = onOpenRun, onClose = onCloseLand, modifier = card)
        } else if (ui.aging.open) {
            AgingCard(ui.aging.lands, ui.me.colorIndex, score.nowMs, aging, card)
        } else {
            Dock(
                votes = ui.landmarkVotes,
                historyEnabled = ui.historyAvailable,
                onOpenLandmarks = onOpenLandmarks,
                onOpenHistory = onOpenHistory,
                onOpenLeaderboard = onOpenLeaderboard,
                onOpenRunMenu = onOpenRunMenu,
                onMyLocation = onMyLocation,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** The lines under the score, each only while it has something to say. */
@Composable
private fun MapLines(
    ui: UiState,
    score: ScoreUi,
    onSync: () -> Unit,
    onOpenSeason: (String) -> Unit,
    onOpenAging: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    SyncLine(ui.syncStatus, ui.pendingCount, onSync)
    score.provisional?.let { past ->
        HeaderLine(
            R.drawable.ic_clock,
            stringResource(
                R.string.season_provisional_pill,
                formatMonth(past.season),
                formatCountdown(countdown(past.season.finalAtMs - score.nowMs)),
            ),
            colors.primary,
            onClick = { onOpenSeason(past.season.key) },
            onClickLabel = stringResource(R.string.standings_open),
        )
    }
    // The new month's card says it too
    val told = ui.aging.told
    told.firstOrNull()?.step?.takeIf { ui.monthStart?.nextAging == null }?.let { step ->
        val more = (told.size - 1).takeIf { it > 0 }?.let { stringResource(R.string.aging_more, it) }
        val day = formatShortDay(step.atMs, score.nowMs)
        HeaderLine(
            R.drawable.ic_hourglass,
            stringResource(R.string.aging_chip, formatHa(step.m2), step.percent, day),
            colors.aging,
            onClick = onOpenAging,
            more = more,
            chevron = true,
            onClickLabel = stringResource(R.string.aging_open),
            spoken =
                listOfNotNull(
                    stringResource(R.string.aging_step, formatHa(step.m2), step.percent, day),
                    more,
                ).joinToString(" "),
        )
    }
}

/**
 * "Sync failed" in red with "Try again", also while it tries (so the line does not come and go); else the runs that
 * wait for their upload, and a tap syncs now. Nothing while all is well: the ring around my badge shows a sync.
 */
@Composable
private fun SyncLine(
    status: SyncStatus,
    pending: Int,
    onSync: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val running = status == SyncStatus.Running
    var failing by remember { mutableStateOf(status is SyncStatus.Failed) }
    LaunchedEffect(status) { if (!running) failing = status is SyncStatus.Failed }
    val waiting = if (pending > 0) pluralStringResource(R.plurals.sync_pending, pending, pending) else null
    if (status is SyncStatus.Failed || (running && failing)) {
        HeaderLine(
            R.drawable.ic_warning,
            stringResource(R.string.sync_failed),
            colors.danger,
            onClick = onSync,
            more = waiting,
            action = stringResource(if (running) R.string.sync_trying else R.string.sync_try_again),
            enabled = !running,
        )
    } else if (waiting != null) {
        HeaderLine(
            R.drawable.ic_hourglass,
            waiting,
            colors.inkSecondary,
            onClick = onSync,
            onClickLabel = stringResource(R.string.sync_now),
        )
    }
}

/** The server answered 401: this phone's account is gone there. */
@Composable
internal fun UnauthorizedCard(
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
        // Shrinks to fit the circle with large fonts instead of clipping
        BasicText(
            label,
            Modifier.padding(horizontal = 10.dp),
            style = ButtonTextStyle.copy(color = labelColor, textAlign = TextAlign.Center),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = ButtonTextStyle.fontSize),
        )
    }
}
