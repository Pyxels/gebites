package de.gebites.app.ui

import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test
    fun theIdentityColourWinsOverAStaleList() {
        val owners = Owners(listOf(ann, me.copy(colorIndex = 5)), me)
        assertEquals(OwnerUi("m", null, 2, true), owners.resolve("m"))
    }

    @Test
    fun sharedColoursStayDistinctOwners() {
        val bob = PlayerDto("b", "Bob", 1)
        val owners = Owners(listOf(ann, bob), me)
        val a = owners.resolve("a")
        val b = owners.resolve("b")
        assertEquals(a.color, b.color)
        assertEquals(listOf("a" to "Ann", "b" to "Bob"), listOf(a.id to a.name, b.id to b.name))
        assertTrue(a != b)
    }
}
