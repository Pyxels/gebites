package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.lightText
import de.gebites.app.ui.theme.primaryShadow
import de.gebites.core.PlayerPalette
import java.time.Instant
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val PanelShape = RoundedCornerShape(34.dp)

/** Below this width at the usual font size (large fonts count as a narrower screen) the time stands under the date. */
private const val STACKED_DP = 380f

/** Below this width the steps stand closer, clear of the Recent runs button at the end. */
private const val NARROW_DP = 340

/** The slider's thumb takes this half width at both ends of the track. */
private val ThumbRadius = 11.dp

/** Letting go this close to a claim lands on it. */
private val SnapDistance = 8.dp

/** Month names under the notches only when a month gets this much track; January always shows its year. */
private val MonthLabelRoom = 28.dp

/** The track's middle below the slider's top (the bars stand on the track), its height, and the labels' top. */
private val TrackY = 62.dp
private val TrackHeight = 6.dp
private val LabelsTop = 74.dp

/**
 * A run's bar stands on the track, [BarWidth] wide and as tall as its land, up to [BarMaxHeight] for the largest; land
 * taken from me is a red mark [LossMarkWidth] wide above it. Runs after the time shown are pale ([AHEAD_ALPHA]).
 */
private val BarWidth = 5.dp
private val BarMinHeight = 6.dp
private val BarMaxHeight = 42.dp
private val LossMarkWidth = 10.dp
private val LossMarkHeight = 6.5.dp
private const val AHEAD_ALPHA = 0.28f

/** Bars are at least this far apart (middle to middle), closer runs merge. */
private val BarGap = 7.dp

/**
 * The map in history: the header with the standings and the season at the time shown, the message, and the panel with
 * the date, the time slider, "Back to now" ("Close" when there), the previous change, Play, the next change and
 * Recent runs; a land story's or a landmark's card sits above the panel, on a low screen in its place. Recent runs
 * opens as a sheet over the map, so the panel keeps its height; a tap on a run closes it and moves the slider and the
 * map to that run.
 * [onCardSpace] gets the room the panel and the card take at the bottom of the screen.
 */
@Composable
fun HistoryScreen(
    history: HistoryUi,
    ui: UiState,
    actions: HistoryActions,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    /** Where the header ends, without its fade into the map. */
    onHeaderBottom: (Dp) -> Unit = {},
    /** Where a header ended last, until this one is measured. */
    headerBottom: Dp = 0.dp,
    onYou: () -> Unit = {},
    onHowItWorks: () -> Unit = {},
) {
    val density = LocalDensity.current
    var runsOpen by rememberSaveable { mutableStateOf(false) }
    var headerEnd by remember { mutableStateOf(headerBottom) }
    Box(modifier.fillMaxSize()) {
        Column {
            MapHeader(
                season = history.season,
                nowMs = history.atMs,
                rows = history.rows,
                me = ui.me,
                myName = ui.identity?.name.orEmpty(),
                live = false,
                // My row is always among them: none means that the server has not told that time yet
                loading = history.rows.isEmpty(),
                onYou = onYou,
                onHowItWorks = onHowItWorks,
                modifier =
                    Modifier.onGloballyPositioned {
                        headerEnd = with(density) { it.boundsInRoot().bottom.toDp() } - HEADER_FADE
                        onHeaderBottom(headerEnd)
                    },
                syncing = ui.syncStatus == SyncStatus.Running,
            )
            ui.message?.let { MessageCard(it, Modifier.padding(horizontal = CARD_SIDES)) }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                // Never over the header
                .padding(top = headerEnd.coerceAtLeast(0.dp))
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                ).padding(start = CARD_SIDES, end = CARD_SIDES, bottom = DOCK_GUTTER)
                .onGloballyPositioned { cards ->
                    // From the top of the cards to the bottom of the screen: the map frames a run picked above them
                    val below = cards.findRootCoordinates().size.height - cards.positionInRoot().y
                    onCardSpace(with(density) { below.toDp() })
                },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // The panel keeps its height, a card above it gets what is left
            val card = Modifier.weight(1f, fill = false)
            ui.landStory?.let { LandStoryCard(it, actions.onOpenRun, actions.onCloseLand, card) }
            // A landmark tapped: its card as it was then, with the photo of that holding; nothing to change or propose
            history.landmark?.let {
                LandmarkViewCard(it, actions.onCloseLandmark, card, proposes = false, headerBottom = headerEnd)
            }
            // On a low screen (or with large fonts) the card takes the panel's place until it is closed, so some map stays
            val low = screenHeight().value / density.fontScale < BOTH_FROM_DP
            if (!low || (ui.landStory == null && history.landmark == null)) {
                HistoryPanel(history, ui.me, actions, onOpenRuns = { runsOpen = true })
            }
        }
    }
    if (runsOpen) {
        RecentRunsSheet(
            history.runs,
            atMs = history.atMs,
            onPick = { seq ->
                runsOpen = false
                actions.onShowRun(seq)
            },
            onDismiss = { runsOpen = false },
        )
    }
}

