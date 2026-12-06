package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val SeasonCardShape = RoundedCornerShape(20.dp)
private val OwnRowShape = RoundedCornerShape(14.dp)

/**
 * The standings: the current season with all rows, then completed seasons, collapsed until tapped, and at the end
 * the entries to "My runs" and to the battery and background notice. Pulling down syncs ([refreshing] while it runs).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
    score: ScoreUi,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onChangeColor: () -> Unit,
    onOpenBackgroundNotice: () -> Unit,
    onOpenMyRuns: () -> Unit,
    modifier: Modifier = Modifier,
    feedbackOn: Boolean = false,
    feedbackWaiting: Int = 0,
    onToggleFeedback: () -> Unit = {},
) {
    val colors = LocalGebitesColors.current
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    // The list covers the whole screen, insets included, so no touch reaches the map underneath
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.ground),
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    start = insets.calculateStartPadding(layoutDirection) + 16.dp,
                    top = insets.calculateTopPadding() + 16.dp,
                    end = insets.calculateEndPadding(layoutDirection) + 16.dp,
                    bottom = insets.calculateBottomPadding() + 16.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") { ScreenHeader(stringResource(R.string.standings), onBack) }
            item(key = "current") { CurrentSeasonCard(score.current, score.nowMs, onChangeColor) }
            item(key = "past") {
                Text(
                    stringResource(R.string.past_seasons),
                    style = boardText(14.sp, FontWeight.W800),
                    color = colors.inkSecondary,
                )
            }
            if (score.history.isEmpty()) {
                item(key = "past-empty") {
                    Text(
                        stringResource(R.string.past_seasons_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.inkSecondary,
                    )
                }
            }
            items(score.history, key = { it.season.key }) { season ->
                val key = season.season.key
                PastSeasonCard(
                    season = season,
                    expanded = key in expanded,
                    onToggle = { expanded = if (key in expanded) expanded - key else expanded + key },
                )
            }
            // My runs (to delete one), the battery and background notice (also after "Don't show again"), feedback mode
            item(key = "background") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onOpenMyRuns) { Text(stringResource(R.string.my_runs_entry)) }
                    TextButton(onClick = onOpenBackgroundNotice) { Text(stringResource(R.string.background_entry)) }
                    TextButton(onClick = onToggleFeedback) {
                        Text(
                            when {
                                !feedbackOn -> {
                                    stringResource(R.string.feedback_mode_off)
                                }

                                feedbackWaiting > 0 -> {
                                    pluralStringResource(
                                        R.plurals.feedback_mode_waiting,
                                        feedbackWaiting,
                                        feedbackWaiting,
                                    )
                                }

                                else -> {
                                    stringResource(R.string.feedback_mode_on)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentSeasonCard(
    season: SeasonUi,
    nowMs: Long,
    onChangeColor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val daysLeft = daysLeft(season.season, nowMs)
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, SeasonCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(formatSeason(season.season), style = MaterialTheme.typography.titleLarge, color = colors.ink)
        Text(
            if (daysLeft > 0) {
                pluralStringResource(R.plurals.season_ends_in_days, daysLeft, daysLeft)
            } else {
                stringResource(R.string.season_ends_today)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
        if (season.rows.isEmpty()) {
            Text(
                stringResource(R.string.standings_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
        }
        season.rows.forEach { StandingRow(it, onChangeColor) }
        Text(
            stringResource(R.string.scoring_rule),
            Modifier.padding(top = 4.dp),
            style = boardText(12.sp, FontWeight.W700),
            color = colors.inkSecondary,
        )
    }
}

@Composable
private fun PastSeasonCard(
    season: SeasonUi,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val winner = season.rows.firstOrNull()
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
            Text(
                formatSeason(season.season),
                Modifier.weight(1f),
                style = boardText(16.sp, FontWeight.W800),
                color = colors.ink,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_down),
                contentDescription = null,
                modifier = Modifier.size(22.dp).rotate(if (expanded) 180f else 0f),
                tint = colors.ink,
            )
        }
        if (expanded) {
            season.rows.forEach { StandingRow(it, onChangeColor = null) }
        } else if (winner != null) {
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
                Points(winner.points)
            }
        }
    }
}

/**
 * A leaderboard row: rank, name over land, points; my own row has a blue border and, with [onChangeColor] (the
 * current season only), changes my colour.
 */
@Composable
private fun StandingRow(
    standing: StandingUi,
    onChangeColor: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val me = standing.owner.isMe
    Row(
        modifier
            .fillMaxWidth()
            .then(if (me) Modifier.border(2.dp, colors.primary, OwnRowShape) else Modifier)
            .then(
                if (me && onChangeColor != null) {
                    Modifier.clip(OwnRowShape).clickable(
                        onClickLabel = stringResource(R.string.change_color),
                        role = Role.Button,
                        onClick = onChangeColor,
                    )
                } else {
                    Modifier
                },
            ).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RankCircle(standing.rank, standing.owner)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                ownerName(standing.owner),
                style = boardText(16.sp, FontWeight.W800),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.ha_value, formatHa(standing.areaM2)),
                style = boardText(12.sp, FontWeight.W700),
                color = colors.inkSecondary,
            )
        }
        Points(standing.points)
    }
}

/** Full points, for example "1,284 pts". */
@Composable
private fun Points(
    points: Long,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(modifier) {
        Text(
            formatPoints(points),
            Modifier.alignByBaseline(),
            style = boardText(20.sp, FontWeight.W900),
            color = colors.ink,
        )
        Spacer(Modifier.width(3.dp))
        Text(
            stringResource(R.string.points_unit),
            Modifier.alignByBaseline(),
            style = boardText(12.sp, FontWeight.W700),
            color = colors.inkSecondary,
        )
    }
}

/** The 30 dp rank circle in the player's colour. */
@Composable
fun RankCircle(
    rank: Int,
    owner: OwnerUi,
    modifier: Modifier = Modifier,
) {
    val player = LocalGebitesColors.current.players.let { it[owner.colorIndex % it.size] }
    Box(
        modifier
            .size(30.dp)
            .background(player.base, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(rank.toString(), style = boardText(14.sp, FontWeight.W900), color = player.badgeText)
    }
}

/** The owner's name; "You" for the own player. */
@Composable
fun ownerName(owner: OwnerUi): String = owner.name ?: stringResource(R.string.you)
