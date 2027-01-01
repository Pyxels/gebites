package de.gebites.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.lightText
import de.gebites.core.story.AwardKind
import de.gebites.core.story.SeasonOpening
import java.util.Locale
import kotlin.math.hypot

private val StoryCard = RoundedCornerShape(28.dp)

/** Screens up to this height leave the medal out, as the web app's: the places matter more. */
private val LOW_SCREEN = 640.dp

/** On a narrower screen the opening's numbers are smaller. */
private val NARROW_SCREEN = 360.dp

/** Cards reach this far past the texts of a page. */
private val CARD_OUTSET = 8.dp

/** The round Previous button, and the height of Next beside it. */
private val TURN_HEIGHT = 64.dp

private const val CONFETTI = 70
private const val CONFETTI_MINE = 150

/** How much higher the story's podium is than the overview's, where there is room. */
private const val STORY_PODIUM = RECAP_PODIUM * 1.9f

/** The time of a page in ms, up to [STORY_STILL_MS]. */
@Stable
private class StoryClock(
    /** The system's animation scale: with animations removed (0) a page is told from its first frame. */
    private val scale: Float,
    /** A page gone back to: told before, so it shows complete. */
    told: Boolean,
) {
    /** Whether the page builds up; if not, it is still from its first frame. */
    val plays = scale != 0f && !told

    var ms by mutableFloatStateOf(if (plays) 0f else STORY_STILL_MS)

    /** Shows all the page has to say at once. */
    fun tell() {
        ms = maxOf(ms, STORY_TOLD_MS)
    }

    /** Runs from where it stands to its end. */
    suspend fun run() {
        if (!plays) return
        var last = withFrameMillis { it }
        while (ms < STORY_STILL_MS) {
            val now = withFrameMillis { it }
            ms = minOf(STORY_STILL_MS, ms + (now - last) / scale)
            last = now
        }
    }
}

/**
 * The recap's story: [pages] one screen at a time, then its overview ([onDone]). A tap while a page builds up shows
 * all of it, the next one goes on; the Previous button and Back go one page back (Back on the first to the overview),
 * which then shows complete.
 */
@Composable
internal fun RecapStoryScreen(
    recap: SeasonRecapUi,
    pages: List<StoryPage>,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    feedback: (@Composable () -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    var turned by rememberSaveable { mutableIntStateOf(0) }
    var wentBack by rememberSaveable { mutableStateOf(false) }
    val index = turned.coerceIn(0, pages.lastIndex)
    val page = pages[index]
    val motion = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    val clock = remember(index) { StoryClock(motion?.scaleFactor ?: 1f, wentBack) }
    LaunchedEffect(clock) { clock.run() }
    val turn = { to: Int ->
        wentBack = to < index
        turned = to
    }
    val next = { if (index == pages.lastIndex) onDone() else turn(index + 1) }
    val previous = { if (index > 0) turn(index - 1) else onDone() }
    BackHandler(onBack = previous)
    val onTap by rememberUpdatedState { if (clock.ms < STORY_TOLD_MS) clock.tell() else next() }

    val heroes = remember(page, recap) { storyHeroes(page, recap) }
    val iWon = heroes.any { it.isMe }
    val revealed by remember(clock) { derivedStateOf { clock.ms >= STORY_REVEAL_MS } }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(clock, revealed) {
        if (revealed && iWon && clock.plays) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val confetti =
        remember(heroes) {
            if (iWon) {
                colors.players.map { it.base }
            } else {
                heroes.flatMap { listOf(Color(it.color.base), Color(it.color.pastel), Color.White) }
            }
        }
    val label = stringResource(R.string.story_page, index + 1, pages.size)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(colors.surface)
            .clipToBounds()
            .semantics { paneTitle = label }
            // The winner's colour fills the page from the picture outwards
            .drawBehind {
                val hero = heroes.firstOrNull() ?: return@drawBehind
                val f = easeOut(progress(clock.ms, STORY_REVEAL_MS, 650f))
                if (f > 0f) {
                    val middle = Offset(size.width / 2, size.height * 0.38f)
                    val filled = Path().apply { addOval(Rect(middle, hypot(size.width, size.height) * f)) }
                    clipPath(filled) {
                        drawRect(Color(hero.color.pastel))
                        // Paler to the lower end
                        drawRect(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.55f)),
                            ),
                        )
                    }
                }
            }.pointerInput(Unit) { detectTapGestures { onTap() } },
        contentAlignment = Alignment.TopCenter,
    ) {
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val low = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding() <= LOW_SCREEN
        Column(Modifier.safeDrawingPadding().widthIn(max = RECAP_WIDTH).fillMaxSize()) {
            StoryHeader(pages.size, index, clock, onDone, feedback)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val least = if (low && page.isAward) 96.dp else 130.dp
                StoryBody(
                    room = maxHeight,
                    // The opening's land and the podium take all there is
                    picture = least..(if (page.isAward) 300.dp else maxHeight),
                    Modifier.verticalScroll(remember(index) { ScrollState(0) }),
                ) {
                    when (page) {
                        is StoryPage.Opening -> OpeningPage(page.opening, recap, clock)
                        is StoryPage.OfAward -> AwardPage(page.award, clock, revealed, low)
                        is StoryPage.Special -> SpecialPage(page.award, clock, revealed, low)
                        StoryPage.Podium -> PodiumPage(recap, clock, revealed, low)
                    }
                }
            }
            Column(Modifier.padding(start = RECAP_SIDES, top = 4.dp, end = RECAP_SIDES, bottom = 20.dp)) {
                // How I did stays in view above the buttons, however much a low screen scrolls
                MineCard(page, recap, clock)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (index > 0) {
                        PreviousButton(previous)
                    } else {
                        // Its room stays, and takes taps: a second tap on Previous must not go on again
                        Spacer(Modifier.size(TURN_HEIGHT).pointerInput(Unit) { detectTapGestures {} })
                    }
                    BigButton(
                        stringResource(if (index == pages.lastIndex) R.string.story_end else R.string.story_next),
                        next,
                        Modifier.weight(1f).heightIn(min = TURN_HEIGHT),
                    )
                }
            }
        }
        if (heroes.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                drawConfetti(clock.ms, confetti, if (iWon) CONFETTI_MINE else CONFETTI)
            }
        }
    }
}

