package de.gebites.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.story.AwardKind
import java.util.Locale
import kotlin.math.hypot

private val StoryCard = RoundedCornerShape(20.dp)
private val StoryStep = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)

/** Behind the month's land, a little darker than the ground. */
private val LAND_GROUND = Color(0xFFDFE7EF)

/** The medal's fill and ring until its winner shows. */
private val MEDAL_HIDDEN = Color(0xFFCBD5E1)
private val MEDAL_RING = Color(0xFF7B8499)

/** Pages keep to this width on a tablet or in landscape. */
private val STORY_WIDTH = 520.dp

/** Screens up to this height leave the medal out, as the web app's: the places matter more. */
private val LOW_SCREEN = 640.dp

/** What the rest of an award's page takes beside its picture, at the standard font size. */
private val AWARD_WORDS = 390.dp

/** What the opening's title and numbers take of the page, at the standard font size. */
private val OPENING_WORDS = 190.dp

private const val CONFETTI = 70
private const val CONFETTI_MINE = 150

/** How much higher the story's podium is than the overview's, where there is room. */
private const val STORY_PODIUM = 1.7f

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
            .background(colors.ground)
            .clipToBounds()
            .semantics { paneTitle = label }
            // The winner's colour fills the page from the picture outwards
            .drawBehind {
                val hero = heroes.firstOrNull() ?: return@drawBehind
                val f = easeOut(progress(clock.ms, STORY_REVEAL_MS, 650f))
                if (f > 0f) {
                    drawCircle(
                        Color(hero.color.pastel),
                        hypot(size.width, size.height) * f,
                        Offset(size.width / 2, size.height * 0.38f),
                    )
                }
            }.pointerInput(Unit) { detectTapGestures { onTap() } },
        contentAlignment = Alignment.TopCenter,
    ) {
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val low = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding() <= LOW_SCREEN
        Column(
            Modifier
                .safeDrawingPadding()
                .widthIn(max = STORY_WIDTH)
                .fillMaxSize()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StoryHeader(pages.size, index, clock, onDone, feedback)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val room = maxHeight
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(remember(index) { ScrollState(0) })
                        .heightIn(min = room),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (page) {
                        is StoryPage.Opening -> {
                            OpeningPage(
                                page.opening,
                                recap,
                                clock,
                                (
                                    room -
                                        OPENING_WORDS * LocalDensity.current.fontScale
                                ).coerceAtLeast(130.dp),
                            )
                        }

                        is StoryPage.OfAward -> {
                            AwardPage(page.award, clock, revealed, low, room)
                        }

                        StoryPage.Podium -> {
                            PodiumPage(recap, clock, revealed, low)
                        }
                    }
                }
            }
            // How I did stays in view above the buttons, however much a low screen scrolls
            MineCard(page, recap, clock)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (index > 0) {
                    PreviousButton(previous)
                } else {
                    // Its room stays, and takes taps: a second tap on Previous must not go on again
                    Spacer(Modifier.size(48.dp).pointerInput(Unit) { detectTapGestures {} })
                }
                PrimaryPillButton(
                    stringResource(if (index == pages.lastIndex) R.string.story_end else R.string.story_next),
                    next,
                    Modifier.weight(1f),
                    // Grows with a label that large fonts wrap beside Previous
                    compact = true,
                )
            }
        }
        if (heroes.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                drawConfetti(clock.ms, confetti, if (iWon) CONFETTI_MINE else CONFETTI)
            }
        }
    }
}

