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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.softShadow
import de.gebites.app.ui.theme.textOf
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown

private val RowShape = RoundedCornerShape(24.dp)

/** Below this width at the usual font size (large fonts count as a narrower screen) rows and the month are smaller. */
private const val COMPACT_DP = 380f

/** Below this the switch stands under the month, and a row's land under its name, so names keep their room. */
private const val NARROW_DP = 340f

/** The screen's width in dp as the text sees it: less with large fonts. */
@Composable
internal fun textWidthDp(): Float = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale

/**
 * The standings: the current season with all rows, then completed seasons, collapsed until tapped (last month says
 * "provisional" for its first 48 hours). Opened at a past season ([focusSeason], from the season wrap-up), that one
 * starts expanded and scrolled to. Pulling down syncs ([refreshing] while
 * it runs). The current season shows its points over the month as a graph; a tap on a name of it opens that player's
 * view on the map ([onOpenPlayer]; my own name mine), a tap elsewhere on a row folds it open. While [loading] (see
 * [UiState.scoresLoading]) the current season's rows show names only, with "…" for rank, land and points, and no graph.
 * The days left under the month open "How it works" at points and seasons ([onHowPoints]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
    score: ScoreUi,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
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
    HeaderedScreen(stringResource(R.string.standings), onBack, modifier, pale = true) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(14.dp),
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
                            Modifier.padding(start = 8.dp, top = 12.dp, end = 8.dp).semantics { heading() },
                            style = boardText(19.sp, FontWeight.W800),
                            color = colors.ink,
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
 * The current season: the month in large light letters over its year and days left, which open how points work
 * ([onHowPoints]), the [graph] of points so far (when there is one) with a switch to the [landGraph] of land, and all
 * rows.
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
    var kind by rememberSaveable { mutableStateOf(GraphKind.POINTS) }
    val shown = if (kind == GraphKind.LAND && landGraph != null) landGraph else graph
    val switches = graph != null && landGraph != null
    val narrow = textWidthDp() < NARROW_DP
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 10.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SeasonTitle(season.season, daysLeft(season.season, nowMs), onHowPoints, Modifier.weight(1f))
            if (switches && !narrow) GraphSwitch(kind, onChange = { kind = it }, Modifier.padding(start = 8.dp))
        }
        if (switches && narrow) GraphSwitch(kind, onChange = { kind = it }, Modifier.padding(horizontal = 8.dp))
        if (shown != null) StandingsGraph(shown, Modifier.padding(start = 8.dp, top = 6.dp, end = 8.dp, bottom = 2.dp))
        if (season.rows.isEmpty()) {
            Text(
                stringResource(R.string.standings_empty),
                Modifier.padding(horizontal = 8.dp),
                style = boardText(16.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
        StandingRows(season, onOpenPlayer = onOpenPlayer, loading = loading, counts = true)
    }
}

/** "December" over "2026, 3 days left ?", which opens how points work ([onHowPoints]). */
@Composable
private fun SeasonTitle(
    season: Season,
    daysLeft: Int,
    onHowPoints: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val left = if (daysLeft > 0) seasonDaysText(daysLeft) else stringResource(R.string.standings_last_day)
    // The line below is 48 dp high to tap: it reaches under the month, so the two texts stay close
    Column(modifier, verticalArrangement = Arrangement.spacedBy((-14).dp)) {
        LightTitle(formatMonth(season), size = if (textWidthDp() < COMPACT_DP) 32.sp else 38.sp)
        Row(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.how_points_work),
                    onClick = onHowPoints,
                ).heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.standings_days, season.year.toString(), left),
                Modifier.weight(1f, fill = false),
                style = boardText(15.sp, FontWeight.W600),
                color = LocalGebitesColors.current.inkSecondary,
            )
            HelpMark(Modifier.clearAndSetSemantics {})
        }
    }
}