/** Whether it tells an award: then its picture leaves room for the places. */
private val StoryPage.isAward: Boolean get() = this is StoryPage.OfAward || this is StoryPage.Special

private const val PICTURE = "picture"

/** The parts of a page in a [StoryBody]. */
private object StoryBodyScope {
    /** Takes the room the other parts leave. */
    fun Modifier.asPicture(): Modifier = layoutId(PICTURE)
}

/**
 * A page of the story in the [room] between header and buttons: its parts from top to bottom, left aligned. The one
 * marked [StoryBodyScope.asPicture] gets the height the others leave, within [picture]'s, but never less than it
 * needs; a page that is higher than its room scrolls.
 */
@Composable
private fun StoryBody(
    room: Dp,
    picture: ClosedRange<Dp>,
    modifier: Modifier = Modifier,
    content: @Composable StoryBodyScope.() -> Unit,
) {
    Layout(
        { StoryBodyScope.content() },
        modifier.fillMaxWidth().padding(start = RECAP_SIDES, top = 6.dp, end = RECAP_SIDES, bottom = 8.dp),
    ) {
        measurables,
        constraints,
        ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val others =
            measurables.map { if (it.layoutId == PICTURE) null else it.measure(Constraints(maxWidth = width)) }
        val taken = others.sumOf { it?.height ?: 0 } + gap * (measurables.size - 1)
        val left = (room - 14.dp).roundToPx() - taken
        val least = picture.start.roundToPx()
        val most = maxOf(least, picture.endInclusive.roundToPx())
        val placeables =
            others.mapIndexed { i, other ->
                other ?: measurables[i].let {
                    it.measure(
                        Constraints.fixed(width, maxOf(left.coerceIn(least, most), it.minIntrinsicHeight(width))),
                    )
                }
            }
        layout(width, placeables.sumOf { it.height } + gap * (placeables.size - 1)) {
            var y = 0
            placeables.forEach {
                it.placeRelative(0, y)
                y += it.height + gap
            }
        }
    }
}

/** One page back: a round white button beside the large one that goes on. */
@Composable
private fun PreviousButton(onClick: () -> Unit) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .size(TURN_HEIGHT)
            .clip(CircleShape)
            .background(colors.surface)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_end),
            contentDescription = stringResource(R.string.story_previous),
            // The chevron points on; this one goes back
            modifier = Modifier.size(24.dp).rotate(180f),
            tint = colors.ink,
        )
    }
}