/** One page back: a small round button beside the large one that goes on. */
@Composable
private fun PreviousButton(onClick: () -> Unit) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(colors.surface)
            .border(2.dp, colors.line, CircleShape)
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(pages) { i ->
                Box(
                    Modifier.weight(1f).height(5.dp).clip(CircleShape).drawBehind {
                        drawRect(colors.ink.copy(alpha = 0.16f))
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
        TextButton(onClick = onSkip) {
            Text(stringResource(R.string.story_skip), style = boardText(15.sp, FontWeight.W800), color = colors.ink)
        }
    }
}

@Composable
private fun StoryTitle(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text,
    modifier.semantics { heading() },
    style = boardText(28.sp, FontWeight.W900),
    color = LocalGebitesColors.current.ink,
    textAlign = TextAlign.Center,
)

/** The month's land stamping in where most of it is, and its numbers counting up. */
@Composable
private fun ColumnScope.OpeningPage(
    ui: SeasonOpeningUi,
    recap: SeasonRecapUi,
    clock: StoryClock,
    height: Dp,
) {
    val colors = LocalGebitesColors.current
    val opening = ui.opening
    Column(Modifier.rise(clock, 0f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.story_kicker),
            style = boardText(15.sp, FontWeight.W800),
            color = colors.inkSecondary,
        )
        StoryTitle(formatSeason(recap.season))
    }
    val scene = remember(ui) { OpeningScene(opening.sketch, ui.owners::get) }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clip(StoryCard)
            .background(LAND_GROUND),
    ) {
        drawOpening(clock.ms, scene)
    }
    if (opening.elsewhere > 0) {
        InfoChip(
            pluralStringResource(R.plurals.story_elsewhere, opening.elsewhere, opening.elsewhere),
            Modifier.rise(clock, 2_200f),
        )
    }
    val whole = { v: Double -> String.format(Locale.ENGLISH, "%,.0f", v) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple(opening.runs.toDouble(), whole, pluralStringResource(R.plurals.story_runs, opening.runs)),
            Triple(opening.claimedM2, ::formatHa, stringResource(R.string.story_claimed)),
            Triple(opening.players.toDouble(), whole, pluralStringResource(R.plurals.story_players, opening.players)),
        ).forEachIndexed { i, (value, text, label) ->
            val spoken = text(value) + " " + label
            Column(
                Modifier
                    .weight(1f)
                    .rise(clock, 300f + i * 150)
                    .clearAndSetSemantics { contentDescription = spoken },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CountedText(clock, 28) { t -> text(value * easeOut(progress(t, 300f, 2_000f))) }
                Text(
                    label,
                    style = boardText(14.sp, FontWeight.W800),
                    color = colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** A number as it counts: [text] as of the clock's time, redrawn only when it reads differently. */
@Composable
private fun CountedText(
    clock: StoryClock,
    sizeSp: Int,
    text: (Float) -> String,
) {
    val latest by rememberUpdatedState(text)
    val shown by remember(clock) { derivedStateOf { latest(clock.ms) } }
    Text(shown, style = boardText(sizeSp.sp, FontWeight.W900), color = LocalGebitesColors.current.ink, maxLines = 1)
}

/** An award: its medal, its picture, who won it and the first three places (mine below them). */
@Composable
private fun ColumnScope.AwardPage(
    award: AwardUi,
    clock: StoryClock,
    revealed: Boolean,
    low: Boolean,
    room: Dp,
) {
    val colors = LocalGebitesColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!low) {
            Box(
                Modifier.graphicsLayer {
                    val f = overshoot(progress(clock.ms, 0f, 450f)).coerceAtLeast(0f)
                    scaleX = f
                    scaleY = f
                },
            ) {
                if (revealed) WonMedal(award) else HiddenMedal(award.kind)
            }
        }
        StoryTitle(stringResource(award.kind.title), Modifier.rise(clock, 100f))
        Text(
            stringResource(award.kind.help),
            Modifier.rise(clock, 200f),
            style = boardText(15.sp, FontWeight.W700),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
    }
    val measurer = rememberTextMeasurer()
    val you = stringResource(R.string.you)
    val scene =
        remember(award, measurer, you) {
            AwardScene(award.kind, award.winners.flatten(), award.from, award.sketch, you, measurer)
        }
    // The picture gives way first, so that all places fit
    val height = (room - AWARD_WORDS * LocalDensity.current.fontScale).coerceIn(110.dp, 190.dp)
    Canvas(Modifier.fillMaxWidth().height(height)) { drawAward(clock.ms, scene) }
    Text(
        winnerLine(award.winners, null),
        Modifier.rise(clock, STORY_REVEAL_MS),
        style = boardText(26.sp, FontWeight.W900),
        color = colors.ink,
        textAlign = TextAlign.Center,
    )
    if (award.ranking.places.isNotEmpty()) {
        Column(
            Modifier.fillMaxWidth().boardCard(colors, StoryCard).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            award.ranking.places.forEachIndexed { i, place -> PlaceRow(award, place, placeMs(i, place.rank), clock) }
        }
    }
}

/** The medal, grey with the award's icon, until its winner shows. */
@Composable
private fun HiddenMedal(kind: AwardKind) {
    Box(Modifier.size(64.dp, 80.dp)) {
        Box(
            Modifier.size(64.dp).background(MEDAL_HIDDEN, CircleShape).border(4.dp, MEDAL_RING, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(kind.icon),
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
    val colors = LocalGebitesColors.current
    val names = winnerNames(listOf(place.owners))
    val spoken = "${formatOrdinal(place.rank)}, $names, ${awardAmount(award.kind, place.value)}"
    val counted by remember(clock, place) {
        derivedStateOf { countedAward(award.kind, place.value, easeOut(progress(clock.ms, atMs, 600f))) }
    }
    Row(
        Modifier.fillMaxWidth().rise(clock, atMs).clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            place.rank.toString(),
            Modifier.widthIn(min = 22.dp),
            style = boardText(20.sp, FontWeight.W900),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val style = boardText(15.sp, if (place.isMine) FontWeight.W900 else FontWeight.W800)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    names,
                    Modifier.weight(1f),
                    style = style,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(awardAmount(award.kind, counted), style = style, color = colors.ink, maxLines = 1)
            }
            val fill = barFill(place.owners)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(CircleShape)
                    .background(colors.ground),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(
                            if (award.value >
                                0
                            ) {
                                (place.value / award.value).toFloat().coerceIn(0f, 1f)
                            } else {
                                0f
                            },
                        ).fillMaxHeight()
                        .graphicsLayer {
                            scaleX = easeOut(progress(clock.ms, atMs, 600f))
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }.background(fill, CircleShape),
                )
            }
        }
    }
}

/** A bar in its owner's colour; a pair's half and half. */
private fun barFill(owners: List<OwnerUi>): Brush {
    val first = Color(owners.first().color.base)
    val second = Color(owners.last().color.base)
    return Brush.horizontalGradient(0f to first, 0.5f to first, 0.5f to second, 1f to second)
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
private fun ColumnScope.PodiumPage(
    recap: SeasonRecapUi,
    clock: StoryClock,
    revealed: Boolean,
    low: Boolean,
) {
    val colors = LocalGebitesColors.current
    val firsts = recap.podium.filter { it.rank == 1 }.map { listOf(it.owner) }
    Column(Modifier.rise(clock, 0f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(formatSeason(recap.season), style = boardText(15.sp, FontWeight.W800), color = colors.inkSecondary)
        StoryTitle(
            if (revealed) winnerLine(firsts, formatMonth(recap.season)) else stringResource(R.string.story_winner_is),
        )
    }
    Spacer(Modifier.height(16.dp))
    val description = stringResource(R.string.recap_podium)
    Row(
        Modifier.fillMaxWidth().semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        podiumColumns(recap.podium).forEach { row ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (row != null) PodiumPlace(row, if (low) 1f else STORY_PODIUM, clock)
            }
        }
    }
}

@Composable
private fun PodiumPlace(
    row: StandingUi,
    /** How much higher its step is than the overview's. */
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
                Modifier.size(32.dp).graphicsLayer {
                    val f = progress(clock.ms, at + 350, 450f)
                    alpha = f
                    translationY = (overshoot(f) - 1) * 40.dp.toPx()
                },
                tint = colors.ink,
            )
        }
        StoryBadge(row.owner, if (first) 72 else 54)
        Spacer(Modifier.height(4.dp))
        Text(
            name,
            style = boardText(15.sp, FontWeight.W800),
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        CountedText(clock, 17) { t -> formatPoints(countedAt(0, row.pointsTenths, progress(t, at, 700f).toDouble())) }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth().height(step).background(Color(row.owner.color.base), StoryStep),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                row.rank.toString(),
                style = boardText(26.sp, FontWeight.W900),
                color = Color(row.owner.color.badgeText),
            )
        }
    }
}

