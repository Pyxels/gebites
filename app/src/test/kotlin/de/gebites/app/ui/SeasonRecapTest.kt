package de.gebites.app.ui

import de.gebites.app.run.ClaimLog
import de.gebites.app.run.ClaimState
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.ZoneId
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
        val biggest = assertNotNull(recap.biggest)
        assertEquals(state.effects.values.maxOf { it.claimM2 }, biggest.m2)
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
        assertEquals("Sun, Jan 3, 00:00", formatWeekdayClock(Season(2026, 12).finalAtMs, ZoneId.of("Europe/Berlin")))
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
            controller.openMonthStartStandings(nov)
            assertEquals(listOf("2026-11"), dismissed)
            assertEquals(listOf("2026-11"), standings)
            controller.openedFromNotice("nonsense")
            assertEquals(listOf("2026-11"), seen)
            scope.cancel()
        }
}
