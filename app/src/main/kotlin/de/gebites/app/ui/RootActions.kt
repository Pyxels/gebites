package de.gebites.app.ui

import de.gebites.app.feedback.Picture
import de.gebites.app.imports.HealthSession
import de.gebites.core.api.DeviceDto
import de.gebites.core.score.Season
import kotlinx.coroutines.Deferred

/** First start: check the server address, and join, or "I already play" with a code from another device. */
class FirstStartActions(
    val onCheckServer: (String) -> Unit,
    val onJoin: (url: String, name: String, colorIndex: Int, inviteCode: String) -> Unit,
    val onPair: (url: String, code: String) -> Unit,
    /** Switching between joining and "I already play". */
    val onSwitchForm: () -> Unit,
)

/** The run being recorded and its summary. */
class RunActions(
    /** Run: the battery notice and the permissions first when due, then the run starts. */
    val onRun: () -> Unit,
    val onPause: () -> Unit,
    val onResume: () -> Unit,
    val onStop: () -> Unit,
    val onDismissSummary: () -> Unit,
    val onTurnOnLocation: () -> Unit,
    /** Continue on "Run interrupted": the run records on. */
    val onContinueInterrupted: () -> Unit,
    /** Finish run on "Run interrupted": the run is saved as it was at its last fix. */
    val onFinishInterrupted: () -> Unit,
)

/** Opening and closing the screens over the map, and Back (see [NavigationController.back]). */
class NavActions(
    val onBack: (screen: Screen, landStory: Boolean) -> Unit,
    /** The Run button: the Run menu. */
    val onOpenRunMenu: () -> Unit,
    val onCloseRunMenu: () -> Unit,
    val onOpenLeaderboard: () -> Unit,
    /** The standings at a past season (the header's line about last month's end). */
    val onOpenSeason: (String) -> Unit,
    /** Recap on a final month of the leaderboard: its recap over it. */
    val onOpenRecap: (String) -> Unit,
    val onCloseLeaderboard: () -> Unit,
    /** My badge: the You screen. */
    val onOpenYou: () -> Unit,
    val onCloseYou: () -> Unit,
    val onOpenAbout: () -> Unit,
    val onCloseAbout: () -> Unit,
    /** Garmin or Polar in the Run menu or on the Import screen: their settings. */
    val onOpenImportSettings: (SettingsPlace) -> Unit,
    val onCloseImportSettings: () -> Unit,
    val onOpenMyRuns: () -> Unit,
    val onCloseMyRuns: () -> Unit,
    /** A run of "My runs": its own detail, or for a run only on the server the one of a land story's run. */
    val onOpenRun: (RunTarget) -> Unit,
    /** "Open run" in a land story: my run or another player's. */
    val onOpenStoryRun: (RunTarget) -> Unit,
    val onCloseRunDetail: () -> Unit,
    /** The X on a run's detail: straight to the map. */
    val onCloseRunToMap: () -> Unit,
    val onOpenImport: () -> Unit,
    val onCloseImport: () -> Unit,
    val onOpenHistory: () -> Unit,
    /** "How it works" (You, the header's month, the map's first card); Back returns there. */
    val onOpenHowItWorks: () -> Unit,
    val onCloseHowItWorks: () -> Unit,
    /** The leaderboard's (i): "How it works" at points and seasons. */
    val onOpenHowPoints: () -> Unit,
    /**
     * A tap on the map; [badge] is the owner set key of the badge tapped, null off the badges, [landmark] the id of the
     * landmark tapped, null off the landmarks.
     */
    val onTapMap: (lon: Double, lat: Double, badge: String?, landmark: String?) -> Unit,
    val onCloseLand: () -> Unit,
    /** A row of the leaderboard: that player's view over the map. */
    val onOpenPlayer: (String) -> Unit,
    /** A run in the player view's list: framed and outlined on the map. */
    val onSelectPlayerRun: (Long) -> Unit,
    val onClosePlayer: () -> Unit,
    /** The bell on a player's card: follow them, or no longer. */
    val onFollow: (playerId: String, follow: Boolean) -> Unit,
    val onCloseLandmark: () -> Unit,
)

