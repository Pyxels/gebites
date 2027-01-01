package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.claimOf
import de.gebites.app.run.squareLoop
import de.gebites.app.sync.RecapSource
import de.gebites.app.world.TestServer
import de.gebites.app.world.replayed
import de.gebites.core.api.AgingStepDto
import de.gebites.core.api.AwardDto
import de.gebites.core.api.AwardPlaceDto
import de.gebites.core.api.BreakdownDto
import de.gebites.core.api.CircleLandDto
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RecapDto
import de.gebites.core.api.SeasonOpeningDto
import de.gebites.core.api.SketchCircleDto
import de.gebites.core.api.SketchDto
import de.gebites.core.api.SketchShapeDto
import de.gebites.core.api.SpecialAwardDto
import de.gebites.core.api.StandingDto
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.story.AwardKind
import de.gebites.core.story.CircleLand
import de.gebites.core.story.Sketch
import de.gebites.core.story.SketchCircle
import de.gebites.core.story.SketchShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L

/** Has [told] once asked for it while [online]. */
private class FakeRecaps(
    private val told: RecapDto,
) : RecapSource {
    var online = true

    /** False: the server never answers, so [ensure] does not return. */
    var answers = true
    override val recaps = MutableStateFlow<Map<String, RecapDto>>(emptyMap())

    override suspend fun ensure(season: Season): Boolean {
        if (online && season.key == told.season) recaps.value += told.season to told
        if (!answers) awaitCancellation()
        return season.key in recaps.value
    }
}

class SeasonRecapTest {
    private val nov = Season(2026, 11)

    private val owners =
        Owners(listOf(PlayerDto("bob", "Bob", 2), PlayerDto("cleo", "Cleo", 1)), PlayerDto("me", "Ann", 0))

    private fun server(
        claims: List<ClaimDto>,
        nowMs: Long,
    ) = TestServer(replayed(claims), "me", now = nowMs)

    /** Bob from Nov 1, me from Nov 11 on land of our own (4 ha each); Cleo never ran. */
    private val claims =
        listOf(
            claimOf(1, squareLoop(lat0 = 50.2), playerId = "bob", acceptedAtMs = nov.startMs),
            claimOf(2, playerId = "me", acceptedAtMs = nov.startMs + 10 * DAY),
        )

    private fun row(
        id: String,
        rank: Int,
        tenths: Long,
    ) = StandingDto(rank, id, "", 0, tenths / 10, 40_000.0, shownTenths = tenths)

    private fun award(
        kind: String,
        value: Double,
        vararg winners: List<String>,
    ) = AwardDto(kind, value, winners.toList(), reached = winners.size)

    /** November as the server tells it: Bob first, me second. */
    private val told =
        RecapDto(
            "2026-11",
            podium = listOf(row("bob", 1, 1_160), row("me", 2, 765)),
            mine = row("me", 2, 765).copy(breakdown = BreakdownDto(70.0, 2.5, 4.0, 2.0, 0.5, 700, 25, 40, 20, 5)),
            runsClaimed = 1,
            awards =
                listOf(
                    award("bite", 40_000.0, listOf("bob")).copy(
                        atMs = nov.startMs,
                        sketch = SketchDto(10, 20, listOf(SketchShapeDto("bob", listOf(listOf(1, 2, 3, 4, 5, 6))))),
                    ),
                ),
            scorers = 2,
            opening = SeasonOpeningDto(2, 2, 80_000.0, SketchDto(1, 1, listOf(SketchShapeDto("me", emptyList()))), 1),
        )

