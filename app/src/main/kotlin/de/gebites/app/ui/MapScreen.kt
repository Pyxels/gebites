package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.BuildConfig
import de.gebites.app.R
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.map.lastKnownLocation
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
import de.gebites.core.score.Season
import de.gebites.core.story.AgingStep
import de.gebites.core.version.Verdict
import kotlinx.coroutines.delay

private val BarButtonShape = RoundedCornerShape(20.dp)
private val StripCardShape = RoundedCornerShape(18.dp)

/**
 * The home overlay on the map: the standings strip (a card opens that player's view through [onOpenPlayer], or the
 * standings for a player without land), the season pill (it opens "How it works") and [feedback], the Feedback
 * button in feedback mode (in the first 48 hours of a month also last month's "provisional", which opens its
 * standings through [onOpenSeason]), the sync chip, the notices (the most important one, the rest behind "+N"; the
 * first card for a new player last), and the bottom bar with "My location" ([onMyLocation] with the last known
 * position, with location permission) just above Run; while a player view, a landmark card or a land story is open
 * its card instead of the bottom bar. [onNoticesBottom] gets the room the strip, the pills and the notices take from
 * the top of the screen.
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
    onOpenPlayer: (String) -> Unit = {},
    onOpenSeason: (String) -> Unit = {},
    onHowItWorks: () -> Unit = {},
    onMyLocation: (lon: Double, lat: Double) -> Unit = { _, _ -> },
    onShowAging: (AgingStep) -> Unit = {},
    onNoticesBottom: (Dp) -> Unit = {},
    feedback: (@Composable () -> Unit)? = null,
) {
    val scoresLoading = ui.scoresLoading(score)
    val density = LocalDensity.current
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier
                .onGloballyPositioned { onNoticesBottom(with(density) { it.boundsInRoot().bottom.toDp() }) }
                .padding(start = 14.dp, end = 14.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StandingsStrip(
                score.strip,
                onOpen = { standing ->
                    if (stripOpensPlayer(standing)) onOpenPlayer(standing.owner.id) else onOpenLeaderboard()
                },
                loading = scoresLoading,
                counts = true,
            )
            PillRow(Modifier.align(Alignment.CenterHorizontally)) {
                SeasonPill(
                    score.current.season,
                    onClick = onHowItWorks,
                    daysLeft = daysLeft(score.current.season, score.nowMs),
                )
                score.provisional?.let { past ->
                    ProvisionalPill(past.season, score.nowMs, { onOpenSeason(past.season.key) })
                }
                feedback?.invoke()
                SyncChip(ui.syncStatus, ui.pendingCount, onSyncTap, loadingMap = ui.loadingMap)
                // The new month's card says it too
                ui.agingSoon?.takeIf { ui.monthStart?.nextAging == null }?.let { step ->
                    AgingPill(step, score.nowMs, onClick = { onShowAging(step) })
                }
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
                following = ui.follows?.takeIf { !playerView.player.isMe }?.contains(playerView.player.id),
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
            BottomBar(
                votes = ui.landmarkVotes,
                historyEnabled = ui.historyAvailable,
                importInvites = ui.importInvites,
                onRun = onRun,
                onOpenLeaderboard = onOpenLeaderboard,
                onOpenImport = onOpenImport,
                onOpenLandmarks = onOpenLandmarks,
                onOpenHistory = onOpenHistory,
                onMyLocation = onMyLocation,
            )
        }
    }
}

/**
 * The pills under the strip: season, last month's "provisional" while it is and, in feedback mode, Feedback; each 48
 * dp high to tap. They wrap to a second line when they do not fit (large fonts), so none leaves the screen.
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
 * Import, Run and Standings, with Landmarks (its badge counting the proposals that need my vote, [votes]) stacked above
 * Import and History (greyed out while [historyEnabled] is false) above Standings, and "My location" just above Run
 * (with location permission; a short line above it when no position is known). Import wears the primary look while
 * [importInvites] (I hold no land). Each side is a column, so with large fonts the buttons grow upwards and push their
 * pill up instead of running into it.
 */