/** Proposing a landmark: picking its spot (see [LandmarkProposeController]), then the sheet. */
class ProposeActions(
    /** A long press on the map: picking mode there (on the Map screen with no card open). */
    val onLongPress: (lon: Double, lat: Double) -> Unit,
    /** "Propose a landmark" on a landmark's card: picking mode where the map is. */
    val onOpen: () -> Unit,
    /** The map's centre, under the pin, moved; [settled] when the camera came to rest. */
    val onMoved: (lon: Double, lat: Double, settled: Boolean) -> Unit,
    /** The map went to the camera target of that key. */
    val onTargetApplied: (Long) -> Unit,
    val onMyLocation: (lon: Double, lat: Double) -> Unit,
    val onCancel: () -> Unit,
    val onPlace: () -> Unit,
    val onName: (String) -> Unit,
    val onIcon: (String) -> Unit,
    val onPropose: () -> Unit,
    val onCloseSheet: () -> Unit,
)

/** The Landmarks screen (see [LandmarkListController]) and its button on the map. */
class LandmarksActions(
    val onOpen: () -> Unit,
    val onClose: () -> Unit,
    /** Approve ([yes]) or Reject on a proposal. */
    val onVote: (id: String, yes: Boolean) -> Unit,
    /** An approved landmark: back to the map, framed, with its card open. */
    val onOpenLandmark: (String) -> Unit,
    /** Propose: back to the map in picking mode. */
    val onPropose: () -> Unit,
    /** The map's camera came to rest at home with this centre (the list sorts by the distance from it). */
    val onMapIdle: (lon: Double, lat: Double) -> Unit,
    /** The map preview or the row of a pending proposal: the map with the proposal on it, its card open. */
    val onOpenProposal: (String) -> Unit,
    /** Approve ([yes]) or Reject on the card of the proposal shown on the map: back to the list once it is taken. */
    val onVoteProposal: (id: String, yes: Boolean) -> Unit,
    /** Close on that card: back to the list. */
    val onCloseProposal: () -> Unit,
)

/** What the Import screen does. */
class ImportActions(
    val onChooseGpx: () -> Unit,
    val onInstallHealth: () -> Unit,
    val onAllowHealth: () -> Unit,
    val onRetryHealth: () -> Unit,
    val onSession: (HealthSession) -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
    /** Import anyway on a skipped Garmin activity. */
    val onGarminAnyway: (Long) -> Unit,
    /** Import again on a Garmin activity whose run was deleted (asks first). */
    val onGarminAgain: (Long) -> Unit,
    /** An imported Garmin activity: its run's detail. */
    val onOpenRun: (String) -> Unit,
)

/** The Garmin import in the import settings: the key and Check now. */
class GarminActions(
    val onAddKey: () -> Unit,
    val onSaveKey: (String) -> Unit,
    val onCloseKeyDialog: () -> Unit,
    val onCheckNow: () -> Unit,
    val onRemoveKey: () -> Unit,
    /** Garmin Connect's key page or Garmin's terms, in the browser. */
    val onOpenUrl: (String) -> Unit,
)

/** Polar, or Garmin on the server, in the import settings and on the Import screen (see [FetchController]). */
class FetchActions(
    val onRetry: () -> Unit,
    /** "Connect Polar" or "Connect again": what it means first. */
    val onConnect: () -> Unit,
    val onContinue: () -> Unit,
    val onCloseConnect: () -> Unit,
    val onCheckNow: () -> Unit,
    /** Polar: Disconnect; Garmin: Remove key. */
    val onDisconnect: () -> Unit,
    /** Garmin: how often the server checks. */
    val onInterval: (Int) -> Unit,
    /** Import anyway on a skipped activity. */
    val onAnyway: (String) -> Unit,
    /** Import again on an activity whose run was deleted (asks first). */
    val onAgain: (String) -> Unit,
    val onConfirmAgain: () -> Unit,
    val onCancelAgain: () -> Unit,
    /** An imported activity: its run's detail. */
    val onOpenRun: (String) -> Unit,
    /** Polar's privacy notice, in the browser. */
    val onOpenUrl: (String) -> Unit,
)