/** From this height of the screen over the font scale on, a card fits above the panel. */
private const val BOTH_FROM_DP = 850f

/** What the history screen can do. */
data class HistoryActions(
    val onBackToNow: () -> Unit,
    val onTogglePlay: () -> Unit,
    val onScrub: (Long) -> Unit,
    /** Let go at a time, with how near (in ms) a claim must be to snap to it. */
    val onScrubEnd: (Long, Long) -> Unit,
    /** To the claim before or after the time shown. */
    val onPreviousChange: () -> Unit,
    val onNextChange: () -> Unit,
    /** To a run of Recent runs, by its first claim's seq. */
    val onShowRun: (Long) -> Unit,
    val onOpenRun: (RunTarget) -> Unit,
    val onCloseLand: () -> Unit,
    /** Close on a landmark's card. */
    val onCloseLandmark: () -> Unit = {},
)

/**
 * The date and time shown with "Back to now" (or "Close" at now) beside them, the slider, and below it the previous
 * change, Play or Pause and the next change in the middle and the button to Recent runs ([onOpenRuns]) at the end.
 */
@Composable
private fun HistoryPanel(
    history: HistoryUi,
    me: OwnerUi,
    actions: HistoryActions,
    onOpenRuns: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(LocalGebitesColors.current, PanelShape)
            .padding(start = 12.dp, top = 14.dp, end = 12.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.padding(start = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShownTime(history.atMs, Modifier.weight(1f))
            NowButton(history, actions.onBackToNow)
        }
        HistorySlider(history, me, actions.onScrub, actions.onScrubEnd, Modifier.padding(horizontal = 4.dp))
        Box(Modifier.fillMaxWidth()) {
            Steps(history, actions, Modifier.align(Alignment.Center))
            IconTap(
                R.drawable.ic_list,
                stringResource(R.string.history_recent_runs),
                onOpenRuns,
                Modifier.align(Alignment.CenterEnd),
                size = 24.dp,
            )
        }
    }
}

private val WeekdayClockFormat = DateTimeFormatter.ofPattern("EEE, HH:mm", Locale.ENGLISH)

/**
 * The day shown in large light letters with its weekday and time beside it, under it on a narrow screen. A day of
 * another year is smaller with its year; its line keeps its height, so Play never moves the panel's edge.
 */
@Composable
private fun ShownTime(
    atMs: Long,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val clock = WeekdayClockFormat.format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()))
    val day = formatShortDay(atMs)
    val size = if (',' in day) 28.sp else 34.sp
    val lineHeight = with(LocalDensity.current) { 46.sp.toDp() }

    @Composable
    fun Day(modifier: Modifier = Modifier) {
        BasicText(
            day,
            modifier.heightIn(min = lineHeight).wrapContentHeight(),
            style = lightText(size).copy(color = colors.ink),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = size),
        )
    }

    @Composable
    fun Clock(modifier: Modifier = Modifier) {
        Text(
            clock,
            modifier,
            style = boardText(16.sp, FontWeight.W600),
            color = colors.inkSecondary,
        )
    }
    if (textWidthDp() < STACKED_DP) {
        Column(modifier) {
            Day(Modifier)
            Clock()
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Day(Modifier.weight(1f, fill = false).alignByBaseline())
            Clock(Modifier.alignByBaseline())
        }
    }
}

/** "Now" (read out as "Back to now"), or "Close" when already there. */
@Composable
private fun NowButton(
    history: HistoryUi,
    onBackToNow: () -> Unit,
) {
    val atNow = history.atMs >= floorMinute(history.nowMs)
    val spoken = stringResource(if (atNow) R.string.close else R.string.history_back_to_now)
    SmallButton(
        stringResource(if (atNow) R.string.close else R.string.history_now),
        onBackToNow,
        Modifier.semantics { contentDescription = spoken },
    )
}

/** To the previous change, Play or Pause, to the next change; a step faded and off where there is none. */
@Composable
private fun Steps(
    history: HistoryUi,
    actions: HistoryActions,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        horizontalArrangement =
            Arrangement.spacedBy(if (screenWidth() < NARROW_DP.dp) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTap(
            R.drawable.ic_skip_previous,
            stringResource(R.string.history_previous_change),
            actions.onPreviousChange,
            size = 26.dp,
            enabled = history.hasPrevious,
        )
        PlayButton(history.playing, actions.onTogglePlay)
        IconTap(
            R.drawable.ic_skip_next,
            stringResource(R.string.history_next_change),
            actions.onNextChange,
            size = 26.dp,
            enabled = history.hasNext,
        )
    }
}