/** Comes up into its place from [startMs] on. */
private fun Modifier.rise(
    clock: StoryClock,
    startMs: Float,
): Modifier =
    graphicsLayer {
        val f = easeOut(progress(clock.ms, startMs, 350f))
        alpha = f
        translationY = (1 - f) * 18.dp.toPx()
    }

/** Where in the story we are, a bar per page, and Skip. */
@Composable
private fun StoryHeader(
    pages: Int,
    index: Int,
    clock: StoryClock,
    onSkip: () -> Unit,
    feedback: (@Composable () -> Unit)?,
) {
    val colors = LocalGebitesColors.current
    Row(Modifier.padding(start = 18.dp, top = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(pages) { i ->
                Box(
                    Modifier.weight(1f).height(5.dp).clip(CircleShape).drawBehind {
                        drawRect(colors.ink.copy(alpha = 0.18f))
                        val f =
                            if (i < index) {
                                1f
                            } else if (i > index) {
                                0f
                            } else {
                                progress(clock.ms, 0f, STORY_TOLD_MS)
                            }
                        drawRect(colors.ink, size = size.copy(width = size.width * f))
                    },
                )
            }
        }
        feedback?.invoke()
        TextAction(stringResource(R.string.story_skip), onSkip, color = colors.ink)
    }
}

@Composable
private fun StoryTitle(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 34.sp,
) = Text(
    text,
    modifier.semantics { heading() },
    style = recapHeadlineStyle(size),
    color = LocalGebitesColors.current.ink,
)

/** A line of a page in its usual size. */
@Composable
private fun StoryText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalGebitesColors.current.ink,
) = Text(text, modifier, style = boardText(16.sp, FontWeight.W600), color = color)

/** The month's land stamping in where most of it is, and its numbers counting up. */
@Composable
private fun StoryBodyScope.OpeningPage(
    ui: SeasonOpeningUi,
    recap: SeasonRecapUi,
    clock: StoryClock,
) {
    val colors = LocalGebitesColors.current
    val opening = ui.opening
    Column(Modifier.rise(clock, 0f)) {
        StoryText(stringResource(R.string.story_kicker), color = colors.inkSecondary)
        val title = formatSeason(recap.season)
        LightTitle(formatMonth(recap.season), Modifier.semantics { contentDescription = title }, size = 48.sp)
    }
    val scene = remember(ui) { OpeningScene(opening.sketch, ui.owners::get) }
    Canvas(Modifier.asPicture().fillMaxSize().clipToBounds()) { drawOpening(clock.ms, scene) }
    OpeningNumbers(opening, clock)
    if (opening.elsewhere > 0) {
        StoryText(
            pluralStringResource(R.plurals.story_elsewhere, opening.elsewhere, opening.elsewhere),
            Modifier.rise(clock, 2_200f),
            colors.inkSecondary,
        )
    }
}

/** One of the opening's numbers: how it reads while it counts to [value], and its [label] below. */
private class OpeningNumber(
    val value: Double,
    val label: String,
    val text: (Double) -> String,
)

/** The month's runs, hectares and players in large light numbers, all as large as the width holds them side by side. */
@Composable
private fun OpeningNumbers(
    opening: SeasonOpening,
    clock: StoryClock,
) {
    val whole = { v: Double -> String.format(Locale.ENGLISH, "%,.0f", v) }
    val numbers =
        listOf(
            OpeningNumber(opening.runs.toDouble(), pluralStringResource(R.plurals.story_runs, opening.runs), whole),
            OpeningNumber(opening.claimedM2, stringResource(R.string.story_claimed), ::formatHa),
            OpeningNumber(
                opening.players.toDouble(),
                pluralStringResource(R.plurals.story_players, opening.players),
                whole,
            ),
        )
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val largest = if (maxWidth + RECAP_SIDES * 2 < NARROW_SCREEN) 34 else 46
        val room = constraints.maxWidth - with(LocalDensity.current) { 24.dp.roundToPx() }
        val labelStyle = boardText(16.sp, FontWeight.W600)
        val size =
            remember(opening, largest, room, measurer) {
                (largest downTo SMALLEST_NUMBER step 2).firstOrNull { size ->
                    numbers.sumOf {
                        maxOf(
                            measurer.measure(it.text(it.value), lightText(size.sp)).size.width,
                            measurer.measure(it.label, labelStyle).size.width,
                        )
                    } <= room
                } ?: SMALLEST_NUMBER
            }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            numbers.forEachIndexed { i, number ->
                val spoken = number.text(number.value) + " " + number.label
                Column(Modifier.rise(clock, 300f + i * 150).clearAndSetSemantics { contentDescription = spoken }) {
                    CountedText(clock, lightText(size.sp).copy(lineHeight = 1.1.em)) { t ->
                        number.text(number.value * easeOut(progress(t, 300f, 2_000f)))
                    }
                    Text(number.label, style = labelStyle, color = LocalGebitesColors.current.inkSecondary)
                }
            }
        }
    }
}

