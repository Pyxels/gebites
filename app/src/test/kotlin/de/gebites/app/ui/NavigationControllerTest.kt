package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.claimOf
import de.gebites.app.whatsnew.WhatsNewTarget
import de.gebites.app.world.servedWorld
import de.gebites.core.score.Season
import de.gebites.core.story.HistoryIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationControllerTest {
    private val me = Identity("https://example.org", "p1", "t", "Me", 0)

    /** The hooks as calls, in order. */
    private class Calls : NavigationHooks {
        val calls = mutableListOf<String>()

        override fun closeLand() {
            calls += "closeLand"
        }

        override fun openPlayer(playerId: String) {
            calls += "openPlayer:$playerId"
        }

        override fun dismissSummary() {
            calls += "dismissSummary"
        }

        override fun closeImport() {
            calls += "closeImport"
        }

        override fun openImport() {
            calls += "openImport"
        }

        override fun leftRunDetail() {
            calls += "leftRunDetail"
        }

        override fun leftMyRuns() {
            calls += "leftMyRuns"
        }

        override fun leftWhatsNew() {
            calls += "leftWhatsNew"
        }

        override fun backFromPicking() {
            calls += "backFromPicking"
        }
    }

    private fun historyOf(vararg times: Long): HistoryIndex =
        servedWorld(times.mapIndexed { i, t -> claimOf(i + 1L, acceptedAtMs = t) }).historyIndex

    private fun runDetailOf(id: String): RunDetailUi =
        RunDetailUi(
            runId = id,
            startedAtMs = 0,
            endedAtMs = 0,
            distanceM = 0.0,
            movingMs = 0,
            pausedMs = 0,
            paceMsPerKm = null,
            loops = 0,
            claimM2 = null,
            source = RunSource.Recorded,
            status = RunStatus.Pending,
            rejectedCode = null,
            deletable = true,
            deleting = false,
            facts = RunClaimFacts(),
            track = emptyList(),
            segmentStarts = emptyList(),
            land = de.gebites.core.geo.Geo.EMPTY,
            landIsPreview = false,
            heldNowM2 = null,
        )

    private fun otherRunOf(id: String): OtherRunUi =
        OtherRunUi(
            runId = id,
            runner = OwnerUi("p2", "Bob", 1, isMe = false),
            acceptedAtMs = 0,
            claimM2 = 0.0,
            facts = RunClaimFacts(),
            closed = null,
            land = de.gebites.core.geo.Geo.EMPTY,
        )

    /** The screen [UiState.screen] picks from the navigation state (a detail shows while its run is there). */
    private fun screenOf(
        nav: NavState,
        history: HistoryController,
    ): Screen =
        UiState(
            identity = me,
            leaderboardOpen = nav.leaderboard,
            youOpen = nav.you,
            aboutOpen = nav.about,
            importSettings = nav.importSettings,
            devicesOpen = nav.devices,
            followedOpen = nav.followed,
            follows = FollowsUi(emptySet()),
            howItWorksOpen = nav.howItWorks,
            whatsNewOpen = nav.whatsNew,
            myRunsOpen = nav.myRuns,
            landmarksOpen = nav.landmarks,
            runDetail = nav.runDetailId?.let(::runDetailOf),
            otherRun = nav.otherRunId?.let(::otherRunOf),
            history = if (history.open.value) HistoryUi(0, 0, 0, emptyList(), false, null, emptyList()) else null,
            recap = nav.recap?.let { SeasonRecapUi(Season.parse(it)!!, emptyList(), null, 0, null, 0) },
        ).screen

    private fun withNav(
        history: () -> HistoryIndex = { HistoryIndex.EMPTY },
        block: (NavigationController, HistoryController, Calls) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val historyController = HistoryController(scope, { 10L * 24 * 60 * 60_000 }, history, { true })
        val calls = Calls()
        val nav = NavigationController(historyController, { history().size > 0 }, calls)
        block(nav, historyController, calls)
        scope.cancel()
    }

    @Test
    fun backClosesTheScreensInTheOrderTheyOpened() =
        withNav { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openMyRuns()
            nav.openRunDetail("r1")
            val seen = mutableListOf<Screen>()
            while (true) {
                val screen = screenOf(nav.state.value, history)
                seen += screen
                if (!NavigationController.handlesBack(screen, landStory = false)) break
                nav.back(screen, landStory = false)
            }
            assertEquals(
                listOf(
                    Screen.RunDetail(runDetailOf("r1")),
                    Screen.MyRuns,
                    Screen.You,
                    Screen.Leaderboard,
                    Screen.Map,
                ),
                seen,
            )
            assertEquals(NavState(), nav.state.value)
            // Opening each closed the land story; leaving the detail and the list their dialogs
            assertEquals(
                listOf("closeLand", "closeLand", "closeLand", "leftRunDetail", "leftMyRuns"),
                calls.calls,
            )
        }

    @Test
    fun theRunMenuOpensOverTheMapAndCloses() =
        withNav { nav, history, calls ->
            nav.openRunMenu()
            assertTrue(nav.state.value.runMenu)
            // A sheet over the map, not a screen; the card in the dock's place closes
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            assertEquals(listOf("closeLand"), calls.calls)
            nav.closeRunMenu()
            assertEquals(NavState(), nav.state.value)
        }

    @Test
    fun aRecapOpensOverTheLeaderboardAndItsStandingsReturnThere() =
        withNav { nav, history, _ ->
            nav.openLeaderboard()
            nav.openRecap("2026-11")
            assertEquals(Screen.Recap, screenOf(nav.state.value, history))
            nav.back(Screen.Recap, landStory = false)
            assertEquals(Screen.Leaderboard, screenOf(nav.state.value, history))
            // "November standings": back to the leaderboard with November open
            nav.openRecap("2026-11")
            nav.openRecapStandings("2026-11")
            assertEquals(
                NavState(leaderboard = true, standingsSeason = "2026-11", standingsJump = 1),
                nav.state.value,
            )
            // Back from the recap is no new jump, its button is one again
            nav.openRecap("2026-11")
            nav.back(Screen.Recap, landStory = false)
            assertEquals(1, nav.state.value.standingsJump)
            nav.openRecap("2026-11")
            nav.openRecapStandings("2026-11")
            assertEquals(2, nav.state.value.standingsJump)
        }

    @Test
    fun aRecapFromItsNotificationOpensOverEverythingAndItsStandingsOverTheMap() =
        withNav { nav, history, calls ->
            nav.openMyRuns()
            nav.openRecapFromNotice("2026-11")
            // With its story, until it is told
            assertEquals(NavState(recap = "2026-11", recapStory = true), nav.state.value)
            nav.showRecapStory(false)
            assertEquals(NavState(recap = "2026-11"), nav.state.value)
            assertEquals(Screen.Recap, screenOf(nav.state.value, history))
            assertTrue("leftMyRuns" in calls.calls)
            nav.openRecapStandings("2026-11")
            assertEquals(
                NavState(leaderboard = true, standingsSeason = "2026-11", recapUnder = "2026-11"),
                nav.state.value,
            )
            // Back from those standings: the recap again, then the map
            nav.back(Screen.Leaderboard, landStory = false)
            assertEquals(NavState(recap = "2026-11"), nav.state.value)
            nav.back(Screen.Recap, landStory = false)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            // A player's row there: the map with their view, no recap
            nav.openRecap("2026-11")
            nav.openRecapStandings("2026-11")
            nav.openPlayer("p2")
            assertEquals(NavState(), nav.state.value)
            // Back from a recap opened by itself: the map
            nav.openRecap("2026-12")
            nav.back(Screen.Recap, landStory = false)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun closingMyRunsClosesItsRunDetailToo() =
        withNav { nav, _, calls ->
            nav.openMyRuns()
            nav.openRunDetail("r1", alreadyImported = true)
            assertEquals("r1", nav.state.value.alreadyImportedId)
            nav.closeMyRuns()
            assertFalse(nav.state.value.myRuns)
            assertNull(nav.state.value.runDetailId)
            assertEquals(listOf("closeLand", "leftMyRuns"), calls.calls)
        }

    @Test
    fun aDeletedRunForgetsOnlyItsOwnDetail() =
        withNav { nav, _, _ ->
            nav.openRunDetail("r2")
            nav.forgetRunDetail("r1")
            assertEquals("r2", nav.state.value.runDetailId)
            nav.forgetRunDetail("r2")
            assertNull(nav.state.value.runDetailId)
        }

    @Test
    fun theXOnARunsDetailClosesStraightToTheMap() =
        withNav(history = { historyOf(1_000) }) { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openMyRuns()
            nav.openRunDetail("r1")
            calls.calls.clear()
            nav.closeRunToMap()
            assertEquals(NavState(), nav.state.value)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            assertEquals(listOf("closeImport", "closeLand", "leftRunDetail", "leftMyRuns"), calls.calls)
            // Another player's run opened from a land story in history: history closes too
            nav.openHistory()
            nav.openRun(RunTarget.Other("b1"))
            assertEquals(Screen.OtherRunDetail(otherRunOf("b1")), screenOf(nav.state.value, history))
            nav.closeRunToMap()
            assertFalse(history.open.value)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun tappingLandInARunsDetailReplacesItAndBackReturnsToWhereTheFirstOpened() =
        withNav { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openMyRuns()
            nav.openRunDetail("r1", alreadyImported = true)
            calls.calls.clear()
            nav.hopToRun(RunTarget.Other("b1"))
            assertEquals(RunTarget.Other("b1"), nav.state.value.runDetail)
            assertNull(nav.state.value.alreadyImportedId)
            assertEquals(Screen.OtherRunDetail(otherRunOf("b1")), screenOf(nav.state.value, history))
            // The run shown again: nothing
            nav.hopToRun(RunTarget.Other("b1"))
            nav.hopToRun(RunTarget.Mine("r2"))
            assertEquals(listOf("leftRunDetail", "leftRunDetail"), calls.calls)
            assertTrue(NavigationController.handlesBack(Screen.OtherRunDetail(otherRunOf("b1")), landStory = false))
            nav.back(screenOf(nav.state.value, history), landStory = false)
            assertEquals(Screen.MyRuns, screenOf(nav.state.value, history))
            // Without a detail open a tap opens none
            nav.hopToRun(RunTarget.Other("b2"))
            assertNull(nav.state.value.runDetail)
        }

    @Test
    fun anotherPlayersRunIsForgottenByItsOwnTarget() =
        withNav { nav, _, _ ->
            nav.openRun(RunTarget.Other("b1"))
            assertEquals("b1", nav.state.value.otherRunId)
            assertNull(nav.state.value.runDetailId)
            // My run of the same id is another run
            nav.forgetRunDetail("b1")
            assertEquals("b1", nav.state.value.otherRunId)
            nav.forgetRunDetail(RunTarget.Other("b1"))
            assertNull(nav.state.value.runDetail)
        }

    @Test
    fun backOnTheMapAndInHistoryClosesTheLandStoryFirst() =
        withNav(history = { historyOf(60_000) }) { nav, history, calls ->
            assertFalse(NavigationController.handlesBack(Screen.Map, landStory = false))
            assertTrue(NavigationController.handlesBack(Screen.Map, landStory = true))
            nav.back(Screen.Map, landStory = true)
            assertEquals(listOf("closeLand"), calls.calls)
            calls.calls.clear()

            nav.openHistory()
            assertTrue(history.open.value)
            assertEquals(Screen.History, screenOf(nav.state.value, history))
            nav.back(Screen.History, landStory = true)
            assertTrue(history.open.value)
            nav.back(Screen.History, landStory = false)
            assertFalse(history.open.value)
            // Opening, the story on top, then leaving history: each closes the land story
            assertEquals(listOf("closeLand", "closeLand", "closeLand"), calls.calls)
        }

    @Test
    fun historyDoesNotOpenWithoutClaims() =
        withNav { nav, history, calls ->
            nav.openHistory()
            assertFalse(history.open.value)
            assertTrue(calls.calls.isEmpty())
        }

    @Test
    fun backElsewhereGoesToTheFeatureThatOwnsTheScreen() =
        withNav { nav, _, calls ->
            nav.back(Screen.Import, landStory = false)
            nav.back(Screen.Summary(summary), landStory = false)
            // Picking a landmark spot: its own Back (the sheet, then picking)
            assertTrue(NavigationController.handlesBack(Screen.PickLandmark, landStory = false))
            nav.back(Screen.PickLandmark, landStory = false)
            assertEquals(listOf("closeImport", "dismissSummary", "backFromPicking"), calls.calls)
            for (screen in listOf(Screen.Run, Screen.FirstStart, Screen.UpdateRequired)) {
                assertFalse(NavigationController.handlesBack(screen, landStory = true))
            }
        }

    private val summary =
        RunSummary("r1", 0.0, 0, 0, RunClaimFacts(), emptyList(), status = SummaryStatus.Pending)

    @Test
    fun standingsOpenAtAPastSeasonOverEverythingImportIncluded() =
        withNav(history = { historyOf(1_000) }) { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openMyRuns()
            nav.openRunDetail("r1")
            nav.openHistory()
            calls.calls.clear()
            nav.openStandings("2026-11")
            // The leaderboard was open under them: a jump there
            assertEquals(
                NavState(leaderboard = true, standingsSeason = "2026-11", standingsJump = 1),
                nav.state.value,
            )
            assertFalse(history.open.value)
            assertEquals(Screen.Leaderboard, screenOf(nav.state.value, history))
            assertEquals(listOf("closeImport", "closeLand", "leftRunDetail", "leftMyRuns"), calls.calls)
            // Back goes to the map and forgets the season; opened plainly it starts at the top
            nav.back(Screen.Leaderboard, landStory = false)
            assertEquals(NavState(), nav.state.value)
            nav.openStandings("2026-11")
            nav.closeLeaderboard()
            nav.openLeaderboard()
            assertNull(nav.state.value.standingsSeason)
        }

    @Test
    fun howItWorksReturnsToWhereItWasOpened() =
        withNav { nav, history, calls ->
            // From the map (its header or the first card)
            nav.openHowItWorks()
            assertEquals(Screen.HowItWorks, screenOf(nav.state.value, history))
            nav.back(Screen.HowItWorks, landStory = false)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            // From the You screen: Back returns there
            nav.openLeaderboard()
            nav.openYou()
            nav.openHowItWorks()
            assertEquals(Screen.HowItWorks, screenOf(nav.state.value, history))
            assertTrue(NavigationController.handlesBack(Screen.HowItWorks, landStory = false))
            nav.back(Screen.HowItWorks, landStory = false)
            assertEquals(Screen.You, screenOf(nav.state.value, history))
            assertEquals(listOf("closeLand", "closeLand", "closeLand", "closeLand"), calls.calls)
            // The leaderboard's (i) opens it at points and seasons; closing forgets the section
            nav.openHowItWorks(HelpTopic.POINTS)
            assertEquals(HelpTopic.POINTS, nav.state.value.howItWorksAt)
            nav.back(Screen.HowItWorks, landStory = false)
            assertNull(nav.state.value.howItWorksAt)
            // A recap's (i) opens it at the awards: Back returns to the recap, over the map as from its notification
            nav.openRecapFromNotice("2026-11")
            nav.openHowItWorks(HelpTopic.AWARDS)
            assertEquals(Screen.HowItWorks, screenOf(nav.state.value, history))
            nav.back(Screen.HowItWorks, landStory = false)
            assertEquals(Screen.Recap, screenOf(nav.state.value, history))
            nav.back(Screen.Recap, landStory = false)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun whatsNewReturnsToWhereItWasOpenedAndIsSeen() =
        withNav { nav, history, calls ->
            nav.openWhatsNew(WhatsNewList.New)
            assertEquals(Screen.WhatsNew, screenOf(nav.state.value, history))
            assertTrue(NavigationController.handlesBack(Screen.WhatsNew, landStory = false))
            nav.back(Screen.WhatsNew, landStory = false)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            assertEquals(listOf("closeLand", "leftWhatsNew"), calls.calls)
            nav.openLeaderboard()
            nav.openYou()
            nav.openWhatsNew(WhatsNewList.All)
            assertEquals(Screen.WhatsNew, screenOf(nav.state.value, history))
            nav.back(Screen.WhatsNew, landStory = false)
            assertEquals(Screen.You, screenOf(nav.state.value, history))
        }

    @Test
    fun anEntrysButtonOpensItsScreen() =
        withNav(history = { historyOf(1_000) }) { nav, history, calls ->
            // "How it works" over the list: Back returns to it
            nav.openWhatsNew(WhatsNewList.New)
            nav.openFromWhatsNew(WhatsNewTarget.HowLandmarks)
            assertEquals(Screen.HowItWorks, screenOf(nav.state.value, history))
            assertEquals(HelpTopic.LANDMARKS, nav.state.value.howItWorksAt)
            nav.back(Screen.HowItWorks, landStory = false)
            assertEquals(Screen.WhatsNew, screenOf(nav.state.value, history))
            // Import too, which keeps its own state
            nav.openFromWhatsNew(WhatsNewTarget.Import)
            assertEquals("openImport", calls.calls.last())
            assertEquals(WhatsNewList.New, nav.state.value.whatsNew)
            // The others over the map, the You screen under the list gone
            nav.openWhatsNew(WhatsNewList.All)
            nav.openFromWhatsNew(WhatsNewTarget.Standings)
            assertEquals(NavState(leaderboard = true), nav.state.value)
            nav.openWhatsNew(WhatsNewList.New)
            nav.openFromWhatsNew(WhatsNewTarget.Landmarks)
            assertEquals(NavState(landmarks = true), nav.state.value)
            nav.openWhatsNew(WhatsNewList.New)
            nav.openFromWhatsNew(WhatsNewTarget.History)
            assertEquals(Screen.History, screenOf(nav.state.value, history))
            // From history's You screen: history closes under them too
            nav.openYou()
            nav.openWhatsNew(WhatsNewList.All)
            nav.openFromWhatsNew(WhatsNewTarget.Landmarks)
            assertFalse(history.open.value)
            assertEquals(Screen.Landmarks, screenOf(nav.state.value, history))
            // Left this way the list is not seen yet: its card stays
            assertFalse("leftWhatsNew" in calls.calls)
        }

    @Test
    fun devicesReturnToTheYouScreen() =
        withNav { nav, history, _ ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openDevices()
            assertEquals(Screen.Devices, screenOf(nav.state.value, history))
            assertTrue(NavigationController.handlesBack(Screen.Devices, landStory = false))
            nav.back(Screen.Devices, landStory = false)
            assertEquals(Screen.You, screenOf(nav.state.value, history))
            // Leaving the You screen leaves my devices too
            nav.openDevices()
            nav.closeYou()
            assertEquals(Screen.Leaderboard, screenOf(nav.state.value, history))
            nav.openYou()
            assertEquals(Screen.You, screenOf(nav.state.value, history))
        }

    @Test
    fun followedPlayersReturnToTheYouScreen() =
        withNav { nav, history, _ ->
            nav.openYou()
            nav.openFollowed()
            assertEquals(Screen.Followed, screenOf(nav.state.value, history))
            assertTrue(NavigationController.handlesBack(Screen.Followed, landStory = false))
            nav.back(Screen.Followed, landStory = false)
            assertEquals(Screen.You, screenOf(nav.state.value, history))
            nav.openFollowed()
            nav.closeYou()
            nav.openYou()
            assertEquals(Screen.You, screenOf(nav.state.value, history))
        }

    @Test
    fun aboutReturnsToTheYouScreen() =
        withNav { nav, history, _ ->
            nav.openYou()
            nav.openAbout()
            assertEquals(Screen.About, screenOf(nav.state.value, history))
            nav.back(Screen.About, landStory = false)
            assertEquals(Screen.You, screenOf(nav.state.value, history))
        }

    @Test
    fun garminsSettingsReturnToWhereTheyWereOpened() =
        withNav { nav, history, calls ->
            // From the Run menu or the Import screen, which stays open under them
            nav.openImportSettings(SettingsPlace.Garmin)
            assertFalse("closeImport" in calls.calls)
            assertEquals(Screen.ImportSettings, screenOf(nav.state.value, history))
            assertEquals(SettingsPlace.Garmin, nav.state.value.importSettings)
            nav.back(Screen.ImportSettings, landStory = false)
            assertEquals(NavState(), nav.state.value)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun aLeaderboardRowOpensThePlayerOnTheMapAndBackLeavesIt() =
        withNav { nav, history, calls ->
            nav.openLeaderboard()
            nav.openPlayer("p2")
            // The leaderboard closed to the map, the view opened over it
            assertEquals(NavState(), nav.state.value)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            assertEquals(listOf("closeLand", "openPlayer:p2"), calls.calls)
            calls.calls.clear()
            // The view counts as a card on the map: Back closes it, then leaves the app
            assertTrue(NavigationController.handlesBack(Screen.Map, landStory = true))
            nav.back(Screen.Map, landStory = true)
            assertEquals(listOf("closeLand"), calls.calls)
            assertFalse(NavigationController.handlesBack(Screen.Map, landStory = false))
        }

    @Test
    fun theLandmarksScreenOpensFromTheMapAndBackReturnsThere() =
        withNav { nav, history, calls ->
            nav.openLandmarks()
            assertEquals(Screen.Landmarks, screenOf(nav.state.value, history))
            assertEquals(listOf("closeLand"), calls.calls)
            assertTrue(NavigationController.handlesBack(Screen.Landmarks, landStory = false))
            nav.back(Screen.Landmarks, landStory = false)
            assertEquals(NavState(), nav.state.value)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun backOnAProposalShownOnTheMapClosesItAndKeepsTheListOpen() =
        withNav { nav, history, calls ->
            nav.openLandmarks()
            calls.calls.clear()
            assertTrue(NavigationController.handlesBack(Screen.Proposal, landStory = false))
            nav.back(Screen.Proposal, landStory = false)
            // The view is one of the cards over the map: it closes with them, the list under it stays
            assertEquals(listOf("closeLand"), calls.calls)
            assertEquals(NavState(landmarks = true), nav.state.value)
            assertEquals(Screen.Landmarks, screenOf(nav.state.value, history))
        }

    @Test
    fun aProposalsNotificationOpensTheLandmarksOverEverythingAndBackGoesToTheMap() =
        withNav(history = { historyOf(1_000) }) { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openMyRuns()
            nav.openRunDetail("r1")
            nav.openHistory()
            calls.calls.clear()
            nav.openOtherRunFromNotice("r9")
            assertEquals(NavState(runDetail = RunTarget.Other("r9")), nav.state.value)
            assertFalse(history.open.value)
            // An import's run: the import settings left open close too
            nav.openHistory()
            nav.openImportSettings(SettingsPlace.Garmin)
            nav.openRunFromNotice("r2")
            assertEquals(NavState(runDetail = RunTarget.Mine("r2")), nav.state.value)
            assertFalse(history.open.value)
            nav.openHistory()
            calls.calls.clear()
            nav.openLandmarksFromNotice()
            assertEquals(NavState(landmarks = true), nav.state.value)
            assertFalse(history.open.value)
            assertEquals(Screen.Landmarks, screenOf(nav.state.value, history))
            assertEquals(listOf("closeImport", "closeLand", "leftRunDetail", "leftMyRuns"), calls.calls)
            nav.back(Screen.Landmarks, landStory = false)
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun aReactionsNotificationClearsTheWayToTheMap() =
        withNav(history = { historyOf(1_000) }) { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openHistory()
            calls.calls.clear()
            nav.openMapFromNotice()
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
            assertEquals(listOf("closeImport", "closeLand", "leftRunDetail", "leftMyRuns"), calls.calls)
        }

    @Test
    fun aProposalsNotificationIsIgnoredBeforeJoining() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val history = HistoryController(scope, { 0L }, { HistoryIndex.EMPTY }, { true })
            val calls = Calls()
            val nav = NavigationController(history, { false }, calls, joined = { false })
            nav.openLandmarksFromNotice()
            assertEquals(NavState(), nav.state.value)
            assertTrue(calls.calls.isEmpty())
            scope.cancel()
        }

    @Test
    fun aSkippedGarminRunsNotificationOpensImportOverEverythingAndBackGoesToTheMap() =
        withNav(history = { historyOf(1_000) }) { nav, history, calls ->
            nav.openLeaderboard()
            nav.openYou()
            nav.openHowItWorks()
            nav.openMyRuns()
            nav.openRunDetail("r1")
            nav.openHistory()
            calls.calls.clear()
            nav.openImportFromNotice()
            // Nothing is left open under Import, "How it works" (which would show above it) included
            assertEquals(NavState(), nav.state.value)
            assertFalse(history.open.value)
            assertEquals(listOf("leftRunDetail", "leftMyRuns", "openImport"), calls.calls)
            nav.back(Screen.Import, landStory = false)
            assertEquals("closeImport", calls.calls.last())
            assertEquals(Screen.Map, screenOf(nav.state.value, history))
        }

    @Test
    fun aSkippedGarminRunsNotificationIsIgnoredBeforeJoining() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            val history = HistoryController(scope, { 0L }, { HistoryIndex.EMPTY }, { true })
            val calls = Calls()
            val nav = NavigationController(history, { false }, calls, joined = { false })
            nav.openImportFromNotice()
            assertEquals(NavState(), nav.state.value)
            assertTrue(calls.calls.isEmpty())
            scope.cancel()
        }
}