@Composable
private fun BoxScope.BottomBar(
    votes: Int,
    historyEnabled: Boolean,
    importInvites: Boolean,
    onRun: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenLandmarks: () -> Unit,
    onOpenHistory: () -> Unit,
    onMyLocation: (lon: Double, lat: Double) -> Unit,
) {
    val context = LocalContext.current
    val located = locationPermission(context)
    var noFix by remember { mutableIntStateOf(0) }
    LaunchedEffect(noFix) {
        if (noFix > 0) {
            delay(NO_FIX_MS)
            noFix = 0
        }
    }
    // Over the bar, above "My location" (Run 96 dp, 12 dp, the button 56 dp, 12 dp): wider than the bar's middle
    if (noFix > 0) {
        Text(
            stringResource(R.string.landmark_no_location),
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 18.dp, end = 18.dp, bottom = 26.dp + 96.dp + 12.dp + 56.dp + 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .boardCard(LocalGebitesColors.current, CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            style = boardText(13.sp, FontWeight.W800),
            color = LocalGebitesColors.current.ink,
        )
    }
    Row(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        BarSide(Alignment.Start, Modifier.weight(1f).padding(end = BAR_GAP)) {
            LandmarksPill(votes, onOpenLandmarks)
            BarButton(
                R.drawable.ic_import,
                stringResource(R.string.import_button),
                onOpenImport,
                accent = importInvites,
            )
        }
        // "My location" just above Run, so the side columns keep their height
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (located) {
                MyLocationButton(onClick = {
                    val fix = lastKnownLocation(context)
                    if (fix == null) noFix++ else onMyLocation(fix.longitude, fix.latitude)
                })
            }
            RunButton(onRun)
        }
        BarSide(Alignment.End, Modifier.weight(1f).padding(start = BAR_GAP)) {
            BarPill(
                R.drawable.ic_history,
                stringResource(R.string.history),
                onOpenHistory,
                Modifier.minimumInteractiveComponentSize(),
                enabled = historyEnabled,
            )
            BarButton(R.drawable.ic_standings, stringResource(R.string.standings), onOpenLeaderboard)
        }
    }
}

/** Between a side of the bottom bar and the Run button, so a card grown with large fonts keeps clear of it. */
private val BAR_GAP = 8.dp

/**
 * One side of the bottom bar: a pill (48 dp to tap, 40 dp seen) 6 dp above a button. The button's bottom is 16 dp above
 * the Run button's, so at 64 dp it is centred on the 96 dp button.
 */
@Composable
private fun BarSide(
    alignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = alignment,
    ) { content() }
}

private val BarPillShape = RoundedCornerShape(20.dp)

/** Above this many, the badge says "9+". */
private const val MAX_BADGE_COUNT = 9

/**
 * "Landmarks": opens the Landmarks screen, like History in look and size; a small badge in the corner counts the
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
    // 48 dp to tap like History; the badge sits on the pill's corner
    Box(modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        BarPill(
            R.drawable.ic_landmark_tower,
            label,
            onClick,
            Modifier.semantics { contentDescription = description },
        )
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

/**
 * A pill of the bottom bar: 104 by 40 dp with an icon and [label]; greyed out while not [enabled]. With large fonts it
 * grows, and where the label no longer fits beside the icon it moves below it.
 */
@Composable
private fun BarPill(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalGebitesColors.current
    val tint = if (enabled) colors.ink else colors.inkSecondary.copy(alpha = 0.5f)
    Box(
        modifier
            .widthIn(min = BAR_ITEM_WIDTH)
            .heightIn(min = 40.dp)
            .boardCard(colors, BarPillShape)
            .clip(BarPillShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp), tint = tint)
            FitText(label, boardText(12.sp, FontWeight.W800).copy(color = tint))
        }
    }
}

/** The width of the cards and pills of the bottom bar; with large fonts they grow. */
private val BAR_ITEM_WIDTH = 104.dp

/**
 * One line of [text] in [style], smaller only where even the whole width given does not hold it (a word is never
 * broken), so it grows with the system font size as far as there is room.
 */
