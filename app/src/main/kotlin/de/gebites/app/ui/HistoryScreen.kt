package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
import de.gebites.core.PlayerPalette
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

private val PanelShape = RoundedCornerShape(20.dp)

/** The slider's thumb takes this half width at both ends of the track. */
private val ThumbRadius = 13.dp

/** Letting go this close to a claim lands on it. */
private val SnapDistance = 8.dp

/** Month names under the ticks only when a month gets this much track; January always shows its year. */
private val MonthLabelRoom = 28.dp

/**
 * A claim's bar on the track: [ChangeBarWidth] wide, [ChangeBarHeight] tall for others' claims and [MyBarHeight] for
 * mine, so the slider tells my story first. Land taken from me shows as a red mark [LossMarkWidth] wide above the bar,
 * clear of the thumb.
 */
private val ChangeBarWidth = 2.5.dp
private val ChangeBarHeight = 14.dp
private val MyBarHeight = 22.dp
private val LossMarkWidth = 6.dp
private val LossMarkHeight = 4.5.dp

/**
 * Bars are at least this far apart (centre to centre), so two loss marks never overlap and two bars keep a gap
 * between them: thin bars merge few claims, so most keep their claimer's colour.
 */
private val BarGap = LossMarkWidth + 0.5.dp

/**
 * The map in history: the header with the standings and the season at the time shown, the message, and the panel with the date, Recent runs, "Back to now" ("Close" at now), Play, the previous and next change
 * and the time slider; a land story's card sits above the panel. Recent runs opens as a sheet over the map, so the
 * panel keeps its height; a tap on a run closes it and moves the slider and the map to that run.
 * [onCardSpace] gets the room the panel (and a card above it) takes at the bottom of the screen.
 */
@Composable
fun HistoryScreen(
    history: HistoryUi,
    ui: UiState,
    actions: HistoryActions,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    onYou: () -> Unit = {},
    onHowItWorks: () -> Unit = {},
) {
    val density = LocalDensity.current
    var runsOpen by rememberSaveable { mutableStateOf(false) }
    Box(modifier.fillMaxSize()) {
        Column {
            MapHeader(
                season = history.season,
                nowMs = history.atMs,
                rows = history.rows,
                me = ui.me,
                myName = ui.identity?.name.orEmpty(),
                live = false,
                onYou = onYou,
                onHowItWorks = onHowItWorks,
                syncing = ui.syncStatus == SyncStatus.Running,
            )
            ui.message?.let { MessageCard(it, Modifier.padding(horizontal = CARD_SIDES)) }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(start = CARD_SIDES, end = CARD_SIDES, bottom = DOCK_GUTTER)
                .onGloballyPositioned { cards ->
                    // From the top of the cards to the bottom of the screen: the map frames a run picked above them
                    val below = cards.findRootCoordinates().size.height - cards.positionInRoot().y
                    onCardSpace(with(density) { below.toDp() })
                },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ui.landStory?.let { LandStoryCard(it, onOpenRun = actions.onOpenRun, onClose = actions.onCloseLand) }
            // A landmark tapped: its card as it was then, with the photo of that holding; nothing to change or propose
            history.landmark?.let { LandmarkViewCard(it, onClose = actions.onCloseLandmark, proposes = false) }
            HistoryPanel(history, actions, onOpenRuns = { runsOpen = true })
        }
    }
    if (runsOpen) {
        RecentRunsSheet(
            history.runs,
            onPick = { seq ->
                runsOpen = false
                actions.onShowRun(seq)
            },
            onDismiss = { runsOpen = false },
        )
    }
}

