package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.run.ClaimState
import de.gebites.app.run.RunMeta
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.territory.World
import de.gebites.core.version.Verdict
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.MultiPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingTest {
    private val me = Identity("https://example.org", "p1", "t", "Me", 0)

    private val square: MultiPolygon =
        GeometryFactory().let { f ->
            val ring = listOf(0.0 to 0.0, 0.0 to 0.01, 0.01 to 0.01, 0.01 to 0.0, 0.0 to 0.0)
            f.createMultiPolygon(arrayOf(f.createPolygon(ring.map { (x, y) -> Coordinate(x, y) }.toTypedArray())))
        }

    private val run = RecordedRun("r1", 0L, 60_000L, 0.0, emptyList())

    /** The map with [myAreaM2] of land; by default loaded, synced and without a claim of mine ever. */
    private fun ui(
        myAreaM2: Double = 0.0,
        runs: List<RecordedRun> = emptyList(),
        pending: List<MultiPolygon> = emptyList(),
        loaded: Boolean = true,
        synced: Boolean = true,
        everClaimed: Boolean = false,
    ) = UiState(
        runs = runs.map(RunMeta::of),
        homeLoaded = loaded,
        territory = TerritoryRender("", "", emptyList(), myAreaM2, version = if (loaded) 1 else -1),
        pendingLand = pending,
        identity = me,
        synced = synced,
        everClaimed = everClaimed,
    )

    @Test
    fun theFirstCardShowsForANewPlayerOnceLoadedAndSynced() {
        assertTrue(ui().showsWelcome)
    }

    @Test
    fun eachGateAloneHidesTheFirstCard() {
        // Still loading: it would flash for a player who has land
        assertFalse(ui(loaded = false).showsWelcome)
        // No sync yet: the log may not be the server's (a new phone after a handover)
        assertFalse(ui(synced = false).showsWelcome)
        // A claim of mine in the log, even with all its land taken since
        assertFalse(ui(everClaimed = true).showsWelcome)
        // Land of mine (shared land included)
        assertFalse(ui(myAreaM2 = 1_000.0).showsWelcome)
        // A run waiting to upload with land
        assertFalse(ui(runs = listOf(run), pending = listOf(square)).showsWelcome)
    }

    @Test
    fun aRunWithoutALoopKeepsTheFirstCard() {
        // Saved, uploaded or not, but it claims nothing: still no land
        assertTrue(ui(runs = listOf(run)).showsWelcome)
        assertTrue(ui(runs = listOf(run), pending = listOf(Geo.EMPTY)).showsWelcome)
    }

    @Test
    fun importStandsOutWhileIHoldNoLand() {
        assertTrue(ui().importInvites)
        // Unlike the first card, also for a player whose land was all taken
        assertTrue(ui(everClaimed = true).importInvites)
        assertTrue(ui(runs = listOf(run), pending = listOf(Geo.EMPTY)).importInvites)
        // Land of mine, uploaded or waiting
        assertFalse(ui(myAreaM2 = 1_000.0).importInvites)
        assertFalse(ui(runs = listOf(run), pending = listOf(square)).importInvites)
        // Not before the land is known: it would flash for a player who has some
        assertFalse(ui(loaded = false).importInvites)
        assertFalse(ui(synced = false).importInvites)
    }

    @Test
    fun aClaimCountsUnlessItsRunWasDeleted() {
        val mine = ClaimDto(1, "p1", "r1", 0L, emptyList())
        val theirs = ClaimDto(2, "p2", "r2", 0L, emptyList())

        fun log(
            vararg claims: ClaimDto,
            retracted: Set<Long> = emptySet(),
        ) = ClaimState(claims.toList(), World().territory.snapshot(), emptyMap(), emptyList(), 1, retracted = retracted)
        assertTrue(everClaimed(log(mine, theirs), "p1"))
        assertFalse(everClaimed(log(theirs), "p1"))
        assertFalse(everClaimed(log(mine, retracted = setOf(1)), "p1"))
        assertFalse(everClaimed(log(mine), null))
    }

    @Test
    fun theFirstCardIsTheLeastImportantNotice() {
        val notices = mapNotices(false, Verdict.Ok, null, emptyList(), null, welcome = true)
        assertEquals(listOf(MapNotice.Welcome), notices)
        val withMessage =
            mapNotices(
                false,
                Verdict.Ok,
                PermissionProblem(openSettings = false),
                emptyList(),
                UiMessage.RunDeleted,
                welcome = true,
            )
        assertEquals(MapNotice.Welcome, withMessage.last())
        // The message and the permission show; the card waits behind "+1"
        assertEquals(2, foldedCount(withMessage))
    }

    @Test
    fun theFirstRunAsksForNotificationsOnce() {
        assertTrue(notificationAskBeforeRun(needed = true, decided = false))
        // Asked before (at a run or after an import): never again
        assertFalse(notificationAskBeforeRun(needed = true, decided = true))
        // Allowed already, or an Android without the permission
        assertFalse(notificationAskBeforeRun(needed = false, decided = false))
    }

    @Test
    fun notificationsAreAskedOnTheMapOnceLandOfMineShows() {
        // Joined, no land yet: not right after Join
        assertFalse(ui().notificationAskDue(needed = true, decided = false, otherDialog = false))
        assertTrue(ui(myAreaM2 = 1_000.0).notificationAskDue(needed = true, decided = false, otherDialog = false))
        assertTrue(
            ui(runs = listOf(run), pending = listOf(square))
                .notificationAskDue(needed = true, decided = false, otherDialog = false),
        )
        // A run waiting to upload that claims nothing is no claim
        assertFalse(
            ui(runs = listOf(run), pending = listOf(Geo.EMPTY))
                .notificationAskDue(needed = true, decided = false, otherDialog = false),
        )
    }

    @Test
    fun eachGateAloneHoldsTheMapNotificationAsk() {
        val land = ui(myAreaM2 = 1_000.0)
        val summary = RunSummary("r1", 0.0, 0, 0, RunClaimFacts(), emptyList(), status = SummaryStatus.Pending)
        assertTrue(land.notificationAskDue(needed = true, decided = false, otherDialog = false))
        assertFalse(land.copy(summary = summary).notificationAskDue(true, decided = false, otherDialog = false))
        assertFalse(land.copy(settingsOpen = true).notificationAskDue(true, decided = false, otherDialog = false))
        assertFalse(land.copy(howItWorksOpen = true).notificationAskDue(true, decided = false, otherDialog = false))
        assertFalse(land.copy(synced = false).notificationAskDue(true, decided = false, otherDialog = false))
        assertFalse(land.notificationAskDue(needed = true, decided = false, otherDialog = true))
        assertFalse(land.notificationAskDue(needed = true, decided = true, otherDialog = false))
        assertFalse(land.notificationAskDue(needed = false, decided = false, otherDialog = false))
    }

    /** The step machine with its remembered answer. */
    private class Ask(
        var decided: Boolean = false,
    ) {
        val ask = RunNotificationAsk(decided = { decided }, decide = { decided = true })
    }

    @Test
    fun notNowDecidesAndRuns() {
        val a = Ask()
        assertEquals(RunAskAction.Nothing, a.ask.run(needed = true))
        assertEquals(RunAskStep.Asking, a.ask.step.value)
        assertEquals(RunAskAction.Run, a.ask.notNow())
        assertTrue(a.decided)
        assertEquals(RunAskStep.Idle, a.ask.step.value)
        // The next run goes straight on
        assertEquals(RunAskAction.Run, a.ask.run(needed = true))
    }

    @Test
    fun allowAsksAndroidAndItsAnswerRuns() {
        val a = Ask()
        a.ask.run(needed = true)
        var launches = 0
        assertEquals(RunAskAction.Nothing, a.ask.allow { launches++ == 0 })
        assertTrue(a.decided)
        assertEquals(RunAskStep.WaitingForAndroid, a.ask.step.value)
        assertEquals(RunAskAction.Run, a.ask.answered())
        assertEquals(RunAskStep.Idle, a.ask.step.value)
        assertEquals(1, launches)
    }

    @Test
    fun dismissingCancelsTheRunUndecided() {
        val a = Ask()
        a.ask.run(needed = true)
        a.ask.dismiss()
        assertFalse(a.decided)
        assertEquals(RunAskStep.Idle, a.ask.step.value)
        // Nothing left to answer; the next Run asks again
        assertEquals(RunAskAction.Nothing, a.ask.notNow())
        assertEquals(RunAskAction.Nothing, a.ask.run(needed = true))
        assertEquals(RunAskStep.Asking, a.ask.step.value)
    }

    @Test
    fun belowAndroid13OrAllowedAlreadyRunsAtOnce() {
        val a = Ask()
        // needed is false below Android 13 and when allowed already
        assertEquals(RunAskAction.Run, a.ask.run(needed = false))
        assertFalse(a.decided)
        assertEquals(RunAskStep.Idle, a.ask.step.value)
    }

    @Test
    fun aFailedLaunchRunsAtOnce() {
        val a = Ask()
        a.ask.run(needed = true)
        assertEquals(RunAskAction.Run, a.ask.allow { false })
        assertTrue(a.decided)
        assertEquals(RunAskStep.Idle, a.ask.step.value)
        // No answer is waited for
        assertEquals(RunAskAction.Nothing, a.ask.answered())
    }

    @Test
    fun doubleTapsAndStrayAnswersDoNothing() {
        val a = Ask()
        a.ask.run(needed = true)
        // A second Run while the dialog is open
        assertEquals(RunAskAction.Nothing, a.ask.run(needed = true))
        var launches = 0
        a.ask.allow {
            launches++
            true
        }
        // A second Allow, a Run while Android asks
        assertEquals(RunAskAction.Nothing, a.ask.allow { error("launched twice") })
        assertEquals(RunAskAction.Nothing, a.ask.run(needed = true))
        assertEquals(1, launches)
        assertEquals(RunAskAction.Run, a.ask.answered())
        // The answer to the map's question (nothing waits here)
        assertEquals(RunAskAction.Nothing, a.ask.answered())
    }

    @Test
    fun theStepOutlivesTheActivity() {
        // The view model keeps the machine: an activity recreated while Android asks gets the answer and runs
        val a = Ask()
        a.ask.run(needed = true)
        a.ask.allow { true }
        val recreated = a.ask
        assertEquals(RunAskStep.WaitingForAndroid, recreated.step.value)
        assertEquals(RunAskAction.Run, recreated.answered())
    }
}
