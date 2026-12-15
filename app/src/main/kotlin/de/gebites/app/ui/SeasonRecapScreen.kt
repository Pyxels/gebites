package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.Effect
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.score.Season
import de.gebites.core.story.AgingStep

private val RecapCardShape = RoundedCornerShape(20.dp)
private val TileShape = RoundedCornerShape(16.dp)
private val StepShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
private val AgingShape = RoundedCornerShape(16.dp)

/** What the recap sheet does. */
class RecapActions(
    val onClose: () -> Unit,
    /** "December standings": that month in the leaderboard. */
    val onOpenStandings: (String) -> Unit,
    /** "Show my land": my player view on the map. */
    val onShowMyLand: () -> Unit,
    /** Run, for a player who did not score. */
    val onRun: () -> Unit,
)

/**
 * The recap of a final season, full screen: the podium, where my points came from with my land, runs and the season's
 * biggest loop (or, when I did not score, who won and that one loop puts me on the board), the next aging step of my
 * land, and the season's standings, my land (or Run) and Close.
 */
@Composable
fun SeasonRecapScreen(
    recap: SeasonRecapUi,
    actions: RecapActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val month = formatMonth(recap.season)
    Column(
        modifier
            .fillMaxSize()
            .background(colors.ground)
            .pointerInput(Unit) {}
            .padding(
                start = insets.calculateStartPadding(direction) + 16.dp,
                end = insets.calculateEndPadding(direction) + 16.dp,
                top = insets.calculateTopPadding() + 20.dp,
                bottom = insets.calculateBottomPadding() + 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.recap_kicker),
                    style = boardText(13.sp, FontWeight.W800),
                    color = colors.inkSecondary,
                )
                Text(
                    formatSeason(recap.season),
                    style = boardText(28.sp, FontWeight.W900),
                    color = colors.ink,
                )
            }
            HeaderButton(R.drawable.ic_close, stringResource(R.string.recap_close), actions.onClose)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (recap.podium.isEmpty()) {
                Text(
                    stringResource(R.string.recap_nobody, month),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.inkSecondary,
                )
            } else {
                Podium(recap.podium)
            }
            val mine = recap.mine
            if (mine != null) {
                MyPoints(mine)
                Tiles(recap, mine)
            } else {
                Invite(recap)
            }
            recap.nextAging?.let { AgingNote(it, recap.nowMs) }
        }
        SideBySideOrStacked(10.dp) {
            SecondaryPill(
                stringResource(R.string.recap_standings, month),
                { actions.onOpenStandings(recap.season.key) },
            )
            PrimaryPillButton(
                stringResource(if (recap.mine != null) R.string.recap_show_land else R.string.run),
                if (recap.mine != null) actions.onShowMyLand else actions.onRun,
            )
        }
    }
}

/** The first three, the first in the middle on the highest step. */
@Composable
private fun Podium(rows: List<StandingUi>) {
    val colors = LocalGebitesColors.current
    val order = if (rows.size >= 2) listOf(rows[1], rows[0]) + rows.drop(2) else rows
    val description = stringResource(R.string.recap_podium)
    Row(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, RecapCardShape)
            .semantics(mergeDescendants = false) { contentDescription = description }
            .padding(start = 12.dp, end = 12.dp, top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        order.forEach { row ->
            val place = rows.indexOf(row)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                OwnerBadge(row.owner)
                Spacer(Modifier.height(4.dp))
                Text(
                    ownerName(row.owner),
                    style = boardText(14.sp, FontWeight.W800),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(formatPoints(row.pointsTenths), style = boardText(15.sp, FontWeight.W900), color = colors.ink)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(STEP_HEIGHTS.getOrElse(place) { STEP_HEIGHTS.last() }.dp)
                        .background(Color(row.owner.color.pastel), StepShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(row.rank.toString(), style = boardText(24.sp, FontWeight.W900), color = colors.ink)
                }
            }
        }
    }
}

/** The podium's steps: first, second, third. */
private val STEP_HEIGHTS = listOf(104, 70, 48)