/** What the history screen can do. */
class HistoryActions(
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
 * The date and time shown, the button to Recent runs ([onOpenRuns]), "Back to now" (or "Close" at now), Play or Pause,
 * and the slider between the previous and the next change.
 */
@Composable
private fun HistoryPanel(
    history: HistoryUi,
    actions: HistoryActions,
    onOpenRuns: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors, PanelShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // Beside Recent runs and "Back to now" a narrow phone has less room: the date shrinks to fit, whole
                BasicText(
                    formatDay(history.atMs),
                    style = boardText(26.sp, FontWeight.W900).copy(color = colors.ink),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 26.sp),
                )
                Text(formatClock(history.atMs), style = boardText(20.sp, FontWeight.W800), color = colors.inkSecondary)
            }
            StepButton(R.drawable.ic_list, stringResource(R.string.history_recent_runs), true, onOpenRuns)
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .heightIn(min = 40.dp)
                    .clip(CircleShape)
                    .background(colors.primary)
                    .clickable(role = Role.Button, onClick = actions.onBackToNow)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Already at now there is nothing to go back to: it just closes
                val atNow = history.atMs >= floorMinute(history.nowMs)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (atNow) {
                        Icon(
                            painterResource(R.drawable.ic_close),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.surface,
                        )
                    }
                    Text(
                        stringResource(if (atNow) R.string.close else R.string.history_back_to_now),
                        style = boardText(14.sp, FontWeight.W900),
                        color = colors.surface,
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.Top) {
            PlayButton(history.playing, actions.onTogglePlay)
            Spacer(Modifier.width(6.dp))
            StepButton(
                R.drawable.ic_skip_previous,
                stringResource(R.string.history_previous_change),
                history.hasPrevious,
                actions.onPreviousChange,
            )
            HistorySlider(history, actions.onScrub, actions.onScrubEnd, Modifier.weight(1f))
            StepButton(
                R.drawable.ic_skip_next,
                stringResource(R.string.history_next_change),
                history.hasNext,
                actions.onNextChange,
            )
        }
    }
}

/** The round Play or Pause button in primary blue with a white ring. */
@Composable
private fun PlayButton(
    playing: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .size(48.dp)
            .flatShadow(3.dp, colors.primary.copy(alpha = 0.30f), CircleShape)
            .background(colors.primary, CircleShape)
            .border(3.dp, colors.surface, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
            contentDescription = stringResource(if (playing) R.string.history_pause else R.string.history_play),
            modifier = Modifier.size(22.dp),
            tint = colors.surface,
        )
    }
}

/**
 * A small round button (48 dp to touch, a 36 dp circle in ground grey) with [icon] described by [description]: to the
 * previous or next change, or to Recent runs. Faded and off while [enabled] is false (at the first or last claim).
 */
@Composable
private fun StepButton(
    icon: Int,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(colors.ground, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = description,
                modifier = Modifier.size(20.dp),
                tint = if (enabled) colors.ink else colors.ink.copy(alpha = 0.3f),
            )
        }
    }
}

/**
 * The time slider from the first season's start to now: the track lightly filled up to the time shown, a notch at each
 * season start with month names where they fit (the year at January), a bar at each claim in its claimer's colour
 * (close ones merged, see [mergeChanges]; taller for mine, a red mark above the thumb's reach when it took land from
 * me), and the thumb. The bars are drawn only, the slider tells its time as before. A tap or a drag moves the time;
 * letting go snaps to a claim within [SnapDistance].
 */
