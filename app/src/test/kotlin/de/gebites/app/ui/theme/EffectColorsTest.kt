package de.gebites.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import de.gebites.core.contrastRatio
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

/** The colours of the effect chips (Look, "Effects"): readable, and apart from the players' and Delete's. */
class EffectColorsTest {
    private val colors = GebitesColors()

    private fun Color.argb(): Long = toArgb().toLong() and 0xFFFFFFFFL

    private fun ratio(
        a: Color,
        b: Color,
    ) = contrastRatio(a.argb(), b.argb())

    @Test
    fun chipTextPassesWcagAaOnItsTintAndOnWhite() {
        Effect.entries.forEach { effect ->
            val text = colors.textOf(effect)
            val onTint = ratio(text, colors.tintOf(effect))
            assertTrue(onTint >= 4.5, "$effect on its tint: $onTint")
            // The leaderboard colours the numbers on the white card
            val onWhite = ratio(text, colors.surface)
            assertTrue(onWhite >= 4.5, "$effect on white: $onWhite")
        }
    }

    /** Hue in degrees and lightness (0 to 1), as HSL has them. */
    private fun hueAndLightness(c: Color): Pair<Float, Float> {
        val max = maxOf(c.red, c.green, c.blue)
        val min = minOf(c.red, c.green, c.blue)
        val d = max - min
        val hue =
            when {
                d == 0f -> 0f
                max == c.red -> 60 * (((c.green - c.blue) / d) % 6)
                max == c.green -> 60 * ((c.blue - c.red) / d + 2)
                else -> 60 * ((c.red - c.green) / d + 4)
            }
        return (hue + 360) % 360 to (max + min) / 2
    }

    @Test
    fun chipColoursStayApartFromThePlayersAndFromDelete() {
        val others = colors.players.map { it.base } + colors.danger
        Effect.entries.forEach { effect ->
            val (hue, lightness) = hueAndLightness(colors.textOf(effect))
            others.forEach { other ->
                val (h, l) = hueAndLightness(other)
                val hueApart = min(abs(hue - h), 360 - abs(hue - h))
                assertTrue(hueApart >= 20 || abs(lightness - l) >= 0.15f, "$effect too close to $other")
            }
        }
    }
}
