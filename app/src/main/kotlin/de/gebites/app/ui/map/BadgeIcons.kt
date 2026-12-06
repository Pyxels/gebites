package de.gebites.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.withClip
import de.gebites.app.R
import de.gebites.app.ui.GROUP_COUNT_FROM
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.groupSegments
import java.util.Locale

private const val WHITE = 0xFFFFFFFF.toInt()

/** rgba(27, 36, 64, 0.15): the flat badge shadow of the Board look. */
private const val SHADOW = 0x261B2440

/** The ink of the "+" between the segments of a co-owner badge, and of a count segment. */
private const val INK = 0xFF1B2440.toInt()

/**
 * Badge bitmaps for the map's icon-only symbol layer (the style needs no glyphs): a "You" pill for the own land, a
 * circle with the initial for others; player colour, white border, flat shadow 3 dp straight down. Co-owned land gets
 * a segmented pill, one segment per member in its colour, with a "+" on the white seams ("You+T"). The bitmap
 * carries the display density, so MapLibre draws it at its dp size.
 */
object BadgeIcons {
    /** The badge of [group]: the solo badge for one member, else the segmented pill. */
    fun render(
        ctx: Context,
        group: OwnerGroupUi,
    ): Bitmap = if (group.isSolo) render(ctx, group.members.single()) else renderGroup(ctx, group)

    private fun renderGroup(
        ctx: Context,
        group: OwnerGroupUi,
    ): Bitmap {
        val metrics = ctx.resources.displayMetrics

        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, metrics)

        fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, metrics)

        val texts = groupSegments(group.members, ctx.getString(R.string.you))
        // From GROUP_COUNT_FROM members the second segment is a count on white
        val segmentColors =
            if (group.members.size >= GROUP_COUNT_FROM) {
                listOf(
                    group.members
                        .first()
                        .color.base
                        .toInt() to
                        group.members
                            .first()
                            .color.badgeText
                            .toInt(),
                    WHITE to INK,
                )
            } else {
                group.members.map { it.color.base.toInt() to it.color.badgeText.toInt() }
            }
        val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = ResourcesCompat.getFont(ctx, R.font.nunito_black)
                textSize = sp(14f)
                textAlign = Paint.Align.CENTER
            }
        val plusPaint =
            Paint(textPaint).apply {
                textSize = sp(11f)
                color = INK
            }
        val height = dp(34f)
        val border = dp(3f)
        val seam = dp(10f)
        val pad = dp(9f)
        val inner = height - 2 * border
        val widths = texts.map { maxOf(textPaint.measureText(it) + 2 * pad, inner) }
        val width = 2 * border + widths.sum() + seam * (texts.size - 1)
        val shadow = dp(3f)
        val radius = height / 2

        val bitmap =
            Bitmap.createBitmap(
                metrics,
                kotlin.math.ceil(width).toInt(),
                kotlin.math.ceil(height + shadow).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.color = SHADOW
        canvas.drawRoundRect(RectF(0f, shadow, width, height + shadow), radius, radius, fill)
        fill.color = WHITE
        canvas.drawRoundRect(RectF(0f, 0f, width, height), radius, radius, fill)
        // The segments, clipped to the inner pill so the ends stay round
        val clip =
            android.graphics.Path().apply {
                addRoundRect(
                    RectF(border, border, width - border, height - border),
                    radius - border,
                    radius - border,
                    android.graphics.Path.Direction.CW,
                )
            }
        canvas.withClip(clip) {
            val metricsText = textPaint.fontMetrics
            val baseline = height / 2 - (metricsText.ascent + metricsText.descent) / 2
            val plusMetrics = plusPaint.fontMetrics
            val plusBaseline = height / 2 - (plusMetrics.ascent + plusMetrics.descent) / 2
            var x = border
            for ((k, text) in texts.withIndex()) {
                val (base, ink) = segmentColors[k]
                fill.color = base
                canvas.drawRect(x, border, x + widths[k], height - border, fill)
                textPaint.color = ink
                canvas.drawText(text, x + widths[k] / 2, baseline, textPaint)
                x += widths[k]
                if (k < texts.lastIndex) {
                    canvas.drawText("+", x + seam / 2, plusBaseline, plusPaint)
                    x += seam
                }
            }
        }
        return bitmap
    }

    fun render(
        ctx: Context,
        owner: OwnerUi,
    ): Bitmap {
        val metrics = ctx.resources.displayMetrics

        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, metrics)

        fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, metrics)

        val color = owner.color
        val text =
            if (owner.isMe) {
                ctx.getString(R.string.you)
            } else {
                owner.name
                    ?.firstOrNull()
                    ?.toString()
                    ?.uppercase(Locale.getDefault())
                    .orEmpty()
            }
        val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface =
                    ResourcesCompat.getFont(ctx, if (owner.isMe) R.font.nunito_extrabold else R.font.nunito_black)
                textSize = sp(if (owner.isMe) 14f else 15f)
                this.color = color.badgeText.toInt()
                textAlign = Paint.Align.CENTER
            }
        val height = dp(if (owner.isMe) 34f else 38f)
        val width = if (owner.isMe) textPaint.measureText(text) + 2 * dp(14f) else height
        val shadow = dp(3f)
        val border = dp(3f)
        val radius = height / 2

        val bitmap =
            Bitmap.createBitmap(
                metrics,
                kotlin.math.ceil(width).toInt(),
                kotlin.math.ceil(height + shadow).toInt(),
                Bitmap.Config.ARGB_8888,
            )
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val shape = RectF(0f, 0f, width, height)
        fill.color = SHADOW
        canvas.drawRoundRect(RectF(0f, shadow, width, height + shadow), radius, radius, fill)
        fill.color = WHITE
        canvas.drawRoundRect(shape, radius, radius, fill)
        fill.color = color.base.toInt()
        shape.inset(border, border)
        canvas.drawRoundRect(shape, radius - border, radius - border, fill)
        val metricsText = textPaint.fontMetrics
        val baseline = height / 2 - (metricsText.ascent + metricsText.descent) / 2
        canvas.drawText(text, width / 2, baseline, textPaint)
        return bitmap
    }
}
