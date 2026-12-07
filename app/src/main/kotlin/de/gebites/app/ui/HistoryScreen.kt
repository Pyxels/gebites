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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.blocksMap
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.flatShadow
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
 * The map in history: the standings strip at the time shown, that time's season and the History pill (selected, as
 * on the map), notices, and the panel with the date, "Back to now" ("Close" at now), Play and the time slider; a land story's card sits above the panel.
 */
@Composable
fun HistoryScreen(
    history: HistoryUi,
    ui: UiState,
    actions: HistoryActions,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Column(
            Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StandingsStrip(history.strip, onChangeColor = null)
            Row(
                Modifier.align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Where they are on the map: History selected, a tap goes back to now
                SeasonPill(history.season)
                HistoryPill(enabled = true, onClick = actions.onBackToNow, selected = true)
            }
            ui.message?.let { MessageCard(it) }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 14.dp, end = 14.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ui.landStory?.let { LandStoryCard(it, onOpenRun = actions.onOpenRun, onClose = actions.onCloseLand) }
            HistoryPanel(history, actions)
        }
    }
}

/** What the history screen can do. */
class HistoryActions(
    val onBackToNow: () -> Unit,
    val onTogglePlay: () -> Unit,
    val onScrub: (Long) -> Unit,
    /** Let go at a time, with how near (in ms) a claim must be to snap to it. */
    val onScrubEnd: (Long, Long) -> Unit,
    val onOpenRun: (String) -> Unit,
    val onCloseLand: () -> Unit,
)

/** The date and time shown, "Back to now" (or "Close" at now), Play or Pause, and the slider. */
@Composable
private fun HistoryPanel(
    history: HistoryUi,
    actions: HistoryActions,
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
                Text(
                    formatDay(history.atMs),
                    style = boardText(26.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 1,
                )
                Text(formatClock(history.atMs), style = boardText(20.sp, FontWeight.W800), color = colors.inkSecondary)
            }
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
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlayButton(history.playing, actions.onTogglePlay)
            HistorySlider(history, actions.onScrub, actions.onScrubEnd, Modifier.weight(1f))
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
 * The time slider from the first season's start to now: the track filled up to the time shown, a tick at each
 * season start with month names where they fit (the year at January), and the thumb. A tap or a drag moves the time; letting go snaps to
 * a claim within [SnapDistance].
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
    Canvas(
        modifier
            .fillMaxWidth()
            .height(56.dp)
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
        drawSlider(history, fraction, colors, measurer)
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
    drawRoundRect(colors.primary, Offset(pad, trackY - trackH / 2), Size(width * fraction, trackH), radius)
    // Season ticks, with month names where a month has room
    val tickW = 2.dp.toPx()
    val tickH = 14.dp.toPx()
    val monthPx = width / (span / AVERAGE_MONTH_MS)
    val labelStyle = boardText(10.sp, FontWeight.W800)
    for (mark in history.marks) {
        val x = pad + width * ((mark.startMs - history.startMs) / span)
        if (x < pad - 1 || x > pad + width + 1) continue
        drawRect(colors.inkSecondary, Offset(x - tickW / 2, trackY - tickH / 2), Size(tickW, tickH))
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
    // The thumb: white with a primary ring and the flat shadow
    val cx = pad + width * fraction
    drawCircle(colors.ink.copy(alpha = 0.12f), pad, Offset(cx, trackY + 2.dp.toPx()))
    drawCircle(colors.surface, pad, Offset(cx, trackY))
    drawCircle(colors.primary, pad - 2.dp.toPx(), Offset(cx, trackY), style = Stroke(4.dp.toPx()))
}

/** A month's average length, for how much track a month gets. */
private const val AVERAGE_MONTH_MS = 30.44f * 24 * 60 * 60 * 1000