@Composable
private fun FitText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    BasicText(
        text,
        modifier,
        style = style.copy(textAlign = TextAlign.Center),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
    )
}

private const val STRIP_SLOTS = 3

/** Between the cards of the strip. */
private val STRIP_GAP = 8.dp

/**
 * A strip card around its rank and points: padding, the space between them, the rank's own padding in its circle,
 * and a little to spare.
 */
private val STRIP_CARD_CHROME = 10.dp + 8.dp + 10.dp + 4.dp + 4.dp

/**
 * The points a card makes room for at the least, also while [StandingsStrip]'s loading shows "…", so the number of
 * cards does not change when the points come in.
 */
private const val POINTS_SAMPLE = "0,000"

private val StripPointsStyle = boardText(17.sp, FontWeight.W900)

/**
 * The standings strip: three cards; a tap on one calls [onOpen] with its row when given. When large fonts
 * leave a card too little room for its whole points, it shows fewer cards (see [stripCards]). While [loading] (a new
 * phone's first claims) the cards show names only, as their numbers would all read 0. With [counts] (the map, not
 * history) my points count to a new value and a changed rank slides (Look > Motion).
 */
@Composable
fun StandingsStrip(
    strip: List<StandingUi>,
    onOpen: ((StandingUi) -> Unit)?,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    counts: Boolean = false,
) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        // What a card needs beside its name: the widest points (real ones even while loading) and rank circle
        val neededPx =
            remember(strip, density, measurer) {
                val points =
                    (strip.map { formatPointsCompact(it.pointsTenths) } + POINTS_SAMPLE)
                        .maxOf { measurer.measure(it, StripPointsStyle, maxLines = 1).size.width }
                val rank =
                    (strip.map { it.rank.toString() } + RANK_SAMPLE).maxOf {
                        measurer.measure(it, RankTextStyle, maxLines = 1).size.let { size ->
                            maxOf(size.width, size.height)
                        }
                    }
                points + maxOf(rank, with(density) { RANK_CIRCLE.roundToPx() })
            }
        val needed = with(density) { neededPx.toDp() } + STRIP_CARD_CHROME
        val slots = if (constraints.hasBoundedWidth) stripSlots(maxWidth, needed) else STRIP_SLOTS
        val cards = stripCards(strip, slots)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(STRIP_GAP)) {
            repeat(slots) { i ->
                val standing = cards.getOrNull(i)
                if (standing != null) {
                    // By player, so a card that moves to another place keeps its own count
                    key(standing.owner.id) { StandingCard(standing, onOpen, loading, Modifier.weight(1f), counts) }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * How many strip cards fit [width] when each needs [needed]: as many as [STRIP_SLOTS], at least 1 (which then shows
 * as much as it can).
 */
internal fun stripSlots(
    width: Dp,
    needed: Dp,
): Int = (STRIP_SLOTS downTo 1).firstOrNull { n -> (width - STRIP_GAP * (n - 1)) / n >= needed } ?: 1

/**
 * Whether a tap on [standing]'s strip card opens that player's view on the map (my own card: "show my land"); a player
 * without land has nothing to frame, so their card opens the standings instead.
 */
fun stripOpensPlayer(standing: StandingUi): Boolean = formatHa(standing.areaM2) != formatHa(0.0)

/** A strip card's points ([tenths], as counted): compact, or "…" while [loading]. */
private fun stripPoints(
    tenths: Long,
    loading: Boolean,
): String = if (loading) UNKNOWN_NUMBER else formatPointsCompact(tenths)

/**
 * The cards of [strip] for [slots] places: all when they fit, else mine and as many of the best before me as there is
 * room for, in strip order.
 */
internal fun stripCards(
    strip: List<StandingUi>,
    slots: Int,
): List<StandingUi> {
    if (strip.size <= slots) return strip
    val mine = strip.filter { it.owner.isMe }.take(slots)
    val others = strip.filterNot { it.owner.isMe }.take(slots - mine.size)
    return strip.filter { it in mine || it in others }
}

/**
 * One player in the strip: rank, name and compact points (the name gives way, the points always show whole). My own
 * card is "You" with a border in my colour, the one way the app marks me (as the badges on the map do). While
 * [loading] the rank circle is empty and the points read "…". Read out as "Bob, rank 2, 335 points" with what a tap
 * does ("Show land", see [stripOpensPlayer]).
 */
@Composable
private fun StandingCard(
    standing: StandingUi,
    onOpen: ((StandingUi) -> Unit)?,
    loading: Boolean,
    modifier: Modifier = Modifier,
    counts: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val name = ownerName(standing.owner)
    // Mine counts once known; read out as the new value at once
    val counted =
        if (loading) standing.pointsTenths else countedTenths(standing.pointsTenths, counts && standing.owner.isMe)
    val points = stripPoints(standing.pointsTenths, loading)
    val shownPoints = stripPoints(counted, loading)
    val spoken =
        when {
            loading -> name
            standing.ranked -> stringResource(R.string.strip_card_spoken, name, standing.rank, points)
            else -> stringResource(R.string.strip_card_spoken_unranked, name, points)
        }
    val tapLabel = if (stripOpensPlayer(standing)) R.string.strip_show_land else R.string.standings_open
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
                            onClickLabel = stringResource(tapLabel),
                            role = Role.Button,
                            onClick = { onOpen(standing) },
                        )
                } else {
                    Modifier
                },
            ).clearAndSetSemantics { contentDescription = spoken }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RankCircle(
            standing.rank.takeUnless { loading },
            standing.owner,
            unranked = !standing.ranked,
            slides = counts,
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                name,
                style = boardText(12.sp, FontWeight.W700),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                shownPoints,
                style = StripPointsStyle,
                color = colors.ink,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * On the map the month with its [daysLeft], "January · 17 d" ("January · last day"; read out as "January season, 17
 * days left"), and a tap opens "How it works" ([onClick], with a "?" to say so; the "provisional" pill next to it opens
 * last month's standings); in history "December season", only naming the month shown.
 */
@Composable
fun SeasonPill(
    season: Season,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    daysLeft: Int? = null,
) {
    val colors = LocalGebitesColors.current
    val month = formatMonth(season)
    val text =
        when {
            daysLeft == null -> {
                stringResource(R.string.season_pill, month)
            }

            daysLeft > 0 -> {
                stringResource(R.string.season_pill_days, month, stringResource(R.string.days_short, daysLeft))
            }

            else -> {
                stringResource(R.string.season_pill_days, month, stringResource(R.string.season_last_day))
            }
        }
    val spoken =
        when {
            daysLeft == null -> text
            daysLeft <= 0 -> stringResource(R.string.season_pill_spoken_last, month)
            else -> pluralStringResource(R.plurals.season_pill_spoken, daysLeft, month, daysLeft)
        }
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
        Text(
            text,
            Modifier.semantics { contentDescription = spoken },
            style = boardText(12.sp, FontWeight.W800),
            color = colors.ink,
        )
        Icon(painterResource(R.drawable.ic_help), contentDescription = null, Modifier.size(15.dp), tint = colors.ink)
    }
}

/**
 * My land that ages soon, in the aging amber: "12.4 ha → 75 % on Jan 7". A tap shows that land on the map. Read out as
 * the sentence.
 */
@Composable
private fun AgingPill(
    step: AgingStep,
    nowMs: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val day = formatShortDay(step.atMs, nowMs)
    val spoken = stringResource(R.string.aging_step, formatHa(step.m2), step.percent, day)
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(colors.agingTint, CircleShape)
            .blocksMap()
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.aging_show), onClick = onClick)
            .padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_hourglass),
            contentDescription = null,
            Modifier.size(14.dp),
            tint = colors.aging,
        )
        Text(
            stringResource(R.string.aging_chip, formatHa(step.m2), step.percent, day),
            Modifier.semantics { contentDescription = spoken },
            style = boardText(12.sp, FontWeight.W800),
            color = colors.aging,
        )
        Icon(
            painterResource(R.drawable.ic_chevron_end),
            contentDescription = null,
            Modifier.size(15.dp),
            tint = colors.aging,
        )
    }
}

