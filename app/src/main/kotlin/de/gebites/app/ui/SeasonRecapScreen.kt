package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
import kotlinx.coroutines.delay

private val RecapCardShape = RoundedCornerShape(20.dp)
private val TileShape = RoundedCornerShape(16.dp)
private val StepShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
private val AgingShape = RoundedCornerShape(16.dp)

/** What the recap sheet does. */
class RecapActions(
    val onClose: () -> Unit,
    /** "Standings": that month in the leaderboard. */
    val onOpenStandings: (String) -> Unit,
    /** "Show my land": my player view on the map. */
    val onShowMyLand: () -> Unit,
    /** "Start a run", for a player who did not score. */
    val onRun: () -> Unit,
    /** The next aging step tapped: the map shows that land. */
    val onShowAging: (AgingStep) -> Unit = {},
    /** "How it works", for a player who did not score. */
    val onHowItWorks: () -> Unit = {},
    /** The (i) of the awards: "How it works" at them. */
    val onHowAwards: () -> Unit = {},
    /** The story plays (again), or was told or skipped: the overview shows. */
    val onStory: (Boolean) -> Unit = {},
)

/**
 * The recap of a final season, full screen: my result (or, when I did not score, that the new month is open to me),
 * the podium, the awards, where my points came from with my runs and my land, the next aging step of my land, and the season's standings, my land (or "Start a run") and Close.
 */
@Composable
fun SeasonRecapScreen(
    recap: SeasonRecapUi,
    actions: RecapActions,
    modifier: Modifier = Modifier,
    /** Its story plays, one screen at a time, before the overview shows. */
    story: Boolean = false,
    /** The Feedback button, in the story's header and beside the overview's result; null while feedback mode is off. */
    feedback: (@Composable () -> Unit)? = null,
) {
    val pages = remember(recap) { storyPages(recap) }
    if (story && pages.isNotEmpty()) {
        // One the server sends meanwhile may have another page: the story goes on as it began
        val told = remember(recap.season) { recap to pages }
        RecapStoryScreen(told.first, told.second, onDone = { actions.onStory(false) }, modifier, feedback)
        return
    }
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
        // The title scrolls with the rest as one, the X stays; a fade at the bottom while more is below
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.weight(1f)) {
            // A short recap (a player who did not score) stands in the middle of the room below the title
            val short = recap.mine == null
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .heightIn(min = if (short) maxHeight else 0.dp),
                verticalArrangement = if (short) Arrangement.SpaceBetween else Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.padding(end = if (pages.isEmpty()) 56.dp else 108.dp)) {
                    Text(
                        stringResource(R.string.recap_kicker, formatFinalDay(recap.season.finalAtMs)),
                        style = boardText(13.sp, FontWeight.W800),
                        color = colors.inkSecondary,
                    )
                    Text(
                        formatSeason(recap.season),
                        style = boardText(28.sp, FontWeight.W900),
                        color = colors.ink,
                    )
                }
                RecapBody(recap, actions, month, feedback)
                if (short) Spacer(Modifier.height(0.dp))
            }
            Row(Modifier.align(Alignment.TopEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pages.isNotEmpty()) {
                    FloatingIconButton(
                        R.drawable.ic_play,
                        stringResource(R.string.story_play),
                        { actions.onStory(true) },
                    )
                }
                FloatingIconButton(R.drawable.ic_close, stringResource(R.string.recap_close), actions.onClose)
            }
            if (scroll.canScrollForward) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(32.dp)
                        .background(Brush.verticalGradient(listOf(colors.ground.copy(alpha = 0f), colors.ground))),
                )
            }
        }
        SideBySideOrStacked(10.dp) {
            SecondaryPill(
                stringResource(R.string.standings),
                { actions.onOpenStandings(recap.season.key) },
            )
            PrimaryPillButton(
                stringResource(if (recap.mine != null) R.string.recap_show_land else R.string.recap_start_run),
                if (recap.mine != null) actions.onShowMyLand else actions.onRun,
            )
        }
    }
}

