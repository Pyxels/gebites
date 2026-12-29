package de.gebites.app.ui

import de.gebites.app.whatsnew.WhatsNewTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The run a detail shows: my run saved on this phone ([Mine], by its id there) or any player's run the world
 * knows ([Other], by the server's run id; mine too when this phone does not have it).
 */
sealed interface RunTarget {
    val id: String

    data class Mine(
        override val id: String,
    ) : RunTarget

    data class Other(
        override val id: String,
    ) : RunTarget
}

/** A section the import settings can open at. */
enum class SettingsPlace { Garmin, Polar }

/**
 * The screens opened on top of the map: the leaderboard, the You screen (from my badge), the Run menu, "My runs" (from
 * it), the Landmarks screen and a run's detail ([runDetail], from "My runs", a land story or a tap on land while
 * a detail shows; [alreadyImportedId] when an import of a run imported already opened it). Import, history, the
 * summary, the land story and a proposal shown on the map keep their own state; see [UiState.screen] for which one
 * shows.
 */
data class NavState(
    /** What the Run button opens, a sheet over the map: each of its entries closes it. */
    val runMenu: Boolean = false,
    val leaderboard: Boolean = false,
    /** The You screen, from my badge; Back returns to the map or history. */
    val you: Boolean = false,
    val myRuns: Boolean = false,
    val runDetail: RunTarget? = null,
    val alreadyImportedId: String? = null,
    /** The past season the leaderboard opened at (expanded and scrolled to), like "2026-11"; null for the top. */
    val standingsSeason: String? = null,
    /** Goes up each time the open leaderboard is sent to a past season, also to the same one again. */
    val standingsJump: Int = 0,
    /** "How it works", from the You screen, the header's month, the map's first card, the leaderboard or a recap; Back returns there. */
    val howItWorks: Boolean = false,
    /** The section "How it works" opened at (the leaderboard's (i): points and seasons, a recap's: the awards); null for the top. */
    val howItWorksAt: HelpTopic? = null,
    /** The What's new list, from the map's card (the new entries) or the You screen (all); null when closed. Back returns there. */
    val whatsNew: WhatsNewList? = null,
    /** The Landmarks screen, from the map's Landmarks button or a proposal's notification; Back returns to the map. */
    val landmarks: Boolean = false,
    /** My devices, from the You screen; Back returns there. */
    val devices: Boolean = false,
    /** Whom I follow, from the You screen; Back returns there. */
    val followed: Boolean = false,
    /** The version, licences and map data, from the You screen; Back returns there. */
    val about: Boolean = false,
    /** The import settings, opened at that section from the Run menu or the Import screen; Back returns there. */
    val importSettings: SettingsPlace? = null,
    /** The season ("2026-11") whose recap is open over the map or the leaderboard; Back returns there. */
    val recap: String? = null,
    /** The open recap tells its story first: when it opened by itself or from its notification, or was asked to. */
    val recapStory: Boolean = false,
    /** The recap the leaderboard was opened from (its standings, the recap over the map): Back returns there. */
    val recapUnder: String? = null,
) {
    /** The id of my run whose detail shows, null when none or another player's. */
    val runDetailId: String? get() = (runDetail as? RunTarget.Mine)?.id

    /** The server's id of the other player's run whose detail shows, null when none or mine. */
    val otherRunId: String? get() = (runDetail as? RunTarget.Other)?.id
}

/** What leaving or opening a screen does to the features that keep their own state. */
interface NavigationHooks {
    /**
     * The land story, the player view and the landmark card close, and picking a landmark spot (on the way to any
     * screen but a run detail opened from the story; Back on the map). A proposal shown on the map from the Landmarks
     * screen closes with them (Back there returns to the list under it).
     */
    fun closeLand()

    /** Back while picking a landmark spot: its sheet closes, else picking. */
    fun backFromPicking()

    /** The player view of [playerId] opens over the map (from a row of the leaderboard). */
    fun openPlayer(playerId: String)

    fun dismissSummary()

    fun closeImport()

    /** The Import screen opens (from a notification; the land story and the cards over the map close with it). */
    fun openImport()

    /** A run detail closed: its delete question and "Ran with someone?" go with it. */
    fun leftRunDetail()

    /** "My runs" closed: its delete question goes with it. */
    fun leftMyRuns()

    /** The What's new list closed: its entries are seen. */
    fun leftWhatsNew()
}

/**
 * Opens and closes the screens of [NavState] and history, and decides what Back does on each screen ([back]): each
 * screen closes back to the next one open, so Back from "My runs" opened in the Run menu returns there, and Back
 * from a run's detail to "My runs" (or to history, when it was opened from a land story there). Main thread only.
 */
class NavigationController(
    private val history: HistoryController,
    private val hasHistory: () -> Boolean,
    private val hooks: NavigationHooks,
    /** Whether this phone has joined; a notification's link means nothing on First start. */
    private val joined: () -> Boolean = { true },
) {
    private val mutableState = MutableStateFlow(NavState())

    val state: StateFlow<NavState> = mutableState.asStateFlow()

    /** The Run menu over the map; a land story or a player's card under it closes. */
    fun openRunMenu() {
        mutableState.update { it.copy(runMenu = true) }
        hooks.closeLand()
    }

    fun closeRunMenu() {
        mutableState.update { it.copy(runMenu = false) }
    }

    fun openLeaderboard() {
        mutableState.update { it.copy(leaderboard = true, standingsSeason = null, standingsJump = 0) }
        hooks.closeLand()
    }

    /**
     * The leaderboard at the past season [seasonKey] (the season wrap-up, "provisional"): that season expanded. Every
     * other screen of [NavState], Import and history close, so Back returns to the map.
     */
    fun openStandings(seasonKey: String) {
        history.close()
        mutableState.update {
            NavState(
                leaderboard = true,
                standingsSeason = seasonKey,
                standingsJump = if (it.leaderboard) it.standingsJump + 1 else 0,
            )
        }
        hooks.closeImport()
        hooks.closeLand()
        hooks.leftRunDetail()
        hooks.leftMyRuns()
    }

    /**
     * The recap of the final season [seasonKey] (by itself on the map with its [story], or from the leaderboard at its
     * overview): Back returns there.
     */
    fun openRecap(
        seasonKey: String,
        story: Boolean = false,
    ) {
        mutableState.update { it.copy(recap = seasonKey, recapStory = story) }
        hooks.closeLand()
    }

    /** The open recap's story plays, or ends in its overview. */
    fun showRecapStory(play: Boolean) {
        mutableState.update { it.copy(recapStory = play && it.recap != null) }
    }

    /**
     * The recap of [seasonKey] from its notification: over everything, as [openStandings], so Back returns to the map.
     * Ignored before joining (First start).
     */
    fun openRecapFromNotice(seasonKey: String) {
        if (!joined()) return
        history.close()
        mutableState.value = NavState(recap = seasonKey, recapStory = true)
        hooks.closeImport()
        hooks.closeLand()
        hooks.leftRunDetail()
        hooks.leftMyRuns()
    }

    fun closeRecap() {
        mutableState.update { it.copy(recap = null, recapStory = false) }
    }

    /** The recap of [seasonKey] cannot be had: it closes, unless another one is open by now. */
    fun dropRecap(seasonKey: String) {
        mutableState.update { if (it.recap == seasonKey) it.copy(recap = null, recapStory = false) else it }
    }

    /**
     * "November standings" on a recap: opened from the leaderboard, back there with that month expanded; else the
     * leaderboard at that month over the map, and Back from it returns to the recap.
     */
    fun openRecapStandings(seasonKey: String) {
        val from = mutableState.value
        if (from.leaderboard) {
            mutableState.update {
                it.copy(recap = null, standingsSeason = seasonKey, standingsJump = it.standingsJump + 1)
            }
        } else {
            openStandings(seasonKey)
            mutableState.update { it.copy(recapUnder = from.recap) }
        }
    }

    /** Back and the leaderboard's close: to the recap it was opened from ([NavState.recapUnder]), else the map. */
    fun closeLeaderboard() {
        mutableState.update {
            it.copy(
                leaderboard = false,
                standingsSeason = null,
                standingsJump = 0,
                recap = it.recap ?: it.recapUnder,
                recapUnder = null,
            )
        }
    }

    /**
     * A row of the leaderboard (or "Show my land" on a recap): the leaderboard closes to the map with the player view
     * of [playerId] (my own row too); Back then leaves the view on the map.
     */
    fun openPlayer(playerId: String) {
        mutableState.update {
            it.copy(leaderboard = false, standingsSeason = null, standingsJump = 0, recapUnder = null)
        }
        hooks.openPlayer(playerId)
    }

    /** The Landmarks screen from the map: the proposals to vote on, the landmarks and my proposals. */
    fun openLandmarks() {
        mutableState.update { it.copy(landmarks = true) }
        hooks.closeLand()
    }

    /**
     * The Landmarks screen from a proposal's notification: over everything, as [openStandings] (every other screen of
     * [NavState], Import and history close), so Back returns to the map. Ignored before joining (First start).
     */
    fun openLandmarksFromNotice() = overEverything(NavState(landmarks = true))

    /** The bare map, for the landmark card a reaction's notification opens; as [openLandmarksFromNotice]. */
    fun openMapFromNotice() = overEverything(NavState())

    /**
     * No screen of [NavState] and no history over the map. For decisions as they stand: [UiState.screen] comes a moment
     * later, and stands still while the app is in the background.
     */
    val onMap: Boolean get() = mutableState.value == NavState() && !history.open.value

    private fun overEverything(state: NavState) {
        if (!joined()) return
        history.close()
        mutableState.value = state
        hooks.closeImport()
        hooks.closeLand()
        hooks.leftRunDetail()
        hooks.leftMyRuns()
    }

    /**
     * The detail of run [runId] of a followed player from its notification: over everything, as
     * [openLandmarksFromNotice], so Back returns to the map. Ignored before joining (First start).
     */
    fun openOtherRunFromNotice(runId: String) {
        if (!joined()) return
        closeRunToMap()
        openRun(RunTarget.Other(runId))
    }

    fun closeLandmarks() {
        mutableState.update { it.copy(landmarks = false) }
    }

    /**
     * The Import screen from a skipped Garmin activity's notification: over everything, as [openLandmarksFromNotice]
     * (every screen of [NavState] and history close), so Back returns to the map. Ignored before joining (First start).
     */
    fun openImportFromNotice() {
        if (!joined()) return
        history.close()
        mutableState.value = NavState()
        hooks.leftRunDetail()
        hooks.leftMyRuns()
        hooks.openImport()
    }

    /** The You screen, opened from my badge on the map or in history; Back returns there. */
    fun openYou() {
        history.stop()
        mutableState.update { it.copy(you = true) }
        hooks.closeLand()
    }

    fun closeYou() {
        mutableState.update { it.copy(you = false, devices = false, followed = false, about = false) }
    }

    /** The version, licences and map data, from the You screen: Back returns there. */
    fun openAbout() {
        mutableState.update { it.copy(about = true) }
    }

    fun closeAbout() {
        mutableState.update { it.copy(about = false) }
    }

    /** Garmin or Polar ([place]) in the import settings, over the map (the Run menu) or the Import screen. */
    fun openImportSettings(place: SettingsPlace) {
        mutableState.update { it.copy(importSettings = place) }
        hooks.closeLand()
    }

    fun closeImportSettings() {
        mutableState.update { it.copy(importSettings = null) }
    }

    /** My devices, from the You screen: Back returns there. */
    fun openDevices() {
        mutableState.update { it.copy(devices = true) }
    }

    fun closeDevices() {
        mutableState.update { it.copy(devices = false) }
    }

    /** Whom I follow, from the You screen: Back returns there. */
    fun openFollowed() {
        mutableState.update { it.copy(followed = true) }
    }

    fun closeFollowed() {
        mutableState.update { it.copy(followed = false) }
    }

    /** "How it works" over the screen it was opened from (the map, the You screen, the leaderboard or a recap). */
    fun openHowItWorks(at: HelpTopic? = null) {
        mutableState.update { it.copy(howItWorks = true, howItWorksAt = at) }
        hooks.closeLand()
    }

    fun closeHowItWorks() {
        mutableState.update { it.copy(howItWorks = false, howItWorksAt = null) }
    }

    /** The What's new [list], over the map (its card) or the You screen. */
    fun openWhatsNew(list: WhatsNewList) {
        mutableState.update { it.copy(whatsNew = list) }
        hooks.closeLand()
    }

    fun closeWhatsNew() {
        mutableState.update { it.copy(whatsNew = null) }
        hooks.leftWhatsNew()
    }

    /**
     * An entry's button on the What's new list. "How it works" and Import open over the list, so Back returns to it. The
     * other screens take its place over the map (the You screen and history under it close too); the list is not left as
     * seen then, so its card is still on the map after.
     */
    fun openFromWhatsNew(target: WhatsNewTarget) {
        val topic = target.howItWorks
        when {
            topic != null -> {
                openHowItWorks(topic)
            }

            target == WhatsNewTarget.Import -> {
                hooks.openImport()
            }

            else -> {
                // The You screen may have been opened from history
                history.close()
                mutableState.value = NavState()
                when (target) {
                    WhatsNewTarget.Standings -> openLeaderboard()
                    WhatsNewTarget.Landmarks -> openLandmarks()
                    else -> openHistory()
                }
            }
        }
    }

    /** "My runs": the saved runs, newest first, with their status. */
    fun openMyRuns() {
        mutableState.update { it.copy(myRuns = true) }
        hooks.closeLand()
    }

    fun closeMyRuns() {
        mutableState.update { it.copy(myRuns = false, runDetail = null) }
        hooks.leftMyRuns()
    }

    /**
     * My run's detail, from "My runs", an import or a land story: Back returns there. From an import of a run imported
     * already it says so ([alreadyImported]).
     */
    fun openRunDetail(
        runId: String,
        alreadyImported: Boolean = false,
    ) {
        history.stop()
        mutableState.update {
            it.copy(runDetail = RunTarget.Mine(runId), alreadyImportedId = runId.takeIf { alreadyImported })
        }
    }

    /**
     * My run's detail from the notification of its import: over everything, as [openStandings], so Back returns to the
     * map. Ignored before joining (First start).
     */
    fun openRunFromNotice(runId: String) {
        if (!joined()) return
        closeRunToMap()
        openRunDetail(runId)
    }

    /** The detail of [target] (mine or another player's run), from a land story: Back returns there. */
    fun openRun(target: RunTarget) {
        when (target) {
            is RunTarget.Mine -> {
                openRunDetail(target.id)
            }

            is RunTarget.Other -> {
                history.stop()
                mutableState.update { it.copy(runDetail = target, alreadyImportedId = null) }
            }
        }
    }

    /**
     * Land tapped while a run's detail shows: the detail of [target] replaces it, so Back still returns to where the
     * first run was opened from. Nothing when no detail shows or [target] is the run shown.
     */
    fun hopToRun(target: RunTarget) {
        val shown = mutableState.value.runDetail ?: return
        if (shown.id == target.id) return
        mutableState.update { it.copy(runDetail = target, alreadyImportedId = null) }
        hooks.leftRunDetail()
    }

    /** Back on a run's detail: it closes to where it was opened from. */
    fun closeRunDetail() {
        mutableState.update { it.copy(runDetail = null, alreadyImportedId = null) }
        hooks.leftRunDetail()
    }

    /**
     * The X on a run's detail: straight to the map, whatever it was opened from. Every other screen of [NavState],
     * Import, history and the cards over the map close too.
     */
    fun closeRunToMap() {
        history.close()
        mutableState.value = NavState()
        hooks.closeImport()
        hooks.closeLand()
        hooks.leftRunDetail()
        hooks.leftMyRuns()
    }

    /**
     * The run of the open detail is gone (deleted): the detail is forgotten, unless another one opened meanwhile. Unlike
     * the rest of this class it may be called from any thread (the run detail flows call it on Dispatchers.Default), so
     * it must stay a pure compare-and-set on [state]: no hooks, no other state.
     */
    fun forgetRunDetail(target: RunTarget) {
        mutableState.update { if (it.runDetail == target) it.copy(runDetail = null) else it }
    }

    /** [forgetRunDetail] of my run [runId]. */
    fun forgetRunDetail(runId: String) = forgetRunDetail(RunTarget.Mine(runId))

    /** History from the map: it starts at now; nothing without a claim. */
    fun openHistory() {
        if (!hasHistory()) return
        hooks.closeLand()
        history.open()
    }

    /** "Back to now" and Back: Play stops, the land story closes, and the map shows now again. */
    fun closeHistory() {
        val wasOpen = history.open.value
        history.close()
        if (wasOpen) hooks.closeLand()
    }

    /**
     * Back on [screen] (with a land story or, on the map, a player view or landmark card open: [landStory]); only
     * called where [handlesBack] says so. A proposal shown on the map closes to the Landmarks screen, which stays
     * open under it.
     */
    fun back(
        screen: Screen,
        landStory: Boolean,
    ) {
        when (screen) {
            is Screen.Summary -> hooks.dismissSummary()
            Screen.Import -> hooks.closeImport()
            is Screen.RunDetail, is Screen.OtherRunDetail -> closeRunDetail()
            Screen.MyRuns -> closeMyRuns()
            Screen.You -> closeYou()
            Screen.About -> closeAbout()
            Screen.ImportSettings -> closeImportSettings()
            Screen.Devices -> closeDevices()
            Screen.Followed -> closeFollowed()
            Screen.HowItWorks -> closeHowItWorks()
            Screen.WhatsNew -> closeWhatsNew()
            Screen.Recap -> closeRecap()
            Screen.Leaderboard -> closeLeaderboard()
            Screen.Landmarks -> closeLandmarks()
            Screen.Proposal -> hooks.closeLand()
            Screen.History -> if (landStory) hooks.closeLand() else closeHistory()
            Screen.Map -> if (landStory) hooks.closeLand()
            Screen.PickLandmark -> hooks.backFromPicking()
            Screen.Run, Screen.FirstStart, Screen.UpdateRequired -> Unit
        }
    }

    companion object {
        /**
         * Whether the app handles Back on [screen]: everywhere but on the Run screen, First start, "Update required"
         * and the plain map (there the system's Back leaves the app); on the map while a land story, a player view or a
         * landmark card is open ([landStory]) it closes.
         */
        fun handlesBack(
            screen: Screen,
            landStory: Boolean,
        ): Boolean =
            when (screen) {
                Screen.Map -> landStory
                Screen.Run, Screen.FirstStart, Screen.UpdateRequired -> false
                else -> true
            }
    }
}