/** Points or Land for the graph: two options on a pale track, the chosen one white; 48 dp to tap. */
@Composable
private fun GraphSwitch(
    kind: GraphKind,
    onChange: (GraphKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val sides = if (textWidthDp() < COMPACT_DP) 12.dp else 16.dp
    Box(modifier) {
        Box(Modifier.matchParentSize().padding(vertical = 3.dp).background(colors.ground, CircleShape))
        Row(Modifier.padding(horizontal = 3.dp).selectableGroup()) {
            for ((k, label) in listOf(
                GraphKind.POINTS to R.string.graph_points,
                GraphKind.LAND to R.string.graph_land,
            )) {
                val chosen = k == kind
                Box(
                    Modifier
                        .clip(CircleShape)
                        .selectable(selected = chosen, role = Role.Tab, onClick = { onChange(k) })
                        .heightIn(min = 48.dp)
                        .padding(vertical = 6.dp)
                        .then(if (chosen) Modifier.optionGround(colors.surface) else Modifier)
                        .heightIn(min = 36.dp)
                        .padding(horizontal = sides),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(label),
                        style = boardText(14.sp, FontWeight.W800),
                        color = if (chosen) colors.ink else colors.inkSecondary,
                    )
                }
            }
        }
    }
}

/** The chosen option's white pill, with a small soft shadow on its track. */
private fun Modifier.optionGround(surface: Color): Modifier =
    softShadow(CircleShape, blur = 6.dp, offsetY = 2.dp).background(surface, CircleShape)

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
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, PastCardShape)
            .clip(PastCardShape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (expanded) R.string.collapse else R.string.expand),
                onClick = onToggle,
            ).padding(horizontal = 10.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PastSeasonHead(season, expanded, onOpenRecap)
        if (season.provisional) {
            NoteText(
                stringResource(
                    R.string.season_provisional,
                    formatCountdown(countdown(season.season.finalAtMs - nowMs)),
                ),
            )
        }
        if (expanded) {
            // Its rows fold open as this month's do, mine from the start
            StandingRows(season)
            if (season.notScored.isNotEmpty()) {
                NoteText(
                    stringResource(
                        R.string.season_not_scored,
                        ownerNames(season.notScored),
                        formatMonth(season.season),
                    ),
                )
            }
        } else {
            season.rows.firstOrNull()?.let { winner ->
                FoldedSeason(winner, season.rows.firstOrNull { it.owner.isMe }?.takeIf { it.rank != 1 })
            }
        }
    }
}

private val PastCardShape = RoundedCornerShape(28.dp)

/** A past month's name over "Final since Dec 3", its Recap button and the fold's chevron. */
@Composable
private fun PastSeasonHead(
    season: SeasonUi,
    expanded: Boolean,
    onOpenRecap: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(formatSeason(season.season), style = boardText(17.sp, FontWeight.W900), color = colors.ink)
            if (season.final) {
                Text(
                    stringResource(R.string.season_final_since, formatFinalDay(season.season.finalAtMs)),
                    style = boardText(13.sp, FontWeight.W700),
                    color = colors.inkSecondary,
                )
            }
        }
        // Every final month keeps its recap: the one target inside the card
        if (season.final) {
            val description = stringResource(R.string.recap_open_description, formatSeason(season.season))
            SmallButton(
                stringResource(R.string.recap_open),
                onOpenRecap,
                Modifier.semantics { contentDescription = description },
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron_down),
            contentDescription = null,
            modifier = Modifier.size(22.dp).rotate(if (expanded) 180f else 0f),
            tint = colors.ink,
        )
    }
}

/** A past month folded: its [winner], and my place when I scored lower ([mine]). */
@Composable
private fun FoldedSeason(
    winner: StandingUi,
    mine: StandingUi?,
) {
    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RankCircle(winner.rank, winner.owner, size = ROW_RANK, textSize = ROW_RANK_TEXT)
            NameText(ownerName(winner.owner), Modifier.weight(1f))
            Points(winner.pointsTenths)
        }
        mine?.let {
            Text(
                stringResource(R.string.season_mine_folded, formatOrdinal(it.rank), formatPoints(it.pointsTenths)),
                Modifier.padding(start = 48.dp),
                style = LandColumnStyle,
                color = LocalGebitesColors.current.inkSecondary,
            )
        }
    }
}

/** A small grey line in a season's card. */
@Composable
private fun NoteText(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 8.dp),
        style = boardText(13.sp, FontWeight.W600),
        color = LocalGebitesColors.current.inkSecondary,
    )
}

/**
 * The rows of [season] with a thin line between each two, none at mine, which lies on a ground of its own. My row
 * starts folded open, the others folded; a tap folds one open to show where its points come from.
 */