/** The recap of [season] while it comes from the server: its title and the X, and a spinner unless it is there at once. */
@Composable
fun RecapLoadingScreen(
    season: Season,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    feedback: (@Composable () -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    var slow by remember(season) { mutableStateOf(false) }
    LaunchedEffect(season) {
        delay(LOADING_AFTER_MS)
        slow = true
    }
    Box(
        modifier
            .fillMaxSize()
            .background(colors.ground)
            .pointerInput(Unit) {}
            .safeDrawingPadding()
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
    ) {
        if (slow) {
            Text(
                formatSeason(season),
                Modifier.padding(end = 56.dp).semantics { heading() },
                style = boardText(28.sp, FontWeight.W900),
                color = colors.ink,
            )
            val label = stringResource(R.string.recap_loading)
            CircularProgressIndicator(
                Modifier.align(Alignment.Center).semantics { contentDescription = label },
                color = colors.ink,
            )
        }
        Row(Modifier.align(Alignment.TopEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FloatingIconButton(R.drawable.ic_close, stringResource(R.string.recap_close), onClose)
        }
        if (slow && feedback != null) Box(Modifier.align(Alignment.BottomEnd)) { feedback() }
    }
}

/** A recap the phone holds shows before this, so nothing flashes up in between. */
private const val LOADING_AFTER_MS = 400L

/** The recap under its title: my result or the invite, the podium, my points and tiles, the next aging step. */
@Composable
private fun RecapBody(
    recap: SeasonRecapUi,
    actions: RecapActions,
    month: String,
    feedback: (@Composable () -> Unit)?,
) {
    val colors = LocalGebitesColors.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val mine = recap.mine
        val headline = recapHeadline(recap)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                if (mine != null && headline != null) {
                    Result(headline, month)
                } else {
                    Invite(recap, actions.onHowItWorks)
                }
            }
            feedback?.invoke()
        }
        if (recap.podium.isNotEmpty()) Podium(recap.podium)
        if (recap.awards.isNotEmpty()) Awards(recap, actions.onHowAwards)
        if (mine != null) {
            MyPoints(mine)
            Tiles(recap, mine)
        }
        recap.nextAging?.let { step ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.recap_next_for_land),
                    style = boardText(13.sp, FontWeight.W800),
                    color = colors.inkSecondary,
                )
                AgingNote(step, recap.nowMs, onShow = { actions.onShowAging(step) })
            }
        }
    }
}

/** My result in one large line ("You won December") over how far ahead or behind ("10,971 points ahead of Bob"). */
@Composable
private fun Result(
    headline: RecapHeadline,
    month: String,
) {
    val colors = LocalGebitesColors.current
    val (title, line) = recapHeadlineText(headline, month)
    Column(
        Modifier.semantics(mergeDescendants = true) { heading() },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = boardText(22.sp, FontWeight.W900), color = colors.ink)
        line?.let { Text(it, style = boardText(15.sp, FontWeight.W800), color = colors.inkSecondary) }
    }
}

/** [headline] in words: "You won December" and "10,971 points ahead of Bob" (null when nobody else scored). */
@Composable
internal fun recapHeadlineText(
    headline: RecapHeadline,
    month: String,
): Pair<String, String?> =
    when (headline) {
        is RecapHeadline.Won -> {
            stringResource(R.string.recap_won, month) to
                headline.second?.let { second ->
                    val margin = headline.marginTenths ?: 0L
                    pluralStringResource(
                        R.plurals.recap_ahead,
                        pointsQuantity(margin),
                        formatPoints(margin),
                        ownerName(second),
                    )
                }
        }

        is RecapHeadline.TiedFirst -> {
            stringResource(R.string.recap_won, month) to
                stringResource(R.string.recap_tied, ownerNames(headline.others))
        }

        is RecapHeadline.Placed -> {
            stringResource(R.string.recap_finished, formatOrdinal(headline.rank)) to
                pluralStringResource(
                    R.plurals.recap_behind,
                    pointsQuantity(headline.gapTenths),
                    formatPoints(headline.gapTenths),
                    ownerName(headline.first),
                )
        }

        is RecapHeadline.Below -> {
            val title =
                if (headline.scorers > 0) {
                    stringResource(R.string.recap_finished_of, formatOrdinal(headline.rank), headline.scorers)
                } else {
                    stringResource(R.string.recap_finished, formatOrdinal(headline.rank))
                }
            title to
                pluralStringResource(
                    R.plurals.recap_behind_on,
                    pointsQuantity(headline.gapTenths),
                    formatPoints(headline.gapTenths),
                    ownerName(headline.third),
                    formatOrdinal(headline.thirdRank),
                )
        }
    }