/** The opening's numbers do not go below this size (in sp); the last then moves to a line of its own. */
private const val SMALLEST_NUMBER = 24

/** A number as it counts: [text] as of the clock's time, redrawn only when it reads differently. */
@Composable
private fun CountedText(
    clock: StoryClock,
    style: TextStyle,
    text: (Float) -> String,
) {
    val latest by rememberUpdatedState(text)
    val shown by remember(clock) { derivedStateOf { latest(clock.ms) } }
    Text(shown, style = style, color = LocalGebitesColors.current.ink, maxLines = 1)
}

/** An award's medal (left out on a [low] screen; grey until it is [revealed]), its [title] and what it is for ([help]). */
@Composable
private fun AwardTitle(
    @DrawableRes icon: Int,
    winners: List<List<OwnerUi>>,
    title: String,
    help: String,
    clock: StoryClock,
    revealed: Boolean,
    low: Boolean,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!low) {
            Box(
                Modifier.graphicsLayer {
                    val f = overshoot(progress(clock.ms, 0f, 450f)).coerceAtLeast(0f)
                    scaleX = f
                    scaleY = f
                },
            ) {
                if (revealed) WonMedal(icon, winners, white = true) else HiddenMedal(icon)
            }
        }
        Column(Modifier.weight(1f)) {
            StoryTitle(title, Modifier.rise(clock, 100f), size = 27.sp)
            StoryText(help, Modifier.rise(clock, 200f))
        }
    }
}

/**
 * The award given by hand: its medal, its winner's badge (a question mark until they show), who won it, and the
 * places when there are runners-up. Nothing was measured, so there are no values.
 */
@Composable
private fun StoryBodyScope.SpecialPage(
    award: SpecialAwardUi,
    clock: StoryClock,
    revealed: Boolean,
    low: Boolean,
) {
    val colors = LocalGebitesColors.current
    val winners = listOf(listOf(award.winner))
    AwardTitle(R.drawable.ic_award_special, winners, award.title, award.text, clock, revealed, low)
    val badge = if (low) 64.dp else 96.dp
    Box(Modifier.asPicture().fillMaxSize().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        if (revealed) {
            Column(
                Modifier.graphicsLayer {
                    val f = overshoot(progress(clock.ms, STORY_REVEAL_MS, 450f)).coerceAtLeast(0f)
                    scaleX = f
                    scaleY = f
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painterResource(R.drawable.ic_crown),
                    contentDescription = null,
                    Modifier.size(30.dp),
                    tint = colors.ink,
                )
                PodiumBadge(award.winner, badge)
            }
        } else {
            Box(
                // Where the badge comes, under its crown
                Modifier
                    .padding(top = 30.dp)
                    .rise(clock, 300f)
                    .size(badge)
                    .background(HIDDEN, CircleShape)
                    .border(3.dp, HIDDEN_DARK, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("?", style = boardText((badge.value * 0.41f).sp, FontWeight.W900), color = colors.ink)
            }
        }
    }
    Text(
        winnerLine(winners, null),
        Modifier.rise(clock, STORY_REVEAL_MS),
        style = recapHeadlineStyle(28.sp),
        color = colors.ink,
    )
    if (award.runnersUp.isNotEmpty()) {
        PlacesCard {
            (listOf(award.winner) + award.runnersUp).forEachIndexed { i, owner ->
                if (i > 0) BlockDivider()
                SpecialPlaceRow(owner, i + 1, placeMs(i, i + 1), clock)
            }
        }
    }
}

/** A place in the award given by hand: its [rank] and who, from [atMs] on. */
@Composable
private fun SpecialPlaceRow(
    owner: OwnerUi,
    rank: Int,
    atMs: Float,
    clock: StoryClock,
) {
    val name = ownerName(owner)
    val spoken = "${formatOrdinal(rank)}, $name"
    Row(
        Modifier
            .fillMaxWidth()
            .rise(clock, atMs)
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceRank(listOf(owner), rank)
        val weight = if (owner.isMe) FontWeight.W800 else FontWeight.W600
        Text(name, style = boardText(17.sp, weight), color = LocalGebitesColors.current.ink)
    }
}

/** The white card the places of an award stand in. */
@Composable
private fun PlacesCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .outset(CARD_OUTSET)
            .fillMaxWidth()
            .background(LocalGebitesColors.current.surface, StoryCard)
            .padding(start = 18.dp, top = 6.dp, end = 18.dp, bottom = 8.dp),
    ) { content() }
}

