package de.gebites.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.gebites.app.AppGraph
import de.gebites.app.BuildConfig
import de.gebites.app.account.Identity
import de.gebites.app.account.IdentityStore
import de.gebites.app.guarded
import de.gebites.app.imports.HealthReader
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.RunImporter
import de.gebites.app.imports.ServerFetch
import de.gebites.app.imports.garmin.GarminKeyPlace
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.toFetch
import de.gebites.app.landmark.PhotoCache
import de.gebites.app.landmark.PhotoQueue
import de.gebites.app.net.GebitesApi
import de.gebites.app.notify.SeasonRecapStore
import de.gebites.app.notify.fetchTold
import de.gebites.app.notify.toldOf
import de.gebites.app.notify.withTold
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.sync.DisputeOutcome
import de.gebites.app.sync.JoinOutcome
import de.gebites.app.sync.JoinResult
import de.gebites.app.sync.RecapSource
import de.gebites.app.sync.ShownMarks
import de.gebites.app.sync.SyncEngine
import de.gebites.app.sync.SyncStatus
import de.gebites.app.sync.SyncStore
import de.gebites.app.sync.knownOnServer
import de.gebites.app.sync.myRunStart
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.RunsRender
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.app.update.UpdateNotice
import de.gebites.app.whatsnew.WhatsNew
import de.gebites.app.whatsnew.WhatsNewEntry
import de.gebites.app.world.ServerViews
import de.gebites.app.world.WorldStore
import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.PairingCodeDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.UploadResult
import de.gebites.core.score.Season
import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.locationtech.jts.geom.MultiPolygon
import java.io.IOException

/**
 * The composition root of the screens: it wires the feature controllers (each a plain class on [viewModelScope],
 * testable on the JVM) and combines their states into [ui]. "My runs", the score, Import and First start have states
 * of their own, collected apart.
 */
