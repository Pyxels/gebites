package de.gebites.app.ui

import de.gebites.app.run.ClaimLog
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.story.AwardKind
import de.gebites.core.story.AwardPlace
import de.gebites.core.story.nextAgingStep
import de.gebites.core.story.shownCentiHa
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L

class SeasonRecapTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = Season(2026, 11)

    private val owners =
        Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("cleo", "Cleo", 1)), PlayerDto("me", "Ann", 0))

    private fun state(claims: List<ClaimDto>): ClaimState =
        ClaimLog(tmp.newFolder()).also { it.append(claims) }.state.value

    /** Bob from Nov 1, me from Nov 11 on land of our own (4 ha each); Cleo never ran. */
    private val claims =
        listOf(
            claimOf(1, squareLoop(lat0 = 50.2), playerId = "bob", acceptedAtMs = nov.startMs),
            claimOf(2, playerId = "me", acceptedAtMs = nov.startMs + 10 * DAY),
        )

    @Test
    fun theRecapOfAFinalSeasonHasThePodiumMyRowAndTheBiggestLoop() {
        val state = state(claims)
        assertNull(seasonRecapUi(state, nov, owners, nov.finalAtMs - 1))
        val recap = assertNotNull(seasonRecapUi(state, nov, owners, nov.finalAtMs))
        // Bob held his land 10 days longer: first; me second; Cleo scored nothing
        assertEquals(listOf("bob", "me"), recap.podium.map { it.owner.id })
        assertEquals(
            "Bob",
            recap.podium
                .first()
                .owner.name,
        )
        val mine = assertNotNull(recap.mine)
        assertEquals(2, mine.rank)
        assertEquals(true, mine.owner.isMe)
        assertEquals(1, recap.runsClaimed)
        val bite = recap.awards.first()
        assertEquals(AwardKind.BITE, bite.kind)
        assertEquals(state.effects.values.maxOf { it.claimM2 }, bite.value)
        // My land, claimed Nov 11, ages to 75 % on Dec 11
        assertEquals(nov.startMs + 40 * DAY, recap.nextAging?.atMs)
        assertEquals(nov.finalAtMs, recap.nowMs)
        // Cleo's recap: no row of hers, the same podium
        val forCleo =
            Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("me", "Ann", 0)), PlayerDto("cleo", "Cleo", 1))
        val hers = assertNotNull(seasonRecapUi(state, nov, forCleo, nov.finalAtMs))
        assertNull(hers.mine)
        assertEquals(0, hers.runsClaimed)
        assertEquals(listOf("bob", "me"), hers.podium.map { it.owner.id })
        assertNull(hers.nextAging)
    }

    @Test
    fun awardsNameTheirWinnersWithMeFirst() {
        // Bob's 4 ha, then mine far smaller; and the same land run together by the two of us
        val state =
            state(
                listOf(
                    claimOf(1, squareLoop(lat0 = 50.2), playerId = "bob", acceptedAtMs = nov.startMs),
                    claimOf(2, squareLoop(lat0 = 50.2), playerId = "me", acceptedAtMs = nov.startMs + 1)
                        .copy(jointWith = 1),
                ),
            )
        val recap = assertNotNull(seasonRecapUi(state, nov, owners, nov.finalAtMs))
        val team = recap.awards.single { it.kind == AwardKind.TEAM }
        assertEquals(listOf(listOf("me", "bob")), team.winners.map { w -> w.map { it.id } })
        // The same land claimed: we share the biggest bite, me first
        val bite = recap.awards.single { it.kind == AwardKind.BITE }
        assertEquals(listOf("me", "bob"), bite.winners.map { it.single().id })
        assertNull(bite.atMs)
        // Cleo sees them too, without a place of hers
        val cleo =
            Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("me", "Ann", 0)), PlayerDto("cleo", "Cleo", 1))
        val hers = assertNotNull(seasonRecapUi(state, nov, cleo, nov.finalAtMs))
        assertEquals(recap.awards.map { it.kind }, hers.awards.map { it.kind })
        assertFalse(hers.awards.any { a -> a.winners.flatten().any { it.isMe } })
        assertNull(hers.myBestAward)
    }

    @Test
    fun myBestPlaceTellsTheWinnersValueAndMine() {
        // Bob claims far more than I do; both on land of our own
        val bobs = claimOf(1, squareLoop(lat0 = 50.2, sideM = 400.0), playerId = "bob", acceptedAtMs = nov.startMs)
        val state = state(listOf(bobs, claimOf(2, playerId = "me", acceptedAtMs = nov.startMs + DAY)))
        val recap = assertNotNull(seasonRecapUi(state, nov, owners, nov.finalAtMs))
        val best = assertNotNull(recap.myBestAward)
        assertEquals(AwardKind.BITE, best.kind)
        assertEquals(2, best.rank)
        assertTrue(best.me.isMe)
        // As shown: theirs, mine and the gap add up
        assertEquals(formatHa(recap.awards.first().value), formatHa(best.best))
        assertEquals(formatHa(state.effects.getValue(2).claimM2), formatHa(best.mine))
        assertEquals(shownCentiHa(best.best) * 100.0, best.mine + best.gap, 0.01)
    }

    @Test
    fun aBestPlaceCountsInTheUnitOfItsAward() {
        fun place(
            kind: AwardKind,
            gap: Double,
            best: Double,
            winners: List<String> = listOf("bob"),
        ) = awardPlaceUi(AwardPlace(kind, 2, gap, listOf(winners)), best, owners, "me")
        val days = place(AwardKind.LANDMARKS, 1.0, 4.0)
        assertEquals(4.0 to 3.0, days.best to days.mine)
        val team = place(AwardKind.TEAM, 400_000.0, 3_404_000.0, listOf("cleo", "bob"))
        assertEquals(listOf("bob", "cleo"), team.winners.single().map { it.id })
        // 340.4 ha shows as 340, so mine is 300; theirs keeps its value, to read as in the list
        assertEquals("300", formatHa(team.mine))
        assertEquals(3_404_000.0, team.best)
    }

    @Test
    fun myAwardNamesMyPartnersAndWhoSharesIt() {
        val (me, bob, cleo) = listOf("me", "bob", "cleo").map(owners::resolve)
        assertEquals(emptyList<OwnerUi>() to emptyList(), awardCompany(listOf(listOf(me))))
        assertEquals(emptyList<OwnerUi>() to listOf(listOf(bob)), awardCompany(listOf(listOf(me), listOf(bob))))
        assertEquals(
            listOf(bob) to listOf(listOf(bob, cleo)),
            awardCompany(listOf(listOf(me, bob), listOf(bob, cleo))),
        )
        // Both tied pairs are mine: nobody else shares it
        assertEquals(listOf(bob, cleo) to emptyList(), awardCompany(listOf(listOf(me, bob), listOf(me, cleo))))
    }

    @Test
    fun theRecapOpensByItselfOnceLastMonthIsFinalUnlessSeen() {
        assertNull(autoRecapSeason(nov.finalAtMs - 1, null))
        assertEquals(nov, autoRecapSeason(nov.finalAtMs, null))
        assertEquals(nov, autoRecapSeason(nov.finalAtMs + 20 * DAY, "2026-10"))
        assertNull(autoRecapSeason(nov.finalAtMs, "2026-11"))
        assertNull(autoRecapSeason(nov.finalAtMs, "2026-12"))
    }

    @Test
    fun theRecapsButtonsStackWhenALabelDoesNotFitItsHalf() {
        // 400 px, 10 apart: 195 each
        assertTrue(fitsSideBySide(listOf(195, 120), 400, 10))
        // "December standings" at a large font
        assertFalse(fitsSideBySide(listOf(196, 120), 400, 10))
        assertTrue(fitsSideBySide(emptyList(), 400, 10))
    }

    @Test
    fun onlyAPlayerWhoJoinedAfterLastMonthMissesItsRecap() {
        val now = nov.endMs + DAY
        // A new player, registered now
        assertTrue(joinedAfterLastMonth(now, registered = true, now))
        assertTrue(joinedAfterLastMonth(nov.endMs, registered = true, now))
        // A player of November on a new phone: handed over (a registration) or paired
        assertFalse(joinedAfterLastMonth(nov.endMs - 1, registered = true, now))
        assertFalse(joinedAfterLastMonth(nov.startMs, registered = false, now))
        // A player who joined after November ended pairs another phone
        assertTrue(joinedAfterLastMonth(nov.endMs + 1, registered = false, now))
        // An older server does not say
        assertTrue(joinedAfterLastMonth(null, registered = true, now))
        assertFalse(joinedAfterLastMonth(null, registered = false, now))
    }

    @Test
    fun theNewMonthsCardShowsWhileLastMonthIsProvisional() {
        val state = state(claims)
        assertNull(monthStartUi(state.timeline, owners, nov.endMs - 1, null))
        val start = assertNotNull(monthStartUi(state.timeline, owners, nov.endMs + DAY, null))
        assertEquals(nov, start.season)
        assertEquals(nov.finalAtMs, start.finalAtMs)
        assertEquals(2, start.mine?.rank)
        assertNotNull(start.nextAging)
        assertTrue(start.holdsLand)
        // Put away, or over
        assertNull(monthStartUi(state.timeline, owners, nov.endMs + DAY, "2026-11"))
        assertNull(monthStartUi(state.timeline, owners, nov.finalAtMs, null))
    }

    @Test
    fun myPointsSplitIntoChips() {
        val strings = RecapStrings("Land %1\$s", "+%1\$s landmarks", "+%1\$s group", "+%1\$s steal", "−%1\$s aged")
        val split = recapParts(strings, ShownBreakdown(219_760, 340, 0, 1_110, 4_760), 225_630)
        assertEquals(listOf("Land 21,976", "+476 landmarks", "+111 steal"), split.parts.map { it.text })
        assertEquals(listOf(219_760L, 4_760L, 1_110L), split.parts.map { it.tenths })
        assertEquals("−34 aged", split.aging)
        val small = recapParts(strings, ShownBreakdown(42, 0, 5, 0, 0), 47)
        assertEquals(listOf("Land 4.2", "+0.5 group"), small.parts.map { it.text })
        assertNull(small.aging)
    }

    @Test
    fun theTextsOfTheCardRead() {
        assertEquals(
            listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "102nd"),
            listOf(1, 2, 3, 4, 11, 12, 13, 21, 102).map(::formatOrdinal),
        )
        assertEquals(0, monthAgeDays(Season(2027, 1).startMs + 1))
        assertEquals(2, monthAgeDays(Season(2027, 1).startMs + 2 * DAY + 1))
    }

    @Test
    fun openingByItselfRemembersTheSeasonAndCountsItNotified() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val seen = mutableListOf<String>()
            val notified = mutableListOf<String>()
            val opened = mutableListOf<String>()
            val dismissed = mutableListOf<String>()
            val standings = mutableListOf<String>()
            val state = state(claims)
            val now = nov.finalAtMs + DAY
            val score = buildScoreUi(state.timeline, now, owners.meId, owners::resolve, owners.ids)
            val open = MutableStateFlow<String?>(null)
            val controller =
                RecapController(
                    scope,
                    MutableStateFlow(score),
                    MutableStateFlow(state),
                    MutableStateFlow(owners),
                    open,
                    MutableStateFlow(null),
                    MutableStateFlow(null),
                    markSeen = { seen += it },
                    markNotified = { notified += it },
                    dismissMonthStart = { dismissed += it },
                    openRecap = { opened += it },
                    openStandings = { standings += it },
                )
            assertEquals(nov, controller.auto.first { it != null })
            controller.autoOpen(nov)
            assertEquals(listOf("2026-11"), seen)
            assertEquals(listOf("2026-11"), notified)
            assertEquals(listOf("2026-11"), opened)
            open.value = "2026-11"
            assertEquals(nov, controller.ui.first { it != null }?.season)
            // The new month's card stays when its month's standings open: only Got it (or its aging step) puts it away
            controller.openMonthStartStandings(nov)
            assertEquals(emptyList(), dismissed)
            assertEquals(listOf("2026-11"), standings)
            controller.openedFromNotice("nonsense")
            assertEquals(listOf("2026-11"), seen)
            // The aging step shows my land of it on the map: framed by its bounds and outlined for a few seconds
            val step = assertNotNull(nextAgingStep(state.timeline, "me", now))
            val start = MonthStartUi(nov, nov.finalAtMs, null, step, holdsLand = true)
            controller.showMonthStartAging(start)
            assertEquals(listOf("2026-11"), dismissed)
            val focus = assertNotNull(controller.agingFocus.first { it != null })
            val (west, south, east, north) = focus.bounds
            assertTrue(west < east && south < north)
            assertTrue(focus.outline.holdMs > OUTLINE_HOLD_MS)
            assertEquals("aging-${focus.id}", focus.frame.key)
            scope.cancel()
        }

    @Test
    fun theHeadlineSaysMyResult() {
        fun row(
            id: String,
            rank: Int,
            tenths: Long,
        ) = StandingUi(rank, owners.resolve(id), tenths, 0.0)

        fun recap(
            mine: String?,
            vararg rows: StandingUi,
            scorers: Int = rows.size,
        ) = SeasonRecapUi(
            nov,
            rows.take(3),
            rows.firstOrNull { it.owner.id == mine },
            1,
            null,
            nov.finalAtMs,
            scorers,
        )
        val me1 = row("me", 1, 225_620)
        val bob2 = row("bob", 2, 116_510)
        // First alone: how far ahead of second; nobody else: just that
        assertEquals(RecapHeadline.Won(bob2.owner, 109_110), recapHeadline(recap("me", me1, bob2)))
        assertEquals(RecapHeadline.Won(null, null), recapHeadline(recap("me", me1)))
        // Shared first place
        val bob1 = row("bob", 1, 225_620)
        assertEquals(RecapHeadline.TiedFirst(listOf(bob1.owner)), recapHeadline(recap("me", me1, bob1)))
        // Second: behind the first
        val bobFirst = row("bob", 1, 225_620)
        val me2 = row("me", 2, 116_510)
        assertEquals(RecapHeadline.Placed(2, bobFirst.owner, 109_110), recapHeadline(recap("me", bobFirst, me2)))
        // Fourth of six: behind the third, on their rank
        val cleo2 = row("cleo", 2, 50_000)
        val dan3 = StandingUi(3, OwnerUi("dan", "Dan", 3, false), 40_840, 0.0)
        val me4 = row("me", 4, 12_400)
        assertEquals(
            RecapHeadline.Below(4, 6, dan3.owner, 3, 28_440),
            recapHeadline(recap("me", bobFirst, cleo2, dan3, me4, scorers = 6)),
        )
        // Tied third on the fourth row is still third
        val me3 = row("me", 3, 40_840)
        assertEquals(
            RecapHeadline.Placed(3, bobFirst.owner, 184_780),
            recapHeadline(recap("me", bobFirst, cleo2, dan3, me3)),
        )
        // Not scored: no headline (the recap invites instead)
        assertNull(recapHeadline(recap(null, bobFirst)))
    }

    @Test
    fun theInviteCountsTheDaysLeftFromTheEighth() {
        val jan = Season(2027, 1)
        assertEquals(RecapInvite.Open, recapInvite(jan.startMs + 2 * DAY))
        assertEquals(RecapInvite.Open, recapInvite(jan.startMs + 7 * DAY - 1))
        // Jan 8: 23 days of January after today
        assertEquals(RecapInvite.DaysLeft(23), recapInvite(jan.startMs + 7 * DAY + 3_600_000))
        assertEquals(RecapInvite.DaysLeft(1), recapInvite(jan.startMs + 29 * DAY + 3_600_000))
        assertEquals(RecapInvite.LastDay, recapInvite(jan.endMs - 1))
    }

    @Test
    fun thePodiumKeepsTheFirstInTheMiddleAndStepsByRank() {
        fun row(
            id: String,
            rank: Int,
        ) = StandingUi(rank, owners.resolve(id), 100, 0.0)
        val a = row("me", 1)
        val b = row("bob", 2)
        val c = row("cleo", 3)
        assertEquals(listOf(b, a, c), podiumColumns(listOf(a, b, c)))
        assertEquals(listOf(b, a, null), podiumColumns(listOf(a, b)))
        assertEquals(listOf(null, a, null), podiumColumns(listOf(a)))
        // Steps follow the rank: two tied first stand equally high
        val tied = row("bob", 1)
        assertEquals(listOf(96, 96, 40), podiumColumns(listOf(a, tied, row("cleo", 3))).map { podiumStep(it!!.rank) })
        assertEquals(listOf(96, 64, 40, 40), listOf(1, 2, 3, 4).map(::podiumStep))
    }

    @Test
    fun theBarGivesEveryPartItsLeastWidth() {
        // Land 97 %, two small bonuses: each gets 8, land the rest
        val widths = barWidths(listOf(219_760, 4_760, 1_110), 300f, 8f, 2f)
        assertEquals(296f, widths.sum(), 0.01f)
        assertEquals(8f, widths[1], 0.01f)
        assertEquals(8f, widths[2], 0.01f)
        assertEquals(280f, widths[0], 0.01f)
        // Parts big enough keep their share; a part of 0 gets nothing
        assertEquals(listOf(149f, 0f, 149f), barWidths(listOf(50, 0, 50), 300f, 8f, 2f))
        assertEquals(listOf(0f, 0f), barWidths(listOf(0, 0), 300f, 8f, 2f))
    }

    @Test
    fun aPlayerWithoutLandOrPointsGetsTheWelcomeCard() {
        assertTrue(MonthStartUi(nov, nov.finalAtMs, null, null, holdsLand = false).welcome)
        assertFalse(MonthStartUi(nov, nov.finalAtMs, null, null, holdsLand = true).welcome)
        val mine = StandingUi(2, owners.resolve("me"), 40, 0.0)
        assertFalse(MonthStartUi(nov, nov.finalAtMs, mine, null, holdsLand = false).welcome)
    }
}