@Composable
private fun StandingRows(
    season: SeasonUi,
    modifier: Modifier = Modifier,
    onOpenPlayer: ((String) -> Unit)? = null,
    loading: Boolean = false,
    counts: Boolean = false,
) {
    val rows = season.rows
    val myId =
        rows
            .firstOrNull { it.owner.isMe }
            ?.owner
            ?.id
    var unfolded by rememberSaveable(season.season.key, myId) { mutableStateOf(listOfNotNull(myId)) }
    val pointsWidth = pointsColumnWidth(rows, loading)
    Column(modifier) {
        rows.forEachIndexed { i, row ->
            val id = row.owner.id
            if (i > 0 && !row.owner.isMe && !rows[i - 1].owner.isMe) BlockDivider(Modifier.padding(horizontal = 8.dp))
            // By player, so a row that moves keeps its own count
            key(id) {
                StandingRow(
                    row,
                    pointsWidth,
                    onOpen = onOpenPlayer?.let { open -> { open(id) } },
                    unfolded = id in unfolded,
                    onToggle = { unfolded = if (id in unfolded) unfolded - id else unfolded + id },
                    loading = loading,
                    counts = counts,
                )
            }
        }
    }
}

/** A row's rank circle, larger than the map header's. */
private val ROW_RANK = 36.dp
private val ROW_RANK_TEXT = 17.sp

/**
 * A leaderboard row: rank, name, then the numbers in columns, the land (small and grey, landmarks before it; under the
 * name on a narrow screen) and the points, right-aligned in [pointsWidth] so they line up from row to row; my own row
 * is "You" on a pale blue ground. With [onOpen] (the current season) a tap on the name (at least 48 dp tall) opens the
 * player's view; a tap elsewhere on the row ([onToggle]) folds it open ([unfolded]) to show where its points come
 * from, a chevron (or its room) after the points. While [loading] the numbers read "…" and it does not fold open. With
 * [counts] my points count to a new value and a changed rank slides (Look > Motion).
 */
@Composable
private fun StandingRow(
    standing: StandingUi,
    pointsWidth: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    unfolded: Boolean = false,
    loading: Boolean = false,
    counts: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    val me = standing.owner.isMe
    val gap = if (textWidthDp() < COMPACT_DP) 8.dp else 12.dp
    val narrow = textWidthDp() < NARROW_DP
    val foldState = stringResource(if (unfolded) R.string.standing_unfolded else R.string.standing_folded)
    val breakdown = standing.breakdown.takeUnless { loading }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RowShape)
            .then(if (me) Modifier.background(LocalGebitesColors.current.mineGround) else Modifier)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (unfolded) R.string.collapse else R.string.expand),
                onClick = onToggle,
            ).semantics { stateDescription = foldState },
    ) {
        Row(
            Modifier.heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RankCircle(
                standing.rank.takeUnless { loading },
                standing.owner,
                unranked = !standing.ranked,
                slides = counts,
                size = ROW_RANK,
                textSize = ROW_RANK_TEXT,
            )
            Spacer(Modifier.width(gap))
            // The name is 48 dp high to tap: land under it moves up beside its letters
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((-10).dp)) {
                PlayerName(standing.owner, onOpen)
                if (narrow) LandColumn(standing, loading)
            }
            Spacer(Modifier.width(8.dp))
            if (!narrow) {
                LandColumn(standing, loading)
                Spacer(Modifier.width(gap))
            }
            Points(standing.pointsTenths.takeUnless { loading }, minWidth = pointsWidth, counts = counts && me)
            // Folds open: a chevron says so, turned while open; rows that do not keep its room, so the points align
            val chevron = Modifier.padding(start = 2.dp).size(20.dp)
            if (breakdown != null) {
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
        if (unfolded && breakdown != null) {
            // From the name's edge to the points': the chevron's room stays free on the right
            BreakdownLines(
                breakdown,
                standing.pointsTenths,
                Modifier.padding(start = 8.dp + ROW_RANK + gap, end = 30.dp, bottom = 14.dp),
            )
        }
    }
}

/** A row's name; with [onOpen] a tap on it, 48 dp high, opens the player's view. */
@Composable
private fun PlayerName(
    owner: OwnerUi,
    onOpen: (() -> Unit)?,
) {
    Box(
        Modifier.heightIn(min = 48.dp).then(
            if (onOpen != null) {
                Modifier.clip(RoundedCornerShape(12.dp)).clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.player_open),
                    onClick = onOpen,
                )
            } else {
                Modifier
            },
        ),
        contentAlignment = Alignment.CenterStart,
    ) {
        NameText(ownerName(owner), weight = if (owner.isMe) FontWeight.W900 else FontWeight.W800)
    }
}