class MainViewModel(
    private val recorder: RunRecorder,
    private val runStore: RunStore,
    private val worldStore: WorldStore,
    /** What only the server knows, asked for when it is looked at. */
    private val views: ServerViews,
    private val syncStore: SyncStore,
    private val identityStore: IdentityStore,
    private val sync: SyncEngine,
    apiFor: (String, String?) -> GebitesApi,
    private val clock: () -> Long,
    importer: RunImporter,
    health: HealthReader,
    /** The Garmin Connect import with the player's own key. */
    garminSync: GarminSync,
    /** This app's version; null never shows an update. */
    appVersion: AppVersion?,
    updateNotice: UpdateNotice,
    /** The season recap's memory (see [SeasonRecapStore]). */
    seasonRecaps: SeasonRecapStore,
    /** The recaps of final seasons, from the server. */
    recaps: RecapSource,
    /** Whether notifications were asked for already, and how to mark it (see [RunNotificationAsk]). */
    notificationsDecided: () -> Boolean = { true },
    decideNotifications: () -> Unit = {},
    allowHttp: Boolean = BuildConfig.DEBUG,
    /** This phone's name in the list of my devices, sent when it joins. */
    deviceLabel: String = DeviceLimits.DEFAULT_LABEL,
    /** Whether the world, the sync file and the runs are loaded from disk (false at first after a cold start). */
    private val loaded: Flow<Boolean> = flowOf(true),
    /** Where my Garmin key is (rule 27); null tells the server nothing (tests). */
    garminPlace: GarminKeyPlace? = null,
    /** Landmark photo changes waiting for the sync; null changes nothing (tests). */
    photoQueue: PhotoQueue? = null,
    /** The landmark pictures seen; null shows none (tests). */
    photoCache: PhotoCache? = null,
    /** Whether the app is on screen now (between onStart and onStop). */
    private val onScreen: () -> Boolean = { true },
    /** Whether Android shows this app's notifications now. */
    notificationsOn: () -> Boolean = { true },
    /** What changed for the player; null shows nothing (tests). */
    private val whatsNew: WhatsNew? = null,
    /** The "Aging reminders" switch and the land let age. */
    agingReminders: AgingReminders = AgingReminders(),
) : ViewModel() {
    private val scope = viewModelScope
    private val claims = worldStore.state
    private val syncData = syncStore.state
    private val identity = identityStore.identity

    val messages = MessageController(scope)

    /** A run's or a photo's notification was tapped and waits for the world to load (see [openOtherRunFromNotice]). */
    private val openingNotice = MutableStateFlow(false)

    /** Something only the server knows was asked for and it did not answer. */
    private fun sayOffline() {
        // Told from wherever the answer was waited for
        scope.launch { messages.show(UiMessage.Offline) }
    }

    /** The photos of the landmarks I hold: add, use again, remove (rules 38 to 41). */
    val photos =
        LandmarkPhotoController(
            scope,
            photoQueue,
            photoCache,
            messages,
            requestSync = { sync.requestSync() },
            clock = clock,
            nameOf = { id ->
                syncData.value.landmarks
                    .firstOrNull { it.id == id }
                    ?.name
            },
        )

    private val board =
        BoardData(
            scope,
            claims,
            worldStore.scores,
            views,
            syncData,
            runStore.runs,
            identity,
            loaded,
            clock,
            RunClaimCache(),
            photos.pending,
            runStore::load,
        )

    /** History's time and Play; Play runs only while history is on screen. */
    val history =
        HistoryController(
            scope,
            clock,
            history = { claims.value.historyIndex },
            canPlay = { ui.value.screen == Screen.History },
        )

    private val historyView =
        HistoryView(
            scope,
            history,
            claims,
            board.landmarkData,
            board.owners,
            views,
            board::nextVersion,
            ::sayOffline,
            clock,
        )

    val land =
        LandStoryController(
            claims,
            board.owners,
            runStore.runs,
            board.pendingClaims,
            historyView.frame,
            historyView.shown,
            views,
            historyAt = historyView.at,
            onOffline = ::sayOffline,
            canTap = { ui.value.screen.let { it == Screen.Map || it == Screen.History } },
        )

    /** The run tracks the player view and the detail of another player's run draw, loaded on demand. */
    private val tracks =
        PlayerTracks(
            meId = { identity.value?.playerId },
            localRun = runStore::load,
            fetch = sync::fetchRunTrack,
            closeLineOf = { run ->
                board.claimCache
                    .closingOf(run)
                    .line
                    ?.let { listOf(it.from, it.to) }
                    .orEmpty()
            },
        )

    /** Another player's land and runs, from the leaderboard or a badge on the map. */
    val player =
        PlayerViewController(
            claims,
            board.owners,
            canOpen = { PlayerViewController.opensOn(ui.value.screen) },
            canTapBadge = { ui.value.screen == Screen.Map },
            land = land,
            views = views,
            tracks = tracks,
            onOffline = ::sayOffline,
        )

    /** A landmark's card, from its marker on the map. */
    val landmark =
        LandmarkViewController(
            board.landmarks,
            canTap = { ui.value.screen == Screen.Map },
            land = land,
            player = player,
            history = historyView,
            inHistory = { ui.value.screen == Screen.History },
        )

    val join =
        JoinController(scope, claims, syncData, board.owners, identity, clock, SyncJoinServer(sync), messages)

    /** The bell on a player's card, and the page Followed players. */
    val follow =
        FollowController(scope, syncData, board.owners, messages, notificationsOn) { account, tap ->
            when (tap) {
                is FollowTap.Player -> sync.setFollow(account, tap.id, tap.on)
                is FollowTap.Everyone -> sync.followEveryone(account, tap.on)
                is FollowTap.NewPlayers -> sync.followNewPlayers(account, tap.on)
            }
        }

    /** The reactions under a landmark's photo (rule 47). */
    val reactions =
        ReactionController(scope, worldStore.reactions, board.owners, messages, sync::react)

    /** What the notifications told, on the map until it is put away. */
    private val news: Flow<List<MapNews>> =
        combine(
            claims,
            worldStore.scores,
            syncData,
            board.owners,
            minuteTicks(clock),
        ) { log, scores, data, owners, now ->
            guarded("News on the map", emptyList()) { mapNewsOf(log, data, owners, now, scores) }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /** My land about to age: the line and the edges on the map, and the card behind them. */
    val aging = AgingSoonController(worldStore.scores, claims, identity, minuteTicks(clock), agingReminders, clock)

    /** Proposing a landmark: picking its spot on the map, then its name and icon. */
    val propose =
        LandmarkProposeController(
            scope,
            syncData,
            board.landmarks,
            identity,
            clock,
            { sync.proposeLandmark(it) },
            messages,
            canPick = { ui.value.screen == Screen.Map },
            land = land,
            player = player,
            landmark = landmark,
        )

    /** The Landmarks screen and the badge on its button: voting, the landmarks, my proposals. */
    val landmarks =
        LandmarkListController(
            scope,
            syncData,
            board.landmarks,
            board.owners,
            identity,
            runStore.runs,
            clock,
            { id, yes -> sync.voteLandmark(id, yes) },
            messages,
            landmark,
            propose,
            closeList = { nav.closeLandmarks() },
        )

    /** A pending proposal shown on the map from the Landmarks screen, which stays open under it. */
    val proposal =
        ProposalViewController(
            landmarks.ui,
            board.landmarks,
            canShow = { ui.value.screen == Screen.Landmarks },
            land = land,
            player = player,
            landmark = landmark,
            castVote = landmarks::vote,
        )

    /** "Close the loop" on a run's summary and detail. */
    val closeLoop = CloseLoopController(scope, sync::closeRun, messages)

    val session =
        RunSessionController(
            scope,
            recorder,
            claims,
            syncData,
            board.owners,
            identity,
            clock,
            board.claimCache,
            messages,
            runSessionHooks(
                { nav },
                { land },
                { player },
                { landmark },
                { propose },
                { join },
                { closeLoop },
                { proposal },
                sync = { sync.requestSync() },
                closeAging = { aging.close() },
            ),
            closeLoop.closing,
        )

    val imports: ImportController =
        ImportController(
            scope,
            importer,
            health,
            runStore.runs,
            me = { identity.value?.playerId },
            clock,
            object : ImportHooks {
                override fun closeLand() {
                    aging.close()
                    land.close()
                    player.close()
                    landmark.close()
                    propose.cancel()
                }

                override suspend fun showImported(run: RecordedRun) = session.showImported(run, SummaryKind.Imported)

                override fun openAlreadyImported(runId: String) = nav.openRunDetail(runId, alreadyImported = true)
            },
            garminSync,
        )

    /** The Garmin section of the import settings; runs Check now imported upload with the next sync. */
    val garmin =
        GarminController(scope, garminSync, garminPlace) { imported ->
            sync.requestSync()
            messages.show(UiMessage.GarminImported(imported.size, imported.last().distanceM))
        }

    /** Polar on the server: its section of the import settings and its card on the Import screen. */
    val polar = FetchController(ImportSource.Polar, scope, SyncPolar(sync), clock, FetchedHooks(ImportSource.Polar))

    /** Garmin with my key on the server: the same; asked for only while the server holds it ([garminServerShown]). */
    val garminServer =
        FetchController(ImportSource.Garmin, scope, SyncGarmin(sync), clock, FetchedHooks(ImportSource.Garmin))

    /** A tap on an activity the server imported: my run when this phone has it too, else the one on the server. */
    fun openFetchedRun(id: String) {
        imports.closeImport()
        nav.openRun(if (runStore.runs.value.any { it.id == id }) RunTarget.Mine(id) else RunTarget.Other(id))
    }

    private inner class FetchedHooks(
        private val source: ImportSource,
    ) : FetchHooks {
        /** Runs the server was asked to list, each once: one it never lists must not ask at every poll. */
        private val askedFor = HashSet<String>()

        override fun answered(state: ServerFetch) {
            val data = syncData.value
            val mine = runStore.runs.value
            val unknown =
                unknownRuns(state) { id -> mine.any { it.id == id } || knownOnServer(id, claims.value, data) }
            if (askedFor.addAll(unknown)) sync.refreshServerRuns()
            // The key went from the server (here or in the web app): the phone may offer one of its own again
            if (source == ImportSource.Garmin && state.connected != garmin.keyOnServer.value) garmin.refresh()
        }

        override fun imported() = sync.refreshServerRuns()

        override fun connected() = messages.show(UiMessage.PolarConnected)

        override fun importedByHand(distanceM: Double?) = messages.show(UiMessage.FetchImported(source, distanceM))
    }

    val polarUi: StateFlow<FetchUi> = withRows(polar.ui, ImportSource.Polar)
    val garminServerUi: StateFlow<FetchUi> = withRows(garminServer.ui, ImportSource.Garmin)

    /** [fetched] with its rows, as of this minute: what they open and cover depends on the claims and my runs. */
    private fun withRows(
        fetched: Flow<FetchUi>,
        source: ImportSource,
    ): StateFlow<FetchUi> =
        combine(fetched, claims, runStore.runs, syncData, minuteTicks(clock)) { ui, log, mine, data, _ ->
            // The clock now, not the tick's: a check that just ended is newer than the minute
            val now = clock()
            ui.copy(
                nowMs = now,
                rows =
                    guarded("Rows of $source", emptyList()) {
                        fetchRows(
                            ui.state,
                            now,
                            known = { id -> mine.any { it.id == id } || knownOnServer(id, log, data) },
                            startOf = { id -> myRunStart(id, mine, data) },
                        )
                    },
            )
        }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), FetchUi(source))

    val nav: NavigationController =
        NavigationController(
            history,
            hasHistory = { claims.value.historyIndex.size > 0 },
            navigationHooks(
                { land },
                { player },
                { landmark },
                { session },
                { imports },
                { runs },
                { join },
                { propose },
                { closeLoop },
                { proposal },
                whatsNewSeen = ::dismissWhatsNew,
                closeAging = { aging.close() },
            ),
            joined = { identity.value != null },
        )

    val runs: RunsController =
        RunsController(
            scope,
            runStore.runs,
            runStore::load,
            syncData,
            claims,
            board.owners,
            clock,
            board.claimCache,
            nav,
            messages,
            deleteRun = sync::deleteRun,
            onDeleted = session::runDeleted,
            closingIds = closeLoop.closing,
            serverRoute = { run -> if (runStore.pointsDropped(run.id)) tracks.serverRoute(run) else null },
            landmarks = board.landmarks,
            views = views,
        )

    /** The detail of another player's run, and a tap on land while a run's detail shows. */
    val otherRun =
        OtherRunController(
            scope,
            claims,
            board.owners,
            runStore.runs,
            board.pendingClaims,
            syncData,
            clock,
            nav,
            views,
            tracks,
            runs.deletingIds,
            closeLoop.closing,
            board.claimCache,
            ::sayOffline,
        )

    /**
     * A tap on the map; [badge] and [landmark] as in [RootActions]: while a run's detail shows it opens the run of the
     * land tapped (see [OtherRunController.tap]), else the landmark card, the player view or the land story.
     */
    fun tapMap(
        lon: Double,
        lat: Double,
        badge: String?,
        landmark: String?,
    ) {
        val screen = ui.value.screen
        if (screen is Screen.RunDetail || screen is Screen.OtherRunDetail) {
            otherRun.tap(lon, lat)
        } else {
            aging.close()
            // Play rests while the player reads a card, which may stand where Pause is
            if (screen == Screen.History) history.stop()
            this.landmark.tapMap(lon, lat, badge, landmark)
        }
    }

    val firstStart =
        FirstStartController(
            scope,
            apiFor,
            // A player who joined after last month ended was not in it: no recap or new month's card of it. Another
            // phone of a player who was gets both
            SyncRegistration(sync) { joined, registered ->
                val now = clock()
                if (joinedAfterLastMonth(joined.playerCreatedAtMs, registered, now)) {
                    val last = Season.of(now).previous().key
                    seasonRecaps.dismiss(last)
                    seasonRecaps.dismissMonthStart(last)
                }
            },
            allowHttp,
            deviceLabel,
        )

    /** My devices, from the You screen: Sign out on another one, and "Add a device". */
    val devices = DevicesController(scope, SyncDevices(sync), clock)

    val update = UpdateCheck(syncData, appVersion, updateNotice.dismissed, updateNotice::dismiss)

    /** The live score, recomputed on each new claim, player change and minute; apart from [ui] for the tick. */
    val score: StateFlow<ScoreUi> = board.score

    /** The season recap (by itself once, from its notification and the leaderboard) and the new month's card. */
    val recap =
        RecapController(
            scope,
            board.score,
            worldStore.scores,
            views,
            board.owners,
            recaps,
            opened = nav.state.map { it.recap }.distinctUntilChanged(),
            seen = seasonRecaps.dismissed,
            monthStartSeen = seasonRecaps.monthStartDismissed,
            markSeen = seasonRecaps::dismiss,
            markNotified = seasonRecaps::notified,
            dismissMonthStart = seasonRecaps::dismissMonthStart,
            openRecap = { nav.openRecap(it, story = true) },
            openStandings = { nav.openStandings(it) },
            dropRecap = nav::dropRecap,
            showMessage = messages::show,
            // Also until the run's detail, worked out in the background, is there, and while a landmark's card is open
            hold =
                combine(openingNotice, nav.state, landmark.open) { opening, state, card ->
                    opening || state.otherRunId != null || card
                },
        )

    /** The notification question before the first run; here so its step outlives the activity. */
    val runAsk = RunNotificationAsk(notificationsDecided, decideNotifications)

    /** Whether a sync went through this session, and whether the log ever had a claim of mine (first card); what changed since. */
    private val onboarding =
        combine(sync.lastOkMs, claims, identity, whatsNew?.unseen ?: flowOf(emptyList())) { ok, log, me, unseen ->
            OnboardingPart(synced = ok != null, everClaimed = everClaimed(log, me?.playerId), whatsNew = unseen)
        }.distinctUntilChanged()

    /** First start fields: the last server, name and colour, else the build's server address. */
    val prefill =
        identityStore.prefill().let { it.copy(serverUrl = it.serverUrl ?: BuildConfig.SERVER_URL.ifEmpty { null }) }

    val ui: StateFlow<UiState> =
        combine(
            combine(recorder.state, runStore.runs, messages.message, messages.permissionProblem, board.homeRuns) {
                rec,
                runs,
                msg,
                perm,
                home,
                ->
                UiState(
                    rec,
                    runs,
                    msg,
                    perm,
                    cameraRun = home.cameraRun,
                    homeLoaded = home.loaded,
                )
            },
            combine(
                combine(session.summary, session.interrupted, ::Pair),
                combine(board.territory, board.landmarkRender, board.runsRender, ::BoardLand),
                nav.state,
                imports.open,
                identity,
                ::ScreensPart,
            ),
            combine(
                combine(sync.status, sync.loadingMap, ::Pair),
                board.pendingRuns,
                board.pendingLand,
                board.players,
                combine(join.ui, landmarks.needsVote, news, follow.follows, aging.ui, ::PlayersPart),
                ::SyncPart,
            ),
            combine(
                update.verdict,
                combine(runs.runDetail, otherRun.detail, closeLoop.confirm, ::Triple),
                combine(land.story, player.view, landmark.view, landmark.frame, propose.ui, ::MapCards),
                board.lostLand,
                combine(
                    historyView.ui,
                    historyView.available,
                    combine(recap.ui, recap.auto, recap.monthStart, ::RecapCards),
                    onboarding,
                    ::HistoryPart,
                ),
                ::DetailPart,
            ),
            proposal.view,
        ) { state, screens, syncPart, detail, proposalView ->
            state.copy(
                summary = screens.summary,
                interruptedRun = screens.interruptedRun,
                territory = screens.land.territory,
                landmarks = screens.land.landmarks,
                mapRuns = screens.land.runs,
                runMenuOpen = screens.nav.runMenu,
                leaderboardOpen = screens.nav.leaderboard,
                landmarksOpen = screens.nav.landmarks,
                youOpen = screens.nav.you,
                aboutOpen = screens.nav.about,
                devicesOpen = screens.nav.devices,
                followedOpen = screens.nav.followed,
                importSettings = screens.nav.importSettings,
                howItWorksOpen = screens.nav.howItWorks,
                howItWorksAt = screens.nav.howItWorksAt,
                whatsNewOpen = screens.nav.whatsNew,
                myRunsOpen = screens.nav.myRuns,
                importOpen = screens.importOpen,
                identity = screens.identity,
                syncStatus = syncPart.status,
                loadingMap = syncPart.loadingMap,
                pendingCount = syncPart.pending.size,
                pendingLand = syncPart.land,
                players = syncPart.players,
                news = syncPart.others.news,
                follows = syncPart.others.follows,
                aging = syncPart.others.aging,
                disputeConfirm = syncPart.join.disputeConfirm,
                joinRequests = syncPart.join.requests,
                joinPrompt = syncPart.join.prompt,
                joinSheet = syncPart.join.sheet,
                landmarkVotes = syncPart.landmarkVotes,
                update = detail.update,
                runDetail = detail.runDetail,
                otherRun = detail.otherRun,
                closeConfirm = detail.closeConfirm,
                landStory = detail.cards.landStory,
                playerView = detail.cards.playerView,
                landmarkView = detail.cards.landmarkView,
                landmarkFrame = detail.cards.landmarkFrame,
                propose = detail.cards.propose,
                proposalView = proposalView,
                lostJson = detail.lostJson,
                history = detail.history.shown,
                historyAvailable = detail.history.available,
                standingsSeason = screens.nav.standingsSeason,
                standingsJump = screens.nav.standingsJump,
                recap = detail.history.recap.open,
                recapLoading =
                    screens.nav.recap
                        ?.takeIf { detail.history.recap.open == null }
                        ?.let(Season::parse),
                recapStory = screens.nav.recapStory,
                autoRecap = detail.history.recap.auto,
                monthStart = detail.history.recap.monthStart,
                synced = detail.history.onboarding.synced,
                whatsNew = detail.history.onboarding.whatsNew,
                everClaimed = detail.history.onboarding.everClaimed,
            )
        }.stateIn(
            scope,
            SharingStarted.WhileSubscribed(5_000),
            UiState(recorder.state.value, runStore.runs.value, identity = identity.value),
        )

    /** Something with Polar on it shows: the import settings, Import or the Run menu. */
    val polarShown: Flow<Boolean> =
        ui
            .map {
                it.screen == Screen.ImportSettings || it.screen == Screen.Import ||
                    (it.screen == Screen.Map && it.runMenuOpen)
            }.distinctUntilChanged()

    /** The same for Garmin on the server, only while it holds my key. */
    val garminServerShown: Flow<Boolean> =
        combine(polarShown, garmin.keyOnServer) { shown, onServer -> shown && onServer }.distinctUntilChanged()

    init {
        garmin.refresh()
        // The Import screen lists what the server fetched; the import settings only count it, so there nothing is seen
        for (fetch in listOf(polar, garminServer)) {
            scope.launch {
                combine(imports.open, fetch.ui.map { it.state }.distinctUntilChanged()) { open, state ->
                    state.takeIf { open }
                }.collect { it?.let(::fetchSeen) }
            }
        }
        // Another account's Polar or Garmin must not show (the server forgot this phone, joined anew)
        scope.launch {
            identity
                .map { it?.playerId }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    polar.forget()
                    garminServer.forget()
                }
        }
        // Without the minute: time alone takes no land off a card
        recap.watchNews(
            news =
                combine(claims, worldStore.scores, syncData, board.owners) { log, scores, data, owners ->
                    guarded("News shown", emptyList()) { mapNewsOf(log, data, owners, clock(), scores) }
                }.flowOn(Dispatchers.Default),
            running = recorder.state.map { it is RecordingState.Recording },
        )
        // The background job imported while the app is open: a line on the map (its notification waits for closed)
        scope.launch {
            garminSync.backgroundImports.collect { imported ->
                messages.show(UiMessage.GarminImported(imported.size, imported.last().distanceM))
            }
        }
        // An emptied world (another server, a reset) leaves no history to show
        scope.launch { claims.collect { history.logChanged(it.historyIndex) } }
        // The server works the graphs out for whoever looks at them
        scope.launch {
            nav.state
                .map { it.leaderboard }
                .distinctUntilChanged()
                .collect(board::showGraphs)
        }
        // A photo change refused while the app is on screen: told at once; else when it comes back (onResume)
        photos.watchRefused(onScreen)
        // Land taken while the app is open: a message on the screens but the map, which has its card for it
        scope.launch {
            sync.takenWhileOpen.collect { totals ->
                // Nothing shows on the map, so what does must not go for it
                if (ui.value.screen == Screen.Map) return@collect
                landTakenMessage(totals, board.owners.value)?.let { messages.show(it, LAND_MESSAGE_MS) }
            }
        }
    }

    /** Every What's new entry, for the You screen. */
    val allWhatsNew: List<WhatsNewEntry> get() = whatsNew?.entries.orEmpty()

    /** The X on the What's new card, or its list closed. */
    fun dismissWhatsNew() {
        whatsNew?.markSeen()
    }

    /** Back in the app (for example from installing Health Connect): Import's state may have changed. */
    fun onResume() {
        imports.onResume()
        photos.tellRefused()
    }

    /** The app went to the background: Play pauses, and the map counts as looked at (see [visitMarkLeaving]). */
    fun onBackground() {
        history.stop()
        val ask = marks.ask()
        val syncedAt = sync.lastOkMs.value
        scope.launch(Dispatchers.IO) {
            val log = claims.value
            val scores = worldStore.scores.value
            val data = syncData.value
            val owners = board.owners.value
            val now = clock()
            val mark =
                guarded("Visit", data.visit) {
                    val news = mapNewsOf(log, data, owners, now, scores)
                    visitMarkLeaving(data.visit, log, news, syncedAt, now, scores, owners.meId)
                }
            if (mark == data.visit) return@launch
            try {
                marks.write(ask) { if (it.visit == data.visit) it.copy(visit = mark) else it }
            } catch (_: IOException) {
                // Then the next card looks back further; nothing worse
            }
        }
    }

    /** The sync chip or a pull on the leaderboard: everything, the version and the players included. */
    fun requestSync() {
        sync.requestSync(full = true)
    }

    /** When a sync last went through since the app started. */
    val lastSyncMs: StateFlow<Long?> get() = sync.lastOkMs

    /** "My runs" opened: a sync, which lists my runs on the server again (those this phone does not have show too). */
    fun refreshServerRuns() = sync.refreshServerRuns()

    /** Whom I follow shows: asked for again, as another device of mine may have changed it. */
    fun refreshFollows() {
        scope.launch { sync.refreshFollows() }
    }

    /**
     * The detail of a followed player's run [runId] from its notification, once the world is loaded: a run it does
     * not know has no detail. Here, so it outlives an activity made anew meanwhile.
     */
    fun openOtherRunFromNotice(runId: String) {
        openingNotice.value = true
        scope.launch {
            loaded.first { it }
            nav.openOtherRunFromNotice(runId)
            openingNotice.value = false
        }
    }

    /**
     * The card of landmark [id] on the map from the notification of a reaction, once the world is loaded, with my photo
     * [pictureId] whole while the landmark still shows it. A landmark that is gone leaves the map.
     */
    fun openLandmarkFromNotice(
        id: String,
        pictureId: String?,
    ) {
        openingNotice.value = true
        scope.launch {
            loaded.first { it }
            openLandmarkFromNotice(id, pictureId, board.landmarks, nav, landmark, recorder, session, imports, propose)
            openingNotice.value = false
        }
    }

    /** The map's marks, written for the account they were shown in only. */
    private val marks = ShownMarks(syncStore) { identity.value }

    /** The newest claim the map showed (Look > Motion): the land of claims after it stamps in. */
    val stampSeen: StateFlow<Long?> =
        syncData.map { it.stampSeen }.stateIn(scope, SharingStarted.Eagerly, syncData.value.stampSeen)

    /** The activities in [state] showed on the Import screen: the background job tells of none of them. */
    private fun fetchSeen(state: ServerFetch) {
        val before = syncData.value.toldOf(state.source)
        if (fetchTold(state, before) == before) return
        val ask = marks.ask()
        scope.launch(Dispatchers.IO) {
            try {
                marks.write(ask) { it.withTold(state.source, fetchTold(state, it.toldOf(state.source))) }
            } catch (_: IOException) {
                // Then a notification tells it again; nothing worse
            }
        }
    }

    /** The map showed the claims up to [seq] (stamped in, or out of view): their land never stamps again. */
    fun stampsShown(seq: Long) {
        // The account now: a join meanwhile drops the write
        val ask = marks.ask()
        scope.launch(Dispatchers.IO) {
            try {
                marks.write(ask) { if (it.stampSeen == seq) it else it.copy(stampSeen = seq) }
            } catch (_: IOException) {
                // Then it stamps in again next time; nothing worse
            }
        }
    }

    /** Show on a news card: the map shows the land it tells of, outlined until the card is put away. */
    fun showNews(news: MapNews) {
        closeCards()
        when (news) {
            is MapNews.Taken -> recap.showNews(news.seqs)
            is MapNews.Visit -> recap.showNews(news.taken?.seqs.orEmpty(), claimersOf(news.claimed?.seqs.orEmpty()))
            is MapNews.Shared, is MapNews.Accepted -> Unit
        }
    }

    private fun claimersOf(seqs: List<Long>): List<Pair<Long, String>> {
        val bySeq = claims.value.claimsBySeq
        return seqs.mapNotNull { seq -> bySeq[seq]?.let { seq to it.playerId } }
    }

    /** The line about land that ages soon tapped: its card opens. */
    fun openAging() {
        closeCards()
        aging.open()
    }

    /** An open card would keep the camera. */
    private fun closeCards() {
        aging.close()
        player.close()
        landmark.close()
        land.close()
    }

    /** The X on a news card: it does not come back, and its notification and outline go. */
    fun dismissNews(news: MapNews) {
        val ask = marks.ask()
        val now = clock()
        when (news) {
            is MapNews.Taken, is MapNews.Visit -> recap.clearNews()
            is MapNews.Shared -> sync.forgetShared(news.claimSeq)
            is MapNews.Accepted -> sync.forgetJoined(news.eventSeq)
        }
        scope.launch(Dispatchers.IO) {
            try {
                marks.write(ask) { it.without(news, now) }
            } catch (_: IOException) {
                // Then the card stays; nothing worse
            }
        }
    }

    /** When the map last showed the aging steps of its land (Look > Motion): land that stepped down since fades. */
    val agingSeen: StateFlow<Long?> =
        syncData.map { it.agingSeen }.stateIn(scope, SharingStarted.Eagerly, syncData.value.agingSeen)

    /** The map showed the aging steps of its land as of [atMs] (faded, or out of view): they never fade again. */
    fun agingShown(atMs: Long) {
        val ask = marks.ask()
        scope.launch(Dispatchers.IO) {
            try {
                marks.write(ask) { if (it.agingSeen == atMs) it else it.copy(agingSeen = atMs) }
            } catch (_: IOException) {
                // Then it fades again next time; nothing worse
            }
        }
    }

    /** Changes this player's colour; a notice says so when the server did not take it, and [onFailed] is told. */
    fun changeColor(
        colorIndex: Int,
        onFailed: () -> Unit,
    ) {
        scope.launch {
            if (!sync.changeColor(colorIndex)) {
                messages.show(UiMessage.ColorChangeFailed)
                onFailed()
            }
        }
    }

    companion object {
        fun factory(graph: AppGraph): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    MainViewModel(
                        graph.recorder,
                        graph.runStore,
                        graph.world,
                        graph.views,
                        graph.syncStore,
                        graph.identity,
                        graph.sync,
                        graph.apiFor,
                        graph.clock,
                        graph.importer,
                        graph.health,
                        graph.garmin,
                        graph.appVersion,
                        graph.updateNotice,
                        graph.seasonRecaps,
                        graph.recaps,
                        notificationsDecided = { graph.notificationAsk.decided.value },
                        decideNotifications = graph.notificationAsk::decide,
                        deviceLabel = graph.deviceLabel,
                        garminPlace = graph.garminPlace,
                        photoQueue = graph.photoQueue,
                        photoCache = graph.photoCache,
                        onScreen = { graph.foreground },
                        notificationsOn = graph.notifier::allowed,
                        whatsNew = graph.whatsNew,
                        agingReminders = graph.agingReminders,
                        loaded =
                            flow {
                                emit(false)
                                graph.ready.await()
                                emit(true)
                            },
                    )
                }
            }
    }
}

