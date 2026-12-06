package de.gebites.app.ui

import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import kotlin.test.Test
import kotlin.test.assertEquals

class ColorChipsTest {
    @Test
    fun suggestedCyclesThroughThePalette() {
        val n = PlayerPalette.colors.size
        assertEquals(0, suggestedColor(emptyList()))
        assertEquals(1, suggestedColor(listOf(1)))
        assertEquals(2, suggestedColor(listOf(1, 1, 0, 1) + List(n - 4) { 1 }))
        assertEquals(0, suggestedColor(List(n) { 1 }))
        assertEquals(1, suggestedColor(listOf(2) + List(n - 1) { 1 }))
        // Counts past the palette are ignored, missing ones count 0
        assertEquals(n - 1, suggestedColor(List(n - 1) { 3 } + listOf(0, 0, 0)))
    }

    @Test
    fun usedByGroupsNamesWithoutMe() {
        val ps = listOf(PlayerDto("a", "Ann", 1), PlayerDto("b", "Bob", 1), PlayerDto("m", "Me", 2))
        assertEquals(mapOf(1 to listOf("Ann", "Bob"), 2 to listOf("Me")), usedBy(ps))
        assertEquals(mapOf(1 to listOf("Ann", "Bob")), usedBy(ps, exceptId = "m"))
    }
}
