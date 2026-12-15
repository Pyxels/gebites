package de.gebites.app.ui

import de.gebites.app.ui.theme.Effect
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
            .first { it.getAttribute("name") == "effect_runners" }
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
        aged = byName.getValue("effect_aged"),
        agedNext = byName.getValue("effect_aged_next"),
        group = byName.getValue("effect_group"),
        runners = { n -> runners.getValue(if (n == 1) "one" else "other") },
        steal = byName.getValue("effect_steal"),
        land = byName.getValue("breakdown_land"),
        landAged = byName.getValue("breakdown_land_aged"),
        agedPart = byName.getValue("breakdown_aged"),
        bonusPart = byName.getValue("breakdown_bonus"),
        groupLine = byName.getValue("breakdown_group"),
        stealLine = byName.getValue("breakdown_steal"),
        landmarks = byName.getValue("breakdown_landmarks"),
    )
}

/** A line's text, with what aging took in [brackets] and bonuses in {braces}, so a test sees the colours too. */
fun List<TextPart>.marked(): String =
    joinToString("") {
        when (it.effect) {
            null -> it.text
            Effect.AGING -> "[${it.text}]"
            Effect.BONUS -> "{${it.text}}"
        }
    }

/** A breakdown line as "label | value", marked as [marked] does. */
fun BreakdownLine.marked(): String = "${label.marked()} | ${listOf(value).marked()}"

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
    fun agingSaysWhatItTakesAndTheNextStep() {
        val now = at("2027-01-20T12:00")
        val aged = AgingState(75, at("2027-01-06T09:30"), 50, at("2027-02-05T09:30"))
        assertEquals(EffectUi(Effect.AGING, "−25 % aged", "−50 % from Feb 5"), agingEffect(s, aged, now, berlin))
        // At the floor there is no next step
        val floor = AgingState(10, at("2027-03-07T09:30"), null, null)
        assertEquals(EffectUi(Effect.AGING, "−90 % aged"), agingEffect(s, floor, now, berlin))
        // In history a next step before the time shown is not told
        val shown = at("2027-02-10T12:00")
        assertEquals(EffectUi(Effect.AGING, "−25 % aged"), agingEffect(s, aged, now, berlin, shownMs = shown))
        val before = at("2027-02-01T12:00")
        assertEquals("−50 % from Feb 5", agingEffect(s, aged, now, berlin, shownMs = before)?.detail)
        // Fresh land earns in full: no chip, only when aging begins
        val fresh = AgingState(100, at("2027-01-18T09:30"), 75, at("2027-02-17T09:30"))
        assertEquals(EffectUi(Effect.AGING, null, "−25 % from Feb 17"), agingEffect(s, fresh, now, berlin))
        // In history past that: nothing to say
        assertNull(agingEffect(s, fresh, now, berlin, shownMs = at("2027-02-20T12:00")))
    }

    @Test
    fun groupBonusOnlyForSharedLand() {
        assertEquals(EffectUi(Effect.BONUS, "+10 % group", "3 runners"), groupEffect(s, 10, 3))
        assertEquals("1 runner", groupEffect(s, 5, 1)?.detail)
        assertNull(groupEffect(s, 0, 1))
    }

    @Test
    fun stealBonusInThePointsShown() {
        assertEquals(EffectUi(Effect.BONUS, "+12 steal"), stealEffect(s, 12.3))
        assertEquals("+0.4 steal", stealEffect(s, 0.45)?.label)
        assertEquals("+3.5 steal", stealEffect(s, 3.5)?.label)
        // Below a tenth it shows as nothing
        assertNull(stealEffect(s, 0.04))
    }

    @Test
    fun patternsAreCutAtTheirArguments() {
        val a = TextPart("A", Effect.AGING)
        val b = TextPart("B", Effect.BONUS)
        assertEquals(
            listOf(TextPart("x "), b, TextPart(" 5 % "), a),
            partsOf("x %2\$s 5 %% %1\$s", a, b),
        )
        assertEquals(listOf(a), partsOf("%1\$s", a))
    }

    @Test
    fun breakdownLinesAddUpInTheRowsUnit() {
        val lines =
            breakdownLines(
                s,
                ShownBreakdown(land = 1_200, agingCost = 340, groupBonus = 120, stealBonus = 30, landmarks = 1_800),
                3_150,
            )
        assertEquals(
            listOf("Land · [−34 aged] | 120", "Group bonus | {+12}", "Steal bonus | {+3}", "Landmarks | 180"),
            lines.map { it.marked() },
        )
        // Below 10 points with a decimal; nothing aged and no bonuses: land alone
        assertEquals(listOf("Land | 4.2"), breakdownLines(s, ShownBreakdown(42, 0, 0, 0, 0), 42).map { it.marked() })
        // Thousands get separators
        assertEquals(
            listOf("Land | 1,284"),
            breakdownLines(s, ShownBreakdown(12_840, 0, 0, 0, 0), 12_840).map { it.marked() },
        )
    }

    @Test
    fun aStandingsBreakdownAddsUpToTheRow() {
        val b = PointsBreakdown(land = 120.4, agingCost = 34.6, groupBonus = 12.3, stealBonus = 3.2, landmarks = 40.0)
        val row = shownTenths(b.total)
        val shown = b.shown(row)
        assertEquals(row, shown.land + shown.groupBonus + shown.stealBonus + shown.landmarks)
        assertEquals(
            listOf("Land · [−34 aged] | 120", "Group bonus | {+12}", "Steal bonus | {+3}", "Landmarks | 40"),
            breakdownLines(s, shown, row).map { it.marked() },
        )
    }
}
