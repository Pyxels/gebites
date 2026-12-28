package de.gebites.app.ui

import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import java.util.Locale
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
        assertEquals(OwnerUi("x", "?", PlayerPalette.UNKNOWN_INDEX, false), owners.resolve("x"))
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

    @Test
    fun groupsPutMeFirstThenByName() {
        val bob = PlayerDto("t", "bob", 3)
        val owners = Owners(listOf(ann, bob, me), me)
        val group =
            owners.resolveGroup(
                de.gebites.core.territory.OwnerSet
                    .of("t", "a", "m"),
            )
        assertEquals("a+m+t", group.key)
        assertEquals(listOf("m", "a", "t"), group.members.map { it.id })
        assertEquals(false, group.isSolo)
        assertTrue(
            owners
                .resolveGroup(
                    de.gebites.core.territory.OwnerSet
                        .solo("a"),
                ).isSolo,
        )
    }

    @Test
    fun landLabels() {
        val m = OwnerUi("m", null, 0, true)
        val t = OwnerUi("t", "bob", 1, false)
        val a = OwnerUi("a", "Ann", 2, false)
        val x = OwnerUi("x", "Cat", 3, false)
        assertEquals("You + B", landLabel(listOf(m, t), "You"))
        assertEquals("A + B", landLabel(listOf(a, t), "You"))
        assertEquals("You + A + B", landLabel(listOf(m, a, t), "You"))
        assertEquals("You + 3", landLabel(listOf(m, a, t, x), "You"))
        assertEquals("You", landLabel(listOf(m), "You"))
        assertEquals("Fourteen chars", landLabel(listOf(OwnerUi("f", "Fourteen chars", 5, false)), "You"))
        assertEquals("One more than…", landLabel(listOf(OwnerUi("o", "One more than it", 6, false)), "You"))
        assertEquals(listOf("A", "3"), groupSegments(listOf(a, t, x, OwnerUi("y", "Yan", 4, false)), "You"))
    }

    @Test
    fun initialsKeepWholeCharacters() {
        assertEquals("A", initialOf("ann"))
        assertEquals("", initialOf("  "))
        assertEquals("\u00C4", initialOf("\u00E4rger"))
        // An emoji of two UTF-16 units and a letter with a combining accent stay whole
        assertEquals("\uD83C\uDFC3", initialOf("\uD83C\uDFC3 runner"))
        assertEquals("E\u0301", initialOf("e\u0301lise"))
        // So do a flag (two regional indicators, four units), an emoji with a skin tone, and emoji joined by a
        // zero-width joiner, also right at the start of the name
        assertEquals("\uD83C\uDDE9\uD83C\uDDEA", initialOf("\uD83C\uDDE9\uD83C\uDDEA Dora"))
        assertEquals("\uD83D\uDC4B\uD83C\uDFFD", initialOf("\uD83D\uDC4B\uD83C\uDFFDhi"))
        assertEquals("\uD83D\uDC69\u200D\uD83D\uDE80", initialOf("\uD83D\uDC69\u200D\uD83D\uDE80ada"))
    }

    @Test
    fun initialsDoNotDependOnThePhonesLanguage() {
        // Turkish upper-cases "i" to a dotted capital; an initial is the same on every phone
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("I", initialOf("ines"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun chipInitialsFitAChip() {
        assertEquals("", chipInitials(emptyList()))
        assertEquals("A", chipInitials(listOf("Ann")))
        assertEquals("AB", chipInitials(listOf("Ann", "bob")))
        assertEquals("A+2", chipInitials(listOf("Ann", "Bob", "Cleo")))
    }
}
