package de.gebites.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.textOf

private val SeasonCardShape = RoundedCornerShape(20.dp)
private val OwnRowShape = RoundedCornerShape(14.dp)

/**
 * The standings: the current season with all rows, then completed seasons, collapsed until tapped (last month says
 * "provisional" for its first 48 hours). Opened at a past season ([focusSeason], from the season wrap-up), that one
 * starts expanded and scrolled to. The gear in the header opens the settings. Pulling down syncs ([refreshing] while
 * it runs). The current season shows its points over the month as a graph; a tap on a name of it opens that player's
 * view on the map ([onOpenPlayer]; my own name mine), a tap elsewhere on a row folds it open. While [loading] (see
 * [UiState.scoresLoading]) the current season's rows show names only, with "…" for rank, land and points, and no graph.
 * The (i) beside the month opens "How it works" at points and seasons ([onHowPoints]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
    score: ScoreUi,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    focusSeason: String? = null,
    onOpenPlayer: (String) -> Unit = {},
    onOpenRecap: (String) -> Unit = {},
    onHowPoints: () -> Unit = {},
    loading: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    var expanded by rememberSaveable(focusSeason) { mutableStateOf(listOfNotNull(focusSeason)) }
    val listState = rememberLazyListState()
    val focusIndex = score.history.indexOfFirst { it.season.key == focusSeason }
    // The current season and the "Past seasons" heading come first
    LaunchedEffect(focusSeason, focusIndex >= 0) { if (focusIndex >= 0) listState.scrollToItem(2 + focusIndex) }
    val settings: @Composable () -> Unit = {
        HeaderButton(R.drawable.ic_settings, stringResource(R.string.settings_open), onOpenSettings)
    }
    HeaderedScreen(stringResource(R.string.standings), onBack, modifier, action = settings) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "current") {
                    CurrentSeasonCard(
                        score.current,
                        score.nowMs,
                        score.graph.takeUnless { loading },
                        score.landGraph.takeUnless { loading },
                        onOpenPlayer,
                        onHowPoints,
                        loading = loading,
                    )
                }
                // The heading only once a month is over
                if (score.history.isNotEmpty()) {
                    item(key = "past") {
                        Text(
                            stringResource(R.string.past_seasons),
                            Modifier.semantics { heading() },
                            style = boardText(14.sp, FontWeight.W800),
                            color = colors.inkSecondary,
                        )
                    }
                }
                items(score.history, key = { it.season.key }) { season ->
                    val key = season.season.key
                    PastSeasonCard(
                        season = season,
                        nowMs = score.nowMs,
                        expanded = key in expanded,
                        onToggle = { expanded = if (key in expanded) expanded - key else expanded + key },
                        onOpenRecap = { onOpenRecap(key) },
                    )
                }
            }
        }
    }
}

/**
 * The current season: its days left as a chip, an (i) to how points work ([onHowPoints]), the [graph] of points so
 * far (when there is one) with a switch to the [landGraph] of land, and all rows.
 */