/** How long a notification's landmark may take to show up after a cold start. */
private const val NOTICE_WAIT_MS = 10_000L

/**
 * The map, whatever was open, and on it the card of landmark [id] with my photo [pictureId] whole. After a cold start
 * the [landmarks] are worked out in the background: what the player opened over the map meanwhile stays, without it.
 */
internal suspend fun openLandmarkFromNotice(
    id: String,
    pictureId: String?,
    landmarks: Flow<List<LandmarkUi>>,
    nav: NavigationController,
    landmark: LandmarkViewController,
    recorder: RunRecorder,
    session: RunSessionController,
    imports: ImportController,
    propose: LandmarkProposeController,
) {
    nav.openMapFromNotice()
    withTimeoutOrNull(NOTICE_WAIT_MS) { landmarks.first { all -> all.any { it.id == id } } } ?: return
    val covered =
        recorder.state.value is RecordingState.Recording || session.summary.first() != null ||
            imports.open.value || propose.isPicking
    if (nav.onMap && !covered) landmark.show(id, pictureId)
}

/**
 * What leaving or opening a screen does to the other features (see [NavigationHooks]). The controllers come as
 * providers: they are built after the navigation, which they need themselves.
 */
internal fun navigationHooks(
    land: () -> LandStoryController,
    player: () -> PlayerViewController,
    landmark: () -> LandmarkViewController,
    session: () -> RunSessionController,
    imports: () -> ImportController,
    runs: () -> RunsController,
    join: () -> JoinController,
    propose: () -> LandmarkProposeController,
    closeLoop: () -> CloseLoopController,
    proposal: () -> ProposalViewController,
    whatsNewSeen: () -> Unit = {},
    closeAging: () -> Unit = {},
): NavigationHooks =
    object : NavigationHooks {
        override fun closeLand() {
            closeAging()
            land().close()
            player().close()
            landmark().close()
            propose().cancel()
            proposal().close()
        }

        override fun backFromPicking() = propose().back()

        override fun openPlayer(playerId: String) {
            closeAging()
            player().open(playerId)
        }

        override fun dismissSummary() = session().dismissSummary()

        override fun closeImport() = imports().closeImport()

        override fun openImport() = imports().openImport()

        override fun leftRunDetail() {
            runs().cancelDelete()
            join().closeJoinCandidates()
            closeLoop().cancel()
        }

        override fun leftMyRuns() = runs().cancelDelete()

        override fun leftWhatsNew() = whatsNewSeen()
    }