/** "Where your 22,562 came from": a bar of the parts, and the parts as chips (what aging cost in amber). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyPoints(mine: StandingUi) {
    val colors = LocalGebitesColors.current
    val breakdown = mine.breakdown
    Column(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, RecapCardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.recap_points_from, formatPoints(mine.pointsTenths)),
            style = boardText(16.sp, FontWeight.W900),
            color = colors.ink,
        )
        if (breakdown == null) return@Column
        val split = recapParts(recapStrings(), breakdown, mine.pointsTenths)
        val total = split.parts.sumOf { it.tenths }
        if (total > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp)),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                split.parts.filter { it.tenths > 0 }.forEach { part ->
                    Box(
                        Modifier
                            .weight(part.tenths.toFloat())
                            .height(14.dp)
                            .background(
                                when (part.kind) {
                                    RecapPartKind.LAND -> colors.primary
                                    RecapPartKind.LANDMARKS -> colors.bonus
                                    else -> BONUS_BAR
                                },
                            ),
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            split.parts.forEach { part ->
                if (part.kind == RecapPartKind.LAND) {
                    Text(
                        part.text,
                        Modifier
                            .background(colors.ground, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        style = boardText(13.sp, FontWeight.W800),
                        color = colors.ink,
                    )
                } else {
                    EffectChip(part.text, Effect.BONUS)
                }
            }
            split.aging?.let { EffectChip(it, Effect.AGING) }
        }
    }
}

/** The patterns of the chips of "Where your points came from", from the app's resources. */
@Composable
private fun recapStrings() =
    RecapStrings(
        land = stringResource(R.string.recap_part_land),
        landmarks = stringResource(R.string.recap_part_landmarks),
        group = stringResource(R.string.recap_part_group),
        steal = stringResource(R.string.recap_part_steal),
        aged = stringResource(R.string.breakdown_aged),
    )

/** The group and steal bonuses in the bar: a lighter green than the landmarks. */
private val BONUS_BAR = Color(0xFF4ADE80)

/** My land at month end, my runs that claimed, and the season's biggest loop. */
@Composable
private fun Tiles(
    recap: SeasonRecapUi,
    mine: StandingUi,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(
            stringResource(R.string.recap_ha, formatHa(mine.areaM2)),
            stringResource(R.string.recap_land_end),
            Modifier.weight(1f),
        )
        Tile(
            recap.runsClaimed.toString(),
            pluralStringResource(R.plurals.recap_runs, recap.runsClaimed),
            Modifier.weight(1f),
        )
        recap.biggest?.let { biggest ->
            Tile(
                stringResource(R.string.recap_ha, formatHa(biggest.m2)),
                stringResource(
                    R.string.recap_biggest,
                    ownerName(biggest.owner),
                    formatShortDay(biggest.atMs, recap.nowMs),
                ),
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Tile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .boardCard(colors, TileShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(value, style = boardText(17.sp, FontWeight.W900), color = colors.ink, maxLines = 1)
        Text(label, style = boardText(12.sp, FontWeight.W700), color = colors.inkSecondary)
    }
}

/** For a player who did not score: who won, and that one loop puts them on the board. */
@Composable
private fun Invite(recap: SeasonRecapUi) {
    val colors = LocalGebitesColors.current
    val month = formatMonth(recap.season)
    Column(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, RecapCardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        recap.podium.firstOrNull()?.let { winner ->
            val whole = (winner.pointsTenths / 10).toInt()
            Text(
                pluralStringResource(
                    R.plurals.recap_winner,
                    whole,
                    ownerName(winner.owner),
                    month,
                    formatPoints(winner.pointsTenths),
                ),
                style = boardText(19.sp, FontWeight.W900),
                color = colors.ink,
            )
        }
        val days = monthAgeDays(recap.nowMs)
        val current = formatMonth(Season.of(recap.nowMs))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.W900, color = colors.ink)) {
                    append(
                        if (days < 1) {
                            stringResource(R.string.recap_month_new, current)
                        } else {
                            pluralStringResource(R.plurals.recap_month_age, days, current, days)
                        },
                    )
                }
                append(" ")
                append(stringResource(R.string.recap_invite))
            },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.inkSecondary,
        )
    }
}

