package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
 * The home overlay on the map: the standings strip (a tap opens the standings), the season pill (it opens "How it
 * works") and the History pill (and [feedback], the Feedback button in feedback mode; in the first 48 hours of a
 * month last month's "provisional", which opens its standings through [onOpenSeason]), the sync chip, the notices
 * (the most important one, the rest behind "+N"; the first card for a new player last), and the bottom bar; while a
 * player view, a landmark card or a land story is open its card instead of the bottom bar.
 */
@Composable
fun MapScreen(
    ui: UiState,
    score: ScoreUi,
    onRun: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenImport: () -> Unit,
    onSyncTap: () -> Unit,
    notices: NoticeActions,
    modifier: Modifier = Modifier,
    onOpenRun: (RunTarget) -> Unit = {},
    onCloseLand: () -> Unit = {},
    onCloseLandmark: () -> Unit = {},
    onProposeLandmark: () -> Unit = {},
    onOpenLandmarks: () -> Unit = {},
    onLandmarkCardSpace: (Dp) -> Unit = {},
    player: PlayerViewActions = PlayerViewActions(),
    onOpenHistory: () -> Unit = {},
    onOpenSeason: (String) -> Unit = {},
    onHowItWorks: () -> Unit = {},
    feedback: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StandingsStrip(score.strip, onOpenLeaderboard)
            PillRow(Modifier.align(Alignment.CenterHorizontally)) {
                SeasonPill(score.current.season, onClick = onHowItWorks)
                score.provisional?.let { past -> ProvisionalPill(past.season, { onOpenSeason(past.season.key) }) }
                HistoryPill(enabled = ui.historyAvailable, onClick = onOpenHistory)
                feedback?.invoke()
            }
            SyncChip(
                ui.syncStatus,
                ui.pendingCount,
                onSyncTap,
                Modifier.align(Alignment.CenterHorizontally),
                loadingMap = ui.loadingMap,
            )
            NoticeStack(
                mapNotices(
                    unauthorized = ui.syncStatus == SyncStatus.Unauthorized,
                    update = ui.update,
                    permission = ui.permissionProblem,
                    joinRequests = ui.joinRequests,
                    message = ui.message,
                    wrapUp = ui.wrapUp,
                    welcome = ui.showsWelcome,
                ),
                notices,
            )
        }
        val story = ui.landStory
        val playerView = ui.playerView
        val landmark = ui.landmarkView
        if (landmark != null) {
            LandmarkViewCard(
                landmark,
                onClose = onCloseLandmark,
                onPropose = onProposeLandmark,
                onCardSpace = onLandmarkCardSpace,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 14.dp, end = 14.dp, bottom = 26.dp),
            )
        } else if (playerView != null) {
            PlayerViewCard(
                playerView,
                standing = standingOf(score, playerView.player.id),
                actions = player,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 14.dp, end = 14.dp, bottom = 26.dp),
            )
        } else if (story != null) {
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
            BottomBar(ui.territory.myAreaM2, ui.landmarkVotes, onRun, onOpenLeaderboard, onOpenImport, onOpenLandmarks)
        }
    }
}

/**
 * The pills under the strip: season, History and, in feedback mode, Feedback; each 48 dp high to tap. They wrap to a
 * second line when they do not fit (large fonts), so none leaves the screen.
 */
@Composable
fun PillRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/**
 * Land, Run and Standings, with Import stacked above Standings and Landmarks (its badge counting the proposals that
 * need my vote, [votes]) above the land.
 */
@Composable
private fun BoxScope.BottomBar(
    myAreaM2: Double,
    votes: Int,
    onRun: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenLandmarks: () -> Unit,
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
    // Stacked 10 dp above the Standings button (centred in the 96 dp row 26 dp up, so its top is 106 dp up); the
    // pill is 40 dp high in a 48 dp touch target
    ImportPill(
        onOpenImport,
        Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 18.dp, bottom = 112.dp),
    )
    // The same above the land, on the left
    LandmarksPill(
        votes,
        onOpenLandmarks,
        Modifier
            .align(Alignment.BottomStart)
            .padding(start = 18.dp, bottom = 112.dp),
    )
}

private val ImportPillShape = RoundedCornerShape(20.dp)

/** Above this many, the badge says "9+". */
private const val MAX_BADGE_COUNT = 9

/**
 * "Landmarks": opens the Landmarks screen, like Import in look and size; a small badge in the corner counts the
 * proposals that need my vote ([votes]), none at 0.
 */
