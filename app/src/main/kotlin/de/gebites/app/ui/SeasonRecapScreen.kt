package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.lightText
import de.gebites.app.ui.theme.softShadow
import de.gebites.core.score.Season
import de.gebites.core.story.AgingStep
import kotlinx.coroutines.delay

private val AgingShape = RoundedCornerShape(24.dp)

/** The recap keeps to this width on a tablet or in landscape. */
internal val RECAP_WIDTH = 520.dp

/** Beside the recap's texts. */
internal val RECAP_SIDES = 20.dp

/** Between two parts of the overview. */
internal val RECAP_GAP = 28.dp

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
 * The recap of a final season, one white page with my colour ([me]) fading out at its top (concept, Look > Dock): the
 * month, my result (or, when I did not score, that the new month is open to me), the podium, the awards, where my
 * points came from with my runs and my land, and the next aging step of my land. It scrolls as one; only the X and the
 * two buttons at the bottom stay: the season's standings and my land (or "Start a run").
 */
@Composable
fun SeasonRecapScreen(
    recap: SeasonRecapUi,
    actions: RecapActions,
    modifier: Modifier = Modifier,
    /** Its story plays, one screen at a time, before the overview shows. */
    story: Boolean = false,
    /** Me, for the colour at the top; also there when I did not score. */
    me: OwnerUi? = recap.mine?.owner,
    /** The Feedback button, in the story's header and beside the overview's title; null while feedback mode is off. */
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
    val left = insets.calculateStartPadding(direction)
    val right = insets.calculateEndPadding(direction)
    val top = insets.calculateTopPadding()
    Column(
        modifier.fillMaxSize().background(colors.surface).pointerInput(Unit) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            // A short recap (a player who did not score) stands in the middle of the room below the title
            val short = recap.mine == null
            val room = maxHeight
            Box(
                Modifier.fillMaxWidth().verticalScroll(scroll).recapGlow(me),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    Modifier
                        .heightIn(min = if (short) room else 0.dp)
                        .padding(
                            start = left + RECAP_SIDES,
                            top = top + 10.dp,
                            end = right + RECAP_SIDES,
                            bottom = 36.dp,
                        ).widthIn(max = RECAP_WIDTH)
                        .fillMaxWidth(),
                    verticalArrangement = if (short) Arrangement.SpaceBetween else Arrangement.Top,
                ) {
                    RecapTitle(recap.season, feedback, onPlay = { actions.onStory(true) }.takeIf { pages.isNotEmpty() })
                    RecapBody(recap, actions, formatMonth(recap.season))
                    if (short) Spacer(Modifier.height(0.dp))
                }
            }
            // What scrolls under the status bar pales there, so the clock stays readable
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(top + 12.dp)
                    .drawBehind {
                        val f = (scroll.value / RECAP_GAP.toPx()).coerceAtMost(1f)
                        drawRect(
                            Brush.verticalGradient(0.5f to colors.surface, 1f to colors.surface.copy(alpha = 0f)),
                            alpha = 0.92f * f,
                        )
                    },
            )
            // The page fades out above the buttons instead of ending at a line
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(Brush.verticalGradient(listOf(colors.surface.copy(alpha = 0f), colors.surface))),
            )
            RecapClose(actions.onClose, Modifier.padding(start = left, top = top, end = right))
        }
        SideBySideOrStacked(
            10.dp,
            RECAP_BUTTON_SHARES,
            Modifier
                .padding(
                    start = left + RECAP_SIDES,
                    top = 4.dp,
                    end = right + RECAP_SIDES,
                    bottom = insets.calculateBottomPadding() + 20.dp,
                ).widthIn(max = RECAP_WIDTH)
                .fillMaxWidth(),
        ) {
            BigButton(
                stringResource(R.string.standings),
                { actions.onOpenStandings(recap.season.key) },
                look = ButtonLook.TINT,
            )
            BigButton(
                stringResource(if (recap.mine != null) R.string.recap_show_land else R.string.recap_start_run),
                if (recap.mine != null) actions.onShowMyLand else actions.onRun,
            )
        }
    }
}

