package de.gebites.app.feedback

import kotlin.math.hypot
import kotlin.math.min

/** The colour of marks on a feedback picture: a fixed magenta that nothing else in the app uses. */
const val MARK_INK: Int = 0xFFFF00FF.toInt()

/** A point of a mark, in the picture's own pixels. */
data class MarkPoint(
    val x: Float,
    val y: Float,
)

/** One stroke of the finger: at least one point, in the order drawn. */
data class Stroke(
    val points: List<MarkPoint>,
)

/** The width of a mark as a part of the picture's shorter side. */
private const val MARK_WIDTH_SHARE = 0.012f

/** The stroke width of every mark on a picture of [width] by [height] pixels. */
fun markWidth(
    width: Int,
    height: Int,
): Float = min(width, height) * MARK_WIDTH_SHARE

/**
 * How a picture of [width] by [height] pixels fits a view: as large as it fits whole, centred, at [scale] view pixels
 * per picture pixel with its top left corner at [left], [top].
 */
data class Fit(
    val width: Int,
    val height: Int,
    val scale: Float,
    val left: Float,
    val top: Float,
) {
    /** The picture point under the view point [x], [y], kept on the picture. */
    fun toImage(
        x: Float,
        y: Float,
    ): MarkPoint =
        MarkPoint(
            ((x - left) / scale).coerceIn(0f, width.toFloat()),
            ((y - top) / scale).coerceIn(0f, height.toFloat()),
        )

    /** Where [point] of the picture shows in the view, as x and y. */
    fun toView(point: MarkPoint): Pair<Float, Float> = left + point.x * scale to top + point.y * scale

    /** The width of a mark in the view. */
    val viewWidth: Float
        get() = markWidth(width, height) * scale

    companion object {
        /** The fit in a view of [viewWidth] by [viewHeight]; null when either has no size. */
        fun of(
            width: Int,
            height: Int,
            viewWidth: Float,
            viewHeight: Float,
        ): Fit? {
            if (width <= 0 || height <= 0 || viewWidth <= 0f || viewHeight <= 0f) return null
            val scale = min(viewWidth / width, viewHeight / height)
            return Fit(width, height, scale, (viewWidth - width * scale) / 2f, (viewHeight - height * scale) / 2f)
        }
    }
}

/**
 * [points] with [next] added when it lies at least a quarter of a mark's [width] (in picture pixels) from the last
 * one, so a slow finger does not pile up points.
 */
fun extend(
    points: List<MarkPoint>,
    next: MarkPoint,
    width: Float,
): List<MarkPoint> {
    val last = points.lastOrNull() ?: return listOf(next)
    return if (hypot(next.x - last.x, next.y - last.y) >= width / 4f) points + next else points
}

/** The marks of an open markup view: [strokes] as they show, and every earlier state in [past] for Undo. */
data class Marks(
    val strokes: List<Stroke> = emptyList(),
    val past: List<List<Stroke>> = emptyList(),
) {
    val canUndo: Boolean get() = past.isNotEmpty()

    val canClear: Boolean get() = strokes.isNotEmpty()

    /** [stroke] added; one without points changes nothing. */
    fun draw(stroke: Stroke): Marks =
        if (stroke.points.isEmpty()) {
            this
        } else {
            Marks(
                strokes + stroke,
                past + listOf(strokes),
            )
        }

    /** The state before the last stroke or Clear. */
    fun undo(): Marks = past.lastOrNull()?.let { Marks(it, past.dropLast(1)) } ?: this

    /** Every stroke taken away (Undo brings them back). */
    fun clear(): Marks = if (!canClear) this else Marks(emptyList(), past + listOf(strokes))
}
