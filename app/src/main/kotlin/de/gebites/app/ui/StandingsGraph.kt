package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import de.gebites.app.R
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.shownTenths
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val GraphHeight = 180.dp
private val LineWidth = 2.dp
private val MyLineWidth = 3.dp

/** Under each line a pale glow in its colour, as land has on the map. */
private val GlowWidth = 8.dp
private val MyGlowWidth = 11.dp
private const val GLOW_ALPHA = 0.14f

/** With more lines than this the others draw lighter, so mine stands out. */
private const val CROWDED_LINES = 6
private const val CROWDED_ALPHA = 0.45f

/** End labels and tooltip names longer than this end in "…". */
private val NameMaxWidth = 84.dp

/** Between the plot and the labels beside it. */
private val LabelGap = 6.dp

/** Whole gridline points are written out below this, compact from it. */
private const val COMPACT_FROM = 10_000L

/** Day labels at least this far apart, every 1st, 2nd, 7th or 14th day. */
private val DayLabelSpacing = 28.dp
private val DaySteps = listOf(1, 2, 7, 14)
private const val MS_PER_DAY = 24 * 60 * MS_PER_MINUTE

/**
 * The season's points (or land, in steps) over time: one line per player in their colour with a pale glow (mine thicker), named at its
 * end ("You" for me, nudged apart when they collide), over a few light gridlines and the days of the month. Touching
 * it shows a crosshair at that time with each player's points (or land) then, most first; letting go hides it. A drag
 * up or down scrolls the screen instead.
 */
@Composable
fun StandingsGraph(
    graph: SeasonGraphUi,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val measurer = rememberTextMeasurer()
    val styles =
        GraphStyles(
            axis = boardText(12.sp, FontWeight.W700).copy(color = colors.inkSecondary),
            name = boardText(12.sp, FontWeight.W800).copy(color = colors.ink),
            points = boardText(12.sp, FontWeight.W900).copy(color = colors.ink),
        )
    val names = graph.lines.associate { it.owner.id to ownerName(it.owner) }
    val unit = stringResource(if (graph.stepped) R.string.ha_unit else R.string.points_unit)
    val description = stringResource(if (graph.stepped) R.string.standings_land_graph else R.string.standings_graph)
    val bounds = remember { PlotBounds() }
    val current by rememberUpdatedState(graph)
    var atMs by remember { mutableStateOf<Long?>(null) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(GraphHeight)
            // The tooltip may reach below the graph, over the rows
            .zIndex(1f)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    atMs = bounds.timeAt(down.position.x, current)
                    var scrubbing = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed || change.isConsumed) break
                        val moved = change.position - down.position
                        if (!scrubbing && moved.getDistance() > viewConfiguration.touchSlop) {
                            // Up or down is a scroll of the list
                            if (abs(moved.y) > abs(moved.x)) break
                            scrubbing = true
                        }
                        if (scrubbing) {
                            change.consume()
                            atMs = bounds.timeAt(change.position.x, current)
                        }
                    }
                    atMs = null
                }
            },
    ) {
        drawGraph(graph, names, colors, styles, measurer, bounds)
        atMs?.let { drawCrosshair(graph, it, names, unit, colors, styles, measurer, bounds) }
    }
}

private class GraphStyles(
    val axis: TextStyle,
    val name: TextStyle,
    val points: TextStyle,
)

/** Where the last frame put the plot, in px, so a touch finds its time. */
private class PlotBounds {
    var left = 0f
    var right = 1f
    var top = 0f
    var bottom = 1f

    fun x(
        graph: SeasonGraphUi,
        t: Long,
    ): Float {
        val t0 = graph.timesMs.first()
        val span = (graph.timesMs.last() - t0).coerceAtLeast(1)
        return left + (right - left) * ((t - t0).toFloat() / span)
    }

    fun y(
        graph: SeasonGraphUi,
        value: Double,
    ): Float = bottom - (bottom - top) * (value / graph.yTicks.last()).toFloat()

