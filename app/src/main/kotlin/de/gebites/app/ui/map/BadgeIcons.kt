package de.gebites.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import androidx.core.content.res.ResourcesCompat
import de.gebites.app.R
import de.gebites.app.ui.OwnerUi
import java.util.Locale

private const val WHITE = 0xFFFFFFFF.toInt()

/** rgba(27, 36, 64, 0.15): the flat badge shadow of the Board look. */
private const val SHADOW = 0x261B2440

/**
 * Badge bitmaps for the map's icon-only symbol layer (the style needs no glyphs): a "You" pill for the own land, a
 * circle with the initial for others; player colour, white border, flat shadow 3 dp straight down. The bitmap
 * carries the display density, so MapLibre draws it at its dp size.
 */
object BadgeIcons {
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
