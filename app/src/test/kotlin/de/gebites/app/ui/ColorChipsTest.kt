package de.gebites.app.ui

import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import kotlin.test.Test
import kotlin.test.assertEquals

class ColorChipsTest {
    private fun players(vararg colors: Int) = colors.mapIndexed { i, c -> PlayerDto("p$i", "P$i", c) }

    @Test
    fun suggestedCyclesThroughThePalette() {
        assertEquals(0, suggestedColor(emptyList()))
        assertEquals(1, suggestedColor(players(0)))
        assertEquals(2, suggestedColor(players(0, 1, 3)))
        val full =
            players(
                *PlayerPalette.colors.indices
                    .toList()
                    .toIntArray(),
            )
        assertEquals(0, suggestedColor(full))
        assertEquals(1, suggestedColor(full + players(0)))
        // Out-of-palette indices count for nothing
        assertEquals(0, suggestedColor(players(-1, 99)))
    }

    @Test
    fun usedByGroupsNamesWithoutMe() {
        val ps = listOf(PlayerDto("a", "Ann", 1), PlayerDto("b", "Bob", 1), PlayerDto("m", "Me", 2))
        assertEquals(mapOf(1 to listOf("Ann", "Bob"), 2 to listOf("Me")), usedBy(ps))
        assertEquals(mapOf(1 to listOf("Ann", "Bob")), usedBy(ps, exceptId = "m"))
    }
}