/** "Standings" gives way a little to the main button. */
private val RECAP_BUTTON_SHARES = listOf(1f, 1.25f)

/** My colour ([me]) at the top of the page, fading into its white. */
private fun Modifier.recapGlow(me: OwnerUi?): Modifier =
    if (me == null) {
        this
    } else {
        drawBehind {
            val pastel = Color(me.color.pastel)
            val height = 420.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(pastel, pastel.copy(alpha = 0f)), endY = height),
                size = size.copy(height = height),
            )
        }
    }

/** The X at the top right, which stays while the page scrolls under it. */
@Composable
private fun BoxScope.RecapClose(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .align(Alignment.TopCenter)
            .widthIn(max = RECAP_WIDTH + RECAP_SIDES * 2)
            .fillMaxWidth()
            .padding(top = 10.dp, end = 8.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        IconTap(
            R.drawable.ic_close,
            stringResource(R.string.recap_close),
            onClose,
            Modifier.background(LocalGebitesColors.current.surface.copy(alpha = 0.85f), CircleShape),
            size = 24.dp,
        )
    }
}

/**
 * The month in large light letters over "2026, final since Dec 3", with the [feedback] button and, with [onPlay], the
 * one that tells the story beside it, left of the X.
 */
@Composable
private fun RecapTitle(
    season: Season,
    feedback: (@Composable () -> Unit)?,
    onPlay: (() -> Unit)?,
) {
    val month = formatMonth(season)
    val spoken = stringResource(R.string.recap_title_spoken, month)
    Row(Modifier.padding(end = 40.dp)) {
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            LightTitle(month, Modifier.semantics { contentDescription = spoken }, size = 38.sp)
            Text(
                stringResource(R.string.recap_final_since, season.year.toString(), formatFinalDay(season.finalAtMs)),
                style = boardText(15.sp, FontWeight.W600),
                color = LocalGebitesColors.current.ink,
            )
        }
        feedback?.invoke()
        onPlay?.let { IconTap(R.drawable.ic_play, stringResource(R.string.story_play), it) }
    }
}

/** The recap of [season] while it comes from the server: its title and the X, and a spinner unless it is there at once. */
@Composable
fun RecapLoadingScreen(
    season: Season,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Me, for the colour at the top. */
    me: OwnerUi? = null,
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
            .background(colors.surface)
            .recapGlow(me)
            .pointerInput(Unit) {}
            .safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (slow) {
            Box(
                Modifier
                    .padding(start = RECAP_SIDES, top = 10.dp, end = RECAP_SIDES)
                    .widthIn(max = RECAP_WIDTH)
                    .fillMaxWidth(),
            ) {
                RecapTitle(season, feedback, onPlay = null)
            }
            val label = stringResource(R.string.recap_loading)
            CircularProgressIndicator(
                Modifier.align(Alignment.Center).semantics { contentDescription = label },
                color = colors.ink,
            )
        }
        RecapClose(onClose)
    }
}

/** A recap the phone holds shows before this, so nothing flashes up in between. */
private const val LOADING_AFTER_MS = 400L

/** The recap under its title: my result or the invite, the podium, the awards, my points, the next aging step. */
@Composable
private fun RecapBody(
    recap: SeasonRecapUi,
    actions: RecapActions,
    month: String,
) {
    Column {
        val mine = recap.mine
        val headline = recapHeadline(recap)
        Box(Modifier.padding(top = 22.dp, bottom = 20.dp)) {
            if (mine != null && headline != null) Result(headline, month) else Invite(recap, actions.onHowItWorks)
        }
        if (recap.podium.isNotEmpty()) Podium(recap.podium)
        if (recap.awards.isNotEmpty()) Awards(recap, actions.onHowAwards)
        if (mine != null) MyPoints(mine, recap.runsClaimed, Modifier.padding(top = RECAP_GAP))
        recap.nextAging?.let { step ->
            RecapHeading(
                stringResource(R.string.recap_next_for_land),
                Modifier.padding(top = RECAP_GAP, bottom = 12.dp),
            )
            AgingNote(step, recap.nowMs, onShow = { actions.onShowAging(step) })
        }
    }
}

