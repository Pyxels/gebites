package de.gebites.app.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.gebites.app.BuildConfig
import de.gebites.app.R
import de.gebites.app.account.Prefill
import de.gebites.app.feedback.FeedbackIcon
import de.gebites.app.feedback.FeedbackSlot
import de.gebites.app.feedback.LocalFeedback
import de.gebites.app.feedback.MapCapture
import de.gebites.app.feedback.alignment
import de.gebites.app.feedback.capturePicture
import de.gebites.app.feedback.captured
import de.gebites.app.feedback.feedbackSpot
import de.gebites.app.feedback.placedAt
import de.gebites.app.feedback.trailName
import de.gebites.app.imports.garmin.GarminUi
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.run.RecordingState
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.map.BoardMap
import de.gebites.app.ui.map.BoardMapState
import de.gebites.app.ui.map.EMPTY_COLLECTION
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.MapMode
import de.gebites.app.ui.map.MapReveal
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.whatsnew.WhatsNewEntry
import de.gebites.core.geo.Geo
import de.gebites.core.version.Verdict
import kotlinx.coroutines.async

/**
 * One map underneath; on top the Run screen while recording, First start until registered, the summary of a saved
 * run, "Update required" while the server no longer serves this app, the Import screen, a run's detail, "My runs", the
 * import settings, the You screen (my devices, whom I follow and About over it), the leaderboard, the Landmarks screen, history, or the Map screen. [actions] holds what they do, by feature; Back goes through
 * [NavActions.onBack] wherever [NavigationController.handlesBack] says the app handles it. In feedback mode
 * ([RootFeedback.on]) every screen has a Feedback button.
 */