    /** The minute at [x], within the graph: the values are exact at whole minutes. */
    fun timeAt(
        x: Float,
        graph: SeasonGraphUi,
    ): Long {
        val t0 = graph.timesMs.first()
        val span = graph.timesMs.last() - t0
        val f = ((x - left) / (right - left).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val t = t0 + (span * f.toDouble()).toLong()
        return t - Math.floorMod(t, MS_PER_MINUTE)
    }
}

/** A gridline's value: whole (compact from 10,000) for whole steps, else one decimal. */
private fun formatTick(
    value: Double,
    step: Double,
): String =
    if (step >= 1) {
        val whole = value.roundToLong()
        if (whole < COMPACT_FROM) whole.toString() else formatPointsCompact(whole * 10)
    } else {
        String.format(Locale.ENGLISH, "%.1f", value)
    }

private fun TextMeasurer.name(
    text: String,
    style: TextStyle,
    maxWidth: Int,
): TextLayoutResult =
    measure(
        text,
        style,
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = maxWidth),
    )

private fun DrawScope.drawGraph(
    graph: SeasonGraphUi,
    names: Map<String, String>,
    colors: GebitesColors,
    styles: GraphStyles,
    measurer: TextMeasurer,
    bounds: PlotBounds,
) {
    val gap = LabelGap.toPx()
    val step = graph.yTicks[1] - graph.yTicks[0]
    val tickLabels = graph.yTicks.map { measurer.measure(formatTick(it, step), styles.axis) }
    val endLabels =
        graph.lines.map {
            measurer.name(
                names.getValue(it.owner.id),
                styles.name,
                NameMaxWidth.roundToPx(),
            )
        }
    val dayHeight = measurer.measure("31", styles.axis).size.height
    val labelHeight = endLabels.maxOf { it.size.height }
    bounds.left = tickLabels.maxOf { it.size.width } + gap
    bounds.right = size.width - endLabels.maxOf { it.size.width } - gap
    bounds.top = labelHeight / 2f
    bounds.bottom = size.height - dayHeight - gap / 2
    // Gridlines with their points
    graph.yTicks.forEachIndexed { i, tick ->
        val y = bounds.y(graph, tick)
        drawLine(colors.divider, Offset(bounds.left, y), Offset(bounds.right, y), 1.dp.toPx())
        val label = tickLabels[i]
        drawText(label, topLeft = Offset(bounds.left - gap - label.size.width, y - label.size.height / 2f))
    }
    // Days of the month, as far apart as they fit
    val dayPx = bounds.x(graph, graph.timesMs.first() + MS_PER_DAY) - bounds.left
    val dayStep = DaySteps.firstOrNull { it * dayPx >= DayLabelSpacing.toPx() } ?: DaySteps.last()
    graph.dayStartsMs.forEachIndexed { i, dayMs ->
        if (i % dayStep != 0) return@forEachIndexed
        val label = measurer.measure((i + 1).toString(), styles.axis)
        val x = (bounds.x(graph, dayMs) - label.size.width / 2f).coerceAtMost(size.width - label.size.width)
        drawText(label, topLeft = Offset(x, size.height - label.size.height))
    }
    // Lines, mine last so it stays on top
    val crowded = graph.lines.size > CROWDED_LINES
    val order = graph.lines.indices.sortedBy { graph.lines[it].owner.isMe }
    for (j in order) {
        val line = graph.lines[j]
        val path = Path()
        graph.timesMs.forEachIndexed { i, t ->
            val x = bounds.x(graph, t)
            val y = bounds.y(graph, line.values[i])
            when {
                i == 0 -> {
                    path.moveTo(x, y)
                }

                // Land holds until the next claim, then jumps
                graph.stepped -> {
                    path.lineTo(x, bounds.y(graph, line.values[i - 1]))
                    path.lineTo(x, y)
                }

                else -> {
                    path.lineTo(x, y)
                }
            }
        }
        val glow = (if (line.owner.isMe) MyGlowWidth else GlowWidth).toPx()
        drawPath(
            path,
            lineColor(line, colors, crowded = false).copy(alpha = GLOW_ALPHA),
            style = Stroke(glow, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val width = (if (line.owner.isMe) MyLineWidth else LineWidth).toPx()
        drawPath(
            path,
            lineColor(line, colors, crowded),
            style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    // Names at the line ends, nudged apart: they stand in the order of the lines
    val ends = graph.lines.map { bounds.y(graph, it.values.last()) }
    val placed = spreadLabels(ends, labelHeight.toFloat(), bounds.top, bounds.bottom)
    endLabels.forEachIndexed { j, label ->
        drawText(label, topLeft = Offset(bounds.right + gap, placed[j] - label.size.height / 2f))
    }
}

private fun lineColor(
    line: GraphLineUi,
    colors: GebitesColors,
    crowded: Boolean,
) = colors.players[line.owner.colorIndex.mod(colors.players.size)].base.let {
    if (crowded && !line.owner.isMe) it.copy(alpha = CROWDED_ALPHA) else it
}

/** The crosshair at [atMs], a dot on each line, and the tooltip with everyone's points (or land) then, most first. */
private fun DrawScope.drawCrosshair(
    graph: SeasonGraphUi,
    atMs: Long,
    names: Map<String, String>,
    unit: String,
    colors: GebitesColors,
    styles: GraphStyles,
    measurer: TextMeasurer,
    bounds: PlotBounds,
) {
    val x = bounds.x(graph, atMs)
    drawLine(colors.inkSecondary, Offset(x, bounds.top), Offset(x, bounds.bottom), 1.dp.toPx())
    val rows = graph.valuesAt(atMs)
    val crowded = graph.lines.size > CROWDED_LINES
    for ((owner, value) in rows) {
        val line = graph.lines.first { it.owner.id == owner.id }
        val center = Offset(x, bounds.y(graph, value))
        drawCircle(colors.surface, 5.dp.toPx(), center)
        drawCircle(lineColor(line, colors, crowded), 3.5.dp.toPx(), center)
    }
    // The tooltip: the time, then a row per player
    val pad = 8.dp.toPx()
    val dot = 8.dp.toPx()
    val inner = 6.dp.toPx()
    val title = measurer.measure(formatDayClock(atMs), styles.axis)
    val nameLabels = rows.map { measurer.name(names.getValue(it.first.id), styles.name, NameMaxWidth.roundToPx()) }
    val pointLabels =
        rows.map {
            val value = if (graph.stepped) formatHa(it.second * M2_PER_HA) else formatPoints(shownTenths(it.second))
            measurer.measure("$value $unit", styles.points)
        }
    val rowHeight = maxOf(nameLabels.maxOf { it.size.height }, pointLabels.maxOf { it.size.height }).toFloat()
    val nameWidth = nameLabels.maxOf { it.size.width }
    val pointsWidth = pointLabels.maxOf { it.size.width }
    val width = maxOf(title.size.width.toFloat(), dot + inner + nameWidth + 2 * inner + pointsWidth) + 2 * pad
    val height = title.size.height + rows.size * rowHeight + 2 * pad
    val away = 10.dp.toPx()
    val left = if (x + away + width <= size.width) x + away else (x - away - width).coerceAtLeast(0f)
    drawTooltipCard(Offset(left, 0f), Size(width, height), colors)
    drawText(title, topLeft = Offset(left + pad, pad))
    rows.forEachIndexed { i, (owner, _) ->
        val top = pad + title.size.height + i * rowHeight
        val line = graph.lines.first { it.owner.id == owner.id }
        drawCircle(lineColor(line, colors, false), dot / 2, Offset(left + pad + dot / 2, top + rowHeight / 2))
        val name = nameLabels[i]
        drawText(name, topLeft = Offset(left + pad + dot + inner, top + (rowHeight - name.size.height) / 2))
        val pts = pointLabels[i]
        drawText(pts, topLeft = Offset(left + width - pad - pts.size.width, top + (rowHeight - pts.size.height) / 2))
    }
}

/** The tooltip's white card with the soft shadow, drawn: it lies in the graph's canvas. */
private fun DrawScope.drawTooltipCard(
    topLeft: Offset,
    size: Size,
    colors: GebitesColors,
) {
    val radius = 14.dp.toPx()
    val paint =
        Paint().apply {
            color = colors.surface
            asFrameworkPaint().setShadowLayer(16.dp.toPx(), 0f, 4.dp.toPx(), colors.ink.copy(alpha = 0.18f).toArgb())
        }
    drawIntoCanvas {
        val card = Rect(topLeft, size)
        it.drawRoundRect(card.left, card.top, card.right, card.bottom, radius, radius, paint)
    }
}