/** The name of a part of the overview. */
@Composable
internal fun RecapHeading(
    text: String,
    modifier: Modifier = Modifier,
    /** Read out instead, while [text] still counts. */
    spoken: String? = null,
) {
    Text(
        text,
        modifier.semantics {
            heading()
            spoken?.let { contentDescription = it }
        },
        style = boardText(21.sp, FontWeight.W800),
        color = LocalGebitesColors.current.ink,
    )
}

/** Large and heavy: my result, and what a page of the story is about. */
internal fun recapHeadlineStyle(size: TextUnit) =
    boardText(size, FontWeight.W800).copy(letterSpacing = (-0.01).em, lineHeight = 1.2.em)

/**
 * A large light [value] with its [unit] small beside it, "340 ha", on one line: smaller where the width does not hold
 * it.
 */
@Composable
internal fun LightAmount(
    value: String,
    unit: String?,
    size: TextUnit,
    modifier: Modifier = Modifier,
) {
    BasicText(
        buildAnnotatedString {
            append(value)
            if (unit != null) {
                append(" ")
                val small =
                    SpanStyle(fontSize = (19f / size.value).em, fontWeight = FontWeight.W600, letterSpacing = 0.em)
                withStyle(small) { append(unit) }
            }
        },
        modifier,
        style = lightText(size).copy(color = LocalGebitesColors.current.ink, lineHeight = 1.1.em),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = size),
    )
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
        Text(title, style = recapHeadlineStyle(34.sp), color = colors.ink)
        line?.let { Text(it, style = boardText(18.sp, FontWeight.W600), color = colors.ink) }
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

/** The steps of [podiumStep] stand this much higher, on the overview's page and even more in the story. */
internal const val RECAP_PODIUM = 1.16f

private val PodiumStepShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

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
        Modifier.fillMaxWidth().semantics(mergeDescendants = false) { contentDescription = description },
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
                        modifier = Modifier.padding(bottom = 2.dp).size(26.dp),
                        tint = colors.ink,
                    )
                }
                PodiumBadge(row.owner, if (first) 68.dp else 52.dp)
                PodiumName(row.owner)
                PodiumPoints(formatPoints(row.pointsTenths))
                val pastel = Color(row.owner.color.pastel)
                PodiumStep(
                    row.rank,
                    podiumStep(row.rank).dp * RECAP_PODIUM,
                    Brush.verticalGradient(listOf(pastel, pastel.copy(alpha = 0.33f))),
                )
            }
        }
    }
}

