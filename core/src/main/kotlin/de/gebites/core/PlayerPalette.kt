package de.gebites.core

import kotlin.math.pow

/**
 * One player colour: [base] for badges and strong accents, [pastel] for the land fill, [badgeText] for text on
 * [base]. Colours are ARGB as Long, so they map straight to Compose and Android colours.
 */
data class PlayerColor(
    val index: Int,
    val name: String,
    val base: Long,
    val pastel: Long,
    val badgeText: Long,
)

/**
 * The player colours. They differ in lightness as well as hue, so they stay apart for colour blind players.
 * Badge text on base passes 4.5:1 (enforced by a test). Players store the index, so new colours go at the end.
 */
object PlayerPalette {
    private const val WHITE = 0xFFFFFFFFL

    /** The colour (slate) of a player nobody knows (yet). */
    const val UNKNOWN_INDEX = 7

    val colors: List<PlayerColor> =
        listOf(
            PlayerColor(0, "blue", 0xFF1E40AFL, 0xFFA9C0FFL, WHITE),
            PlayerColor(1, "amber", 0xFFF59E0BL, 0xFFFFD48AL, 0xFF3B2A00L),
            PlayerColor(2, "teal", 0xFF0F766EL, 0xFF9FDCD0L, WHITE),
            PlayerColor(3, "rose", 0xFFBE185DL, 0xFFF9A8D4L, WHITE),
            PlayerColor(4, "lime", 0xFF84CC16L, 0xFFD9F99DL, 0xFF1A2E05L),
            PlayerColor(5, "violet", 0xFF6D28D9L, 0xFFB794F6L, WHITE),
            PlayerColor(6, "cyan", 0xFF22D3EEL, 0xFFA5F3FCL, 0xFF083344L),
            PlayerColor(7, "slate", 0xFF334155L, 0xFFCBD5E1L, WHITE),
            PlayerColor(8, "brown", 0xFF441A00L, 0xFFD6B08CL, WHITE),
            PlayerColor(9, "orchid", 0xFFE879F9L, 0xFFF5C2FFL, 0xFF3B0764L),
        )

    operator fun get(index: Int): PlayerColor = colors[index]

    val size: Int get() = colors.size
}

/** WCAG relative luminance of an ARGB colour (alpha ignored). */
fun relativeLuminance(argb: Long): Double {
    fun channel(shift: Int): Double {
        val c = ((argb shr shift) and 0xFF) / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}

/** WCAG contrast ratio of two ARGB colours, from 1.0 to 21.0. */
fun contrastRatio(
    a: Long,
    b: Long,
): Double {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
}
