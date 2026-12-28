package de.gebites.app.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import androidx.core.graphics.toColorInt
import de.gebites.app.ui.OwnerGroupUi
import kotlin.math.ceil

/** The width of one owner's stripe, measured along the x axis. */
private const val BAND_DP = 8f

/**
 * Fill patterns for co-owned land: 45 degree stripes in the members' pastel colours, one band each, in a seamless
 * square tile (its side is the stripe period, so the pattern repeats without seams). The bitmap carries the display
 * density, so the stripes keep their dp width on screen at every zoom. Land earning less
 * ([de.gebites.core.score.Aging]) gets lighter stripes.
 */
object StripePatterns {
    fun render(
        ctx: Context,
        group: OwnerGroupUi,
        agingPercent: Int = 100,
    ): Bitmap {
        val metrics = ctx.resources.displayMetrics
        val band = ceil(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, BAND_DP, metrics)).toInt()
        val colors = group.members.map { agedPastel(it.color, agingPercent).toColorInt() }
        val side = band * colors.size
        val bitmap = Bitmap.createBitmap(metrics, side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val s = side.toFloat()
        // The strip between the lines x + y = c and x + y = c + band, for c over [0, 2 * side)
        var k = 0
        var c = 0
        while (c < 2 * side) {
            paint.color = colors[k % colors.size]
            val path =
                Path().apply {
                    moveTo(c.toFloat(), 0f)
                    lineTo((c + band).toFloat(), 0f)
                    lineTo(c + band - s, s)
                    lineTo(c - s, s)
                    close()
                }
            canvas.drawPath(path, paint)
            c += band
            k++
        }
        return bitmap
    }
}
