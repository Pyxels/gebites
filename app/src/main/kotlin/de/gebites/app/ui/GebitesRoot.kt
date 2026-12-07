package de.gebites.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import de.gebites.app.feedback.FeedbackButton
import de.gebites.app.feedback.MapCapture
import de.gebites.app.feedback.Picture
import de.gebites.app.feedback.alignment
import de.gebites.app.feedback.capturePicture
import de.gebites.app.feedback.captured
import de.gebites.app.feedback.feedbackSpot
import de.gebites.app.feedback.placedAt
import de.gebites.app.feedback.trailName
import de.gebites.app.imports.HealthSession
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.run.RecordingState
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.map.BoardMap
import de.gebites.app.ui.map.BoardMapState
import de.gebites.app.ui.map.MapMode
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.core.geo.Geo
import de.gebites.core.version.Verdict
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * One map underneath; on top the Run screen while recording, First start until registered, the summary of a saved
 * run, "Update required" while the server no longer serves this app, the Import screen, a run's detail, "My runs", the
 * settings, the leaderboard, history, or the Map screen. In feedback mode ([feedbackOn]) every screen has a Feedback button; a tap starts the picture of the screen and calls [onFeedback].
 */
@Composable
fun GebitesRoot(
    ui: UiState,
    score: ScoreUi,
    firstStart: FirstStartState,
    prefill: Prefill,
    onCheckServer: (String) -> Unit,
    onJoin: (url: String, name: String, colorIndex: Int, inviteCode: String) -> Unit,
    onSync: () -> Unit,
    onJoinAgain: () -> Unit,
    onRun: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onDismissSummary: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onTurnOnLocation: () -> Unit,
    onOpenLeaderboard: () -> Unit,
    onCloseLeaderboard: () -> Unit,
    importUi: ImportUi,
    onOpenImport: () -> Unit,
    onCloseImport: () -> Unit,
    onChooseGpx: () -> Unit,
    onInstallHealth: () -> Unit,
    onAllowHealth: () -> Unit,
    onRetryHealth: () -> Unit,
    onHealthSession: (HealthSession) -> Unit,
    onConfirmImport: () -> Unit,
    onCancelImport: () -> Unit,
    onChangeColor: (Int) -> Unit,
    onRequestDispute: (Long) -> Unit,
    onConfirmDispute: () -> Unit,
    onCancelDispute: () -> Unit,
    onAcceptJoin: (String) -> Unit,
    onDeclineJoin: (String) -> Unit,
    onDismissJoinPrompt: () -> Unit,
    onAskJoin: (Long) -> Unit,
    onProposeJoin: (Long) -> Unit,
    onCloseJoinCandidates: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloseSettings: () -> Unit,
    background: BackgroundStatus?,
    onAllowBackground: () -> Unit,
    onBatterySettings: () -> Unit,
    onBackgroundHelp: () -> Unit,
    myRuns: MyRunsUi,
    onOpenMyRuns: () -> Unit,
    onCloseMyRuns: () -> Unit,
    onOpenRun: (String) -> Unit,
    onCloseRunDetail: () -> Unit,
    onDeleteRun: (String) -> Unit,
    onConfirmDeleteRun: () -> Unit,
    onCancelDeleteRun: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onLaterUpdate: () -> Unit,
    onTapLand: (lon: Double, lat: Double) -> Unit,
    onCloseLand: () -> Unit,
    history: HistoryActions,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
    feedbackOn: Boolean = false,
    feedbackWaiting: Int = 0,
    feedbackSaved: Boolean = false,
    onToggleFeedback: () -> Unit = {},
    onFeedback: (screen: String, picture: Deferred<Picture?>) -> Unit = { _, _ -> },
) {
    val run = ui.recording as? RecordingState.Recording
    val screen = ui.screen
    // Every run starts following the position
    var follow by rememberSaveable(run?.id) { mutableStateOf(true) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val layer = rememberGraphicsLayer()
    val mapCapture = remember { MapCapture() }
    val scope = rememberCoroutineScope()
    // The room the run detail's card takes, so the map frames the run above it; measured anew for each detail
    val detailRunId = (screen as? Screen.RunDetail)?.detail?.runId
    var detailCardSpace by remember(detailRunId) { mutableStateOf<Dp?>(null) }
    // Taps on "X took land from you": each one frames the land lost
    var showLost by remember { mutableIntStateOf(0) }
    val opaque =
        screen == Screen.Leaderboard || screen == Screen.FirstStart || screen == Screen.Import ||
            screen == Screen.MyRuns || screen == Screen.Settings || screen == Screen.UpdateRequired
    val ground = LocalGebitesColors.current.ground.toArgb()
    val onFeedbackTap = {
        val picture = scope.async { capturePicture(layer, mapCapture, ground, needsMap = !opaque) }
        onFeedback(screen.trailName(), picture)
    }
    val inlineFeedback: (@Composable () -> Unit)? =
        if (feedbackOn) {
            { FeedbackButton(saved = feedbackSaved, onClick = onFeedbackTap) }
        } else {
            null
        }
    val mapState =
        remember(
            run?.points,
            run?.segmentStarts,
            ui.mapRuns,
            ui.cameraRun,
            screen,
            ui.territory,
            ui.pendingLand,
            detailCardSpace,
            ui.lostJson,
            ui.lostBounds,
            showLost,
            ui.landStory,
            ui.history?.render,
            ui.identity?.colorIndex,
            ui.homeReady,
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
                    )
                }

                // The land at the time shown (now until the first frame is made), without anything of now; the camera
                // stays (still Home)
                Screen.History -> {
                    val story = ui.landStory
                    BoardMapState(
                        MapMode.Home,
                        savedRuns = ui.mapRuns,
                        cameraRun = ui.cameraRun,
                        territory = ui.history?.render ?: ui.territory,
                        selectedLand = story?.selection ?: Geo.EMPTY,
                        selectedColorIndex =
                            story
                                ?.owners
                                ?.members
                                ?.first()
                                ?.colorIndex ?: 0,
                        historic = true,
                    )
                }

                Screen.Map, Screen.Leaderboard, Screen.FirstStart, Screen.Import, Screen.MyRuns, Screen.Settings,
                Screen.UpdateRequired,
                -> {
                    val story = ui.landStory.takeIf { screen == Screen.Map }
                    BoardMapState(
                        MapMode.Home,
                        savedRuns = ui.mapRuns,
                        cameraRun = ui.cameraRun,
                        territory = ui.territory,
                        pending = ui.pendingLand,
                        lostJson = ui.lostJson,
                        lostBounds = ui.lostBounds,
                        showLost = showLost,
                        selectedLand = story?.selection ?: Geo.EMPTY,
                        selectedColorIndex =
                            story
                                ?.owners
                                ?.members
                                ?.first()
                                ?.colorIndex ?: 0,
                    )
                }
            }.copy(myColorIndex = myColorIndex, cameraReady = ui.homeReady)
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
        BoardMap(mapState, follow, onGesture = { follow = false }, mapModifier, capture = mapCapture, onTap = onTapLand)
        // The screens only, so a feedback picture has them over the map's own picture; recorded while the mode is on
        Box(Modifier.fillMaxSize().then(if (feedbackOn) Modifier.captured(layer) else Modifier)) {
            // The Map, History and Run screens place the message themselves; the others in their own layout
            CompositionLocalProvider(LocalScreenMessage provides ui.message) {
                if (screen == Screen.FirstStart) {
                    FirstStartScreen(firstStart, prefill, ui.runs.size, onCheckServer, onJoin)
                } else if (screen is Screen.Summary) {
                    BackHandler(onBack = onDismissSummary)
                    SummaryScreen(
                        screen.summary,
                        onDone = onDismissSummary,
                        onDispute = onRequestDispute,
                        onAskJoin = onAskJoin,
                    )
                } else if (run != null) {
                    RunScreen(
                        run = run,
                        message = ui.message,
                        permissionProblem = ui.permissionProblem,
                        follow = follow,
                        onRecenter = { follow = true },
                        onPause = onPause,
                        onResume = onResume,
                        onStop = onStop,
                        onTurnOnLocation = onTurnOnLocation,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                } else if (screen == Screen.UpdateRequired) {
                    (ui.update as? Verdict.UpdateRequired)?.let {
                        UpdateRequiredScreen(it.min, BuildConfig.VERSION_NAME, onDownloadUpdate)
                    }
                } else if (screen == Screen.Import) {
                    BackHandler(onBack = onCloseImport)
                    ImportScreen(
                        importUi,
                        onBack = onCloseImport,
                        onChooseGpx = onChooseGpx,
                        onInstallHealth = onInstallHealth,
                        onAllowHealth = onAllowHealth,
                        onRetryHealth = onRetryHealth,
                        onSession = onHealthSession,
                        onConfirm = onConfirmImport,
                        onCancel = onCancelImport,
                    )
                } else if (screen is Screen.RunDetail) {
                    BackHandler(onBack = onCloseRunDetail)
                    RunDetailScreen(
                        screen.detail,
                        onBack = onCloseRunDetail,
                        onDelete = onDeleteRun,
                        onDispute = onRequestDispute,
                        onAskJoin = onAskJoin,
                        onCardSpace = { detailCardSpace = it },
                    )
                } else if (screen == Screen.MyRuns) {
                    BackHandler(onBack = onCloseMyRuns)
                    MyRunsScreen(myRuns, onBack = onCloseMyRuns, onOpen = onOpenRun)
                } else if (screen == Screen.Settings && ui.identity != null) {
                    BackHandler(onBack = onCloseSettings)
                    SettingsScreen(
                        ui.identity,
                        background,
                        feedbackOn,
                        feedbackWaiting,
                        SettingsActions(
                            onBack = onCloseSettings,
                            onChangeColor = { picking = true },
                            onOpenMyRuns = onOpenMyRuns,
                            onAllowBackground = onAllowBackground,
                            onBatterySettings = onBatterySettings,
                            onAppSettings = onOpenAppSettings,
                            onHelp = onBackgroundHelp,
                            onToggleFeedback = onToggleFeedback,
                        ),
                    )
                } else if (screen == Screen.Leaderboard) {
                    BackHandler(onBack = onCloseLeaderboard)
                    LeaderboardScreen(
                        score,
                        refreshing = ui.syncStatus == SyncStatus.Running,
                        onRefresh = onSync,
                        onBack = onCloseLeaderboard,
                        onOpenSettings = onOpenSettings,
                    )
                } else if (screen == Screen.History && ui.history != null) {
                    BackHandler(onBack = if (ui.landStory != null) onCloseLand else history.onBackToNow)
                    HistoryScreen(ui.history, ui, history, feedback = inlineFeedback)
                } else {
                    if (ui.landStory != null) BackHandler(onBack = onCloseLand)
                    MapScreen(
                        ui,
                        score,
                        onRun,
                        onOpenLeaderboard,
                        onOpenImport,
                        onSync,
                        NoticeActions(
                            onJoinAgain = onJoinAgain,
                            onDownloadUpdate = onDownloadUpdate,
                            onLaterUpdate = onLaterUpdate,
                            onOpenAppSettings = onOpenAppSettings,
                            onAcceptJoin = onAcceptJoin,
                            onDeclineJoin = onDeclineJoin,
                            onShowLost = if (ui.lostBounds != null) ({ showLost++ }) else null,
                        ),
                        onOpenRun = onOpenRun,
                        onCloseLand = onCloseLand,
                        onOpenHistory = onOpenHistory,
                        feedback = inlineFeedback,
                    )
                }
                val me = ui.identity
                // The colour is chosen in the settings only
                val pickScreen = screen == Screen.Settings
                val canPick = me != null && pickScreen
                // A run, summary or First start in between closes the picker
                LaunchedEffect(canPick) { if (!canPick) picking = false }
                if (picking && me != null && pickScreen) {
                    ColorPickerDialog(
                        current = me.colorIndex,
                        meId = me.playerId,
                        players = ui.players,
                        onPick = onChangeColor,
                        onDismiss = { picking = false },
                    )
                }
                // Neither over First start nor over "Update required" (the server would not take it)
                val blocked = screen == Screen.UpdateRequired
                // From the summary or a "Shared with" notification
                val dispute = ui.disputeConfirm
                if (dispute != null && ui.identity != null && !blocked) {
                    DisputeDialog(dispute, onConfirm = onConfirmDispute, onDismiss = onCancelDispute)
                }
                // Deleting a run is final: asked first
                if (myRuns.confirm != null && (screen == Screen.MyRuns || screen is Screen.RunDetail)) {
                    DeleteRunDialog(onConfirm = onConfirmDeleteRun, onDismiss = onCancelDeleteRun)
                }
                // From a join request notification
                val prompt = ui.joinPrompt
                if (prompt != null && ui.identity != null && ui.disputeConfirm == null && !blocked) {
                    JoinPromptDialog(
                        prompt,
                        onAccept = { onAcceptJoin(prompt.id) },
                        onDecline = { onDeclineJoin(prompt.id) },
                        onDismiss = onDismissJoinPrompt,
                    )
                }
                val sheet = ui.joinSheet
                if (sheet != null && (screen is Screen.Summary || screen is Screen.RunDetail)) {
                    JoinCandidatesDialog(sheet, onAsk = onProposeJoin, onDismiss = onCloseJoinCandidates)
                }
            }
        }
        // The Map and History screens hold the button in their row of pills, clear of their notices
        val spot = feedbackSpot(screen)
        if (feedbackOn && spot != null) {
            FeedbackButton(
                saved = feedbackSaved,
                onClick = onFeedbackTap,
                modifier =
                    Modifier
                        .align(spot.corner.alignment())
                        .safeDrawingPadding()
                        .placedAt(spot),
            )
        }
    }
}
