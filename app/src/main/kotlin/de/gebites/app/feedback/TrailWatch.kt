package de.gebites.app.feedback

import de.gebites.app.run.RecordingState
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.Screen
import de.gebites.app.ui.UiState
import java.util.Locale

/** What the trail watches of the screens, in its fixed words. */
data class TrailView(
    val screen: String,
    val dialogs: Set<String>,
    val run: String,
    val sync: String,
    /** The kind of the notice showing, null when none. */
    val message: String?,
)

/** The screen in the trail's and the report's words. */
fun Screen.trailName(): String =
    when (this) {
        Screen.Map -> "map"
        Screen.Run -> "run"
        is Screen.Summary -> "summary"
        Screen.Leaderboard -> "standings"
        Screen.History -> "history"
        Screen.Import -> "import"
        Screen.MyRuns -> "my-runs"
        is Screen.RunDetail -> "run-detail"
        is Screen.OtherRunDetail -> "other-run-detail"
        Screen.You -> "you"
        Screen.About -> "about"
        Screen.ImportSettings -> "import-settings"
        Screen.Devices -> "devices"
        Screen.Followed -> "followed-players"
        Screen.HowItWorks -> "how-it-works"
        Screen.WhatsNew -> "whats-new"
        Screen.Landmarks -> "landmarks"
        Screen.Proposal -> "proposal"
        Screen.PickLandmark -> "pick-landmark"
        Screen.FirstStart -> "first-start"
        Screen.UpdateRequired -> "update-required"
        Screen.Recap -> "recap"
    }

/** The run state in the trail's words: idle, recording or paused. */
fun RecordingState.trailName(): String =
    when (this) {
        RecordingState.Idle -> "idle"
        is RecordingState.Recording -> if (paused) "paused" else "recording"
    }

/**
 * The sync in the trail's words. Idle and Running are both ok, so the sync every minute does not fill the trail; a
 * failure says its class ("failed-network", "failed-server", "failed-refused", "failed-unexpected").
 */
fun SyncStatus.trailName(): String =
    when (this) {
        SyncStatus.Idle, SyncStatus.Running -> "ok"
        is SyncStatus.Failed -> "failed-" + reason.name.lowercase(Locale.ROOT)
        SyncStatus.Unauthorized -> "unauthorized"
    }

/**
 * What the trail sees of [ui]: the dialogs it names are the ones the state knows; [myRunsConfirm] (delete a run) and
 * [backgroundNotice] live outside [UiState]. A message counts by its kind only, never its content (names).
 */
fun trailView(
    ui: UiState,
    myRunsConfirm: Boolean,
    backgroundNotice: Boolean,
): TrailView {
    val screen = ui.screen
    val dialogs =
        buildSet {
            if (ui.disputeConfirm != null) add("dispute")
            if (ui.joinPrompt != null) add("join-request")
            if (ui.joinSheet != null) add("ran-with")
            if (myRunsConfirm && (screen == Screen.MyRuns || screen is Screen.RunDetail)) add("delete-run")
            if (ui.landStory != null && (screen == Screen.Map || screen == Screen.History)) add("land")
            if (ui.runMenuOpen && screen == Screen.Map) add("run-menu")
            if (ui.aging.open && screen == Screen.Map) add("aging")
            if (backgroundNotice) add("background")
            if (ui.interruptedRun != null && screen == Screen.Run) add("run-interrupted")
        }
    return TrailView(
        screen = screen.trailName(),
        dialogs = dialogs,
        run = ui.recording.trailName(),
        sync = ui.syncStatus.trailName(),
        message = ui.message?.let { it::class.simpleName },
    )
}

/** The trail lines for the change from [before] (null at the start) to [after]; none when nothing changed. */
fun trailEvents(
    before: TrailView?,
    after: TrailView,
): List<TrailEvent> =
    buildList {
        if (before == null) {
            add(TrailEvent.Start(after.screen))
            if (after.run != "idle") add(TrailEvent.Run(after.run))
            if (after.sync != "ok") add(TrailEvent.Sync(after.sync))
            after.dialogs.sorted().forEach { add(TrailEvent.Dialog(it, open = true)) }
            after.message?.let { add(TrailEvent.Message(it)) }
            return@buildList
        }
        if (before.screen != after.screen) add(TrailEvent.ScreenChange(before.screen, after.screen))
        (before.dialogs - after.dialogs).sorted().forEach { add(TrailEvent.Dialog(it, open = false)) }
        (after.dialogs - before.dialogs).sorted().forEach { add(TrailEvent.Dialog(it, open = true)) }
        if (before.run != after.run) add(TrailEvent.Run(after.run))
        if (before.sync != after.sync) add(TrailEvent.Sync(after.sync))
        if (after.message != null && after.message != before.message) add(TrailEvent.Message(after.message))
    }