/** The large round Play or Pause button in the primary blue with its glow. */
@Composable
private fun PlayButton(
    playing: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .size(width = 60.dp, height = 52.dp)
            .primaryShadow(colors, CircleShape)
            .clip(CircleShape)
            .background(colors.primary, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
            contentDescription = stringResource(if (playing) R.string.history_pause else R.string.history_play),
            modifier = Modifier.size(26.dp),
            tint = colors.surface,
        )
    }
}

/**
 * The time slider from the first season's start to now: the track lightly filled in my colour up to the time shown, a
 * notch below it at each season start with month names where they fit (the year at January), a bar per run as tall as
 * the land it claimed, in its runners' colours (close ones merged, see [skyline]; pale after the time shown, a red mark
 * above when it took land from me), and the thumb. The bars are drawn only, the slider tells its time. A tap or a drag
 * moves the time; letting go snaps to a claim within [SnapDistance].
 */
@Composable
private fun HistorySlider(
    history: HistoryUi,
    me: OwnerUi,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val measurer = rememberTextMeasurer()
    val current by rememberUpdatedState(history)
    val scrub by rememberUpdatedState(onScrub)
    val scrubEnd by rememberUpdatedState(onScrubEnd)
    val span = (history.nowMs - history.startMs).coerceAtLeast(1)
    val fraction = ((history.atMs - history.startMs).toFloat() / span).coerceIn(0f, 1f)
    val description = stringResource(R.string.history_slider)
    val shown = "${formatDay(history.atMs)}, ${formatClock(history.atMs)}"
    var widthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    // Made again only when the runs, the span or the width change, not at each move of the thumb
    val bars =
        remember(history.runs, history.changes, history.startMs, history.nowMs, widthPx, density) {
            with(density) {
                val track = widthPx - 2 * ThumbRadius.toPx()
                skyline(skylineRuns(history), history.startMs, history.nowMs, track, BarGap.toPx())
            }
        }
    val barColors = remember(history.runs, history.changes) { skylineColors(history) }
    // The month names below the track grow with the font
    val height = LabelsTop + with(density) { 18.sp.toDp() }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged { widthPx = it.width }
            .semantics {
                contentDescription = description
                stateDescription = shown
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { f ->
                    val h = current
                    scrub(h.startMs + ((h.nowMs - h.startMs) * f.coerceIn(0f, 1f)).toLong())
                    true
                }
            }.pointerInput(Unit) {
                val scale = { SliderScale(current, size.width.toFloat(), ThumbRadius.toPx(), SnapDistance.toPx()) }
                detectTapGestures { scale().let { s -> scrubEnd(s.timeAt(it.x), s.tolerance) } }
            }.pointerInput(Unit) {
                val scale = { SliderScale(current, size.width.toFloat(), ThumbRadius.toPx(), SnapDistance.toPx()) }
                var last = 0L
                detectHorizontalDragGestures(
                    onDragStart = {
                        last = scale().timeAt(it.x)
                        scrub(last)
                    },
                    onDragEnd = { scrubEnd(last, scale().tolerance) },
                ) { change, _ ->
                    change.consume()
                    last = scale().timeAt(change.position.x)
                    scrub(last)
                }
            },
    ) {
        drawSlider(history, fraction, Color(me.color.pastel), colors, measurer)
        drawBars(bars, barColors, fraction, colors)
        drawThumb(fraction, colors)
    }
}

/** Times along a slider [width] px wide, its track inset by [pad] at both ends; [snapPx] in time is [tolerance]. */
private class SliderScale(
    private val history: HistoryUi,
    private val width: Float,
    private val pad: Float,
    snapPx: Float,
) {
    private val track = (width - 2 * pad).coerceAtLeast(1f)
    private val span = (history.nowMs - history.startMs).coerceAtLeast(0)

    fun timeAt(x: Float): Long = history.startMs + (span * ((x - pad) / track).coerceIn(0f, 1f).toDouble()).toLong()

    val tolerance: Long = (span * (snapPx / track).toDouble()).toLong()
}

/** The runs of [history] for its [skyline], oldest first; should they not be known, its claims, all of one height. */
private fun skylineRuns(history: HistoryUi): List<SkylineRun> =
    if (history.runs.isEmpty()) {
        history.changes.map { SkylineRun(it.ms, 1.0, listOf(it.playerId), it.takenFromMe) }
    } else {
        history.runs
            .map { run -> SkylineRun(run.ms, run.claimM2, run.runners.map { it.id }, run.takenFromMe) }
            .sortedBy { it.ms }
    }

/** The colour of each player in [skylineRuns]. */
private fun skylineColors(history: HistoryUi): Map<String, Color> =
    history.changes.associate { it.playerId to playerColor(it.colorIndex) } +
        history.runs.flatMap { it.runners }.associate { it.id to playerColor(it.colorIndex) }