@Composable
fun GebitesRoot(
    ui: UiState,
    score: ScoreUi,
    firstStart: FirstStartState,
    prefill: Prefill,
    importUi: ImportUi,
    garmin: GarminUi,
    garminKey: GarminKeyDialog?,
    polar: FetchUi,
    garminServer: FetchUi,
    myRuns: MyRunsUi,
    landmarks: LandmarksUi,
    devices: DevicesUi,
    background: BackgroundStatus?,
    notificationsOn: Boolean?,
    lastSyncMs: Long?,
    actions: RootActions,
    modifier: Modifier = Modifier,
    feedback: RootFeedback = RootFeedback(),
    agingFocus: AgingFocus? = null,
    /** The newest claim the map showed (Look > Motion): the land of claims after it stamps in. */
    stampSeen: Long? = null,
    /** When the map last showed the aging steps of its land (Look > Motion): land that stepped down since fades. */
    agingSeen: Long? = null,
    /** Every What's new entry (the You screen's list); those not seen yet are in [ui]. */
    allWhatsNew: List<WhatsNewEntry> = emptyList(),
) {
    val run = ui.recording as? RecordingState.Recording
    val nav = actions.nav
    val join = actions.join
    val app = actions.app
    val feedbackOn = feedback.on
    val screen = ui.screen
    // Every run starts following the position
    var follow by rememberSaveable(run?.id) { mutableStateOf(true) }
    val layer = rememberGraphicsLayer()
    val mapCapture = remember { MapCapture() }
    val scope = rememberCoroutineScope()
    // The room the run detail's card takes, so the map frames the run above it; measured anew for each detail
    val detailRunId =
        when (screen) {
            is Screen.RunDetail -> screen.detail.runId
            is Screen.OtherRunDetail -> screen.run.runId
            else -> null
        }
    var detailCardSpace by remember(detailRunId) { mutableStateOf<Dp?>(null) }
    // The same for the summary's card, measured anew for each run's summary
    val summaryRunId = (screen as? Screen.Summary)?.summary?.runId
    var summaryCardSpace by remember(summaryRunId) { mutableStateOf<Dp?>(null) }
    // The same for the player view's card, measured anew each time it opens (not per player: switching players
    // keeps the card in place, which may not measure it again)
    val playerViewOpen = ui.playerView != null
    var agingCardSpace by remember(ui.aging.open) { mutableStateOf<Dp?>(null) }
    var playerCardSpace by remember(playerViewOpen) { mutableStateOf<Dp?>(null) }
    // The same for the landmark card opened from the Landmarks screen, which frames its landmark above it
    val landmarkCardOpen = ui.landmarkView != null
    var landmarkCardSpace by remember(landmarkCardOpen) { mutableStateOf<Dp?>(null) }
    // A landmark was framed above a card without a photo: its marker stays in sight when one is added and the card
    // grows, until the map is moved by hand
    var framedWithoutPhoto by remember(ui.landmarkFrame?.key, landmarkCardOpen) {
        mutableStateOf(ui.landmarkFrame != null && ui.landmarkView?.let { it.photo == null } == true)
    }
    // A pending proposal shown on the map from the Landmarks screen: its card's room, measured anew each time it
    // opens
    val proposal = ui.proposalView.takeIf { screen == Screen.Proposal }
    var proposalCardSpace by remember(proposal != null) { mutableStateOf<Dp?>(null) }
    // The screens other screens open from: Back returns to the place in them; anew each time they open
    val places = rememberSaveableStateHolder()
    ForgetsPlace(places, PLACE_STANDINGS, ui.leaderboardOpen)
    ForgetsPlace(places, PLACE_YOU, ui.youOpen)
    ForgetsPlace(places, PLACE_MY_RUNS, ui.myRunsOpen)
    ForgetsPlace(places, PLACE_IMPORT, ui.importOpen)
    ForgetsPlace(places, PLACE_LANDMARKS, ui.landmarksOpen)
    // The same for history's panel, above which the map frames a run picked in Recent runs
    val historyOpen = screen == Screen.History
    var historyCardSpace by remember(historyOpen) { mutableStateOf<Dp?>(null) }
    // How far down the map's notices reach: the land a news card shows is framed below it
    var noticesBottom by remember { mutableStateOf(0.dp) }
    var headerBottom by remember { mutableStateOf(0.dp) }
    // The spot tapped on the map, until the map is moved or goes to a run of history: a story's card must not cover it
    var tapped by remember { mutableStateOf<PickTarget?>(null) }
    val historyActions =
        remember(actions.history) {
            actions.history.copy(
                onShowRun = {
                    tapped = null
                    actions.history.onShowRun(it)
                },
            )
        }
    var storyCardSpace by remember(ui.landStory != null) { mutableStateOf<Dp?>(null) }
    // Replay run on a run's detail (Look > Motion): the map plays the run again each time it goes up
    var playbackKey by remember { mutableIntStateOf(0) }
    // Taps on "My location": each one goes to the last known position, keyed by the time of the tap (so the same spot
    // goes again); shown on every map at home, the camera goes there once
    var myLocation by remember { mutableStateOf<PickTarget?>(null) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val opaque =
        screen == Screen.Leaderboard || screen == Screen.FirstStart || screen == Screen.Import ||
            screen == Screen.MyRuns || screen == Screen.You || screen == Screen.About ||
            screen == Screen.ImportSettings || screen == Screen.Devices || screen == Screen.Followed ||
            screen == Screen.UpdateRequired || screen == Screen.HowItWorks || screen == Screen.Landmarks ||
            screen == Screen.Recap || screen == Screen.WhatsNew
    val ground = LocalGebitesColors.current.ground.toArgb()
    val onFeedbackTap = {
        val picture = scope.async { capturePicture(layer, mapCapture, ground, needsMap = !opaque) }
        feedback.onFeedback(screen.trailName(), picture)
    }
    val feedbackSlot = if (feedbackOn) FeedbackSlot(feedback.saved, onFeedbackTap) else null
    // For the screens that place it among their own buttons
    val inlineFeedback: (@Composable () -> Unit)? =
        if (feedbackOn) {
            { FeedbackIcon(floating = true) }
        } else {
            null
        }
    // Picking a landmark spot: the map draws its render and goes to its targets (not keyed on the pin's spot, which
    // changes with every move of the map)
    val pickSpot = ui.propose.picking.takeIf { screen == Screen.PickLandmark }
    // "Close the loop" asks on the summary or the detail of its run; its line shows on the map meanwhile
    val screenRunId =
        when (screen) {
            is Screen.Summary -> screen.summary.runId
            is Screen.RunDetail -> screen.detail.runId
            is Screen.OtherRunDetail -> screen.run.runId
            else -> null
        }
    val closeConfirm = ui.closeConfirm?.takeIf { it.runId == screenRunId }
    val mapState =
        remember(
            closeConfirm,
            run?.points,
            run?.segmentStarts,
            ui.mapRuns,
            ui.cameraRun,
            screen,
            ui.territory,
            ui.landmarks,
            ui.pendingLand,
            detailCardSpace,
            summaryCardSpace,
            ui.lostJson,
            myLocation,
            ui.landStory,
            ui.playerView,
            playerCardSpace,
            storyCardSpace,
            tapped,
            agingCardSpace,
            ui.aging,
            ui.landmarkView,
            ui.landmarkFrame,
            landmarkCardSpace,
            ui.history?.render,
            ui.history?.landmarks,
            ui.history?.landmark,
            ui.history?.outline,
            historyCardSpace,
            ui.identity?.colorIndex,
            ui.homeReady,
            pickSpot?.render,
            pickSpot?.target,
            pickSpot?.read,
            proposal?.render,
            proposal?.frame,
            proposalCardSpace,
            agingFocus,
            noticesBottom,
            headerBottom,
            statusTop,
            playbackKey,
        ) {
            val myColorIndex = ui.identity?.colorIndex ?: 0
            when (screen) {
                Screen.Run -> {
                    BoardMapState(
                        MapMode.Recording,
                        run?.points.orEmpty(),
                        run?.segmentStarts.orEmpty(),
                        ui.mapRuns,
                        ui.territory,
                        ui.liveLoops,
                    )
                }

                is Screen.Summary -> {
                    BoardMapState(
                        MapMode.Summary,
                        screen.summary.track,
                        screen.summary.trackSegmentStarts,
                        ui.mapRuns,
                        ui.territory,
                        pending = ui.pendingLand,
                        summaryBottom = summaryCardSpace,
                        stamps = true,
                        closeLine = closeConfirm?.line ?: screen.summary.closeLine,
                    )
                }

                is Screen.RunDetail -> {
                    BoardMapState(
                        MapMode.Detail,
                        screen.detail.track,
                        screen.detail.segmentStarts,
                        ui.mapRuns,
                        ui.territory,
                        focusLand = screen.detail.land,
                        focusPreview = screen.detail.landIsPreview,
                        focusColorIndex = myColorIndex,
                        focusId = screen.detail.runId,
                        focusBottom = detailCardSpace,
                        closeLine = closeConfirm?.line ?: screen.detail.closeLine,
                        // Not while a run records
                        playback = run == null,
                        playbackKey = playbackKey,
                    )
                }

                // Another player's run: its land and, once loaded, its track in the runner's colours
                is Screen.OtherRunDetail -> {
                    val other = screen.run
                    BoardMapState(
                        MapMode.Detail,
                        runs = ui.mapRuns,
                        territory = ui.territory,
                        focusLand = other.land,
                        focusColorIndex = other.runner.colorIndex,
                        focusId = other.runId,
                        focusBottom = detailCardSpace,
                        playerTrack =
                            other.trackUi?.let { track ->
                                closeConfirm?.let { track.copy(closeLine = it.line) } ?: track
                            },
                        playback = run == null,
                        playbackKey = playbackKey,
                    )
                }

                // The land at the time shown (now until the first frame is made), without anything of now, and the claim
                // reached outlined for a moment; the camera stays (still Home) but for a run picked in Recent runs
                Screen.History -> {
                    val story = ui.landStory
                    BoardMapState(
                        MapMode.Home,
                        runs = ui.mapRuns,
                        cameraRun = ui.cameraRun,
                        territory = ui.history?.render ?: ui.territory,
                        // None until history has its own (never today's on the land of then)
                        landmarks = ui.history?.landmarks ?: LandmarkRender.EMPTY,
                        selectedLand = story?.selection ?: Geo.EMPTY,
                        selectedColorIndex =
                            story
                                ?.owners
                                ?.members
                                ?.first()
                                ?.colorIndex ?: 0,
                        highlightKeys = brightFor(story, ui.history?.landmark),
                        historic = true,
                        reached = ui.history?.outline,
                        frameBottom = historyCardSpace,
                        reveal = revealOf(tapped, story, ui.history?.landmark, historyCardSpace, headerBottom),
                    )
                }

                Screen.PickLandmark -> {
                    BoardMapState(
                        MapMode.Home,
                        runs = ui.mapRuns,
                        cameraRun = ui.cameraRun,
                        territory = ui.territory,
                        pending = ui.pendingLand,
                        landmarks = pickSpot?.render?.landmarks ?: LandmarkRender.EMPTY,
                        picking = true,
                        pickTarget = pickSpot?.target,
                        pickCircles = pickSpot?.render?.circlesJson ?: EMPTY_COLLECTION,
                        pickRead = pickSpot?.read ?: 0,
                    )
                }

                // The map as at home, with the proposal's hollow marker among the landmarks and its spot framed above
                // its card; the camera is the player's from there
                Screen.Proposal -> {
                    BoardMapState(
                        MapMode.Home,
                        runs = ui.mapRuns,
                        cameraRun = ui.cameraRun,
                        territory = ui.territory,
                        pending = ui.pendingLand,
                        lostJson = ui.lostJson,
                        landmarks = proposal?.render ?: ui.landmarks,
                        frame = proposal?.frame,
                        frameBottom = proposalCardSpace,
                        // Only the feedback button is over the map here, no header
                        frameTop = statusTop + FEEDBACK_ROOM,
                    )
                }

                Screen.Map, Screen.Leaderboard, Screen.FirstStart, Screen.Import, Screen.MyRuns, Screen.You,
                Screen.About, Screen.ImportSettings, Screen.Followed,
                Screen.Devices, Screen.UpdateRequired, Screen.HowItWorks, Screen.Landmarks, Screen.Recap,
                Screen.WhatsNew,
                -> {
                    val story = ui.landStory.takeIf { screen == Screen.Map }
                    val player = ui.playerView.takeIf { screen == Screen.Map }
                    val landmark = ui.landmarkView.takeIf { screen == Screen.Map }
                    // A landmark card opened from the Landmarks screen frames its landmark above the card
                    val landmarkFrame = ui.landmarkFrame.takeIf { screen == Screen.Map && ui.landmarkView != null }
                    val grown = landmark?.takeIf { landmarkFrame != null && framedWithoutPhoto && it.photo != null }
                    // The land of an aging step tapped (on the recap or the new month's card), or land taken: framed and outlined
                    val aging = agingFocus.takeIf { screen == Screen.Map && player == null && landmarkFrame == null }
                    // My land about to age: dashed on the map, and behind its line the card with my land bright
                    val due = ui.aging.takeIf { screen == Screen.Map && player == null && story == null }
                    val dueCard = due?.takeIf { it.open }
                    BoardMapState(
                        MapMode.Home,
                        runs = ui.mapRuns,
                        cameraRun = ui.cameraRun,
                        territory = ui.territory,
                        pending = ui.pendingLand,
                        lostJson = ui.lostJson,
                        selectedLand = player?.selection ?: story?.selection ?: Geo.EMPTY,
                        selectedColorIndex =
                            player?.player?.colorIndex ?: story
                                ?.owners
                                ?.members
                                ?.first()
                                ?.colorIndex ?: 0,
                        highlightKeys =
                            player?.brightKeys ?: brightFor(story, landmark) ?: dueCard?.myKeys,
                        dueLand = due?.told.orEmpty().map { it.land },
                        // A run picked in a player view stands out as in its detail
                        focusLand = player?.focus ?: Geo.EMPTY,
                        focusColorIndex = player?.player?.colorIndex ?: 0,
                        frame = player?.frame ?: landmarkFrame ?: dueCard?.frame ?: aging?.takeIf { it.framing }?.frame,
                        frameBottom =
                            when {
                                player != null -> playerCardSpace
                                landmarkFrame != null -> landmarkCardSpace
                                dueCard != null -> agingCardSpace
                                else -> AGING_FRAME_BOTTOM
                            },
                        // A news card stays while its land shows
                        frameTop =
                            if (player == null && landmarkFrame == null &&
                                dueCard == null
                            ) {
                                noticesBottom
                            } else {
                                headerBottom
                            },
                        // One opened from the Landmarks screen is framed, and revealed only when a photo comes to it
                        reveal =
                            revealOf(
                                if (grown != null) PickTarget(0, grown.lon, grown.lat) else tapped,
                                story,
                                landmark.takeIf { landmarkFrame == null } ?: grown,
                                if (landmark != null) landmarkCardSpace else storyCardSpace,
                                headerBottom,
                            ),
                        playerTrack = player?.track,
                        reached = aging?.outline,
                        // Only the bare map: not under a card, a player view or the opaque screens
                        stamps =
                            screen == Screen.Map && story == null && player == null && landmarkFrame == null &&
                                ui.landmarkView == null && dueCard == null,
                    )
                }
            }.let { state ->
                // History draws the landmarks of then, picking and a proposal shown their own (set above); everywhere
                // else those of now
                if (screen == Screen.History || screen == Screen.PickLandmark || screen == Screen.Proposal) {
                    state
                } else {
                    state.copy(landmarks = ui.landmarks)
                }
            }.copy(myColorIndex = myColorIndex, cameraReady = ui.homeReady, myLocation = myLocation)
        }
    Box(modifier.fillMaxSize()) {
        // Hidden from accessibility under the opaque screens
        val mapDescription = stringResource(R.string.map_description)
        val mapModifier =
            if (opaque) {
                Modifier.fillMaxSize().clearAndSetSemantics {}
            } else {
                Modifier.fillMaxSize().semantics { contentDescription = mapDescription }
            }
        BoardMap(
            mapState,
            follow,
            onGesture = {
                follow = false
                tapped = null
                framedWithoutPhoto = false
            },
            mapModifier,
            capture = mapCapture,
            onTap = { lon, lat, badge, landmark ->
                // Not in a run's detail, which has no such card
                if (screen == Screen.Map || screen == Screen.History) {
                    tapped = PickTarget(SystemClock.elapsedRealtime(), lon, lat)
                }
                nav.onTapMap(lon, lat, badge, landmark)
            },
            onLongPress = actions.propose.onLongPress,
            onCentre = actions.propose.onMoved,
            onReachTarget = actions.propose.onTargetApplied,
            onHomeIdle = actions.landmarks.onMapIdle,
            stampSeen = stampSeen,
            onStampMark = app.onStampMark,
            agingSeen = agingSeen,
            onAgingMark = app.onAgingMark,
            onFrame = app.onFrame,
        )
        // The screens only, so a feedback picture has them over the map's own picture; recorded while the mode is on
        Box(Modifier.fillMaxSize().then(if (feedbackOn) Modifier.captured(layer) else Modifier)) {
            // The Map, History and Run screens place the message themselves; the others in their own layout
            CompositionLocalProvider(LocalScreenMessage provides ui.message, LocalFeedback provides feedbackSlot) {
                // The land story, or on the map the player view or the landmark card: Back closes it first (picking a
                // landmark spot handles Back itself)
                val landStoryOpen =
                    ui.landStory != null ||
                        (screen == Screen.Map && (ui.playerView != null || ui.landmarkView != null || ui.aging.open)) ||
                        (screen == Screen.History && ui.history?.landmark != null)
                BackHandler(enabled = NavigationController.handlesBack(screen, landStoryOpen)) {
                    nav.onBack(screen, landStoryOpen)
                }
                if (screen == Screen.FirstStart) {
                    FirstStartScreen(
                        firstStart,
                        prefill,
                        ui.runs.size,
                        actions.firstStart,
                    )
                } else if (screen is Screen.Summary) {
                    SummaryScreen(
                        screen.summary,
                        onDone = actions.run.onDismissSummary,
                        onDispute = join.onRequestDispute,
                        onAskJoin = join.onAskJoin,
                        onClose = actions.close.onRequest,
                        onCardSpace = { summaryCardSpace = it },
                    )
                } else if (run != null) {
                    RunScreen(
                        run = run,
                        message = ui.message,
                        permissionProblem = ui.permissionProblem,
                        follow = follow,
                        onRecenter = { follow = true },
                        onPause = actions.run.onPause,
                        onResume = actions.run.onResume,
                        onStop = actions.run.onStop,
                        onTurnOnLocation = actions.run.onTurnOnLocation,
                        onOpenAppSettings = app.onOpenAppSettings,
                    )
                } else if (screen == Screen.UpdateRequired) {
                    (ui.update as? Verdict.UpdateRequired)?.let {
                        UpdateRequiredScreen(it.min, BuildConfig.VERSION_NAME, app.onDownloadUpdate)
                    }
                } else if (screen == Screen.Recap && ui.recap != null) {
                    SeasonRecapScreen(
                        ui.recap,
                        actions.recap,
                        story = ui.recapStory,
                        me = ui.me,
                        feedback = inlineFeedback,
                    )
                } else if (screen == Screen.Recap && ui.recapLoading != null) {
                    RecapLoadingScreen(ui.recapLoading, actions.recap.onClose, me = ui.me, feedback = inlineFeedback)
                } else if (screen == Screen.HowItWorks) {
                    HowItWorksScreen(
                        ui.identity?.colorIndex ?: 0,
                        onBack = nav.onCloseHowItWorks,
                        open = ui.howItWorksAt,
                    )
                } else if (screen == Screen.WhatsNew) {
                    WhatsNewScreen(
                        if (ui.whatsNewOpen == WhatsNewList.New) ui.whatsNew else allWhatsNew,
                        actions.whatsNew,
                    )
                } else if (screen == Screen.Import) {
                    val imports = actions.imports
                    places.SaveableStateProvider(PLACE_IMPORT) {
                        ImportScreen(
                            importUi,
                            garmin,
                            onBack = nav.onCloseImport,
                            onChooseGpx = imports.onChooseGpx,
                            onInstallHealth = imports.onInstallHealth,
                            onAllowHealth = imports.onAllowHealth,
                            onRetryHealth = imports.onRetryHealth,
                            onSession = imports.onSession,
                            onConfirm = imports.onConfirm,
                            onCancel = imports.onCancel,
                            onGarminAnyway = imports.onGarminAnyway,
                            onGarminAgain = imports.onGarminAgain,
                            onOpenRun = imports.onOpenRun,
                            onConnect = nav.onOpenImportSettings,
                            polar = polar,
                            polarActions = actions.polar,
                            garminServer = garminServer,
                            garminServerActions = actions.garminServer,
                        )
                    }
                } else if (screen is Screen.OtherRunDetail) {
                    // Anew for each run (a tap on land opens another in its place), so its card is measured again
                    key(detailRunId) {
                        OtherRunDetailScreen(
                            screen.run,
                            onBack = nav.onCloseRunDetail,
                            onCloseToMap = nav.onCloseRunToMap,
                            onDispute = join.onRequestDispute,
                            onAskJoin = join.onAskJoin,
                            onDelete = actions.delete.onDelete,
                            onClose = actions.close.onRequest,
                            onCardSpace = { detailCardSpace = it },
                            onReplay = { playbackKey++ },
                        )
                    }
                } else if (screen is Screen.RunDetail) {
                    key(detailRunId) {
                        RunDetailScreen(
                            screen.detail,
                            me = ui.me,
                            onBack = nav.onCloseRunDetail,
                            onCloseToMap = nav.onCloseRunToMap,
                            onDelete = actions.delete.onDelete,
                            onDispute = join.onRequestDispute,
                            onAskJoin = join.onAskJoin,
                            onClose = actions.close.onRequest,
                            onCardSpace = { detailCardSpace = it },
                            onReplay = { playbackKey++ },
                        )
                    }
                } else if (screen == Screen.MyRuns) {
                    places.SaveableStateProvider(PLACE_MY_RUNS) {
                        MyRunsScreen(myRuns, onBack = nav.onCloseMyRuns, onOpen = nav.onOpenRun)
                    }
                } else if (screen == Screen.You && ui.identity != null) {
                    places.SaveableStateProvider(PLACE_YOU) {
                        YouScreen(
                            ui.identity,
                            ui.players,
                            DeviceUi(
                                notifications = notificationsOn,
                                background = background,
                                agingOn = ui.aging.on,
                                feedbackOn = feedbackOn,
                                feedbackWaiting = feedback.waiting,
                                sync = ui.syncStatus,
                                lastSyncMs = lastSyncMs,
                                devices = devices.devices?.size,
                            ),
                            follows = ui.follows,
                            newest = allWhatsNew.firstOrNull()?.version,
                            YouActions(
                                onBack = nav.onCloseYou,
                                onPickColor = app.onChangeColor,
                                onNotifications = app.onNotificationSettings,
                                onAllowBackground = app.onAllowBackground,
                                onBatterySettings = app.onBatterySettings,
                                onAppSettings = app.onOpenAppSettings,
                                onBackgroundHelp = app.onBackgroundHelp,
                                onToggleAging = app.onToggleAgingReminders,
                                onToggleFeedback = feedback.onToggle,
                                onSync = app.onSync,
                                onDevices = actions.devices.onOpen,
                                onFollowed = actions.followed.onOpen,
                                onHowItWorks = nav.onOpenHowItWorks,
                                onWhatsNew = actions.whatsNew.onOpenAll,
                                onAbout = nav.onOpenAbout,
                            ),
                        )
                    }
                } else if (screen == Screen.About && ui.identity != null) {
                    AboutScreen(ui.identity.serverUrl, onBack = nav.onCloseAbout)
                } else if (screen == Screen.ImportSettings) {
                    ImportSettingsScreen(
                        garmin,
                        actions.garmin,
                        garminServer,
                        actions.garminServer,
                        polar,
                        actions.polar,
                        at = ui.importSettings ?: SettingsPlace.Garmin,
                        onBack = nav.onCloseImportSettings,
                    )
                    garminKey?.let {
                        GarminKeyDialogView(
                            it,
                            onSave = actions.garmin.onSaveKey,
                            onCancel = actions.garmin.onCloseKeyDialog,
                            onOpenUrl = actions.garmin.onOpenUrl,
                        )
                    }
                } else if (screen == Screen.Devices && ui.identity != null) {
                    DevicesScreen(devices, ui.identity.serverUrl, actions.devices)
                } else if (screen == Screen.Followed && ui.identity != null && ui.follows != null) {
                    FollowedScreen(
                        ui.follows,
                        ui.players,
                        ui.identity.playerId,
                        notificationsOn,
                        actions.followed,
                    )
                } else if (screen == Screen.Leaderboard) {
                    places.SaveableStateProvider(PLACE_STANDINGS) {
                        LeaderboardScreen(
                            score,
                            refreshing = ui.syncStatus == SyncStatus.Running,
                            onRefresh = app.onSync,
                            onBack = nav.onCloseLeaderboard,
                            focusSeason = ui.standingsSeason,
                            focusJump = ui.standingsJump,
                            onOpenPlayer = nav.onOpenPlayer,
                            onOpenRecap = nav.onOpenRecap,
                            onHowPoints = nav.onOpenHowPoints,
                            loading = ui.scoresLoading(score),
                        )
                    }
                } else if (screen == Screen.Landmarks) {
                    places.SaveableStateProvider(PLACE_LANDMARKS) {
                        LandmarksScreen(
                            landmarks,
                            onBack = actions.landmarks.onClose,
                            onVote = actions.landmarks.onVote,
                            onOpenLandmark = actions.landmarks.onOpenLandmark,
                            onPropose = actions.landmarks.onPropose,
                            onOpenProposal = actions.landmarks.onOpenProposal,
                        )
                    }
                } else if (screen == Screen.Proposal && proposal != null) {
                    ProposalViewScreen(
                        proposal,
                        onVote = actions.landmarks.onVoteProposal,
                        onClose = actions.landmarks.onCloseProposal,
                        onCardSpace = { proposalCardSpace = it },
                    )
                } else if (screen == Screen.History && ui.history != null) {
                    HistoryScreen(
                        ui.history,
                        ui,
                        historyActions,
                        onCardSpace = { historyCardSpace = it },
                        onHeaderBottom = { headerBottom = it },
                        headerBottom = headerBottom,
                        onYou = nav.onOpenYou,
                        onHowItWorks = nav.onOpenHowItWorks,
                    )
                } else if (screen == Screen.PickLandmark && pickSpot != null) {
                    LandmarkPickingScreen(pickSpot, actions.propose, feedback = inlineFeedback)
                    ui.propose.sheet?.let { ProposeLandmarkSheet(it, actions.propose) }
                } else {
                    // Last month's recap opens by itself over the map, once; not over the Run menu
                    val auto = ui.autoRecap.takeIf { screen == Screen.Map && !ui.runMenuOpen }
                    LaunchedEffect(auto) { auto?.let(app.onAutoRecap) }
                    MapScreen(
                        ui,
                        score,
                        nav.onOpenRunMenu,
                        nav.onOpenLeaderboard,
                        app.onSync,
                        NoticeActions(
                            onJoinAgain = app.onJoinAgain,
                            onDownloadUpdate = app.onDownloadUpdate,
                            onLaterUpdate = app.onLaterUpdate,
                            onOpenAppSettings = app.onOpenAppSettings,
                            onAcceptJoin = join.onAccept,
                            onDeclineJoin = join.onDecline,
                            news =
                                NewsActions(
                                    onDismiss = join.onDismissNews,
                                    onShow = join.onShowNews,
                                    onDispute = join.onDisputeNews,
                                ),
                            onOpenMonthStart = app.onOpenMonthStart,
                            onCloseMonthStart = app.onCloseMonthStart,
                            onShowMonthStartAging = app.onShowMonthStartAging,
                            onHowItWorks = nav.onOpenHowItWorks,
                            whatsNew = actions.whatsNew,
                        ),
                        onYou = nav.onOpenYou,
                        onOpenRun = nav.onOpenStoryRun,
                        onCloseLand = nav.onCloseLand,
                        onLandCardSpace = { storyCardSpace = it },
                        onCloseLandmark = nav.onCloseLandmark,
                        onProposeLandmark = actions.propose.onOpen,
                        onOpenLandmarks = actions.landmarks.onOpen,
                        onLandmarkCardSpace = { landmarkCardSpace = it },
                        player =
                            PlayerViewActions(
                                onSelectRun = nav.onSelectPlayerRun,
                                onClose = nav.onClosePlayer,
                                onCardSpace = { playerCardSpace = it },
                                onFollow = nav.onFollow,
                            ),
                        onOpenHistory = nav.onOpenHistory,
                        onOpenPlayer = nav.onOpenPlayer,
                        onOpenSeason = nav.onOpenSeason,
                        onHowItWorks = nav.onOpenHowItWorks,
                        onMyLocation = { lon, lat ->
                            myLocation = PickTarget(SystemClock.elapsedRealtime(), lon, lat)
                        },
                        onOpenAging = app.onOpenAging,
                        aging =
                            AgingCardActions(
                                onShow = app.onShowAging,
                                onLetAge = app.onLetAge,
                                onClose = app.onCloseAging,
                                onCardSpace = { agingCardSpace = it },
                            ),
                        onNoticesBottom = { noticesBottom = it },
                        onHeaderBottom = { headerBottom = it },
                        headerBottom = headerBottom,
                    )
                    if (ui.runMenuOpen && screen == Screen.Map) {
                        RunMenu(myRuns, garmin, garminServer, polar, runMenuActions(actions))
                    }
                }
                // Neither over First start nor over "Update required" (the server would not take it)
                val blocked = screen == Screen.UpdateRequired
                // From the summary or a "Shared with" notification
                val dispute = ui.disputeConfirm
                if (dispute != null && ui.identity != null && !blocked) {
                    DisputeDialog(dispute, onConfirm = join.onConfirmDispute, onDismiss = join.onCancelDispute)
                }
                // Deleting a run is final: asked first
                val deletesFrom =
                    screen == Screen.MyRuns || screen is Screen.RunDetail || screen is Screen.OtherRunDetail
                val confirmRun = myRuns.confirmRun
                if (confirmRun != null && deletesFrom) {
                    DeleteRunDialog(
                        confirmRun,
                        onConfirm = actions.delete.onConfirm,
                        onDismiss = actions.delete.onCancel,
                    )
                }
                // Closing a loop by hand cannot be undone: asked first, with the line and the land it adds
                if (closeConfirm != null && !blocked) {
                    CloseLoopDialog(
                        closeConfirm,
                        onConfirm = actions.close.onConfirm,
                        onDismiss = actions.close.onCancel,
                    )
                }
                // The run on screen stopped recording long ago (the process died): asked before it records on
                val interrupted = ui.interruptedRun.takeIf { run != null }
                if (interrupted != null) {
                    InterruptedRunDialog(
                        interrupted,
                        onContinue = actions.run.onContinueInterrupted,
                        onFinish = actions.run.onFinishInterrupted,
                    )
                }
                // From a join request notification
                val prompt = ui.joinPrompt
                // Never over another question
                val asking = ui.disputeConfirm != null || closeConfirm != null || interrupted != null
                if (prompt != null && ui.identity != null && !asking && !blocked) {
                    JoinPromptDialog(
                        prompt,
                        onAccept = { join.onAccept(prompt.id) },
                        onDecline = { join.onDecline(prompt.id) },
                        onDismiss = join.onDismissPrompt,
                    )
                }
                val sheet = ui.joinSheet
                val onRun = screen is Screen.Summary || screen is Screen.RunDetail || screen is Screen.OtherRunDetail
                if (sheet != null && onRun) {
                    JoinCandidatesDialog(sheet, onAsk = join.onPropose, onDismiss = join.onCloseCandidates)
                }
            }
        }
        // Whose data the map shows: in the gutter under the map's own cards; a run's detail and summary leave too little
        // room under theirs, so there it stands above them
        val cardSpace = detailCardSpace ?: summaryCardSpace
        if (!opaque) {
            MapAttribution(
                Modifier
                    .align(if (cardSpace == null) Alignment.BottomCenter else Alignment.BottomStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .then(
                        if (cardSpace != null) {
                            Modifier.padding(bottom = cardSpace)
                        } else {
                            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        },
                    ).padding(horizontal = 8.dp),
            )
        }
        // Most screens hold the button in their header (see [FeedbackIcon]), clear of their notices
        val spot = feedbackSpot(screen)
        if (feedbackOn && spot != null) {
            CompositionLocalProvider(LocalFeedback provides feedbackSlot) {
                FeedbackIcon(
                    Modifier
                        .align(spot.corner.alignment())
                        .safeDrawingPadding()
                        .placedAt(spot),
                    floating = true,
                )
            }
        }
    }
}

/** What the Run menu does: it closes, then the entry's screen opens over the map. */
private fun runMenuActions(actions: RootActions): RunMenuActions {
    val nav = actions.nav

    fun leaving(go: () -> Unit): () -> Unit =
        {
            nav.onCloseRunMenu()
            go()
        }
    return RunMenuActions(
        onStart = leaving(actions.run.onRun),
        onOpenRun = { run -> leaving { nav.onOpenRun(run) }() },
        onOpenMyRuns = leaving(nav.onOpenMyRuns),
        // The chooser over the Import screen, which says what became of the file
        onChooseGpx =
            leaving {
                nav.onOpenImport()
                actions.imports.onChooseGpx()
            },
        onOpenImport = leaving(nav.onOpenImport),
        onOpenImportSettings = { place -> leaving { nav.onOpenImportSettings(place) }() },
        onClose = nav.onCloseRunMenu,
    )
}

private const val PLACE_STANDINGS = "standings"
private const val PLACE_YOU = "you"
private const val PLACE_MY_RUNS = "my-runs"
private const val PLACE_IMPORT = "import"
private const val PLACE_LANDMARKS = "landmarks"

/** Once the screen [name] is not [open] any more, [places] forgets where it stood. */
@Composable
private fun ForgetsPlace(
    places: SaveableStateHolder,
    name: String,
    open: Boolean,
) {
    LaunchedEffect(open) { if (!open) places.removeState(name) }
}

/** The room the feedback button over the map takes below the status bar. */
private val FEEDBACK_ROOM = 56.dp

/** Tapped land stays at least this far above its card, clear of the shape that breaks out of it. */
private val REVEAL_ABOVE = 65.dp

/** A landmark's marker needs less: its card is flat on top, and with a photo leaves little map. */
private val MARKER_ABOVE = 40.dp

/** The land a [story]'s or a [landmark]'s card keeps bright: its owners'; null (nothing dims) for a landmark nobody holds. */
private fun brightFor(
    story: LandStoryUi?,
    landmark: LandmarkUi?,
): List<String>? = (story?.owners ?: landmark?.holder)?.let { listOf(it.key) }

/** What the card of the [tapped] land or landmark, [cardSpace] high, must not cover, below the header's end. */
private fun revealOf(
    tapped: PickTarget?,
    story: LandStoryUi?,
    landmark: LandmarkUi?,
    cardSpace: Dp?,
    headerBottom: Dp,
): MapReveal? =
    when {
        tapped == null || cardSpace == null -> null
        landmark != null -> MapReveal(tapped.key, landmark.lon, landmark.lat, headerBottom, cardSpace + MARKER_ABOVE)
        story != null -> MapReveal(tapped.key, tapped.lon, tapped.lat, headerBottom, cardSpace + REVEAL_ABOVE)
        else -> null
    }

/** The room under the land of an aging step framed on the map: the dock's. */
private val AGING_FRAME_BOTTOM = 150.dp