    @Test
    fun theServersRecapShowsWithWhatOfMyLandAgesNext() {
        val aging = agingStepOf(server(claims, nov.finalAtMs).scores.nextAging)
        val recap = assertNotNull(seasonRecapUi(told, nov, owners, aging, nov.finalAtMs))
        assertEquals(listOf("bob" to 1, "me" to 2), recap.podium.map { it.owner.id to it.rank })
        val mine = assertNotNull(recap.mine)
        assertEquals(
            listOf(true, false),
            listOf(
                mine.owner.isMe,
                recap.podium
                    .first()
                    .owner.isMe,
            ),
        )
        assertEquals(765, mine.pointsTenths)
        assertEquals(ShownBreakdown(700, 25, 40, 20, 5), mine.breakdown)
        assertEquals(listOf(1, 2), listOf(recap.runsClaimed, recap.scorers))
        val bite = recap.awards.single()
        assertEquals(AwardKind.BITE to 40_000.0, bite.kind to bite.value)
        assertEquals(nov.startMs, bite.atMs)
        assertEquals(Sketch(10, 20, listOf(SketchShape("bob", listOf(listOf(1, 2, 3, 4, 5, 6))))), bite.sketch)
        val opening = assertNotNull(recap.opening)
        assertEquals(listOf(2, 2, 1), opening.opening.run { listOf(runs, players, elsewhere) })
        assertEquals(setOf("me"), opening.owners.keys)
        // My land, claimed Nov 11, ages to 75 % on Dec 11: as the last sync told
        assertEquals(nov.startMs + 40 * DAY, recap.nextAging?.atMs)
        assertEquals(nov.finalAtMs, recap.nowMs)
        // Without an account there is no "me" to tell it to
        assertNull(seasonRecapUi(told, nov, Owners(emptyList(), null), aging, nov.finalAtMs))
    }

    @Test
    fun theAwardGivenByHandNamesItsPlayersAndMyPlace() {
        fun special(
            winner: String,
            vararg runnersUp: String,
        ) = seasonRecapUi(
            told.copy(special = SpecialAwardDto("Mud king", "Rain.", winner, runnersUp.toList())),
            nov,
            owners,
            null,
            nov.finalAtMs,
        )?.special
        val award = assertNotNull(special("bob", "me"))
        assertEquals(listOf("Mud king", "Rain.", "bob"), listOf(award.title, award.text, award.winner.id))
        assertEquals(listOf("me"), award.runnersUp.map { it.id })
        assertEquals(2, award.myRank)
        assertEquals(1, special("me")?.myRank)
        assertNull(assertNotNull(special("bob")).myRank)
        // None from a server without one
        assertNull(seasonRecapUi(told, nov, owners, null, nov.finalAtMs)?.special)
    }

    @Test
    fun fullCircleShowsARunInItsCircleAndMyLandNextToCircles() {
        val shape = SketchShapeDto("bob", listOf(listOf(1, 2, 3, 4, 5, 6)))
        val sent =
            award("circle", 39.1, listOf("bob")).copy(
                sketch = SketchDto(1_000, 1_000, listOf(shape), SketchCircleDto(500, 500, 450)),
                circles = CircleLandDto(21_860_000.0, 61_030_000.0),
            )
        val ui = seasonRecapUi(told.copy(awards = listOf(sent)), nov, owners, null, nov.finalAtMs)
        val circle = assertNotNull(ui).awards.single()
        assertEquals(AwardKind.CIRCLE to 39.1, circle.kind to circle.value)
        assertEquals(SketchCircle(500, 500, 450), circle.sketch?.circle)
        assertEquals(CircleLand(21_860_000.0, 61_030_000.0), circle.circles)
    }

    @Test
    fun awardsNameTheirWinnersWithMeFirst() {
        val recap =
            told.copy(
                awards =
                    listOf(
                        award("bite", 40_000.0, listOf("bob"), listOf("me")),
                        award("team", 40_000.0, listOf("bob", "me")),
                        // Of a server newer than this app
                        award("night_owl", 3.0, listOf("bob")),
                    ),
            )
        val awards = assertNotNull(seasonRecapUi(recap, nov, owners, null, nov.finalAtMs)).awards
        assertEquals(listOf(AwardKind.BITE, AwardKind.TEAM), awards.map { it.kind })
        assertEquals(listOf("me", "bob"), awards[0].winners.map { it.single().id })
        assertEquals(listOf(listOf("me", "bob")), awards[1].winners.map { w -> w.map { it.id } })
    }

