package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.sync.SyncFailure
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.softShadow

/** Between the map's cards and the sides of the screen. */
val CARD_SIDES = 12.dp

/**
 * The home overlay on the map (concept, Look > Dock): the header with the month, my badge ([onYou]) and the scores (a
 * score opens that player's view through [onOpenPlayer], or the standings for a player without land), below them one
 * line each for a failed sync, runs waiting, last month's end (its standings through [onOpenSeason]) and land about to
 * age; the notices (the most important one, the rest behind "+N"; the first card for a new player last); and the
 * [Dock]. While a player view, a landmark card, a land story or land about to age is open its card takes the dock's place.
 * [onNoticesBottom] gets the room the header and the notices take from the top of the screen, [onHeaderBottom] that of
 * the header alone, without its fade into the map.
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
    onLandCardSpace: (Dp) -> Unit = {},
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
    /** Where the header ended last: a card open as this screen comes back has its height at once. */
    headerBottom: Dp = 0.dp,
) {
    val density = LocalDensity.current
    val story = ui.landStory
    val playerView = ui.playerView
    val landmark = ui.landmarkView
    var headerEnd by remember { mutableStateOf(headerBottom) }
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
                    Modifier.onGloballyPositioned {
                        headerEnd = with(density) { it.boundsInRoot().bottom.toDp() } - HEADER_FADE
                        onHeaderBottom(headerEnd)
                    },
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
                ).let {
                    val cardOpen = story != null || playerView != null || landmark != null || ui.aging.open
                    if (cardOpen) besideCard(it) else it
                },
                notices,
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = CARD_SIDES),
            )
        }
        // In the dock's place, over the gutter with the map's attribution and never over the header
        val card =
            Modifier
                .align(Alignment.BottomCenter)
                .padding(top = headerEnd.coerceAtLeast(0.dp))
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                ).padding(start = CARD_SIDES, end = CARD_SIDES, bottom = DOCK_GUTTER)
        if (landmark != null) {
            LandmarkViewCard(
                landmark,
                onClose = onCloseLandmark,
                onPropose = onProposeLandmark,
                onCardSpace = onLandmarkCardSpace,
                modifier = card,
                headerBottom = headerEnd,
            )
        } else if (playerView != null) {
            PlayerViewCard(
                playerView,
                standing = standingOf(score, playerView.player.id),
                actions = player,
                following =
                    ui.follows
                        ?.players
                        ?.takeIf { !playerView.player.isMe }
                        ?.contains(playerView.player.id),
                modifier = card,
                myName = ui.identity?.name.orEmpty(),
                headerBottom = headerEnd,
            )
        } else if (story != null) {
            LandStoryCard(
                story,
                onOpenRun = onOpenRun,
                onClose = onCloseLand,
                modifier = card,
                onCardSpace = onLandCardSpace,
            )
        } else if (ui.aging.open) {
            AgingCard(ui.aging.lands, ui.me.colorIndex, score.nowMs, aging, card, headerBottom = headerEnd)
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
        val others = told.size - 1
        val ha = formatHa(step.m2)
        val day = formatShortDay(step.atMs, score.nowMs)
        HeaderLine(
            R.drawable.ic_hourglass,
            // The day stays on one line
            stringResource(R.string.aging_chip, ha, step.percent, day.replace(' ', '\u00A0')),
            colors.aging,
            onClick = onOpenAging,
            more = if (others > 0) pluralStringResource(R.plurals.aging_more, others, others) else null,
            chevron = true,
            onClickLabel = stringResource(R.string.aging_open),
            spoken =
                if (others > 0) {
                    pluralStringResource(R.plurals.aging_step_more, others, ha, step.percent, day, others)
                } else {
                    stringResource(R.string.aging_step, ha, step.percent, day)
                },
        )
    }
}

/**
 * "Sync failed" (or that the server needs an update) in red with "Try again", also while it tries (so the line does not come and go); else the runs that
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
    var failing by remember { mutableStateOf(status as? SyncStatus.Failed) }
    LaunchedEffect(status) { if (!running) failing = status as? SyncStatus.Failed }
    val waiting = if (pending > 0) pluralStringResource(R.plurals.sync_pending, pending, pending) else null
    val failed = status as? SyncStatus.Failed ?: failing.takeIf { running }
    if (failed != null) {
        HeaderLine(
            R.drawable.ic_warning,
            stringResource(
                if (failed.reason == SyncFailure.OldServer) R.string.sync_old_server else R.string.sync_failed,
            ),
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
) = AskCard(stringResource(R.string.unauthorized), stringResource(R.string.join_again), onJoinAgain, modifier)

/** Location permission is missing; with "Open settings" when asking again will not help. */
@Composable
fun PermissionCard(
    problem: PermissionProblem,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) = AskCard(
    stringResource(R.string.permission_precise),
    stringResource(R.string.open_settings).takeIf { problem.openSettings },
    onOpenAppSettings,
    modifier,
)

/** A big round button while running: Resume in primary blue, Pause in white, Stop in ink. */
@Composable
fun RoundActionButton(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelColor: Color = LocalGebitesColors.current.surface,
) {
    Box(
        modifier
            .size(96.dp)
            .softShadow(CircleShape)
            .clip(CircleShape)
            .background(color, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // Shrinks to fit the circle with large fonts instead of clipping
        BasicText(
            label,
            Modifier.padding(horizontal = 10.dp),
            style = boardText(RoundLabelSize, FontWeight.W900).copy(color = labelColor, textAlign = TextAlign.Center),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = RoundLabelSize),
        )
    }
}

private val RoundLabelSize = 22.sp
