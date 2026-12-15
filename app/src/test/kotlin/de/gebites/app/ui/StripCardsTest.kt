package de.gebites.app.ui

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StripCardsTest {
    private fun row(
        rank: Int,
        id: String,
        me: Boolean = false,
    ) = StandingUi(rank, OwnerUi(id, if (me) null else id, rank, me), pointsTenths = 10L * (10 - rank), areaM2 = 0.0)

    private val leader = row(1, "a")
    private val second = row(2, "b")
    private val third = row(3, "c")
    private val me = row(2, "me", me = true)
    private val meLow = row(7, "me", me = true)

    @Test
    fun allCardsWhenTheyFit() {
        val strip = listOf(leader, me, third)
        assertEquals(strip, stripCards(strip, 3))
    }

    @Test
    fun fewerSlotsKeepMeAndTheBestBeforeMe() {
        assertEquals(listOf(leader, me), stripCards(listOf(leader, me, third), 2))
        assertEquals(listOf(leader, meLow), stripCards(listOf(leader, second, meLow), 2))
        assertEquals(listOf(me), stripCards(listOf(leader, me, third), 1))
    }

    @Test
    fun withoutMeTheBestFirst() {
        assertEquals(listOf(leader, second), stripCards(listOf(leader, second, third), 2))
    }

    @Test
    fun meFirstKeepsTheNextBest() {
        val meFirst = row(1, "me", me = true)
        val two = row(2, "b")
        val three = row(3, "c")
        assertEquals(listOf(meFirst, two), stripCards(listOf(meFirst, two, three), 2))
    }

    @Test
    fun oneSlotWithoutMeIsTheLeader() {
        assertEquals(listOf(leader), stripCards(listOf(leader, second, third), 1))
    }

    @Test
    fun slotsFillTheWidthWithTheirGaps() {
        // Three cards of 100 dp need 300 dp and two 8 dp gaps
        assertEquals(3, stripSlots(316.dp, 100.dp))
        assertEquals(2, stripSlots(315.dp, 100.dp))
        assertEquals(2, stripSlots(208.dp, 100.dp))
        assertEquals(1, stripSlots(207.dp, 100.dp))
        // Not even one fits: one card shows as much as it can
        assertEquals(1, stripSlots(50.dp, 100.dp))
    }

    @Test
    fun aCardOpensItsPlayersLandWhenThereIsAny() {
        // Mine is "show my land", another's their view
        assertTrue(stripOpensPlayer(me.copy(areaM2 = 10_000.0)))
        assertTrue(stripOpensPlayer(leader.copy(areaM2 = 500.0)))
        // Nothing to frame: the standings instead, also under what shows as "0.00 ha"
        assertFalse(stripOpensPlayer(me))
        assertFalse(stripOpensPlayer(leader.copy(areaM2 = 10.0)))
    }
}
