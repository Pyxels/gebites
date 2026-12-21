package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

/**
 * Recent runs: a sheet over the map with every run that claimed land, newest first under a heading per month (see
 * [RecentRunUi]); a tap on a row picks it ([onPick], by its seq), Back or a swipe down closes it ([onDismiss]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentRunsSheet(
    runs: List<RecentRunUi>,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                stringResource(R.string.history_recent_runs),
                Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 8.dp)
                    .semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
            )
            if (runs.isEmpty()) {
                Text(
                    stringResource(R.string.history_recent_runs_empty),
                    Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.inkSecondary,
                )
                return@Column
            }
            val bySeason = runs.groupBy { Season.of(it.ms) }
            LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
                bySeason.forEach { (season, rows) ->
                    item(key = "season:${season.key}") {
                        Text(
                            formatSeason(season),
                            Modifier
                                .padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
                                .semantics { heading() },
                            style = boardText(14.sp, FontWeight.W900),
                            color = colors.inkSecondary,
                        )
                    }
                    items(rows, key = { it.seq }) { run -> RecentRunRow(run) { onPick(run.seq) } }
                }
            }
        }
    }
}

/**
 * A run: a bar in its claimer's colour with a red mark above when it took land from me (as on the slider), who ran it,
 * when and from whom, and its land.
 */
@Composable
private fun RecentRunRow(
    run: RecentRunUi,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val claimer = run.runners.first()
    val bar = Color(claimer.color.base)
    val danger = colors.danger
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RowShape)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.history_recent_run_show),
                onClick = onClick,
            ).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(width = 10.dp, height = 28.dp)) {
            val barW = 3.dp.toPx()
            val barH = 16.dp.toPx()
            val top = size.height - barH
            drawRoundRect(bar, Offset((size.width - barW) / 2, top), Size(barW, barH), CornerRadius(barW / 2))
            if (run.takenFromMe) {
                val markW = 7.dp.toPx()
                val tip = top - 2.dp.toPx()
                val mark =
                    Path().apply {
                        moveTo(size.width / 2 - markW / 2, tip - 5.dp.toPx())
                        lineTo(size.width / 2 + markW / 2, tip - 5.dp.toPx())
                        lineTo(size.width / 2, tip)
                        close()
                    }
                drawPath(mark, danger)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                runnersOf(run.runners),
                style = boardText(16.sp, FontWeight.W800),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                factsOf(run),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        Text(
            stringResource(R.string.player_run_land, formatHa(run.claimM2)),
            style = boardText(16.sp, FontWeight.W900),
            color = colors.ink,
            maxLines = 1,
        )
    }
}

/** "You", "Viola", "Ann and you": who ran it, its claimer first. */
@Composable
private fun runnersOf(runners: List<OwnerUi>): String {
    val you = stringResource(R.string.you)
    val youInside = stringResource(R.string.player_you)
    val pairFormat = stringResource(R.string.names_pair)
    val names = runners.mapIndexed { i, o -> o.name ?: if (i == 0) you else youInside }
    return joinNames(names) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
}

/** "Dec 20, 08:10 · from you and Nicolai · closed by hand": when, whom it took land from, and a loop closed by hand. */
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
    return parts.joinToString(" · ")
}