/** The track, filled with [played] up to [fraction], and the season notches with their names below it. */
private fun DrawScope.drawSlider(
    history: HistoryUi,
    fraction: Float,
    played: Color,
    colors: GebitesColors,
    measurer: TextMeasurer,
) {
    val pad = ThumbRadius.toPx()
    val trackH = TrackHeight.toPx()
    val top = TrackY.toPx() - trackH / 2
    val width = size.width - 2 * pad
    val span = (history.nowMs - history.startMs).coerceAtLeast(1).toFloat()
    val radius = CornerRadius(trackH / 2)
    drawRoundRect(colors.divider, Offset(pad, top), Size(width, trackH), radius)
    drawRoundRect(played, Offset(pad, top), Size(width * fraction, trackH), radius)
    val notch = Size(1.5.dp.toPx(), 5.dp.toPx())
    val monthPx = width / (span / AVERAGE_MONTH_MS)
    val labelStyle = boardText(13.sp, FontWeight.W600)
    for (mark in history.marks) {
        val x = pad + width * ((mark.startMs - history.startMs) / span)
        if (x < pad - 1 || x > pad + width + 1) continue
        drawRect(colors.inkSecondary, Offset(x - notch.width / 2, top + trackH + 2.dp.toPx()), notch)
        // January carries its year; the other months their name, when there is room
        val label =
            when {
                mark.season.month == 1 -> {
                    mark.season.year.toString()
                }

                monthPx >= MonthLabelRoom.toPx() * fontScale -> {
                    Month.of(mark.season.month).getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
                }

                else -> {
                    null
                }
            } ?: continue
        val text = measurer.measure(label, labelStyle)
        val left = (x - text.size.width / 2f).coerceIn(0f, size.width - text.size.width)
        // Below the thumb, so it never covers a name
        drawText(text, colors.inkSecondary, Offset(left, LabelsTop.toPx()))
    }
}

/** The [bars] on the track, each as tall as its land beside the largest and split into its [players]' colours. */
private fun DrawScope.drawBars(
    bars: List<SkylineBar>,
    players: Map<String, Color>,
    fraction: Float,
    colors: GebitesColors,
) {
    val pad = ThumbRadius.toPx()
    val shownX = (size.width - 2 * pad) * fraction
    val tallest = bars.maxOfOrNull { it.m2 }?.coerceAtLeast(1.0) ?: return
    val barW = BarWidth.toPx()
    val foot = TrackY.toPx() - TrackHeight.toPx() / 2 - 2.dp.toPx()
    for (bar in bars) {
        val alpha = if (bar.x <= shownX + 1.dp.toPx()) 1f else AHEAD_ALPHA
        val height = lerp(BarMinHeight, BarMaxHeight, (bar.m2 / tallest).toFloat()).toPx()
        val x = pad + bar.x
        val part = Size(barW, height / bar.players.size)
        // Several colours meet on straight lines, one alone is rounded
        val radius = if (bar.players.size > 1) CornerRadius.Zero else CornerRadius(barW / 2)
        bar.players.forEachIndexed { i, id ->
            val top = foot - height + i * part.height
            drawRoundRect(players[id] ?: colors.ink, Offset(x - barW / 2, top), part, radius, alpha = alpha)
        }
        if (bar.lost) {
            val tip = Offset(x, foot - height - 2.5.dp.toPx())
            drawLossMark(tip, Size(LossMarkWidth.toPx(), LossMarkHeight.toPx()), colors.danger, alpha)
        }
    }
}

/** Land taken from me: a red triangle of [size] pointing down at [tip]. */
internal fun DrawScope.drawLossMark(
    tip: Offset,
    size: Size,
    color: Color,
    alpha: Float = 1f,
) {
    val mark =
        Path().apply {
            moveTo(tip.x - size.width / 2, tip.y - size.height)
            lineTo(tip.x + size.width / 2, tip.y - size.height)
            lineTo(tip.x, tip.y)
            close()
        }
    drawPath(mark, color, alpha)
}

/** The thumb: white with a primary ring and a pale halo. */
private fun DrawScope.drawThumb(
    fraction: Float,
    colors: GebitesColors,
) {
    val radius = ThumbRadius.toPx()
    val center = Offset(radius + (size.width - 2 * radius) * fraction, TrackY.toPx())
    drawCircle(colors.primary.copy(alpha = 0.14f), radius + 4.dp.toPx(), center)
    drawCircle(colors.surface, radius, center)
    drawCircle(colors.primary, radius - 2.dp.toPx(), center, style = Stroke(4.dp.toPx()))
}

private fun playerColor(index: Int) = Color(PlayerPalette[index.mod(PlayerPalette.size)].base)

/** A month's average length, for how much track a month gets. */
private const val AVERAGE_MONTH_MS = 30.44f * 24 * 60 * 60 * 1000
