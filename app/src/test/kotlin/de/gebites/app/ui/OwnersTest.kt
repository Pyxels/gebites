package de.gebites.app.ui

import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import kotlin.test.Test
import kotlin.test.assertEquals

class OwnersTest {
    private val ann = PlayerDto("a", "Ann", 1)
    private val me = PlayerDto("m", "Me", 2)

    @Test
    fun knownMeAndUnknown() {
        val owners = Owners(listOf(ann, me), me)
        assertEquals(OwnerUi("a", "Ann", 1, false), owners.resolve("a"))
        assertEquals(OwnerUi("m", null, 2, true), owners.resolve("m"))
        assertEquals(OwnerUi("x", "?", PlayerPalette.colors.lastIndex, false), owners.resolve("x"))
        assertEquals(setOf("a", "m"), owners.ids)
        assertEquals("m", owners.meId)
    }

    @Test
    fun meResolvesBeforeThePlayerListHasMe() {
        val owners = Owners(listOf(ann), me)
        assertEquals(OwnerUi("m", null, 2, true), owners.resolve("m"))
        assertEquals(setOf("a", "m"), owners.ids)
    }
}