/** A player's badge on the podium: large, in white with a soft shadow. Mine is blank, as the name under it says "You". */
@Composable
internal fun PodiumBadge(
    owner: OwnerUi,
    size: Dp,
) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .circleAround(size)
            .softShadow(CircleShape, blur = 14.dp, offsetY = 4.dp)
            .background(colors.surface, CircleShape)
            .padding(4.dp)
            .background(Color(owner.color.base), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!owner.isMe) {
            Text(
                initialOf(owner.name.orEmpty()),
                Modifier.clearAndSetSemantics {},
                style = boardText((size.value * 0.41f).sp, FontWeight.W900),
                color = Color(owner.color.badgeText),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun PodiumName(owner: OwnerUi) {
    Text(
        ownerName(owner),
        Modifier.padding(top = 5.dp),
        style = boardText(16.sp, FontWeight.W600),
        color = LocalGebitesColors.current.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A place's points, smaller where a third of a narrow screen does not hold them. */
@Composable
internal fun PodiumPoints(points: String) {
    BasicText(
        points,
        style = boardText(23.sp, FontWeight.W600).copy(color = LocalGebitesColors.current.ink),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 23.sp),
    )
}

/** The step a player stands on, [height] high (more when large fonts need it), its rank in light letters at its top. */
@Composable
internal fun PodiumStep(
    rank: Int,
    height: Dp,
    fill: Brush,
) {
    Box(
        Modifier
            .padding(top = 7.dp)
            .fillMaxWidth()
            .heightIn(min = height)
            .background(fill, PodiumStepShape)
            .padding(top = 2.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(rank.toString(), style = lightText(28.sp), color = LocalGebitesColors.current.ink)
    }
}

/** The least width of a part of the points bar, so a small bonus still shows as a part. */
private val BAR_PART_MIN = 8.dp

/** The gap between the parts of the points bar. */
private val BAR_GAP = 3.dp

private val BAR_HEIGHT = 34.dp

/**
 * "Where your 22,562 came from": a bar of the parts (land in my colour), and the parts as chips (aging in amber), then
 * my [runs] that claimed land and my land at month end; the points count up once as it opens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyPoints(
    mine: StandingUi,
    runs: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val breakdown = mine.breakdown
    Column(modifier.fillMaxWidth()) {
        // Counts up once as the recap opens (Look > Motion)
        val counted = countedTenths(mine.pointsTenths, from = 0)
        RecapHeading(
            stringResource(R.string.recap_points_from, formatPoints(counted)),
            Modifier.padding(bottom = 12.dp),
            // Read out as the whole value at once
            spoken = stringResource(R.string.recap_points_from, formatPoints(mine.pointsTenths)),
        )
        if (breakdown != null) {
            val split = recapParts(recapStrings(), breakdown, mine.pointsTenths)
            val shown = split.parts.filter { it.tenths > 0 }
            if (shown.isNotEmpty()) {
                PointsBar(
                    shown,
                    colors.players[mine.owner.colorIndex.mod(colors.players.size)].base,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                split.parts.forEach { part ->
                    if (part.kind == RecapPartKind.LAND) {
                        RecapChip(part.text, colors.primaryTint, colors.primary)
                    } else {
                        RecapChip(part.text, colors.bonusTint, colors.bonus)
                    }
                }
                split.aging?.let { RecapChip(it, colors.agingTint, colors.aging) }
            }
        }
        Tiles(runs, mine, Modifier.padding(top = 20.dp))
    }
}

/** The [parts] of my points side by side, each as wide as its share, my land in [land]. */
@Composable
private fun PointsBar(
    parts: List<RecapPart>,
    land: Color,
) {
    val colors = LocalGebitesColors.current
    BoxWithConstraints(
        Modifier
            .padding(bottom = 10.dp)
            .fillMaxWidth()
            .height(BAR_HEIGHT)
            .clip(CircleShape),
    ) {
        val density = LocalDensity.current
        val widths =
            with(density) { barWidths(parts.map { it.tenths }, maxWidth.toPx(), BAR_PART_MIN.toPx(), BAR_GAP.toPx()) }
        Row(horizontalArrangement = Arrangement.spacedBy(BAR_GAP)) {
            parts.forEachIndexed { i, part ->
                val color =
                    when (part.kind) {
                        RecapPartKind.LAND -> land
                        RecapPartKind.LANDMARKS -> colors.bonus
                        else -> BONUS_BAR
                    }
                Box(
                    Modifier
                        .width(with(density) { widths[i].toDp() })
                        .height(BAR_HEIGHT)
                        .background(color, RoundedCornerShape(6.dp)),
                )
            }
        }
    }
}

/** A part of my points in words, "+475 landmarks", in [ink] on [fill]. */
@Composable
private fun RecapChip(
    text: String,
    fill: Color,
    ink: Color,
) {
    Text(
        text,
        Modifier.background(fill, CircleShape).padding(horizontal = 11.dp, vertical = 4.dp),
        style = boardText(15.sp, FontWeight.W700),
        color = ink,
    )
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
 * My [runs] that claimed land and my land at month end as large light numbers, side by side; under each other with
 * large fonts.
 */
@Composable
private fun Tiles(
    runs: Int,
    mine: StandingUi,
    modifier: Modifier = Modifier,
) {
    val claimed = pluralStringResource(R.plurals.recap_runs, runs)
    val land = stringResource(R.string.recap_land_end)
    val ha = stringResource(R.string.award_ha)
    if (LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile(runs.toString(), null, claimed)
            Tile(formatHa(mine.areaM2), ha, land)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile(runs.toString(), null, claimed, Modifier.weight(1f))
            Tile(formatHa(mine.areaM2), ha, land, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Tile(
    value: String,
    unit: String?,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        LightAmount(value, unit, 38.sp)
        Text(label, style = boardText(13.sp, FontWeight.W600), color = LocalGebitesColors.current.inkSecondary)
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
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(R.string.recap_open_title, current),
            Modifier.semantics { heading() },
            style = recapHeadlineStyle(34.sp),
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
            style = boardText(18.sp, FontWeight.W600),
            color = colors.ink,
        )
        // Who won shows on the podium below
        if (recap.podium.isEmpty()) {
            Text(
                stringResource(R.string.recap_nobody, last),
                style = boardText(13.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
        Box(
            Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onHowItWorks),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                stringResource(R.string.how_it_works),
                style = boardText(15.sp, FontWeight.W800),
                color = colors.primary,
            )
        }
    }
}

/** The next aging step of my land in the aging amber; a tap ([onShow], "Show on map") shows that land. */
@Composable
private fun AgingNote(
    step: AgingStep,
    nowMs: Long,
    onShow: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(AgingShape)
            .background(colors.agingTint)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.aging_show), onClick = onShow)
            .heightIn(min = 76.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            agingText(step, nowMs, colors.aging),
            Modifier.weight(1f),
            style = boardText(16.sp, FontWeight.W600),
            color = colors.aging,
        )
        Icon(
            painterResource(R.drawable.ic_chevron_end),
            contentDescription = null,
            Modifier.size(20.dp),
            tint = colors.aging,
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
 * The buttons of [content] side by side, [gap] apart, each as wide as its share of [shares], when each label fits
 * ([fitsSideBySide]); else stacked in the full width (large fonts), so no label is cut off.
 */
@Composable
private fun SideBySideOrStacked(
    gap: Dp,
    shares: List<Float>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val width = constraints.maxWidth
        val needed = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        if (fitsSideBySide(needed, width, gapPx, shares)) {
            val widths = sharedWidths(width, gapPx, shares)
            // As high as the highest, should one label still wrap
            val height = measurables.mapIndexed { i, m -> m.minIntrinsicHeight(widths[i]) }.max()
            val placeables =
                measurables.mapIndexed { i, m -> m.measure(Constraints.fixedWidth(widths[i]).copy(minHeight = height)) }
            layout(width, placeables.maxOf { it.height }) {
                var x = 0
                placeables.forEach {
                    it.placeRelative(x, 0)
                    x += it.width + gapPx
                }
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

/** [width] without the gaps ([gap] each) split by [shares]. */
internal fun sharedWidths(
    width: Int,
    gap: Int,
    shares: List<Float>,
): List<Int> {
    val room = width - gap * (shares.size - 1)
    return shares.map { (room * it / shares.sum()).toInt() }
}

/** Whether items as wide as [widths] each fit in their share of [width] (equal ones unless [shares] says), [gap] apart. */
internal fun fitsSideBySide(
    widths: List<Int>,
    width: Int,
    gap: Int,
    shares: List<Float> = widths.map { 1f },
): Boolean = widths.zip(sharedWidths(width, gap, shares)).all { (needed, given) -> needed <= given }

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
            .boardCard(colors)
            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.month_start_title, current),
            Modifier.padding(end = 6.dp).semantics { heading() },
            style = boardText(17.sp, FontWeight.W900),
            color = colors.ink,
        )
        if (start.welcome) {
            Text(
                stringResource(R.string.month_start_welcome),
                Modifier.padding(end = 6.dp),
                style = boardText(16.sp, FontWeight.W600),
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
            style = boardText(16.sp, FontWeight.W600),
            color = colors.ink,
        )
        // The numbers as chips: my place in last month so far, and the next aging step. When last month is final the
        // pill next to the season says, so not again here.
        if (start.mine != null || start.nextAging != null) {
            FlowRow(
                Modifier.padding(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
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

private val ChipShape = CircleShape