/** The plural quantity for points shown as [tenths]: "1 point" only for exactly one whole point. */
internal fun pointsQuantity(tenths: Long): Int = if (tenths == 10L) 1 else 2

/**
 * The podium in three columns: the first in the middle with a crown and a larger badge, the second on the left, the
 * third on the right (see [podiumColumns]); each step as high as its rank ([podiumStep]), so players tied stand
 * equally high. Fewer who scored leave their columns empty.
 */
@Composable
private fun Podium(rows: List<StandingUi>) {
    val colors = LocalGebitesColors.current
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
        podiumColumns(rows).forEach { row ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (row == null) return@Column
                val first = row.rank == 1
                if (first) {
                    Icon(
                        painterResource(R.drawable.ic_crown),
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                        tint = colors.ink,
                    )
                }
                // The name under it says "You" already: my badge without the word
                OwnerBadge(row.owner, size = if (first) 48.dp else 40.dp, label = false)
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
                        .height(podiumStep(row.rank).dp)
                        .background(Color(row.owner.color.pastel), StepShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(row.rank.toString(), style = boardText(24.sp, FontWeight.W900), color = colors.ink)
                }
            }
        }
    }
}

/** The least width of a part of the points bar, so a small bonus still shows as a part. */
private val BAR_PART_MIN = 8.dp

/** The gap between the parts of the points bar. */
private val BAR_GAP = 2.dp