    @Test
    fun myBestPlaceTellsTheWinnersValueAndMine() {
        val recap = told.copy(myBestAward = AwardPlaceDto("bite", 2, 30_000.0, listOf(listOf("bob"))))
        val best = assertNotNull(seasonRecapUi(recap, nov, owners, null, nov.finalAtMs)?.myBestAward)
        assertEquals(AwardKind.BITE to 2, best.kind to best.rank)
        assertTrue(best.me.isMe)
        assertEquals(listOf("4.00", "1.00"), listOf(best.best, best.mine).map(::formatHa))
        // Of an award this app does not know: left out
        val unknown = recap.copy(myBestAward = recap.myBestAward?.copy(kind = "night_owl"))
        assertNull(seasonRecapUi(unknown, nov, owners, null, nov.finalAtMs)?.myBestAward)
    }

    @Test
    fun aBestPlaceCountsInTheUnitOfItsAward() {
        fun place(
            kind: AwardKind,
            gap: Double,
            best: Double,
            winners: List<String> = listOf("bob"),
        ) = awardPlaceUi(kind, AwardPlaceDto(kind.key, 2, gap, listOf(winners)), best, owners, "me")
        val days = place(AwardKind.LANDMARKS, 1.0, 4.0)
        assertEquals(4.0 to 3.0, days.best to days.mine)
        // As shown, to one decimal
        val circle = place(AwardKind.CIRCLE, 1.8, 39.1)
        assertEquals(
            listOf("39.1", "37.3", "1.8"),
            listOf(circle.best, circle.mine, circle.gap).map {
                awardNumber(circle.kind, it)
            },
        )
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
        // The main one wider: 173 and 216
        assertTrue(fitsSideBySide(listOf(170, 210), 400, 10, listOf(1f, 1.25f)))
        assertFalse(fitsSideBySide(listOf(195, 120), 400, 10, listOf(1f, 1.25f)))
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
        fun card(
            nowMs: Long,
            dismissed: String?,
        ) = monthStartUi(server(claims, nowMs).scores, owners, nowMs, dismissed)
        assertNull(card(nov.endMs - 1, null))
        val start = assertNotNull(card(nov.endMs + DAY, null))
        assertEquals(nov, start.season)
        assertEquals(nov.finalAtMs, start.finalAtMs)
        assertEquals(2, start.mine?.rank)
        assertNotNull(start.nextAging)
        assertTrue(start.holdsLand)
        // Put away, or over
        assertNull(card(nov.endMs + DAY, "2026-11"))
        assertNull(card(nov.finalAtMs, null))
        // Right after midnight the last sync still told November as the current season
        val told = server(claims, nov.endMs - 60_000).scores
        assertEquals(2, monthStartUi(told, owners, nov.endMs + 60_000, null)?.mine?.rank)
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
            val now = nov.finalAtMs + DAY
            val server = server(claims, now)
            val score = buildScoreUi(server.scores, now, owners.meId, owners::resolve, owners.ids)
            val open = MutableStateFlow<String?>(null)
            val controller =
                RecapController(
                    scope,
                    MutableStateFlow(score),
                    MutableStateFlow(server.scores),
                    server,
                    MutableStateFlow(owners),
                    FakeRecaps(told),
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
            val step = assertNotNull(agingStepOf(server.scores.nextAging))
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
    fun landTakenShowsFramedAndOutlinedHoweverLongAgo() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val now = nov.finalAtMs + DAY
            // Bob takes my land; I still hold some elsewhere
            val server =
                server(
                    claims + claimOf(3, playerId = "bob", acceptedAtMs = nov.startMs + 11 * DAY) +
                        claimOf(4, squareLoop(50.3), "me", acceptedAtMs = nov.startMs + 12 * DAY),
                    now,
                )
            val hold = MutableStateFlow(true)
            val said = MutableStateFlow<UiMessage?>(null)
            val score = buildScoreUi(server.scores, now, owners.meId, owners::resolve, owners.ids)
            val controller =
                RecapController(
                    scope,
                    MutableStateFlow(score),
                    MutableStateFlow(server.scores),
                    server,
                    MutableStateFlow(owners),
                    FakeRecaps(told),
                    MutableStateFlow(null),
                    MutableStateFlow(null),
                    MutableStateFlow(null),
                    markSeen = {},
                    markNotified = {},
                    dismissMonthStart = {},
                    openRecap = {},
                    openStandings = {},
                    showMessage = { m, _ -> said.value = m },
                    hold = hold,
                )
            // The recap of last month waits while something else opens
            assertNull(withTimeoutOrNull(200) { controller.auto.first { it != null } })
            hold.value = false
            assertEquals(nov, controller.auto.first { it != null })
            // No connection: said, and nothing shows
            server.offline = true
            controller.showNews(listOf(3L))
            assertEquals(UiMessage.Offline, withTimeout(10_000) { said.first { it != null } })
            assertNull(controller.agingFocus.value)
            server.offline = false
            controller.showNews(listOf(3L))
            val focus = assertNotNull(controller.agingFocus.first { it != null })
            // The test square: 200 m from 50.1, 8.6 on
            assertEquals(8.6, focus.bounds[0], 1e-3)
            assertEquals(50.1, focus.bounds[1], 1e-3)
            assertTrue("coordinates" in focus.outline.json)
            // It stays past the framing, until the card goes
            assertTrue(focus.outline.held)
            val still = assertNotNull(controller.agingFocus.first { it?.framing == false })
            assertEquals(focus.id, still.id)
            // An aging step over it, and the news land again once that is done
            controller.showAging(assertNotNull(agingStepOf(server.scores.nextAging)))
            val step = assertNotNull(controller.agingFocus.first { it?.id != focus.id })
            assertFalse(step.outline.held)
            assertEquals(focus.id, controller.agingFocus.first { it?.id != step.id }?.id)
            controller.clearNews()
            assertNull(controller.agingFocus.value)
            // Framed: the camera does not go there again
            controller.showNews(listOf(3L))
            val again = assertNotNull(controller.agingFocus.first { it != null })
            controller.framed(MapFrame("aging-other", again.bounds))
            assertEquals(true, controller.agingFocus.value?.framing)
            controller.framed(again.frame)
            assertEquals(false, controller.agingFocus.value?.framing)
            controller.clearNews()
            // An aging step tapped while the news land is on its way keeps the map; the news land follows, unframed
            controller.showNews(listOf(3L))
            controller.showAging(assertNotNull(agingStepOf(server.scores.nextAging)))
            val tapped = assertNotNull(controller.agingFocus.first { it != null && !it.outline.held })
            val after = assertNotNull(controller.agingFocus.first { it?.id != tapped.id && it?.outline?.held == true })
            assertFalse(after.framing)
            controller.clearNews()
            // Nothing left of a claim: where it was
            controller.showNews(emptyList(), listOf(1L to "me"))
            assertNotNull(controller.agingFocus.first { it != null })
            controller.clearNews()
            // What others claimed is outlined in their colour, beside what they took from me
            controller.showNews(listOf(3L), listOf(3L to "bob"))
            val both = assertNotNull(controller.agingFocus.first { it != null })
            assertEquals(2, Regex("\"base\"").findAll(both.outline.json).count())
            controller.clearNews()
            scope.cancel()
        }

    @Test
    fun theLandOfNewsGoesWithItsCardOrWhenIRun() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val now = nov.finalAtMs + DAY
            val server = server(claims + claimOf(3, playerId = "bob", acceptedAtMs = nov.startMs + 11 * DAY), now)
            val score = buildScoreUi(server.scores, now, owners.meId, owners::resolve, owners.ids)
            val controller =
                RecapController(
                    scope,
                    MutableStateFlow(score),
                    MutableStateFlow(server.scores),
                    server,
                    MutableStateFlow(owners),
                    FakeRecaps(told),
                    MutableStateFlow(null),
                    MutableStateFlow(null),
                    MutableStateFlow(null),
                    markSeen = {},
                    markNotified = {},
                    dismissMonthStart = {},
                    openRecap = {},
                    openStandings = {},
                )
            val card = MapNews.Taken(UiMessage.LandTaken(listOf("Bob"), 12_000.0, 1), listOf(3L))
            val news = MutableStateFlow<List<MapNews>>(listOf(card))
            val running = MutableStateFlow(false)
            controller.watchNews(news, running)

            suspend fun shown() = withTimeout(10_000) { controller.agingFocus.first { it != null } }

            suspend fun gone() = withTimeout(10_000) { controller.agingFocus.first { it == null } }
            controller.showNews(listOf(3L))
            shown()
            // More on the card leaves it
            news.value = listOf(card.copy(seqs = listOf(3L, 4L)))
            assertNull(withTimeoutOrNull(200) { controller.agingFocus.first { it == null } })
            // Its run deleted, the card tells of another only
            news.value = listOf(card.copy(seqs = listOf(4L)))
            gone()
            news.value = listOf(card)
            controller.showNews(listOf(3L))
            shown()
            running.value = true
            gone()
            scope.cancel()
        }