@Composable
private fun CurrentSeasonCard(
    season: SeasonUi,
    nowMs: Long,
    graph: SeasonGraphUi?,
    landGraph: SeasonGraphUi?,
    onOpenPlayer: (String) -> Unit,
    onHowPoints: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val daysLeft = daysLeft(season.season, nowMs)
    var kind by rememberSaveable { mutableStateOf(GraphKind.POINTS) }
    val shown = if (kind == GraphKind.LAND && landGraph != null) landGraph else graph
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, SeasonCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The title and its (i) take all the room the chip leaves; the title wraps only when that is too little
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatSeason(season.season),
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.ink,
                )
                InfoButton(stringResource(R.string.how_points_work), onHowPoints)
            }
            if (daysLeft > 0) {
                InfoChip(
                    pluralStringResource(R.plurals.season_days_left, daysLeft, daysLeft),
                    spoken = pluralStringResource(R.plurals.season_days_left_spoken, daysLeft, daysLeft),
                )
            } else {
                InfoChip(stringResource(R.string.season_ends_today))
            }
        }
        if (graph != null && landGraph != null) {
            GraphSwitch(kind, onChange = { kind = it }, Modifier.align(Alignment.End))
        }
        if (shown != null) StandingsGraph(shown, Modifier.padding(vertical = 8.dp))
        if (season.rows.isEmpty()) {
            Text(
                stringResource(R.string.standings_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
        }
        // My row starts folded open, the others folded; a tap folds one open to show where its points come from
        val myId =
            season.rows
                .firstOrNull { it.owner.isMe }
                ?.owner
                ?.id
        var unfolded by rememberSaveable(season.season.key, myId) { mutableStateOf(listOfNotNull(myId)) }
        val pointsWidth = pointsColumnWidth(season.rows, loading)
        season.rows.forEach { row ->
            val id = row.owner.id
            // By player, so a row that moves keeps its own count
            key(id) {
                StandingRow(
                    row,
                    pointsWidth,
                    onOpen = { onOpenPlayer(id) },
                    unfolded = id in unfolded,
                    onToggle = { unfolded = if (id in unfolded) unfolded - id else unfolded + id },
                    loading = loading,
                    counts = true,
                )
            }
        }
    }
}

/** A round (i) button, 48 dp to tap, that opens the help a [description] names ("How points work"). */
@Composable
internal fun InfoButton(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_help),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = colors.inkSecondary,
        )
    }
}

/** Points or Land for the graph: two small pills side by side, the chosen one filled in ink. */
@Composable
private fun GraphSwitch(
    kind: GraphKind,
    onChange: (GraphKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        for ((k, label) in listOf(GraphKind.POINTS to R.string.graph_points, GraphKind.LAND to R.string.graph_land)) {
            val chosen = k == kind
            Text(
                stringResource(label),
                Modifier
                    // 48 dp to tap, the pill itself stays small
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .background(if (chosen) colors.ink else colors.surface, CircleShape)
                    .border(1.dp, if (chosen) colors.ink else colors.line, CircleShape)
                    .selectable(selected = chosen, role = Role.Tab, onClick = { onChange(k) })
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                style = boardText(12.sp, FontWeight.W800),
                color = if (chosen) colors.surface else colors.ink,
            )
        }
    }
}