@Composable
private fun HistorySlider(
    history: HistoryUi,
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
    // Merged again only when the claims, the span or the width change, not at each move of the thumb
    val bars =
        remember(history.changes, history.startMs, history.nowMs, widthPx, density) {
            with(density) {
                val track = widthPx - 2 * ThumbRadius.toPx()
                mergeChanges(history.changes, history.startMs, history.nowMs, track, BarGap.toPx())
            }
        }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(56.dp)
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
        drawSlider(history, fraction, bars, colors, measurer)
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

private fun DrawScope.drawSlider(
    history: HistoryUi,
    fraction: Float,
    bars: List<ChangeBar>,
    colors: GebitesColors,
    measurer: TextMeasurer,
) {
    val pad = ThumbRadius.toPx()
    val trackH = 10.dp.toPx()
    // Level with the Play button's centre
    val trackY = 24.dp.toPx()
    val width = size.width - 2 * pad
    val span = (history.nowMs - history.startMs).coerceAtLeast(1).toFloat()
    val radius = CornerRadius(trackH / 2)
    drawRoundRect(colors.ground, Offset(pad, trackY - trackH / 2), Size(width, trackH), radius)
    // Lightly, so the claim colours read the same on both sides of the thumb
    drawRoundRect(
        colors.primary.copy(alpha = 0.22f),
        Offset(pad, trackY - trackH / 2),
        Size(width * fraction, trackH),
        radius,
    )
    // Season notches below the track (apart from the claim bars), with month names where a month has room
    val tickW = 2.dp.toPx()
    val tickH = 6.dp.toPx()
    val monthPx = width / (span / AVERAGE_MONTH_MS)
    val labelStyle = boardText(10.sp, FontWeight.W800)
    for (mark in history.marks) {
        val x = pad + width * ((mark.startMs - history.startMs) / span)
        if (x < pad - 1 || x > pad + width + 1) continue
        drawRect(colors.inkSecondary, Offset(x - tickW / 2, trackY + trackH / 2), Size(tickW, tickH))
        // January carries its year; the other months their name, when there is room
        val label =
            when {
                mark.season.month == 1 -> {
                    mark.season.year.toString()
                }

                monthPx >= MonthLabelRoom.toPx() -> {
                    Month
                        .of(
                            mark.season.month,
                        ).getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
                }

                else -> {
                    null
                }
            } ?: continue
        val text = measurer.measure(label, labelStyle)
        val left = (x - text.size.width / 2f).coerceIn(0f, size.width - text.size.width)
        // Below the thumb, so it never covers a name
        drawText(text, colors.inkSecondary, Offset(left, trackY + pad + 4.dp.toPx()))
    }
    // A bar per claim (or per close claims merged) in the colour of the player with the most of them, the runner-up's
    // in its lower half; full height when one is mine, a red mark above when one took land from me
    val barW = ChangeBarWidth.toPx()
    val barRadius = CornerRadius(barW / 2)
    val markW = LossMarkWidth.toPx()
    val markH = LossMarkHeight.toPx()
    for (bar in bars) {
        val h = (if (bar.mine) MyBarHeight else ChangeBarHeight).toPx()
        val x = pad + bar.x
        drawRoundRect(playerColor(bar.colorIndex), Offset(x - barW / 2, trackY - h / 2), Size(barW, h), barRadius)
        bar.otherColorIndex?.let {
            // Rounded at the bottom only, so the two colours meet on a straight line
            drawRoundRect(playerColor(it), Offset(x - barW / 2, trackY), Size(barW, h / 2), barRadius)
            drawRect(playerColor(it), Offset(x - barW / 2, trackY), Size(barW, barW / 2))
        }
        if (bar.lost) {
            // In a row above the thumb, so the claim the thumb stands on still shows it
            val tip = trackY - pad - 1.5.dp.toPx()
            val mark =
                Path().apply {
                    moveTo(x - markW / 2, tip - markH)
                    lineTo(x + markW / 2, tip - markH)
                    lineTo(x, tip)
                    close()
                }
            drawPath(mark, colors.danger)
        }
    }
    // The thumb: white with a primary ring and the flat shadow
    val cx = pad + width * fraction
    drawCircle(colors.ink.copy(alpha = 0.12f), pad, Offset(cx, trackY + 2.dp.toPx()))
    drawCircle(colors.surface, pad, Offset(cx, trackY))
    drawCircle(colors.primary, pad - 2.dp.toPx(), Offset(cx, trackY), style = Stroke(4.dp.toPx()))
}

private fun playerColor(index: Int) = Color(PlayerPalette[index.mod(PlayerPalette.size)].base)

/** A month's average length, for how much track a month gets. */
private const val AVERAGE_MONTH_MS = 30.44f * 24 * 60 * 60 * 1000