@Composable
private fun LandmarksPill(
    votes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val label = stringResource(R.string.landmarks_button)
    val description =
        if (votes > 0) pluralStringResource(R.plurals.landmarks_button_votes, votes, votes) else label
    // 48 dp to tap like Import; the badge sits on the pill's corner
    Box(modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .size(width = 104.dp, height = 40.dp)
                .boardCard(colors, ImportPillShape)
                .clip(ImportPillShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_landmark_tower),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.ink,
            )
            Text(label, style = boardText(12.sp, FontWeight.W800), color = colors.ink)
        }
        if (votes > 0) {
            Text(
                if (votes > MAX_BADGE_COUNT) "$MAX_BADGE_COUNT+" else votes.toString(),
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 6.dp, y = (-6).dp)
                    .clearAndSetSemantics {}
                    .heightIn(min = 20.dp)
                    .widthIn(min = 20.dp)
                    .background(colors.danger, CircleShape)
                    .border(2.dp, colors.surface, CircleShape)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                style = boardText(11.sp, FontWeight.W900).copy(textAlign = TextAlign.Center),
                color = colors.surface,
            )
        }
    }
}

/** "Import": opens the Import screen. */
@Composable
private fun ImportPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .minimumInteractiveComponentSize()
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

/** The standings strip: three cards; a tap on any of them opens the standings when [onOpen] is given. */
@Composable
fun StandingsStrip(
    strip: List<StandingUi>,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(STRIP_SLOTS) { i ->
            val standing = strip.getOrNull(i)
            if (standing != null) {
                StandingCard(standing, onOpen, Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * One player in the strip: rank, name and compact points. My own card is "You" with a border in my colour, the one
 * way the app marks me (as the badges on the map do).
 */
@Composable
private fun StandingCard(
    standing: StandingUi,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val me = standing.owner.isMe
    val mine = colors.players[standing.owner.colorIndex.mod(colors.players.size)].base
    val shadow = if (me) mine.copy(alpha = 0.30f) else colors.ink.copy(alpha = 0.10f)
    Row(
        modifier
            .flatShadow(3.dp, shadow, StripCardShape)
            .background(colors.surface, StripCardShape)
            .blocksMap()
            .then(if (me) Modifier.border(2.dp, mine, StripCardShape) else Modifier)
            .then(
                if (onOpen != null) {
                    Modifier
                        .clip(StripCardShape)
                        .clickable(
                            onClickLabel = stringResource(R.string.standings_open),
                            role = Role.Button,
                            onClick = onOpen,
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

/**
 * "December season". On the map a tap opens "How it works" ([onClick], with a "?" to say so; the "provisional" pill
 * next to it opens last month's standings); in history it only names the month shown.
 */
@Composable
fun SeasonPill(
    season: Season,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    val text = stringResource(R.string.season_pill, formatMonth(season))
    if (onClick == null) {
        Text(
            text,
            modifier
                .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
                .background(colors.surface, CircleShape)
                .blocksMap()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            style = boardText(12.sp, FontWeight.W800),
            color = colors.inkSecondary,
        )
        return
    }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(colors.surface, CircleShape)
            .blocksMap()
            .clip(CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.how_it_works),
                onClick = onClick,
            ).padding(start = 12.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = boardText(12.sp, FontWeight.W800), color = colors.ink)
        Icon(painterResource(R.drawable.ic_help), contentDescription = null, Modifier.size(15.dp), tint = colors.ink)
    }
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
            // 48 dp to tap, the pill itself stays small
            .minimumInteractiveComponentSize()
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

/**
 * The sync state, only when there is something to say; a tap syncs now. "Loading the map…" while a new phone pulls
 * its first claims ([loadingMap]), which show only once all are in.
 */
@Composable
private fun SyncChip(
    status: SyncStatus,
    pending: Int,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    loadingMap: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val text =
        when {
            status == SyncStatus.Running && loadingMap -> {
                stringResource(R.string.sync_loading_map)
            }

            status == SyncStatus.Running -> {
                stringResource(R.string.sync_running)
            }

            status is SyncStatus.Failed && pending > 0 -> {
                pluralStringResource(R.plurals.sync_failed_pending, pending, pending)
            }

            status is SyncStatus.Failed -> {
                stringResource(R.string.sync_failed)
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
            .minimumInteractiveComponentSize()
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(colors.surface, CircleShape)
            .blocksMap()
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.sync_now), onClick = onTap)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.ink,
    )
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

/** My land now, for example "186 ha / your land". */
@Composable
private fun LandCard(
    areaM2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            // Grows with large fonts instead of clipping
            .width(104.dp)
            .heightIn(min = 64.dp)
            .boardCard(colors, LandCardShape)
            .padding(vertical = 6.dp),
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
            .width(104.dp)
            .heightIn(min = 64.dp)
            .boardCard(colors, LandCardShape)
            .clip(LandCardShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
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