/** What starting a run and showing a summary do to the other features (see [RunSessionHooks]). */
internal fun runSessionHooks(
    nav: () -> NavigationController,
    land: () -> LandStoryController,
    player: () -> PlayerViewController,
    landmark: () -> LandmarkViewController,
    propose: () -> LandmarkProposeController,
    join: () -> JoinController,
    closeLoop: () -> CloseLoopController,
    proposal: () -> ProposalViewController,
    sync: () -> Unit,
    closeAging: () -> Unit = {},
): RunSessionHooks =
    object : RunSessionHooks {
        override fun closeHistory() = nav().closeHistory()

        override fun closeLand() {
            closeAging()
            land().close()
            player().close()
            landmark().close()
            propose().cancel()
            proposal().close()
        }

        override fun closeJoinCandidates() = join().closeJoinCandidates()

        override fun cancelClose() = closeLoop().cancel()

        override fun requestSync() = sync()
    }

/** Joining and disputing through the sync engine. */
private class SyncJoinServer(
    private val sync: SyncEngine,
) : JoinServer {
    override suspend fun dispute(
        seq: Long,
        noticeSeq: Long?,
    ): DisputeOutcome = sync.dispute(seq, noticeSeq)

    override suspend fun acceptJoin(id: String): JoinOutcome = sync.acceptJoin(id)

    override suspend fun declineJoin(id: String): JoinOutcome = sync.declineJoin(id)

    override suspend fun proposeJoin(
        mySeq: Long,
        toSeq: Long,
    ): JoinOutcome = sync.proposeJoin(mySeq, toSeq)

    override fun forgetJoinRequest(id: String) = sync.forgetJoinRequest(id)
}

