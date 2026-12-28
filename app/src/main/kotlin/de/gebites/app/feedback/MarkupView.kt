package de.gebites.app.feedback

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.gebites.app.R
import de.gebites.app.ui.ButtonLook
import de.gebites.app.ui.SmallButton
import de.gebites.app.ui.TextAction
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.drawscope.Stroke as Pen

private val Ink = Color(MARK_INK)

/**
 * The markup view over the Feedback sheet: the [picture] fitted to the screen, with [marks] drawn by finger
 * ([onDraw]) in magenta. Back and Cancel ([onCancel]) keep the marks from before it opened; Done ([onDone]) keeps the
 * new ones.
 */
@Composable
fun MarkupView(
    picture: ImageBitmap,
    marks: Marks,
    onDraw: (Stroke) -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onCancel)
        val colors = LocalGebitesColors.current
        Column(
            modifier
                .fillMaxSize()
                .background(colors.surface)
                .safeDrawingPadding(),
        ) {
            Text(
                stringResource(R.string.feedback_mark_title),
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp).semantics { heading() },
                style = boardText(20.sp, FontWeight.W900),
                color = colors.ink,
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(colors.ground),
                contentAlignment = Alignment.Center,
            ) {
                Drawing(picture, marks.strokes, onDraw)
            }
            // On two lines with large fonts
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextAction(stringResource(R.string.feedback_mark_undo), onUndo, enabled = marks.canUndo)
                    TextAction(stringResource(R.string.feedback_mark_clear), onClear, enabled = marks.canClear)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextAction(stringResource(R.string.cancel), onCancel)
                    SmallButton(stringResource(R.string.feedback_mark_done), onDone, look = ButtonLook.MAIN)
                }
            }
        }
    }
}

/** The picture fitted to the room, with [strokes] and the stroke the finger draws on it. */
@Composable
private fun Drawing(
    image: ImageBitmap,
    strokes: List<Stroke>,
    onStroke: (Stroke) -> Unit,
    modifier: Modifier = Modifier,
) {
    var room by remember { mutableStateOf(IntSize.Zero) }
    val fit = Fit.of(image.width, image.height, room.width.toFloat(), room.height.toFloat())
    var drawing by remember { mutableStateOf(emptyList<MarkPoint>()) }
    val stroke by rememberUpdatedState(onStroke)
    Canvas(
        modifier
            .fillMaxSize()
            .onSizeChanged { room = it }
            .pointerInput(fit) {
                fit ?: return@pointerInput
                val width = markWidth(fit.width, fit.height)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var points = listOf(fit.toImage(down.position.x, down.position.y))
                    drawing = points
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        points = extend(points, fit.toImage(change.position.x, change.position.y), width)
                        drawing = points
                    }
                    stroke(Stroke(points))
                    drawing = emptyList()
                }
            },
    ) {
        fit ?: return@Canvas
        drawImage(
            image,
            dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
            dstSize = IntSize((fit.width * fit.scale).roundToInt(), (fit.height * fit.scale).roundToInt()),
        )
        strokes.forEach { mark(it.points, fit) }
        mark(drawing, fit)
    }
}

/** [picture] with [strokes] on it, scaled to the space it gets, for the sheet's thumbnail. */
@Composable
fun MarkedPicture(
    picture: ImageBitmap,
    strokes: List<Stroke>,
    description: String,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier
            .aspectRatio(picture.width.toFloat() / picture.height.coerceAtLeast(1))
            .semantics { contentDescription = description },
    ) {
        val fit = Fit.of(picture.width, picture.height, size.width, size.height) ?: return@Canvas
        drawImage(
            picture,
            dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
            dstSize = IntSize((fit.width * fit.scale).roundToInt(), (fit.height * fit.scale).roundToInt()),
        )
        strokes.forEach { mark(it.points, fit) }
    }
}

/** One stroke in the view, as [markPng] draws it on the picture. */
private fun DrawScope.mark(
    points: List<MarkPoint>,
    fit: Fit,
) {
    val first = points.firstOrNull() ?: return
    val path = Path()
    val (x, y) = fit.toView(first)
    path.moveTo(x, y)
    // A single point shows as a dot: a line of no length with round ends
    if (points.size == 1) path.lineTo(x, y)
    points.drop(1).forEach { p ->
        val (px, py) = fit.toView(p)
        path.lineTo(px, py)
    }
    drawPath(path, Ink, style = Pen(width = fit.viewWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
