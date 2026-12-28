package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.score.Season
import de.gebites.core.story.recentRunsOf
import java.util.Locale

/**
 * A row of history's Recent runs: the run of first claim [seq], shown on the slider from [ms]; [runners] ran it (its
 * claimer first, whose colour the row wears), it claimed [claimM2] and took land from [takenFrom] (most first).
 * [takenFromMe] gives it the slider's red mark; [closedByHand] is a loop closed by hand, its own row.
 */
@Immutable
data class RecentRunUi(
    val seq: Long,
    val ms: Long,
    val runners: List<OwnerUi>,
    val claimM2: Double,
    val takenFrom: List<OwnerUi>,
    val takenFromMe: Boolean,
    val closedByHand: Boolean,
)

/** Every run of [state] that claimed land as a row of Recent runs, newest first, named by [owners]. Off the main thread. */
fun recentRuns(
    state: ClaimState,
    owners: Owners,
): List<RecentRunUi> =
    recentRunsOf(state, owners.meId).map {
        RecentRunUi(
            seq = it.seq,
            ms = it.ms,
            runners = it.runners.map(owners::resolve),
            claimM2 = it.claimM2,
            takenFrom = it.takenFrom.map(owners::resolve),
            takenFromMe = it.takenFromMe,
            closedByHand = it.closedByHand,
        )
    }

private val RowShape = RoundedCornerShape(14.dp)

/** The list takes this share of the window's height at most, less what the sheet has around it. */
private const val SHEET_SHARE = 0.92f
private val AROUND_LIST = 92.dp

/** A row of the sheet's list: a month's heading or a run. */
private sealed interface RecentItem {
    data class Month(
        val season: Season,
    ) : RecentItem

    data class Run(
        val run: RecentRunUi,
    ) : RecentItem
}

/**
 * Recent runs: a sheet over the map with every run that claimed land, newest first under a heading per month (see
 * [RecentRunUi]). The last run until [atMs], the time the map shows, is marked, and the list opens there. A tap on a
 * row picks it ([onPick], by its seq); the X, Back or a swipe down closes the sheet ([onDismiss]). Its title stays
 * while the runs scroll.
 */
@Composable
fun RecentRunsSheet(
    runs: List<RecentRunUi>,
    atMs: Long,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AppSheet(stringResource(R.string.history_recent_runs), onDismiss) {
        if (runs.isEmpty()) {
            Text(
                stringResource(R.string.history_recent_runs_empty),
                style = boardText(16.sp, FontWeight.W600),
                color = LocalGebitesColors.current.inkSecondary,
            )
            return@AppSheet
        }
        val shownSeq = runs.firstOrNull { floorMinute(it.ms) <= atMs }?.seq
        val largest = remember(runs) { runs.maxOf { it.claimM2 }.coerceAtLeast(1.0) }
        val items =
            remember(runs) {
                runs.groupBy { Season.of(it.ms) }.flatMap { (season, rows) ->
                    listOf(RecentItem.Month(season)) + rows.map { RecentItem.Run(it) }
                }
            }
        // Opens at the run marked, with the heading or the row before it above
        val opensAt = items.indexOfFirst { it is RecentItem.Run && it.run.seq == shownSeq }
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (opensAt - 1).coerceAtLeast(0))
        val window =
            with(LocalDensity.current) {
                LocalWindowInfo.current.containerSize.height
                    .toDp()
            }
        val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // A height of its own: the sheet around it scrolls too, and only the rows in sight are made
        LazyColumn(
            Modifier.heightIn(max = (window * SHEET_SHARE - AROUND_LIST - bar).coerceAtLeast(120.dp)),
            state = listState,
        ) {
            items(
                items,
                key = {
                    when (it) {
                        is RecentItem.Month -> it.season.key
                        is RecentItem.Run -> it.run.seq
                    }
                },
                contentType = { it::class },
            ) {
                when (it) {
                    is RecentItem.Month -> {
                        SectionLabel(
                            formatSeason(it.season),
                            Modifier.padding(start = 4.dp, top = 12.dp, end = 8.dp, bottom = 2.dp),
                        )
                    }

                    is RecentItem.Run -> {
                        RecentRunRow(it.run, it.run.claimM2 / largest, it.run.seq == shownSeq) { onPick(it.run.seq) }
                    }
                }
            }
        }
    }
}

/**
 * A run: a bar in its runners' colours, as tall as its [share] of the largest run's land, who ran it, when and from
 * whom, and its land, with the slider's red mark when it took land from me. The one the map shows ([shown]) lies on
 * the pale blue ground.
 */
@Composable
private fun RecentRunRow(
    run: RecentRunUi,
    share: Double,
    shown: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RowShape)
            .then(if (shown) Modifier.background(LocalGebitesColors.current.mineGround) else Modifier)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.history_recent_run_show),
                onClick = onClick,
            ).semantics { selected = shown }
            .heightIn(min = 60.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RunBar(run.runners, share)
        Column(Modifier.weight(1f)) {
            Text(runnersOf(run.runners), style = boardText(16.sp, FontWeight.W900), color = colors.ink)
            Text(factsOf(run), style = boardText(13.sp, FontWeight.W600), color = colors.inkSecondary)
        }
        if (run.takenFromMe) {
            val loss = stringResource(R.string.history_recent_run_loss)
            Canvas(Modifier.size(width = 12.dp, height = 8.dp).semantics { contentDescription = loss }) {
                drawLossMark(Offset(size.width / 2, size.height), size, colors.danger)
            }
        }
        Text(
            stringResource(R.string.player_run_land, formatHa(run.claimM2)),
            style = boardText(16.sp, FontWeight.W900),
            color = colors.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** A run's bar in the colours of its [runners], from 10 dp to 40 dp tall with its [share] of the largest's land. */
@Composable
private fun RunBar(
    runners: List<OwnerUi>,
    share: Double,
) {
    Column(
        Modifier
            .padding(horizontal = 3.dp)
            .size(width = 5.dp, height = 10.dp + 30.dp * share.toFloat())
            .clip(CircleShape),
    ) {
        for (runner in runners) Box(Modifier.weight(1f).fillMaxWidth().background(Color(runner.color.base)))
    }
}

/** "You", "Cleo", "Ann and you": who ran it, its claimer first. */
@Composable
private fun runnersOf(runners: List<OwnerUi>): String {
    val you = stringResource(R.string.you)
    val youInside = stringResource(R.string.player_you)
    val pairFormat = stringResource(R.string.names_pair)
    val names = runners.mapIndexed { i, o -> o.name ?: if (i == 0) you else youInside }
    return joinNames(names) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
}

/** "Dec 20, 08:10, from you and Cleo, closed by hand": when, whom it took land from, and a loop closed by hand. */
@Composable
private fun factsOf(run: RecentRunUi): String {
    val you = stringResource(R.string.player_you)
    val pairFormat = stringResource(R.string.names_pair)
    val parts = mutableListOf(formatRunTime(run.ms))
    if (run.takenFrom.isNotEmpty()) {
        val from =
            joinNames(run.takenFrom.map { it.name ?: you }) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
        parts += stringResource(R.string.history_recent_run_from, from)
    }
    if (run.closedByHand) parts += stringResource(R.string.closed_by_hand)
    return parts.joinToString(", ")
}