/** Registering through the sync engine. */
private class SyncRegistration(
    private val sync: SyncEngine,
    /** This phone joined, by registering (true) or pairing (false). */
    private val joined: (JoinResult.Joined, Boolean) -> Unit,
) : Registration {
    override suspend fun register(
        url: String,
        name: String,
        colorIndex: Int,
        inviteCode: String,
        registrationId: String,
        deviceLabel: String,
    ): JoinResult =
        sync.register(url, name, colorIndex, inviteCode, registrationId, deviceLabel).also {
            if (it is JoinResult.Joined) joined(it, true)
        }

    override suspend fun pair(
        url: String,
        code: String,
        label: String,
        pairingId: String,
    ): JoinResult = sync.pair(url, code, label, pairingId).also { if (it is JoinResult.Joined) joined(it, false) }

    override suspend fun rejoin() = sync.rejoin()
}

/** The Devices screen's calls with the account of the sync engine (a 401 there signs this phone out as anywhere). */
private class SyncDevices(
    private val sync: SyncEngine,
) : DeviceServer {
    override suspend fun devices(): List<DeviceDto> = sync.withAccount { it.devices() }

    override suspend fun revoke(id: String): List<DeviceDto> = sync.withAccount { it.revokeDevice(id) }

    override suspend fun pairingCode(): PairingCodeDto = sync.withAccount { it.pairingCode() }
}