@Composable
private fun PastSeasonCard(
    season: SeasonUi,
    nowMs: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecap: () -> Unit = {},
) {
    val colors = LocalGebitesColors.current
    val winner = season.rows.firstOrNull()
    val mine = season.rows.firstOrNull { it.owner.isMe }?.takeIf { it.rank != 1 }
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, SeasonCardShape)
            .clip(SeasonCardShape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (expanded) R.string.collapse else R.string.expand),
                onClick = onToggle,
            ).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    formatSeason(season.season),
                    style = boardText(16.sp, FontWeight.W800),
                    color = colors.ink,
                )
                if (season.final) {
                    Text(
                        stringResource(R.string.season_final_since, formatFinalDay(season.season.finalAtMs)),
                        style = boardText(12.sp, FontWeight.W700),
                        color = colors.inkSecondary,
                    )
                }
            }
            // Every final month keeps its recap: the one target inside the card, outlined so it reads as one
            if (season.final) {
                val description = stringResource(R.string.recap_open_description, formatSeason(season.season))
                Text(
                    stringResource(R.string.recap_open),
                    Modifier
                        .padding(end = 10.dp)
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .border(1.5.dp, colors.primary, CircleShape)
                        .clickable(role = Role.Button, onClick = onOpenRecap)
                        .semantics { contentDescription = description }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                modifier = Modifier.size(22.dp).rotate(if (expanded) 180f else 0f),
                tint = colors.ink,
            )
        }
        if (season.provisional) {
            Text(
                stringResource(
                    R.string.season_provisional,
                    formatCountdown(countdown(season.season.finalAtMs - nowMs)),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        if (expanded) {
            // Its rows fold open as this month's do, mine from the start
            val myId =
                season.rows
                    .firstOrNull { it.owner.isMe }
                    ?.owner
                    ?.id
            var unfolded by rememberSaveable(season.season.key, myId) { mutableStateOf(listOfNotNull(myId)) }
            val pointsWidth = pointsColumnWidth(season.rows, loading = false)
            season.rows.forEach { row ->
                val id = row.owner.id
                StandingRow(
                    row,
                    pointsWidth,
                    unfolded = id in unfolded,
                    onToggle = { unfolded = if (id in unfolded) unfolded - id else unfolded + id },
                )
            }
            if (season.notScored.isNotEmpty()) {
                Text(
                    stringResource(
                        R.string.season_not_scored,
                        ownerNames(season.notScored),
                        formatMonth(season.season),
                    ),
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        } else if (winner != null) {
            // Folded: the winner, and my place when I scored lower
            Row(verticalAlignment = Alignment.CenterVertically) {
                RankCircle(winner.rank, winner.owner)
                Spacer(Modifier.width(10.dp))
                Text(
                    ownerName(winner.owner),
                    Modifier.weight(1f),
                    style = boardText(16.sp, FontWeight.W800),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Points(winner.pointsTenths)
            }
            mine?.let {
                Text(
                    stringResource(R.string.season_mine_folded, formatOrdinal(it.rank), formatPoints(it.pointsTenths)),
                    Modifier.padding(start = 40.dp),
                    style = boardText(13.sp, FontWeight.W700),
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/**
 * A leaderboard row: rank, name, then the numbers in columns, the land (small and grey, landmarks before it) and the
 * points, right-aligned in [pointsWidth] so they line up from row to row; my own row is "You" with a border in my
 * colour. With [onOpen] (the current season) a tap on the name (at least 48 dp tall) opens the player's view; a tap
 * elsewhere on the row ([onToggle]) folds it open ([unfolded]) to show where its points come from, a chevron (or its
 * room) after the points. While [loading] the numbers read "…" and it does not fold open. With [counts] my points
 * count to a new value and a changed rank slides (Look > Motion).
 */
@Composable
private fun StandingRow(
    standing: StandingUi,
    pointsWidth: Dp,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    unfolded: Boolean = false,
    onToggle: (() -> Unit)? = null,
    loading: Boolean = false,
    counts: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val me = standing.owner.isMe
    val mine = colors.players[standing.owner.colorIndex.mod(colors.players.size)].base
    val foldState = stringResource(if (unfolded) R.string.standing_unfolded else R.string.standing_folded)
    Column(
        modifier
            .fillMaxWidth()
            .then(if (me) Modifier.border(2.dp, mine, OwnRowShape) else Modifier)
            .then(
                if (onToggle != null) {
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(OwnRowShape)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(if (unfolded) R.string.collapse else R.string.expand),
                            onClick = onToggle,
                        ).semantics { stateDescription = foldState }
                } else {
                    Modifier
                },
            ).padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RankCircle(
                standing.rank.takeUnless { loading },
                standing.owner,
                unranked = !standing.ranked,
                slides = counts,
            )
            Spacer(Modifier.width(10.dp))
            Column(
                Modifier.weight(1f).then(
                    if (onOpen != null) {
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.player_open),
                                onClick = onOpen,
                            )
                    } else {
                        Modifier
                    },
                ),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    ownerName(standing.owner),
                    style = boardText(16.sp, FontWeight.W800),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (loading) {
                Text(UNKNOWN_NUMBER, style = LandColumnStyle, color = colors.inkSecondary)
            } else {
                LandColumn(standing)
            }
            Spacer(Modifier.width(10.dp))
            Points(standing.pointsTenths.takeUnless { loading }, minWidth = pointsWidth, counts = counts && me)
            // Folds open: a chevron says so, turned while open; rows that do not keep its room, so the points align
            if (onToggle != null) {
                val chevron = Modifier.padding(start = 4.dp).size(18.dp)
                if (standing.breakdown != null && !loading) {
                    Icon(
                        painterResource(R.drawable.ic_chevron_down),
                        contentDescription = null,
                        modifier = chevron.rotate(if (unfolded) 180f else 0f),
                        tint = colors.inkSecondary,
                    )
                } else {
                    Spacer(chevron)
                }
            }
        }
        val breakdown = standing.breakdown
        if (unfolded && breakdown != null && !loading) {
            // The values end under the points: the chevron's room (4 dp and 18 dp) stays free on the right
            Column(Modifier.padding(start = 40.dp, top = 4.dp, end = 22.dp)) {
                breakdownLines(scoreStrings(), breakdown, standing.pointsTenths).forEach { line ->
                    // Bonuses in green and aging in amber, as in the chips; the rest grey
                    fun TextPart.styled() =
                        buildAnnotatedString {
                            val effect = effect
                            if (effect == null) {
                                append(text)
                            } else {
                                withStyle(SpanStyle(color = colors.textOf(effect))) { append(text) }
                            }
                        }
                    val label =
                        buildAnnotatedString {
                            line.label.forEach { append(it.styled()) }
                        }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            label,
                            Modifier.weight(1f),
                            style = boardText(12.sp, FontWeight.W700),
                            color = colors.inkSecondary,
                        )
                        Text(
                            line.value.styled(),
                            Modifier.padding(start = 8.dp),
                            style = boardText(13.sp, FontWeight.W800),
                            color = colors.inkSecondary,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
    }
}

private val LandColumnStyle = boardText(12.sp, FontWeight.W700)

/**
 * A row's land column: "123 ha" ("–" without land, read out as "No land"), and with landmarks held their bonus before
 * it, a landmark icon with "+20" (read out as "123 ha plus 20 ha from landmarks"), so the hectares line up.
 */
@Composable
private fun LandColumn(standing: StandingUi) {
    val colors = LocalGebitesColors.current
    val column = landColumn(standing.areaM2, standing.bonusM2)
    val land = column.hectares?.let { stringResource(R.string.ha_value, it) }
    val bonus = column.landmarkHa?.toString()
    val spoken =
        when {
            land == null -> stringResource(R.string.no_land)
            bonus != null -> stringResource(R.string.ha_with_landmarks_spoken, land, bonus)
            else -> land
        }
    Row(
        Modifier.clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bonus != null) {
            Icon(
                painterResource(R.drawable.ic_landmark_tower),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = colors.inkSecondary,
            )
            Text(
                stringResource(R.string.landmark_bonus_short, bonus),
                Modifier.padding(start = 2.dp, end = 6.dp),
                style = LandColumnStyle,
                color = colors.inkSecondary,
            )
        }
        Text(land ?: stringResource(R.string.rank_none), style = LandColumnStyle, color = colors.inkSecondary)
    }
}

/**
 * The points column's width for [rows]: their widest points (or "…" while [loading]) at the points' size, so the
 * points of all rows end at one edge and their land columns line up before them.
 */
@Composable
private fun pointsColumnWidth(
    rows: List<StandingUi>,
    loading: Boolean,
): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest =
        remember(rows, loading, density, measurer) {
            val texts = if (loading) listOf(UNKNOWN_NUMBER) else rows.map { formatPoints(it.pointsTenths) }
            texts.maxOfOrNull { measurer.measure(it, PointsStyle, maxLines = 1).size.width } ?: 0
        }
    return with(density) { widest.toDp() }
}

/** Stands for a number not known yet. */
internal const val UNKNOWN_NUMBER = "…"

private val PointsStyle = boardText(20.sp, FontWeight.W900)

/**
 * Full points, for example "1,284" (the land before it has its unit, so the big number is the points; read out as
 * "1,284 points"), right-aligned in at least [minWidth]; "…" while not known yet (null). With [counts] a new value
 * counts to it (Look > Motion); read out as the new value at once.
 */
@Composable
private fun Points(
    points: Long?,
    modifier: Modifier = Modifier,
    minWidth: Dp = 0.dp,
    counts: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    // Not known yet: nothing to count from, the first value shows as it is
    val counted = if (points != null) countedTenths(points, active = counts) else null
    val shown = counted?.let(::formatPoints) ?: UNKNOWN_NUMBER
    val spokenValue = points?.let(::formatPoints) ?: UNKNOWN_NUMBER
    val spoken = stringResource(R.string.points_spoken, spokenValue)
    Text(
        shown,
        modifier.widthIn(min = minWidth).semantics { contentDescription = spoken },
        style = PointsStyle,
        color = colors.ink,
        textAlign = TextAlign.End,
        maxLines = 1,
        softWrap = false,
    )
}

/** The rank circle's size at the least; it grows with large fonts so its number is never cut. */
internal val RANK_CIRCLE = 30.dp

internal val RankTextStyle = boardText(14.sp, FontWeight.W900)

/** A rank the circle makes room for while its rank is not known, so it keeps its size when the rank comes in. */
internal const val RANK_SAMPLE = "0"

/**
 * The rank circle in the player's colour (see [RANK_CIRCLE]); empty for a [rank] not known yet (null), a dash for a
 * player who has no points to rank by ([unranked], see [StandingUi.ranked]). With [slides] (live standings, not
 * history) a new rank slides into place (Look > Motion).
 */
@Composable
fun RankCircle(
    rank: Int?,
    owner: OwnerUi,
    modifier: Modifier = Modifier,
    unranked: Boolean = false,
    slides: Boolean = false,
) {
    val player = LocalGebitesColors.current.players.let { it[owner.colorIndex.mod(it.size)] }
    val none = stringResource(R.string.rank_none_description)
    Box(
        modifier
            .circleAround(RANK_CIRCLE)
            .clip(CircleShape)
            .background(player.base, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // A new rank slides into place (Look > Motion): up when better, down when worse; a rank that comes in or
        // goes shows at once, and so does any in history
        val target = rank?.takeUnless { unranked }
        AnimatedContent(
            targetState = target,
            transitionSpec = { if (slides) rankSlide(initialState, targetState) else rankCut },
            label = "rank",
        ) { shown ->
            // The rank on its way out is not read out beside the new one
            val leaving = shown != target
            Text(
                when {
                    rank == null -> RANK_SAMPLE
                    shown == null -> stringResource(R.string.rank_none)
                    else -> shown.toString()
                },
                Modifier.padding(horizontal = 2.dp).then(
                    when {
                        rank == null || leaving -> Modifier.clearAndSetSemantics {}
                        shown == null -> Modifier.clearAndSetSemantics { contentDescription = none }
                        else -> Modifier
                    },
                ),
                style = RankTextStyle,
                color = if (rank == null) Color.Transparent else player.badgeText,
            )
        }
    }
}

/** A rank changing at once. */
private val rankCut = EnterTransition.None togetherWith ExitTransition.None

/** A rank changing slides this long. */
private const val RANK_SLIDE_MS = 300

/** How a rank circle goes from [from] to [to]: a better rank slides up, a worse one down; none in or out cuts. */
private fun rankSlide(
    from: Int?,
    to: Int?,
): ContentTransform {
    if (from == null || to == null || from == to) return rankCut
    // Better (lower) comes up from below, the old one leaves upwards
    val sign = if (to < from) 1 else -1
    val spec = tween<IntOffset>(RANK_SLIDE_MS)
    return (slideInVertically(spec) { sign * it } + fadeIn(tween(RANK_SLIDE_MS))) togetherWith
        (slideOutVertically(spec) { -sign * it } + fadeOut(tween(RANK_SLIDE_MS)))
}

/** The owner's name; "You" for the own player. */
@Composable
fun ownerName(owner: OwnerUi): String = owner.name ?: stringResource(R.string.you)
