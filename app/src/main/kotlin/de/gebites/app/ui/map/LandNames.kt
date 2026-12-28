package de.gebites.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import androidx.core.content.res.ResourcesCompat
import de.gebites.app.R
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.landLabel
import kotlin.math.ceil

private const val INK = 0xFF1B2440.toInt()

/** White at 75 %: the thin edge around a name. */
private const val EDGE = 0xBFFFFFFF.toInt()

/**
 * The owners' names on their land, as bitmaps for the map's icon-only symbol layer (the style needs no glyphs): heavy
 * ink with a thin white edge, so a name reads past the land's rim too. The bitmap carries the display density, so
 * MapLibre draws it at its dp size.
 */
object LandNames {
    fun render(
        ctx: Context,
        group: OwnerGroupUi,
    ): Bitmap {
        val metrics = ctx.resources.displayMetrics

        fun px(
            unit: Int,
            v: Float,
        ) = TypedValue.applyDimension(unit, v, metrics)

        val text = landLabel(group.members, ctx.getString(R.string.you))
        val edge = px(TypedValue.COMPLEX_UNIT_DIP, 3f)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = ResourcesCompat.getFont(ctx, R.font.nunito_extrabold)
                textSize = px(TypedValue.COMPLEX_UNIT_SP, if (group.isSolo) 16f else 14f)
                textAlign = Paint.Align.CENTER
                strokeWidth = edge
                strokeJoin = Paint.Join.ROUND
            }
        val glyphs = paint.fontMetrics
        val width = paint.measureText(text) + 2 * edge + px(TypedValue.COMPLEX_UNIT_DIP, 2f)
        val height = maxOf(px(TypedValue.COMPLEX_UNIT_DIP, 26f), glyphs.descent - glyphs.ascent + edge)
        val bitmap =
            Bitmap.createBitmap(metrics, ceil(width).toInt(), ceil(height).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val baseline = height / 2 - (glyphs.ascent + glyphs.descent) / 2
        paint.style = Paint.Style.STROKE
        paint.color = EDGE
        canvas.drawText(text, width / 2, baseline, paint)
        paint.style = Paint.Style.FILL
        paint.color = INK
        canvas.drawText(text, width / 2, baseline, paint)
        return bitmap
    }
}