/**
 * The sync button, always in the pills; a tap syncs now. On its own a round sync icon; while syncing the icon spins
 * (with "Loading the map…" while a new phone pulls its first claims, [loadingMap], which show only once all are in);
 * red with a warning while it fails ("Sync failed", or the runs waiting); an hourglass with the count while runs wait.
 * A sync started by a tap that works shows a green check for a moment (the automatic ones do not, to stay calm).
 */
@Composable
private fun SyncChip(
    status: SyncStatus,
    pending: Int,
    onTap: () -> Unit,
    loadingMap: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val failed = status is SyncStatus.Failed
    val running = status == SyncStatus.Running
    // A tap waits for its sync to run and end; ending well shows the check
    var tapped by remember { mutableStateOf(TapSync.NONE) }
    LaunchedEffect(status, tapped) {
        when {
            tapped == TapSync.ASKED && running -> {
                tapped = TapSync.RUNNING
            }

            tapped == TapSync.ASKED -> {
                // A sync that never showed as running (it was over within a frame) or did not start
                delay(SYNC_TAP_WAIT_MS)
                tapped = TapSync.NONE
            }

            tapped == TapSync.RUNNING && status == SyncStatus.Idle -> {
                tapped = TapSync.DONE
            }

            tapped == TapSync.RUNNING && failed -> {
                tapped = TapSync.NONE
            }

            tapped == TapSync.DONE -> {
                delay(SYNC_DONE_MS)
                tapped = TapSync.NONE
            }
        }
    }
    val done = tapped == TapSync.DONE && status == SyncStatus.Idle && pending == 0
    val text =
        when {
            running && loadingMap -> stringResource(R.string.sync_loading_map)

            running -> null

            // Short, so the button stays in the row of pills: the red says that it fails
            pending > 0 -> pluralStringResource(R.plurals.sync_pending, pending, pending)

            failed -> stringResource(R.string.sync_failed)

            else -> null
        }
    val ink = if (failed) colors.danger else colors.ink
    // Without words the button says what it does, or that it is at it
    val spoken =
        if (text == null) {
            stringResource(
                when {
                    running -> R.string.sync_running
                    done -> R.string.sync_done
                    else -> R.string.sync_now
                },
            )
        } else {
            null
        }
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .flatShadow(2.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
            .background(if (failed) colors.dangerTint else colors.surface, CircleShape)
            .blocksMap()
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.sync_now)) {
                tapped = TapSync.ASKED
                onTap()
            }.then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier)
            .padding(horizontal = if (text == null) 8.dp else 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (running) {
            CircularProgressIndicator(
                Modifier.padding(1.dp).size(14.dp),
                color = colors.primary,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                painterResource(
                    when {
                        failed -> R.drawable.ic_warning
                        pending > 0 -> R.drawable.ic_hourglass
                        done -> R.drawable.ic_check
                        else -> R.drawable.ic_sync
                    },
                ),
                contentDescription = null,
                Modifier.size(16.dp),
                tint = if (done) colors.bonus else ink,
            )
        }
        text?.let { Text(it, style = boardText(12.sp, FontWeight.W800), color = ink) }
    }
}

/** Where a sync asked for by a tap is: asked, running, or done (the check shows). */
private enum class TapSync { NONE, ASKED, RUNNING, DONE }

/** How long a tap waits for its sync to show as running, and how long the check shows. */
private const val SYNC_TAP_WAIT_MS = 3_000L
private const val SYNC_DONE_MS = 2_000L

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

/**
 * A button of the bottom bar, 104 by 64 dp: an icon over [label]. With [accent] it wears the primary look (a blue
 * border, icon and label), as Import does while I hold no land.
 */
@Composable
private fun BarButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val tint = if (accent) colors.primary else colors.ink
    Column(
        modifier
            .widthIn(min = BAR_ITEM_WIDTH)
            .heightIn(min = 64.dp)
            .boardCard(colors, BarButtonShape)
            .then(if (accent) Modifier.border(2.dp, colors.primary, BarButtonShape) else Modifier)
            .clip(BarButtonShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
        FitText(label, boardText(12.sp, FontWeight.W800).copy(color = tint))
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