/** Polar's calls with the account of the sync engine. */
private class SyncPolar(
    private val sync: SyncEngine,
) : FetchServer {
    override suspend fun state() = sync.withAccount { it.polarState() }.toFetch()

    override suspend fun connect(): String = sync.withAccount { it.polarConnect() }.authorizationUrl

    override suspend fun check() = sync.withAccount { it.polarCheck() }.toFetch()

    override suspend fun disconnect() = sync.withAccount { it.polarDisconnect() }.toFetch()

    override suspend fun import(
        activityId: String,
        again: Boolean,
    ): UploadResult = sync.withAccount { it.polarImport(activityId, again) }
}

/** The calls for my Garmin key on the server, the same way. */
private class SyncGarmin(
    private val sync: SyncEngine,
) : FetchServer {
    override suspend fun state() = sync.withAccount { it.garminState() }.toFetch()

    override suspend fun check() = sync.withAccount { it.garminCheck() }.toFetch()

    override suspend fun setInterval(minutes: Int) = sync.withAccount { it.garminInterval(minutes) }.toFetch()

    override suspend fun disconnect() = sync.withAccount { it.garminRemove() }.toFetch()

    override suspend fun import(
        activityId: String,
        again: Boolean,
    ): UploadResult = sync.withAccount { it.garminImport(activityId, again) }
}

