package de.gebites.app.ui

import de.gebites.core.score.AgingState
import de.gebites.core.score.PointsBreakdown
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.score.shownTenths
import org.w3c.dom.Element
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The app's [ScoreStrings] read from `strings.xml`, as Android would give them (English plural rules). */
fun testScoreStrings(): ScoreStrings {
    val doc =
        DocumentBuilderFactory
            .newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/res/values/strings.xml"))
    val strings = doc.getElementsByTagName("string")
    val byName =
        (0 until strings.length).associate {
            val e = strings.item(it) as Element
            e.getAttribute("name") to e.textContent
        }
    val plurals = doc.getElementsByTagName("plurals")
    val runners =
        (0 until plurals.length)
            .map { plurals.item(it) as Element }
            .first { it.getAttribute("name") == "group_bonus_runners" }
            .getElementsByTagName("item")
            .let { items ->
                (0 until items.length).associate {
                    (items.item(it) as Element).let { e ->
                        e.getAttribute("quantity") to
                            e.textContent
                    }
                }
            }
    return ScoreStrings(
        agingSince = byName.getValue("aging_since"),
        agingNext = byName.getValue("aging_next"),
        groupBonus = { n -> runners.getValue(if (n == 1) "one" else "other") },
        stealBonus = byName.getValue("steal_bonus"),
        stealBonusFrom = byName.getValue("steal_bonus_from"),
        land = byName.getValue("breakdown_land"),
        landAged = byName.getValue("breakdown_land_aged"),
        group = byName.getValue("breakdown_group"),
        steal = byName.getValue("breakdown_steal"),
        landmarks = byName.getValue("breakdown_landmarks"),
        you = byName.getValue("you"),
        namesPair = byName.getValue("names_pair"),
    )
}

/** The texts of aging and the bonuses (rules 30 to 32). */
class ScoreTextsTest {
    private val s = testScoreStrings()
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun at(local: String) =
        LocalDateTime
            .parse(local)
            .atZone(berlin)
            .toInstant()
            .toEpochMilli()

    @Test
    fun agingSaysTheStepAndTheNext() {
        val now = at("2027-01-20T12:00")
        val aged = AgingState(75, at("2027-01-06T09:30"), 50, at("2027-02-05T09:30"))
        assertEquals("Aging: 75 % since Jan 6 · 50 % from Feb 5", agingText(s, aged, now, berlin))
        // At the floor there is no next step
        val floor = AgingState(10, at("2027-03-07T09:30"), null, null)
        assertEquals("Aging: 10 % since Mar 7", agingText(s, floor, now, berlin))
        // In history a next step before the time shown is not told
        val shown = at("2027-02-10T12:00")
        assertEquals("Aging: 75 % since Jan 6", agingText(s, aged, now, berlin, shownMs = shown))
        val before = at("2027-02-01T12:00")
        assertEquals("Aging: 75 % since Jan 6 · 50 % from Feb 5", agingText(s, aged, now, berlin, shownMs = before))
    }

    @Test
    fun groupBonusOnlyForSharedLand() {
        assertEquals("Group bonus +10 % · 3 runners", groupBonusText(s, 10, 3))
        assertNull(groupBonusText(s, 0, 1))
        assertNull(groupBonusText(s, 0, 3), "before the rules apply")
    }

    @Test
    fun stealBonusNamesWhomItWasTakenFrom() {
        val ann = OwnerUi("p2", "Ann", 1, false)
        val me = OwnerUi("p1", null, 0, true)
        assertEquals("Steal bonus +12 from Ann", stealBonusText(s, 12.3, listOf(ann)))
        assertEquals("Steal bonus +0.4 from Ann and You", stealBonusText(s, 0.45, listOf(ann, me)))
        assertEquals("Steal bonus +3.5", stealBonusText(s, 3.5))
        // Below a tenth it shows as nothing
        assertNull(stealBonusText(s, 0.04, listOf(ann)))
    }

    @Test
    fun breakdownLinesAddUpInTheRowsUnit() {
        val lines =
            breakdownLines(
                s,
                ShownBreakdown(land = 1_200, agingCost = 340, groupBonus = 120, stealBonus = 30, landmarks = 1_800),
                3_150,
            )
        assertEquals(listOf("Land 120 · aging −34", "Group bonus 12", "Steal bonus 3", "Landmarks 180"), lines)
        // Below 10 points with a decimal; nothing aged and no bonuses: land alone
        assertEquals(listOf("Land 4.2"), breakdownLines(s, ShownBreakdown(42, 0, 0, 0, 0), 42))
        // Thousands get separators
        assertEquals(listOf("Land 1,284"), breakdownLines(s, ShownBreakdown(12_840, 0, 0, 0, 0), 12_840))
    }

    @Test
    fun aStandingsBreakdownAddsUpToTheRow() {
        val b = PointsBreakdown(land = 120.4, agingCost = 34.6, groupBonus = 12.3, stealBonus = 3.2, landmarks = 40.0)
        val row = shownTenths(b.total)
        val shown = b.shown(row)
        assertEquals(row, shown.land + shown.groupBonus + shown.stealBonus + shown.landmarks)
        assertEquals(
            listOf("Land 120 · aging −34", "Group bonus 12", "Steal bonus 3", "Landmarks 40"),
            breakdownLines(s, shown, row),
        )
    }
}
