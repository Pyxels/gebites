package de.gebites.app.feedback

import de.gebites.app.account.Identity
import de.gebites.app.run.RecordingState
import de.gebites.app.sync.SyncFailure
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.AgingSoonUi
import de.gebites.app.ui.DisputeConfirmUi
import de.gebites.app.ui.HistoryUi
import de.gebites.app.ui.InterruptedRunUi
import de.gebites.app.ui.UiMessage
import de.gebites.app.ui.UiState
import de.gebites.app.ui.emptyRunDetail
import de.gebites.app.ui.landStory
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals

class TrailTest {
    private var now = 0L
    private val me = Identity("https://g.example", "p1", "token", "Ann", 0)
    private val map = UiState(identity = me)

    private fun recording(paused: Boolean = false) =
        RecordingState.Recording("r1", 0, emptyList(), 0.0, pausedAtMs = if (paused) 5 else null)

    private fun view(ui: UiState) = trailView(ui, myRunsConfirm = false, backgroundNotice = false)

    @Test
    fun keepsTheNewestLinesWhileOn() {
        val trail = FeedbackTrail { now++ }
        trail.record(TrailEvent.Start("map"))
        assertEquals(emptyList(), trail.snapshot())
        trail.on(true)
        repeat(60) { trail.record(TrailEvent.Run("recording")) }
        trail.record(TrailEvent.Shown(false))
        val lines = trail.snapshot()
        assertEquals(50, lines.size)
        assertEquals("app hidden", lines.last().what)
        assertEquals(60L, lines.last().atMs)
        trail.on(false)
        assertEquals(emptyList(), trail.snapshot())
        trail.record(TrailEvent.Shown(true))
        assertEquals(emptyList(), trail.snapshot())
    }

    @Test
    fun lines() {
        assertEquals("start: map", TrailEvent.Start("map").line())
        assertEquals("screen: map to standings", TrailEvent.ScreenChange("map", "standings").line())
        assertEquals("dialog: dispute opened", TrailEvent.Dialog("dispute", true).line())
        assertEquals("dialog: dispute closed", TrailEvent.Dialog("dispute", false).line())
        assertEquals("run: paused", TrailEvent.Run("paused").line())
        assertEquals("sync: offline", TrailEvent.Sync("offline").line())
        assertEquals("message: TooShort", TrailEvent.Message("TooShort").line())
        assertEquals("app shown", TrailEvent.Shown(true).line())
        assertEquals("feedback: sent", TrailEvent.Feedback("sent").line())
    }