/** The land, the landmarks and the lines of my runs for the map. */
private class BoardLand(
    val territory: TerritoryRender,
    val landmarks: LandmarkRender,
    val runs: RunsRender,
)

/**
 * The screens' part of [UiState]: the run session's summary and "Run interrupted" question (they share the slot), the
 * land, which screens are open, and who I am.
 */
private class ScreensPart(
    session: Pair<RunSummary?, InterruptedRunUi?>,
    val land: BoardLand,
    val nav: NavState,
    val importOpen: Boolean,
    val identity: Identity?,
) {
    val summary: RunSummary? = session.first

    val interruptedRun: InterruptedRunUi? = session.second
}

/** Join requests, votes to cast, the news on the map, whom I follow, and my land that ages soon. */
private class PlayersPart(
    val join: JoinUi,
    val landmarkVotes: Int,
    val news: List<MapNews>,
    val follows: FollowsUi?,
    val aging: AgingSoonUi,
)

private class SyncPart(
    statusAndLoading: Pair<SyncStatus, Boolean>,
    val pending: List<RunInfo>,
    val land: List<MultiPolygon>,
    val players: List<PlayerDto>,
    val others: PlayersPart,
) {
    val status: SyncStatus = statusAndLoading.first

    /** A new phone asks for its first world (see [SyncEngine.loadingMap]). */
    val loadingMap: Boolean = statusAndLoading.second

    val join: JoinUi = others.join

    /** How many landmark proposals need my vote. */
    val landmarkVotes: Int = others.landmarkVotes
}