    @Test
    fun aRecapThatCannotBeHadClosesWithAMessageAndStillOpensByItselfLater() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val now = nov.finalAtMs + DAY
            val server = server(claims, now)
            val score = buildScoreUi(server.scores, now, owners.meId, owners::resolve, owners.ids)
            val recaps = FakeRecaps(told).also { it.online = false }
            val open = MutableStateFlow<String?>(null)
            val message = MutableStateFlow<UiMessage?>(null)
            val seen = MutableStateFlow<String?>(null)
            val controller =
                RecapController(
                    scope,
                    MutableStateFlow(score),
                    MutableStateFlow(server.scores),
                    server,
                    MutableStateFlow(owners),
                    recaps,
                    open,
                    seen,
                    MutableStateFlow(null),
                    markSeen = { seen.value = it },
                    markNotified = {},
                    dismissMonthStart = {},
                    openRecap = {},
                    openStandings = {},
                    dropRecap = { key -> open.compareAndSet(key, null) },
                    showMessage = { m, _ -> message.value = m },
                )
            // Tapped on the notification without a connection
            controller.openedFromNotice("2026-11")
            open.value = "2026-11"
            assertEquals(UiMessage.RecapFailed, message.first { it != null })
            assertNull(open.value)
            assertNull(seen.value)
            assertNull(controller.auto.value)
            // A sync brings it: now it opens by itself
            recaps.online = true
            recaps.ensure(nov)
            assertEquals(nov, controller.auto.first { it != null })
            yield()
            assertNull(seen.value)
            // Tapped again, now it shows: seen, however long the server takes to say whether it is still the same
            recaps.answers = false
            controller.openedFromNotice("2026-11")
            open.value = "2026-11"
            assertEquals("2026-11", seen.first { it != null })
            scope.cancel()
        }

    @Test
    fun aRecapOnItsWayIsOpenAlreadySoBackLeavesIt() {
        val me = Identity("http://server", "me", "tok", "Ann", 0)
        assertEquals(Screen.Recap, UiState(identity = me, leaderboardOpen = true, recapLoading = nov).screen)
        assertEquals(Screen.Leaderboard, UiState(identity = me, leaderboardOpen = true).screen)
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

    @Test
    fun anAgingStepWhoseTimePassedWithoutASyncGivesWayToTheNext() {
        val hour = 60 * 60_000L
        val first = AgingStepDto(20_000.0, 75, nov.startMs + hour, fromMs = 60_000)
        val second = AgingStepDto(30_000.0, 50, nov.startMs + 5 * hour, fromMs = 120_000)
        val told = server(claims, nov.startMs).scores.copy(nextAging = first, agingSoon = listOf(first, second))
        assertEquals(agingStepOf(first), nextAgingOf(told, nov.startMs))
        assertEquals(agingStepOf(second), nextAgingOf(told, first.atMs))
        assertNull(nextAgingOf(told, second.atMs))
        assertNull(nextAgingOf(null, nov.startMs))
    }
}