/** My devices, from the You screen (see [DevicesController]). */
class DevicesActions(
    val onOpen: () -> Unit,
    val onClose: () -> Unit,
    val onRetry: () -> Unit,
    val onSignOut: (DeviceDto) -> Unit,
    val onConfirmSignOut: () -> Unit,
    val onCancelSignOut: () -> Unit,
    /** "Add a device" and "New code". */
    val onNewCode: () -> Unit,
    val onClosePairing: () -> Unit,
)

/** The news cards on the map, "We didn't run together", join requests and "Ran with someone?". */
class JoinActions(
    val onDismissNews: (MapNews) -> Unit,
    /** Show on land taken: the map shows it. */
    val onShowNews: (MapNews) -> Unit,
    /** "We didn't run together" on the card of a run found to be shared. */
    val onDisputeNews: (MapNews.Shared) -> Unit,
    val onRequestDispute: (Long) -> Unit,
    val onConfirmDispute: () -> Unit,
    val onCancelDispute: () -> Unit,
    val onAccept: (String) -> Unit,
    val onDecline: (String) -> Unit,
    val onDismissPrompt: () -> Unit,
    val onAskJoin: (Long) -> Unit,
    val onPropose: (Long) -> Unit,
    val onCloseCandidates: () -> Unit,
)

/** Delete on a run, and its question. */
class DeleteActions(
    val onDelete: (String) -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
)

/** "Close the loop" on a run's summary and detail, and its question (see [CloseLoopController]). */
class CloseActions(
    val onRequest: (RunCloseUi) -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
)

/** The account, the sync, the update, the season recap and the system settings the screens link to. */
class AppActions(
    val onSync: () -> Unit,
    val onJoinAgain: () -> Unit,
    val onChangeColor: (index: Int, onFailed: () -> Unit) -> Unit,
    val onDownloadUpdate: () -> Unit,
    val onLaterUpdate: () -> Unit,
    /** Last month's recap opens by itself (the map is on screen): once, and no notification follows. */
    val onAutoRecap: (Season) -> Unit,
    /** The map's camera went to that frame. */
    val onFrame: (MapFrame) -> Unit,
    val onOpenMonthStart: (MonthStartUi) -> Unit,
    val onCloseMonthStart: (MonthStartUi) -> Unit,
    /** The aging step on the new month's card: the card goes, the map shows that land. */
    val onShowMonthStartAging: (MonthStartUi) -> Unit,
    /** The line about land that ages soon: its card opens. */
    val onOpenAging: () -> Unit,
    val onShowAging: (AgingLandUi) -> Unit,
    val onLetAge: (AgingLandUi, Boolean) -> Unit,
    val onCloseAging: () -> Unit,
    val onToggleAgingReminders: () -> Unit,
    val onOpenAppSettings: () -> Unit,
    val onAllowBackground: () -> Unit,
    val onBatterySettings: () -> Unit,
    val onBackgroundHelp: () -> Unit,
    val onNotificationSettings: () -> Unit,
    /** The map showed the claims up to a seq (Look > Motion). */
    val onStampMark: (Long) -> Unit = {},
    /** The map showed the aging steps of its land as of a time (Look > Motion). */
    val onAgingMark: (Long) -> Unit = {},
)

/** Everything the screens of [GebitesRoot] do, by feature. */
class RootActions(
    val firstStart: FirstStartActions,
    val run: RunActions,
    val nav: NavActions,
    val imports: ImportActions,
    val join: JoinActions,
    val delete: DeleteActions,
    val close: CloseActions,
    val history: HistoryActions,
    val app: AppActions,
    val garmin: GarminActions,
    val polar: FetchActions,
    val garminServer: FetchActions,
    val propose: ProposeActions,
    val landmarks: LandmarksActions,
    val devices: DevicesActions,
    val followed: FollowedActions,
    val recap: RecapActions,
    val whatsNew: WhatsNewActions,
)