/**
 * "Where your 22,562 came from": a bar of the parts (land in my colour), and the parts as chips (aging in amber); the
 * points count up once as it opens.
 */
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
        // Counts up once as the recap opens (Look > Motion)
        val counted = countedTenths(mine.pointsTenths, from = 0)
        // Read out as the whole value at once
        val spoken = stringResource(R.string.recap_points_from, formatPoints(mine.pointsTenths))
        Text(
            stringResource(R.string.recap_points_from, formatPoints(counted)),
            Modifier.semantics { contentDescription = spoken },
            style = boardText(16.sp, FontWeight.W900),
            color = colors.ink,
        )
        if (breakdown == null) return@Column
        val split = recapParts(recapStrings(), breakdown, mine.pointsTenths)
        val shown = split.parts.filter { it.tenths > 0 }
        if (shown.isNotEmpty()) {
            val land = colors.players[mine.owner.colorIndex.mod(colors.players.size)].base
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp)),
            ) {
                val density = LocalDensity.current
                val widths =
                    with(density) {
                        barWidths(shown.map { it.tenths }, maxWidth.toPx(), BAR_PART_MIN.toPx(), BAR_GAP.toPx())
                    }
                Row(horizontalArrangement = Arrangement.spacedBy(BAR_GAP)) {
                    shown.forEachIndexed { i, part ->
                        Box(
                            Modifier
                                .width(with(density) { widths[i].toDp() })
                                .height(14.dp)
                                .background(
                                    when (part.kind) {
                                        RecapPartKind.LAND -> land
                                        RecapPartKind.LANDMARKS -> colors.bonus
                                        else -> BONUS_BAR
                                    },
                                ),
                        )
                    }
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

/** Above this font scale the tiles stack, so their numbers and labels keep their room. */
internal const val STACK_TILES_FONT_SCALE = 1.4f

/**
 * My runs that claimed land and my land at month end, side by side in equal heights; under each other with large
 * fonts.
 */
@Composable
private fun Tiles(
    recap: SeasonRecapUi,
    mine: StandingUi,
) {
    val tiles: List<Pair<String, String>> =
        listOf(
            recap.runsClaimed.toString() to pluralStringResource(R.plurals.recap_runs, recap.runsClaimed),
            stringResource(R.string.recap_ha, formatHa(mine.areaM2)) to stringResource(R.string.recap_land_end),
        )
    if (LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { (value, label) -> Tile(value, label, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { (value, label) -> Tile(value, label, Modifier.weight(1f).fillMaxHeight()) }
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

/**
 * For a player who did not score: the new month is open to them ([recapInvite]: wide open in its first week, later
 * the days left) and "How it works"; who won shows on the podium.
 */
@Composable
private fun Invite(
    recap: SeasonRecapUi,
    onHowItWorks: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val last = formatMonth(recap.season)
    val season = Season.of(recap.nowMs)
    val current = formatMonth(season)
    val next = formatMonth(season.next())
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.recap_open_title, current),
            Modifier.semantics { heading() },
            style = boardText(22.sp, FontWeight.W900),
            color = colors.ink,
        )
        Text(
            when (val invite = recapInvite(recap.nowMs)) {
                RecapInvite.Open -> {
                    stringResource(R.string.recap_open_text)
                }

                is RecapInvite.DaysLeft -> {
                    pluralStringResource(R.plurals.recap_open_days_left, invite.days, current, invite.days, next)
                }

                RecapInvite.LastDay -> {
                    stringResource(R.string.recap_open_last_day, current, next)
                }
            },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        // Who won shows on the podium below
        if (recap.podium.isEmpty()) {
            Text(
                stringResource(R.string.recap_nobody, last),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        TextButton(onClick = onHowItWorks, contentPadding = PaddingValues(horizontal = 0.dp)) {
            Text(stringResource(R.string.how_it_works), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * The next aging step of my land in the aging amber, with an hourglass; a button that shows that land on the map
 * ([onShow], "Show on map" in the primary colour).
 */
@Composable
private fun AgingNote(
    step: AgingStep,
    nowMs: Long,
    onShow: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val label = stringResource(R.string.aging_show)
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.agingTint, AgingShape)
            .clip(AgingShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onShow)
            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                painterResource(R.drawable.ic_hourglass),
                contentDescription = null,
                modifier = Modifier.size(18.dp).padding(top = 2.dp),
                tint = colors.aging,
            )
            Text(
                agingText(step, nowMs, colors.aging),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.aging,
            )
        }
        ShowOnMap(label, Modifier.align(Alignment.End))
    }
}

/** "Show on map ›" in the primary colour: what a tap on an aging note does. */
@Composable
private fun ShowOnMap(
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier.heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.primary)
        Icon(
            painterResource(R.drawable.ic_chevron_end),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = colors.primary,
        )
    }
}

/**
 * "115 ha of your land drop to 75 % on Jan 7." in bold in [lead], then what to do about it; a later step "115 ha
 * of your land drop to 50 % on Feb 6.".
 */
@Composable
private fun agingText(
    step: AgingStep,
    nowMs: Long,
    lead: Color,
) = buildAnnotatedString {
    val first = step.percent == AGING_FIRST_STEP
    withStyle(SpanStyle(fontWeight = FontWeight.W900, color = lead)) {
        append(
            stringResource(
                R.string.aging_step,
                formatHa(step.m2),
                step.percent,
                formatShortDay(step.atMs, nowMs),
            ),
        )
    }
    append(" ")
    append(stringResource(if (first) R.string.aging_keep else R.string.aging_back))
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

/** What the new month's card does. */
class MonthStartActions(
    /** Got it: put away for the season. */
    val onDone: () -> Unit,
    /** "December standings": that month in the leaderboard; the card stays. */
    val onOpenStandings: () -> Unit,
    /** The aging step tapped: the card goes, the map shows that land. */
    val onShowAging: () -> Unit,
    /** "How it works", on the card for a player without land. */
    val onHowItWorks: () -> Unit,
)

/**
 * The new month's card on the map while last month is provisional: one sentence that a new season began, then chips:
 * my place in last month so far, and what of my land ages next (tappable: the map shows it); when last month is final
 * only the pill next to the season says. Got it
 * puts it away; "December standings" opens last month. A player without land and last month's points
 * ([MonthStartUi.welcome]) gets how to start instead, with "How it works".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthStartCard(
    start: MonthStartUi,
    actions: MonthStartActions,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
) {
    val colors = LocalGebitesColors.current
    val last = formatMonth(start.season)
    val current = formatMonth(start.season.next())
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, RecapCardShape)
            .padding(start = 18.dp, end = 12.dp, top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.month_start_title, current),
            Modifier.padding(end = 6.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
        if (start.welcome) {
            Text(
                stringResource(R.string.month_start_welcome),
                Modifier.padding(end = 6.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = actions.onHowItWorks) {
                    Text(stringResource(R.string.how_it_works), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = actions.onDone) {
                    Text(stringResource(R.string.month_start_done), style = MaterialTheme.typography.labelLarge)
                }
            }
            return@Column
        }
        Text(
            stringResource(if (start.holdsLand) R.string.month_start_text else R.string.month_start_text_no_land),
            Modifier.padding(end = 6.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        // The numbers as chips: my place in last month so far, and the next aging step. When last month is final the
        // pill next to the season says, so not again here.
        if (start.mine != null || start.nextAging != null) {
            FlowRow(
                Modifier.padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                start.mine?.let { mine ->
                    val rank = formatOrdinal(mine.rank)
                    val points = formatPoints(mine.pointsTenths)
                    CardChip(
                        R.drawable.ic_crown.takeIf { mine.rank == 1 },
                        stringResource(R.string.month_start_rank_chip, rank, points),
                        spoken =
                            pluralStringResource(
                                R.plurals.month_start_rank,
                                pointsQuantity(mine.pointsTenths),
                                rank,
                                points,
                            ),
                    )
                }
                start.nextAging?.let { step -> AgingChip(step, nowMs, actions.onShowAging) }
            }
        }
        // Under each other when they do not fit side by side (large fonts)
        FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = actions.onDone) {
                Text(stringResource(R.string.month_start_done), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = actions.onOpenStandings) {
                Text(stringResource(R.string.recap_standings, last), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** A neutral chip of the new month's card, with a small [icon] before its [text]; [spoken] when it needs words. */
@Composable
private fun CardChip(
    @DrawableRes icon: Int?,
    text: String,
    spoken: String? = null,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .background(colors.ground, ChipShape)
            .then(if (spoken != null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(painterResource(it), contentDescription = null, Modifier.size(14.dp), tint = colors.ink) }
        Text(text, style = boardText(13.sp, FontWeight.W800), color = colors.ink)
    }
}

/**
 * The next aging step of my land as an amber chip, "115 ha → 75 % on Jan 7", with an hourglass and a chevron; 48 dp
 * to tap, and a tap shows that land on the map ([onShow]). Read out as the sentence, with "Show on map" as its action.
 */
@Composable
private fun AgingChip(
    step: AgingStep,
    nowMs: Long,
    onShow: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val day = formatShortDay(step.atMs, nowMs)
    val spoken =
        stringResource(
            R.string.aging_step,
            formatHa(step.m2),
            step.percent,
            day,
        )
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(ChipShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.aging_show), onClick = onShow)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .background(colors.agingTint, ChipShape)
                .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_hourglass),
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = colors.aging,
            )
            Text(
                stringResource(R.string.aging_chip, formatHa(step.m2), step.percent, day),
                style = boardText(13.sp, FontWeight.W800),
                color = colors.aging,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_end),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = colors.aging,
            )
        }
    }
}

private val ChipShape = RoundedCornerShape(8.dp)
