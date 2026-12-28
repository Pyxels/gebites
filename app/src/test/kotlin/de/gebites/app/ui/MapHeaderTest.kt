package de.gebites.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapHeaderTest {
    private fun row(
        id: String,
        tenths: Long,
        areaM2: Double = 0.0,
    ) = StandingUi(1, OwnerUi(id, id.takeUnless { it == "me" }, 0, id == "me"), tenths, areaM2)

    @Test
    fun theGapIsToTheNextRank() {
        assertEquals(
            Gap.Behind(210, "Cleo"),
            gapOf(listOf(row("Bob", 23_950), row("Cleo", 10_230), row("me", 10_020)), "me"),
        )
        assertEquals(Gap.Ahead(60, "Bob"), gapOf(listOf(row("me", 640), row("Bob", 580)), "me"))
        assertEquals(Gap.Level("Bob"), gapOf(listOf(row("Bob", 580), row("me", 580)), "me"))
    }

    @Test
    fun theGapCountsFromThePointsShown() {
        // 12.9 shows as 12, 9.4 as 9.4
        val gap = gapOf(listOf(row("Bob", 129), row("me", 94)), "me")
        assertEquals(Gap.Behind(26, "Bob"), gap)
        // 12.9 and 12.1 both show as 12
        assertEquals(Gap.Level("Bob"), gapOf(listOf(row("Bob", 129), row("me", 121)), "me"))
    }

    @Test
    fun withoutARivalOrWithoutPointsItHasWords() {
        assertEquals(Gap.Lead, gapOf(listOf(row("me", 50), row("Bob", 0)), "me"))
        assertEquals(Gap.Lead, gapOf(listOf(row("me", 50)), "me"))
        assertEquals(Gap.None, gapOf(listOf(row("Bob", 50), row("me", 0)), "me"))
        assertEquals(Gap.None, gapOf(listOf(row("Bob", 50)), "me"))
    }

    @Test
    fun wholeGapsNeedNoDecimal() {
        assertEquals("21", formatGap(210))
        assertEquals("4", formatGap(40))
        assertEquals("2.6", formatGap(26))
        assertEquals("1,240", formatGap(12_400))
    }

    @Test
    fun theBestOthersStandBesideMe() {
        val rows = listOf(row("Ann", 90), row("me", 80), row("Bob", 70), row("Cleo", 60))
        assertEquals(listOf("Ann", "Bob"), rivalsOf(rows, "me").map { it.owner.id })
        assertEquals(listOf("Ann", "me"), rivalsOf(rows, "Cleo").map { it.owner.id })
        assertEquals(listOf("Ann"), rivalsOf(rows, "me", 1).map { it.owner.id })
    }

    @Test
    fun aScoreOpensItsPlayersLandWhenThereIsAny() {
        assertTrue(scoreOpensPlayer(row("me", 10, 10_000.0)))
        assertTrue(scoreOpensPlayer(row("Bob", 10, 500.0)))
        // Nothing to frame: the standings instead, also under what shows as "0.00 ha"
        assertFalse(scoreOpensPlayer(row("me", 10)))
        assertFalse(scoreOpensPlayer(row("Bob", 10, 10.0)))
    }
}