/**
 * Feedback mode: [on] gives every screen a Feedback button, [waiting] reports wait to be sent, [saved] shows the
 * button's tick; a tap starts the picture of the screen and calls [onFeedback]. A data class, so GebitesRoot can
 * skip recomposing when it is built anew with the same values (the callbacks are stable method references).
 */
data class RootFeedback(
    val on: Boolean = false,
    val waiting: Int = 0,
    val saved: Boolean = false,
    val onToggle: () -> Unit = {},
    val onFeedback: (screen: String, picture: Deferred<Picture?>) -> Unit = { _, _ -> },
)

/** What only the activity can do: ask for permissions, pick files and open system screens and the browser. */
class SystemActions(
    /** Run: the battery notice and the permissions first when due, then the run starts. */
    val onRun: () -> Unit,
    /** Continue on "Run interrupted": the location service starts again. */
    val onContinueInterrupted: () -> Unit,
    /** Finish run on "Run interrupted": the run ends, and its notification goes. */
    val onFinishInterrupted: () -> Unit,
    val onTurnOnLocation: () -> Unit,
    val onChooseGpx: () -> Unit,
    val onInstallHealth: () -> Unit,
    val onAllowHealth: () -> Unit,
    val onDownloadUpdate: () -> Unit,
    val onOpenAppSettings: () -> Unit,
    val onAllowBackground: () -> Unit,
    val onBatterySettings: () -> Unit,
    val onBackgroundHelp: () -> Unit,
    /** Android's page for this app's notifications. */
    val onNotificationSettings: () -> Unit,
    val onOpenUrl: (String) -> Unit,
    /** Following turned on: Android's notification question when they are not allowed. */
    val onAskNotifications: () -> Unit,
)