/** A player's name on one line, smaller where a long one needs it. */
@Composable
private fun NameText(
    name: String,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.W800,
) {
    val size = if (textWidthDp() < COMPACT_DP) 16.sp else 18.sp
    BasicText(
        name,
        modifier,
        style = boardText(size, weight).copy(color = LocalGebitesColors.current.ink),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = size),
    )
}

/** Where a row's points come from, a line each: bonuses in green and aging in amber, as in the chips. */
@Composable
private fun BreakdownLines(
    breakdown: ShownBreakdown,
    pointsTenths: Long,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current

    fun TextPart.styled() =
        buildAnnotatedString {
            val effect = effect
            if (effect == null) {
                append(text)
            } else {
                withStyle(SpanStyle(color = colors.textOf(effect))) { append(text) }
            }
        }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        breakdownLines(scoreStrings(), breakdown, pointsTenths).forEach { line ->
            val label = buildAnnotatedString { line.label.forEach { append(it.styled()) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = boardText(15.sp, FontWeight.W600), color = colors.ink)
                Text(
                    line.value.styled(),
                    style = boardText(15.sp, FontWeight.W800),
                    color = colors.ink,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

private val LandColumnStyle = boardText(13.sp, FontWeight.W600)

/**
 * A row's land column: "123 ha" ("–" without land, read out as "No land"), and with landmarks held their bonus before
 * it, a landmark icon with "+20" (read out as "123 ha plus 20 ha from landmarks"), so the hectares line up; "…" while
 * [loading].
 */
@Composable
private fun LandColumn(
    standing: StandingUi,
    loading: Boolean,
) {
    val colors = LocalGebitesColors.current
    if (loading) {
        Text(UNKNOWN_NUMBER, style = LandColumnStyle, color = colors.inkSecondary)
        return
    }
    val column = landColumn(standing.areaM2, standing.bonusM2)
    val land = column.hectares?.let { stringResource(R.string.ha_value, it) }
    val bonus = column.landmarkHa?.toString()
    val spoken =
        when {
            land == null -> stringResource(R.string.no_land)
            bonus != null -> stringResource(R.string.ha_with_landmarks_spoken, land, bonus)
            else -> land
        }
    // On a narrow screen the landmarks may take a line of their own; a number keeps its unit
    FlowRow(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        if (bonus != null) {
            Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_landmark_tower),
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = colors.inkSecondary,
                )
                Text(
                    stringResource(R.string.landmark_bonus_short, bonus),
                    Modifier.padding(start = 2.dp),
                    style = LandColumnStyle,
                    color = colors.inkSecondary,
                    softWrap = false,
                )
            }
        }
        Text(
            land ?: stringResource(R.string.rank_none),
            style = LandColumnStyle,
            color = colors.inkSecondary,
            softWrap = false,
        )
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
    val style = pointsStyle()
    val widest =
        remember(rows, loading, density, measurer, style) {
            val texts = if (loading) listOf(UNKNOWN_NUMBER) else rows.map { formatPoints(it.pointsTenths) }
            texts.maxOfOrNull { measurer.measure(it, style, maxLines = 1).size.width } ?: 0
        }
    return with(density) { widest.toDp() }
}

/** Stands for a number not known yet. */
internal const val UNKNOWN_NUMBER = "…"

@Composable
private fun pointsStyle() = boardText(if (textWidthDp() < COMPACT_DP) 21.sp else 23.sp, FontWeight.W600)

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
        style = pointsStyle(),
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
 * The rank circle in the player's colour, [size] wide at the least (see [RANK_CIRCLE]); empty for a [rank] not known
 * yet (null), a dash for a player who has no points to rank by ([unranked], see [StandingUi.ranked]). With [slides] (live standings, not
 * history) a new rank slides into place (Look > Motion).
 */
@Composable
fun RankCircle(
    rank: Int?,
    owner: OwnerUi,
    modifier: Modifier = Modifier,
    unranked: Boolean = false,
    slides: Boolean = false,
    size: Dp = RANK_CIRCLE,
    textSize: TextUnit = RankTextStyle.fontSize,
) {
    val player = LocalGebitesColors.current.players.let { it[owner.colorIndex.mod(it.size)] }
    val none = stringResource(R.string.rank_none_description)
    Box(
        modifier
            .circleAround(size)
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
                style = RankTextStyle.copy(fontSize = textSize),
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