/** An award: its medal, its picture, who won it with what, and the first three places (mine below them). */
@Composable
private fun StoryBodyScope.AwardPage(
    award: AwardUi,
    clock: StoryClock,
    revealed: Boolean,
    low: Boolean,
) {
    AwardTitle(
        award.kind.icon,
        award.winners,
        stringResource(award.kind.title),
        stringResource(award.kind.help),
        clock,
        revealed,
        low,
    )
    val measurer = rememberTextMeasurer()
    val you = stringResource(R.string.you)
    val scene =
        remember(award, measurer, you) {
            AwardScene(award.kind, award.winners.flatten(), award.from, award.sketch, you, measurer)
        }
    Canvas(Modifier.asPicture().fillMaxSize()) { drawAward(clock.ms, scene) }
    Winner(award, Modifier.rise(clock, STORY_REVEAL_MS))
    if (award.ranking.places.isNotEmpty()) {
        PlacesCard {
            award.ranking.places.forEachIndexed { i, place ->
                if (i > 0) BlockDivider()
                PlaceRow(award, place, placeMs(i, place.rank), clock)
            }
        }
    }
}

/** "Tom wins" and, large beside it (below it with large fonts), what with. */
@Composable
private fun Winner(
    award: AwardUi,
    modifier: Modifier = Modifier,
) {
    val winner = winnerLine(award.winners, null)
    val value = awardNumber(award.kind, award.value)
    val unit = awardUnit(award.kind, award.value)
    val style = recapHeadlineStyle(28.sp)
    val ink = LocalGebitesColors.current.ink
    if (LocalDensity.current.fontScale > STACK_TILES_FONT_SCALE) {
        Column(modifier) {
            Text(winner, style = style, color = ink)
            LightAmount(value, unit, 42.sp)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(winner, Modifier.weight(1f).alignByBaseline(), style = style, color = ink)
            LightAmount(value, unit, 42.sp, Modifier.alignByBaseline())
        }
    }
}

/** The medal, grey with the award's icon, until its winner shows. */
@Composable
private fun HiddenMedal(
    @DrawableRes icon: Int,
) {
    Box(Modifier.size(64.dp, 80.dp)) {
        Box(
            Modifier.size(64.dp).background(HIDDEN, CircleShape).border(3.dp, HIDDEN_DARK, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                Modifier.size(32.dp),
                tint = LocalGebitesColors.current.ink,
            )
        }
    }
}