/** A player's badge as large as the podium's, its initial with it; mine without a word, as the name under it says it. */
@Composable
private fun StoryBadge(
    owner: OwnerUi,
    sizeDp: Int,
) {
    Box(
        Modifier
            .size(sizeDp.dp)
            .background(Color(owner.color.base), CircleShape)
            .border(3.dp, LocalGebitesColors.current.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!owner.isMe) {
            Text(
                initialOf(owner.name.orEmpty()),
                style = boardText((sizeDp * 0.42f).sp, FontWeight.W900),
                color = Color(owner.color.badgeText),
            )
        }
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
            StoryPage.Podium -> recapHeadlineText(recapHeadline(recap) ?: return, formatMonth(recap.season))
        }
    Column(
        Modifier
            .fillMaxWidth()
            .rise(clock, STORY_MINE_MS)
            .boardCard(colors, StoryCard)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = boardText(18.sp, FontWeight.W900), color = colors.ink, textAlign = TextAlign.Center)
        val circles =
            (page as? StoryPage.OfAward)?.award?.circles?.let {
                stringResource(R.string.story_circles, formatHa(it.claimedM2), formatHa(it.circleM2))
            }
        listOfNotNull(line, circles).forEach {
            Text(
                it,
                style = boardText(14.sp, FontWeight.W700),
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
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