private class DetailPart(
    val update: Verdict,
    detailAndClose: Triple<RunDetailUi?, OtherRunUi?, RunCloseUi?>,
    val cards: MapCards,
    val lostJson: String,
    val history: HistoryPart,
) {
    val runDetail: RunDetailUi? = detailAndClose.first

    val otherRun: OtherRunUi? = detailAndClose.second

    /** "Close the loop" waits for confirmation. */
    val closeConfirm: RunCloseUi? = detailAndClose.third
}

/**
 * The cards over the map that come from a tap: the land story, the player view and the landmark card (one at most),
 * and picking a landmark spot (none of them with it).
 */
private class MapCards(
    val landStory: LandStoryUi?,
    val playerView: PlayerViewUi?,
    val landmarkView: LandmarkUi?,
    val landmarkFrame: MapFrame?,
    val propose: ProposeUi,
)

/**
 * History as shown (null out of it), whether there is any, the season recap and the new month's card, and the first
 * card's facts (they share the slot).
 */
private class HistoryPart(
    val shown: HistoryUi?,
    val available: Boolean,
    val recap: RecapCards,
    val onboarding: OnboardingPart,
)

/** The open recap, the season whose recap opens by itself, and the new month's card. */
private class RecapCards(
    val open: SeasonRecapUi?,
    val auto: Season?,
    val monthStart: MonthStartUi?,
)

private data class OnboardingPart(
    val synced: Boolean,
    val everClaimed: Boolean,
    val whatsNew: List<WhatsNewEntry>,
)
