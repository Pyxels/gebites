package de.gebites.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerPaletteTest {
    @Test
    fun badgeTextOnBasePassesContrast() {
        for (color in PlayerPalette.colors) {
            val ratio = contrastRatio(color.badgeText, color.base)
            assertTrue(ratio >= 4.5, "${color.name}: badge text on base is ${"%.2f".format(ratio)}:1")
        }
    }

    @Test
    fun colorsAreDistinctAndIndexed() {
        assertEquals(10, PlayerPalette.size)
        assertEquals(PlayerPalette.size, PlayerPalette.colors.distinctBy { it.base }.size)
        assertEquals(PlayerPalette.size, PlayerPalette.colors.distinctBy { it.pastel }.size)
        PlayerPalette.colors.forEachIndexed { i, c -> assertEquals(i, c.index) }
        assertEquals("slate", PlayerPalette[PlayerPalette.UNKNOWN_INDEX].name)
    }

    @Test
    fun contrastRatioMatchesWcag() {
        assertEquals(21.0, contrastRatio(0xFF000000L, 0xFFFFFFFFL), 1e-9)
        assertEquals(1.0, contrastRatio(0xFF1E40AFL, 0xFF1E40AFL), 1e-9)
    }
}