/** A place: its rank, who, and what with over a bar that grows as the value counts, from [atMs] on. */
@Composable
private fun PlaceRow(
    award: AwardUi,
    place: StoryPlaceUi,
    atMs: Float,
    clock: StoryClock,
) {
    val names = winnerNames(listOf(place.owners))
    val spoken = "${formatOrdinal(place.rank)}, $names, ${awardAmount(award.kind, place.value)}"
    val counted by remember(clock, place) {
        derivedStateOf { countedAward(award.kind, place.value, easeOut(progress(clock.ms, atMs, 600f))) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .rise(clock, atMs)
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(top = 7.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PlaceRank(place.owners, place.rank)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BarLabel(names, awardAmount(award.kind, counted), isMine = place.isMine)
            val share = if (award.value > 0) (place.value / award.value).toFloat().coerceIn(0f, 1f) else 0f
            Box(
                Modifier.fillMaxWidth().height(7.dp).drawBehind {
                    val width = size.width * share * easeOut(progress(clock.ms, atMs, 600f))
                    if (width > 0f) {
                        val radius = CornerRadius(4.dp.toPx())
                        drawRoundRect(
                            barFill(place.owners, width),
                            size = size.copy(width = width),
                            cornerRadius = radius,
                        )
                    }
                },
            )
        }
    }
}

/** The [rank] of a place in its [owners]' colour. */
@Composable
private fun PlaceRank(
    owners: List<OwnerUi>,
    rank: Int,
) {
    val colors = LocalGebitesColors.current
    // On two colours at once no digit reads: a pair's stands on the plain ground
    val owner = owners.singleOrNull()
    Box(
        Modifier
            .circleAround(24.dp)
            .background(owner?.let { ownersFill(owners) } ?: SolidColor(colors.ground), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            rank.toString(),
            style = boardText(13.sp, FontWeight.W800),
            color = owner?.let { Color(it.color.badgeText) } ?: colors.ink,
        )
    }
}

/** The [owners]' colours side by side. */
private fun ownersFill(
    owners: List<OwnerUi>,
    width: Float = Float.POSITIVE_INFINITY,
): Brush {
    val first = Color(owners.first().color.base)
    val second = Color(owners.last().color.base)
    return Brush.horizontalGradient(0f to first, 0.5f to first, 0.5f to second, 1f to second, endX = width)
}

/** A bar [width] wide in its owner's colour, from their pastel on; a pair's half and half. */
private fun barFill(
    owners: List<OwnerUi>,
    width: Float,
): Brush {
    val color = owners.singleOrNull()?.color ?: return ownersFill(owners, width)
    return Brush.horizontalGradient(listOf(Color(color.pastel), Color(color.base)), endX = width)
}

/** "Tom wins", "You win", "Lena and Mia share it"; of a [month] "Tom wins December". */
@Composable
private fun winnerLine(
    winners: List<List<OwnerUi>>,
    month: String?,
): String {
    val names = winnerNames(winners)
    val first = winners.first()
    val (plain, ofMonth) =
        when {
            winners.size > 1 -> R.string.story_share to R.string.story_share_month
            first.size > 1 || first.single().isMe -> R.string.story_win to R.string.story_win_month
            else -> R.string.story_wins to R.string.story_wins_month
        }
    return if (month == null) stringResource(plain, names) else stringResource(ofMonth, names, month)
}

/** The finale: third, second and first rise in turn, the winner with a crown. */
@Composable
private fun StoryBodyScope.PodiumPage(
    recap: SeasonRecapUi,
    clock: StoryClock,
    revealed: Boolean,
    low: Boolean,
) {
    val firsts = recap.podium.filter { it.rank == 1 }.map { listOf(it.owner) }
    Column(Modifier.rise(clock, 0f)) {
        StoryText(formatSeason(recap.season))
        StoryTitle(
            if (revealed) winnerLine(firsts, formatMonth(recap.season)) else stringResource(R.string.story_winner_is),
        )
    }
    val description = stringResource(R.string.recap_podium)
    Row(
        Modifier
            .asPicture()
            .fillMaxWidth()
            .semantics { contentDescription = description }
            // What still comes up is cut off at the foot of the podium only
            .drawWithContent {
                val far = size.maxDimension
                clipRect(-far, -far, size.width + far, size.height) { this@drawWithContent.drawContent() }
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        podiumColumns(recap.podium).forEach { row ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (row != null) PodiumPlace(row, if (low) RECAP_PODIUM else STORY_PODIUM, clock)
            }
        }
    }
}

@Composable
private fun PodiumPlace(
    row: StandingUi,
    /** How much higher its step is than [podiumStep] says. */
    height: Float,
    clock: StoryClock,
) {
    val colors = LocalGebitesColors.current
    val first = row.rank == 1
    val at = placeMs(minOf(row.rank, 3) - 1, row.rank)
    val step = podiumStep(row.rank).dp * height
    val name = ownerName(row.owner)
    val spoken = "${formatOrdinal(row.rank)}, $name, ${formatPoints(row.pointsTenths)}"
    Column(
        // Everyone stands on their step as it comes up from below
        Modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .graphicsLayer {
                alpha = progress(clock.ms, at, 200f)
                translationY = (1 - easeOut(progress(clock.ms, at, 500f))) * step.toPx()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (first) {
            Icon(
                painterResource(R.drawable.ic_crown),
                contentDescription = null,
                Modifier.padding(bottom = 2.dp).size(30.dp).graphicsLayer {
                    val f = progress(clock.ms, at + 350, 450f)
                    alpha = f
                    translationY = (overshoot(f) - 1) * 40.dp.toPx()
                },
                tint = colors.ink,
            )
        }
        PodiumBadge(row.owner, if (first) 72.dp else 54.dp)
        PodiumName(row.owner)
        val points by remember(clock, row) {
            derivedStateOf { formatPoints(countedAt(0, row.pointsTenths, progress(clock.ms, at, 700f).toDouble())) }
        }
        PodiumPoints(points)
        // On the winner's own colour theirs would not show
        val fill = if (first) colors.surface.copy(alpha = 0.72f) else Color(row.owner.color.pastel)
        PodiumStep(row.rank, step, SolidColor(fill))
    }
}

/**
 * How I did on the page: "You came 3rd of 3" over "205 ha behind Ole on 2nd", for Full circle also what circles would
 * have got me; nothing on the opening.
 */
@Composable
private fun MineCard(
    page: StoryPage,
    recap: SeasonRecapUi,
    clock: StoryClock,
) {
    val colors = LocalGebitesColors.current
    val (title, line) =
        when (page) {
            is StoryPage.Opening -> return
            is StoryPage.OfAward -> mineText(page.award) ?: return
            is StoryPage.Special -> specialMineText(page.award) ?: return
            StoryPage.Podium -> recapHeadlineText(recapHeadline(recap) ?: return, formatMonth(recap.season))
        }
    Column(
        Modifier
            .padding(bottom = 12.dp)
            .outset(CARD_OUTSET)
            .fillMaxWidth()
            .rise(clock, STORY_MINE_MS)
            .background(colors.surface, StoryCard)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
        Text(title, style = boardText(20.sp, FontWeight.W800), color = colors.ink)
        val circles =
            (page as? StoryPage.OfAward)?.award?.circles?.let {
                stringResource(R.string.story_circles, formatHa(it.claimedM2), formatHa(it.circleM2))
            }
        listOfNotNull(line, circles).forEach { StoryText(it, color = colors.inkSecondary) }
    }
}

/** "You won it" or "You came 2nd" in the award given by hand; null when I am not in it. */
@Composable
private fun specialMineText(award: SpecialAwardUi): Pair<String, String?>? =
    when (val rank = award.myRank) {
        null -> null
        1 -> stringResource(R.string.story_i_won) to null
        else -> stringResource(R.string.story_i_came_special, formatOrdinal(rank)) to null
    }

/**
 * How I did in [award]: a line, and how far ahead or behind, with whom I share it or what it takes; null when the
 * server does not say.
 */
@Composable
private fun mineText(award: AwardUi): Pair<String, String?>? {
    val team = award.kind == AwardKind.TEAM
    return when (val mine = storyMine(award)) {
        null -> {
            null
        }

        StoryMine.NotIn -> {
            stringResource(R.string.story_not_in) to
                stringResource(
                    when (award.kind) {
                        AwardKind.LANDMARKS -> R.string.story_takes_day
                        AwardKind.CIRCLE -> R.string.story_takes_circle
                        AwardKind.TEAM -> R.string.story_takes_team
                        else -> R.string.story_takes_ha
                    },
                )
        }

        is StoryMine.Won -> {
            stringResource(if (team) R.string.story_team_won else R.string.story_i_won) to
                when {
                    mine.rival != null -> {
                        stringResource(
                            R.string.story_ahead,
                            awardAmount(award.kind, mine.gap),
                            winnerNames(listOf(mine.rival.owners)),
                        )
                    }

                    mine.shared.isNotEmpty() -> {
                        stringResource(R.string.story_shared, winnerNames(mine.shared))
                    }

                    mine.alone -> {
                        stringResource(R.string.story_alone)
                    }

                    else -> {
                        null
                    }
                }
        }

        is StoryMine.Placed -> {
            val gap = awardAmount(award.kind, mine.gap)
            val rival = winnerNames(listOf(mine.rival.owners))
            stringResource(
                if (team) R.string.story_team_came else R.string.story_i_came,
                formatOrdinal(mine.rank),
                mine.reached,
            ) to
                if (mine.rival.rank == 1) {
                    stringResource(R.string.story_behind, gap, rival)
                } else {
                    stringResource(R.string.story_behind_on, gap, rival, formatOrdinal(mine.rival.rank))
                }
        }
    }
}