    @Test
    fun eventsOfChanges() {
        val start = view(map)
        assertEquals(listOf(TrailEvent.Start("map")), trailEvents(null, start))
        assertEquals(listOf(TrailEvent.Start("first-start")), trailEvents(null, view(UiState())))
        assertEquals(emptyList(), trailEvents(start, start))

        val standings = view(map.copy(leaderboardOpen = true))
        assertEquals(listOf(TrailEvent.ScreenChange("map", "standings")), trailEvents(start, standings))
        // My runs opened over the You screen closes back to it
        val you = view(map.copy(leaderboardOpen = true, youOpen = true))
        assertEquals(listOf(TrailEvent.ScreenChange("standings", "you")), trailEvents(standings, you))
        val myRuns = view(map.copy(leaderboardOpen = true, youOpen = true, myRunsOpen = true))
        assertEquals(listOf(TrailEvent.ScreenChange("my-runs", "you")), trailEvents(myRuns, you))
        // A run's detail opens over My runs and closes back to it; Delete asks there too
        val detailUi =
            map.copy(
                leaderboardOpen = true,
                youOpen = true,
                myRunsOpen = true,
                runDetail = emptyRunDetail(),
            )
        val detail = view(detailUi)
        assertEquals(listOf(TrailEvent.ScreenChange("my-runs", "run-detail")), trailEvents(myRuns, detail))
        assertEquals(listOf(TrailEvent.ScreenChange("run-detail", "my-runs")), trailEvents(detail, myRuns))
        val deleting = trailView(detailUi, myRunsConfirm = true, backgroundNotice = false)
        assertEquals(listOf(TrailEvent.Dialog("delete-run", true)), trailEvents(detail, deleting))

        // An outdated app: the block, but a run being recorded still comes first
        val v = AppVersion(0, 4, 0)
        val blocked = map.copy(update = Verdict.UpdateRequired(v, v))
        assertEquals(listOf(TrailEvent.ScreenChange("map", "update-required")), trailEvents(start, view(blocked)))
        assertEquals("run", view(blocked.copy(recording = recording())).screen)
        assertEquals("map", view(map.copy(update = Verdict.UpdateAvailable(v))).screen)

        val dispute = view(map.copy(disputeConfirm = DisputeConfirmUi(3, null)))
        assertEquals(listOf(TrailEvent.Dialog("dispute", true)), trailEvents(start, dispute))
        assertEquals(listOf(TrailEvent.Dialog("dispute", false)), trailEvents(dispute, start))
        val land = view(map.copy(landStory = landStory()))
        assertEquals(listOf(TrailEvent.Dialog("land", true)), trailEvents(start, land))
        assertEquals(listOf(TrailEvent.Dialog("land", false)), trailEvents(land, start))
        assertEquals(setOf("run-menu"), view(map.copy(runMenuOpen = true)).dialogs)
        assertEquals(setOf("aging"), view(map.copy(aging = AgingSoonUi(open = true))).dialogs)
        // Kept under a run detail opened from it, but not shown there
        assertEquals(setOf(), view(detailUi.copy(landStory = landStory())).dialogs)
        // History over the map, with a land story at the time shown
        val past = map.copy(history = HistoryUi(0, 0, 0, emptyList(), false, null, emptyList()))
        assertEquals(listOf(TrailEvent.ScreenChange("map", "history")), trailEvents(start, view(past)))
        assertEquals(setOf("land"), view(past.copy(landStory = landStory())).dialogs)
        val notice = trailView(map, myRunsConfirm = false, backgroundNotice = true)
        assertEquals(listOf(TrailEvent.Dialog("background", true)), trailEvents(start, notice))

        val run = view(map.copy(recording = recording()))
        assertEquals(
            listOf(TrailEvent.ScreenChange("map", "run"), TrailEvent.Run("recording")),
            trailEvents(start, run),
        )
        val paused = view(map.copy(recording = recording(paused = true)))
        assertEquals(listOf(TrailEvent.Run("paused")), trailEvents(run, paused))
        // "Run interrupted" asks over the Run screen; left over without a run it is no dialog
        val question = InterruptedRunUi(stoppedAtMs = 0)
        val asking = view(map.copy(recording = recording(), interruptedRun = question))
        assertEquals(listOf(TrailEvent.Dialog("run-interrupted", true)), trailEvents(run, asking))
        assertEquals(listOf(TrailEvent.Dialog("run-interrupted", false)), trailEvents(asking, run))
        assertEquals(setOf(), view(map.copy(interruptedRun = question)).dialogs)

        // The sync every minute does not show; going offline does
        val running = view(map.copy(syncStatus = SyncStatus.Running))
        assertEquals(emptyList(), trailEvents(start, running))
        assertEquals(emptyList(), trailEvents(running, start))
        val offline = view(map.copy(syncStatus = SyncStatus.Failed(SyncFailure.Network, 1)))
        assertEquals(listOf(TrailEvent.Sync("failed-network")), trailEvents(running, offline))
        assertEquals(listOf(TrailEvent.Sync("ok")), trailEvents(offline, start))

        val message = view(map.copy(message = UiMessage.LandTaken(listOf("Bob"), 10.0, 1)))
        assertEquals(listOf(TrailEvent.Message("LandTaken")), trailEvents(start, message))
        assertEquals(emptyList(), trailEvents(message, start))
    }
}