/** The next aging step of my land, in the aging amber. */
@Composable
private fun AgingNote(
    step: AgingStep,
    nowMs: Long,
) {
    val colors = LocalGebitesColors.current
    Text(
        agingText(step, nowMs, colors.aging),
        Modifier
            .fillMaxWidth()
            .background(colors.agingTint, AgingShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.aging,
    )
}

/** "Your 12.4 ha ages to 75 % on Jan 9." in bold in [lead], then what to do about it. */
@Composable
private fun agingText(
    step: AgingStep,
    nowMs: Long,
    lead: Color,
) = buildAnnotatedString {
    withStyle(SpanStyle(fontWeight = FontWeight.W900, color = lead)) {
        append(stringResource(R.string.recap_aging, formatHa(step.m2), step.percent, formatShortDay(step.atMs, nowMs)))
    }
    append(" ")
    append(
        stringResource(
            if (step.percent ==
                AGING_FIRST_STEP
            ) {
                R.string.recap_aging_keep
            } else {
                R.string.recap_aging_back
            },
        ),
    )
}

/** What land earns after its first aging step: from full points, so running it again keeps it at full. */
private const val AGING_FIRST_STEP = 75

/**
 * The buttons of [content] side by side in equal widths, [gap] apart, when each label fits in its share of the width
 * ([fitsSideBySide]); else stacked in the full width (large fonts), so no label is cut off.
 */
@Composable
private fun SideBySideOrStacked(
    gap: Dp,
    content: @Composable () -> Unit,
) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val width = constraints.maxWidth
        val widths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        if (fitsSideBySide(widths, width, gapPx)) {
            val each = (width - gapPx * (measurables.size - 1)) / measurables.size
            val placeables = measurables.map { it.measure(Constraints.fixedWidth(each)) }
            layout(width, placeables.maxOf { it.height }) {
                placeables.forEachIndexed { i, p -> p.placeRelative(i * (each + gapPx), 0) }
            }
        } else {
            val placeables = measurables.map { it.measure(Constraints.fixedWidth(width)) }
            layout(width, placeables.sumOf { it.height } + gapPx * (placeables.size - 1)) {
                var y = 0
                placeables.forEach {
                    it.placeRelative(0, y)
                    y += it.height + gapPx
                }
            }
        }
    }
}

/** Whether items as wide as [widths] each fit in an equal share of [width], [gap] apart. */
internal fun fitsSideBySide(
    widths: List<Int>,
    width: Int,
    gap: Int,
): Boolean {
    if (widths.isEmpty()) return true
    val each = (width - gap * (widths.size - 1)) / widths.size
    return widths.all { it <= each }
}

/** A white pill with the label in the primary colour, beside a [PrimaryPillButton]. */
@Composable
private fun SecondaryPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .heightIn(min = 52.dp)
            .boardCard(colors, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = colors.primary,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * The new month's card on the map while last month is provisional: points start again, when last month locks with my
 * place in it so far, and what of my land ages next. Got it puts it away; "December standings" opens last month.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthStartCard(
    start: MonthStartUi,
    onDone: () -> Unit,
    onOpenStandings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val last = formatMonth(start.season)
    val current = formatMonth(start.season.next())
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, RecapCardShape)
            .padding(start = 18.dp, end = 12.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.month_start_title, current),
            Modifier.padding(end = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
        Text(
            stringResource(
                if (start.holdsLand) R.string.month_start_text else R.string.month_start_text_no_land,
                current,
            ),
            Modifier.padding(end = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink,
        )
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.W900, color = colors.ink)) {
                    append(stringResource(R.string.month_start_locks, last, formatWeekdayClock(start.finalAtMs)))
                }
                append(" ")
                append(stringResource(R.string.month_start_locks_rest))
                start.mine?.let { mine ->
                    append(" ")
                    append(
                        stringResource(
                            R.string.month_start_rank,
                            formatOrdinal(mine.rank),
                            formatPoints(mine.pointsTenths),
                        ),
                    )
                }
            },
            Modifier.padding(end = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
        start.nextAging?.let { step ->
            Text(
                agingText(step, start.finalAtMs, colors.ink),
                Modifier.padding(end = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        // Under each other when they do not fit side by side (large fonts)
        FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.month_start_done), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = onOpenStandings) {
                Text(stringResource(R.string.recap_standings, last), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