/** The screens' actions: the controllers of [vm], and [system] for what only the activity can do. */
fun rootActions(
    vm: MainViewModel,
    system: SystemActions,
): RootActions {
    val nav = vm.nav
    val join = vm.join
    val imports = vm.imports
    val runs = vm.runs
    val session = vm.session
    val land = vm.land
    return RootActions(
        firstStart =
            FirstStartActions(
                vm.firstStart::checkServer,
                vm.firstStart::join,
                vm.firstStart::pair,
                vm.firstStart::clearError,
            ),
        run =
            RunActions(
                onRun = system.onRun,
                onPause = session::pauseRun,
                onResume = session::resumeRun,
                onStop = session::stopRun,
                onDismissSummary = session::dismissSummary,
                onTurnOnLocation = system.onTurnOnLocation,
                onContinueInterrupted = system.onContinueInterrupted,
                onFinishInterrupted = system.onFinishInterrupted,
            ),
        nav =
            NavActions(
                onBack = nav::back,
                onOpenRunMenu = {
                    nav.openRunMenu()
                    vm.refreshServerRuns()
                    vm.garmin.refresh()
                },
                onCloseRunMenu = nav::closeRunMenu,
                onOpenLeaderboard = nav::openLeaderboard,
                onOpenSeason = nav::openStandings,
                onOpenRecap = { nav.openRecap(it) },
                onCloseLeaderboard = nav::closeLeaderboard,
                onOpenYou = {
                    nav.openYou()
                    // The rows say how many there are
                    vm.devices.open()
                    vm.refreshFollows()
                },
                onCloseYou = nav::closeYou,
                onOpenAbout = nav::openAbout,
                onCloseAbout = nav::closeAbout,
                onOpenImportSettings = {
                    nav.openImportSettings(it)
                    vm.garmin.refresh()
                },
                onCloseImportSettings = nav::closeImportSettings,
                onOpenMyRuns = {
                    nav.openMyRuns()
                    vm.refreshServerRuns()
                },
                onCloseMyRuns = nav::closeMyRuns,
                onOpenRun = nav::openRun,
                onOpenStoryRun = nav::openRun,
                onCloseRunDetail = nav::closeRunDetail,
                onCloseRunToMap = nav::closeRunToMap,
                onOpenImport = imports::openImport,
                onCloseImport = imports::closeImport,
                onOpenHistory = nav::openHistory,
                onOpenHowItWorks = { nav.openHowItWorks() },
                onOpenHowPoints = { nav.openHowItWorks(HelpTopic.POINTS) },
                onCloseHowItWorks = nav::closeHowItWorks,
                onTapMap = vm::tapMap,
                onCloseLand = land::close,
                onOpenPlayer = nav::openPlayer,
                onSelectPlayerRun = vm.player::select,
                onClosePlayer = vm.player::close,
                onFollow = { id, follow ->
                    vm.follow.set(FollowTap.Player(id, follow))
                    if (follow) system.onAskNotifications()
                },
                onCloseLandmark = vm.landmark::close,
            ),
        imports =
            ImportActions(
                onChooseGpx = system.onChooseGpx,
                onInstallHealth = system.onInstallHealth,
                onAllowHealth = system.onAllowHealth,
                onRetryHealth = imports::refreshHealth,
                onSession = imports::importHealthSession,
                onConfirm = imports::confirmImport,
                onCancel = imports::cancelImport,
                onGarminAnyway = imports::importGarmin,
                onGarminAgain = imports::importGarminAgain,
                onOpenRun = {
                    imports.closeImport()
                    nav.openRunDetail(it)
                },
            ),
        join =
            JoinActions(
                onDismissNews = vm::dismissNews,
                onShowNews = vm::showNews,
                onDisputeNews = { news -> news.disputeSeq?.let { join.requestDispute(it, news.claimSeq) } },
                onRequestDispute = { join.requestDispute(it) },
                onConfirmDispute = join::confirmDispute,
                onCancelDispute = join::cancelDispute,
                onAccept = join::acceptJoin,
                onDecline = join::declineJoin,
                onDismissPrompt = join::dismissJoinPrompt,
                onAskJoin = join::openJoinCandidates,
                onPropose = join::proposeJoin,
                onCloseCandidates = join::closeJoinCandidates,
            ),
        delete = DeleteActions(runs::requestDelete, runs::confirmDelete, runs::cancelDelete),
        close = CloseActions(vm.closeLoop::request, vm.closeLoop::confirm, vm.closeLoop::cancel),
        history =
            HistoryActions(
                onBackToNow = nav::closeHistory,
                onTogglePlay = vm.history::togglePlay,
                onScrub = vm.history::scrubTo,
                onScrubEnd = vm.history::scrubEnd,
                onPreviousChange = vm.history::previousChange,
                onNextChange = vm.history::nextChange,
                onShowRun = vm.history::showClaim,
                onOpenRun = nav::openRun,
                onCloseLand = land::close,
                onCloseLandmark = vm.landmark::close,
            ),
        app =
            AppActions(
                onSync = vm::requestSync,
                onJoinAgain = vm.firstStart::rejoin,
                onChangeColor = vm::changeColor,
                onDownloadUpdate = system.onDownloadUpdate,
                onLaterUpdate = vm.update::later,
                onAutoRecap = vm.recap::autoOpen,
                onFrame = vm.recap::framed,
                onOpenMonthStart = { vm.recap.openMonthStartStandings(it.season) },
                onCloseMonthStart = { vm.recap.closeMonthStart(it.season) },
                onShowMonthStartAging = vm.recap::showMonthStartAging,
                onOpenAging = vm::openAging,
                onShowAging = vm.aging::show,
                onLetAge = vm.aging::letAge,
                onCloseAging = vm.aging::close,
                onToggleAgingReminders = vm.aging::toggleReminders,
                onOpenAppSettings = system.onOpenAppSettings,
                onAllowBackground = system.onAllowBackground,
                onBatterySettings = system.onBatterySettings,
                onBackgroundHelp = system.onBackgroundHelp,
                onNotificationSettings = system.onNotificationSettings,
                onStampMark = vm::stampsShown,
                onAgingMark = vm::agingShown,
            ),
        garmin =
            GarminActions(
                onAddKey = vm.garmin::openKeyDialog,
                onSaveKey = vm.garmin::saveKey,
                onCloseKeyDialog = vm.garmin::closeKeyDialog,
                onCheckNow = vm.garmin::checkNow,
                onRemoveKey = vm.garmin::removeKey,
                onOpenUrl = system.onOpenUrl,
            ),
        polar = fetchActions(vm.polar, vm, system),
        garminServer = fetchActions(vm.garminServer, vm, system),
        propose =
            ProposeActions(
                onLongPress = { lon, lat ->
                    // As with every other card open
                    if (!vm.aging.isOpen) vm.propose.longPress(lon, lat)
                },
                onOpen = vm.propose::openHere,
                onMoved = vm.propose::moved,
                onTargetApplied = vm.propose::targetApplied,
                onMyLocation = vm.propose::centreOn,
                onCancel = vm.propose::cancel,
                onPlace = vm.propose::place,
                onName = vm.propose::setName,
                onIcon = vm.propose::setIcon,
                onPropose = vm.propose::propose,
                onCloseSheet = vm.propose::closeSheet,
            ),
        landmarks =
            LandmarksActions(
                onOpen = nav::openLandmarks,
                onClose = nav::closeLandmarks,
                onVote = vm.landmarks::vote,
                onOpenLandmark = vm.landmarks::openLandmark,
                onPropose = vm.landmarks::propose,
                onMapIdle = vm.landmarks::mapMoved,
                onOpenProposal = vm.proposal::show,
                onVoteProposal = vm.proposal::vote,
                onCloseProposal = vm.proposal::close,
            ),
        devices =
            DevicesActions(
                onOpen = {
                    nav.openDevices()
                    vm.devices.open()
                },
                onClose = nav::closeDevices,
                onRetry = vm.devices::load,
                onSignOut = vm.devices::requestSignOut,
                onConfirmSignOut = vm.devices::confirmSignOut,
                onCancelSignOut = vm.devices::cancelSignOut,
                onNewCode = vm.devices::newCode,
                onClosePairing = vm.devices::closePairing,
            ),
        followed =
            FollowedActions(
                onOpen = nav::openFollowed,
                onClose = nav::closeFollowed,
                onSet = {
                    vm.follow.set(it)
                    if (it.on) system.onAskNotifications()
                },
                onRefresh = vm::refreshFollows,
                onNotifications = system.onNotificationSettings,
            ),
        recap =
            RecapActions(
                onClose = nav::closeRecap,
                onOpenStandings = nav::openRecapStandings,
                onShowMyLand = {
                    nav.closeRunToMap()
                    vm.ui.value.identity
                        ?.playerId
                        ?.let(nav::openPlayer)
                },
                onRun = {
                    nav.closeRunToMap()
                    system.onRun()
                },
                onShowAging = { step ->
                    nav.closeRunToMap()
                    vm.recap.showAging(step)
                },
                // Over the recap: Back returns to it
                onHowItWorks = { nav.openHowItWorks() },
                onHowAwards = { nav.openHowItWorks(HelpTopic.AWARDS) },
                onStory = nav::showRecapStory,
            ),
        whatsNew =
            WhatsNewActions(
                onOpen = { nav.openWhatsNew(WhatsNewList.New) },
                onOpenAll = { nav.openWhatsNew(WhatsNewList.All) },
                onDismiss = vm::dismissWhatsNew,
                onClose = nav::closeWhatsNew,
                onTry = nav::openFromWhatsNew,
            ),
    )
}

private fun fetchActions(
    fetch: FetchController,
    vm: MainViewModel,
    system: SystemActions,
) = FetchActions(
    onRetry = fetch::reload,
    onConnect = fetch::openConnect,
    onContinue = fetch::connect,
    onCloseConnect = fetch::closeConnect,
    onCheckNow = fetch::checkNow,
    onDisconnect = fetch::disconnect,
    onInterval = fetch::setInterval,
    onAnyway = fetch::importAnyway,
    onAgain = fetch::requestAgain,
    onConfirmAgain = fetch::confirmAgain,
    onCancelAgain = fetch::cancelAgain,
    onOpenRun = vm::openFetchedRun,
    onOpenUrl = system.onOpenUrl,
)
