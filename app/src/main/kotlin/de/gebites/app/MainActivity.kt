package de.gebites.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.contracts.ExerciseRouteRequestContract
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.gebites.app.feedback.FeedbackActions
import de.gebites.app.feedback.FeedbackSheet
import de.gebites.app.feedback.FeedbackViewModel
import de.gebites.app.feedback.Picture
import de.gebites.app.feedback.collectDiagnostics
import de.gebites.app.feedback.trailView
import de.gebites.app.imports.HealthConnectSource
import de.gebites.app.imports.garmin.GarminCheck
import de.gebites.app.imports.garmin.GarminTrigger
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.run.LocationService
import de.gebites.app.run.RecordingState
import de.gebites.app.sync.SyncPolling
import de.gebites.app.ui.BackgroundNoticeDialog
import de.gebites.app.ui.GebitesRoot
import de.gebites.app.ui.LandmarkPhotoActions
import de.gebites.app.ui.LocalLandmarkPhotos
import de.gebites.app.ui.MainViewModel
import de.gebites.app.ui.NotificationAskDialog
import de.gebites.app.ui.RootFeedback
import de.gebites.app.ui.RunAskAction
import de.gebites.app.ui.RunAskStep
import de.gebites.app.ui.SystemActions
import de.gebites.app.ui.UiMessage
import de.gebites.app.ui.notificationAskDue
import de.gebites.app.ui.rootActions
import de.gebites.app.ui.theme.GebitesTheme
import de.gebites.app.update.RELEASES_URL
import de.gebites.core.score.Season
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private lateinit var vm: MainViewModel
    private lateinit var feedback: FeedbackViewModel
    private var resumeJob: Job? = null

    /** Battery optimisation and background restriction as of the last resume, for the You screen. */
    private var backgroundStatus by mutableStateOf<BackgroundStatus?>(null)

    /** Whether Android needs asking for notifications, as of the last resume or answer (see [NotificationAsk]). */
    private var notificationsNeeded by mutableStateOf(false)

    /** Android shows our notifications, as of the last resume; null before. */
    private var notificationsOn by mutableStateOf<Boolean?>(null)

    /**
     * Asked once, at the first Run ([MainViewModel.runAsk]) or the first land of mine; no notification is ever owed (the
     * notifiers check the permission before posting). Asked before a run, either answer goes on to the location
     * question and the run. Denied without Android showing anything (turned off for good earlier): a line on where to
     * turn them on.
     */
    private val notificationRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsNeeded = graph.notificationAsk.needed()
            if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            ) {
                vm.messages.show(UiMessage.NotificationsOff, NOTIFICATIONS_OFF_MS)
            }
            if (vm.runAsk.answered() == RunAskAction.Run) runWithPermission()
        }

    private val permissionRequest =
        registerForActivityResult(RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true || hasFineLocation()) {
                startRun()
            } else {
                // Only approximate location, or asking again shows nothing: the settings are the way out
                val coarseOnly = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                val rationale = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                vm.messages.showPermissionProblem(openSettings = coarseOnly || !rationale)
            }
        }

    /** Any file: file managers report GPX as octet-stream, xml or nothing, so the content is checked instead. */
    private val gpxPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) vm.imports.importGpx { contentResolver.openInputStream(uri) }
        }

    private val healthPermission =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            vm.imports.refreshHealth()
        }

    /** Health Connect's per-session route consent; null when it was not allowed. */
    private val routeConsent =
        registerForActivityResult(ExerciseRouteRequestContract()) { route ->
            vm.imports.onRouteConsent(route?.let(HealthConnectSource::pointsOf))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The theme is light, the map too: dark status and navigation bar icons everywhere, whatever the system's mode
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        vm = ViewModelProvider(this, MainViewModel.factory(graph))[MainViewModel::class.java]
        feedback = ViewModelProvider(this, FeedbackViewModel.factory(graph))[FeedbackViewModel::class.java]
        // Not again after a configuration change: the confirmation is in the VM's state already
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            GebitesTheme {
                val ui by vm.ui.collectAsStateWithLifecycle()
                val score by vm.score.collectAsStateWithLifecycle()
                val firstStart by vm.firstStart.state.collectAsStateWithLifecycle()
                val importUi by vm.imports.ui.collectAsStateWithLifecycle()
                val garminState by vm.garmin.ui.collectAsStateWithLifecycle()
                val garminOnServer by vm.garmin.keyOnServer.collectAsStateWithLifecycle()
                val garminUi = remember(garminState, garminOnServer) { garminState.copy(keyOnServer = garminOnServer) }
                val garminKey by vm.garmin.keyDialog.collectAsStateWithLifecycle()
                val polarUi by vm.polarUi.collectAsStateWithLifecycle()
                val garminServerUi by vm.garminServerUi.collectAsStateWithLifecycle()
                val myRuns by vm.runs.myRuns.collectAsStateWithLifecycle()
                val landmarks by vm.landmarks.ui.collectAsStateWithLifecycle()
                val devices by vm.devices.ui.collectAsStateWithLifecycle()
                val lastSyncMs by vm.lastSyncMs.collectAsStateWithLifecycle()
                val feedbackUi by feedback.ui.collectAsStateWithLifecycle()
                val feedbackOn by feedback.on.collectAsStateWithLifecycle()
                val feedbackWaiting by feedback.waiting.collectAsStateWithLifecycle()
                val agingFocus by vm.recap.agingFocus.collectAsStateWithLifecycle()
                val stampSeen by vm.stampSeen.collectAsStateWithLifecycle()
                val agingSeen by vm.agingSeen.collectAsStateWithLifecycle()
                val actions = remember { rootActions(vm, systemActions()) }
                val photoActions =
                    remember { LandmarkPhotoActions.of(vm.photos, vm.reactions, vm.landmark, vm.messages) }
                CompositionLocalProvider(LocalLandmarkPhotos provides photoActions) {
                    GebitesRoot(
                        ui = ui,
                        score = score,
                        firstStart = firstStart,
                        prefill = vm.prefill,
                        importUi = importUi,
                        garmin = garminUi,
                        garminKey = garminKey,
                        polar = polarUi,
                        garminServer = garminServerUi,
                        myRuns = myRuns,
                        landmarks = landmarks,
                        devices = devices,
                        background = backgroundStatus,
                        notificationsOn = notificationsOn,
                        lastSyncMs = lastSyncMs,
                        actions = actions,
                        feedback =
                            RootFeedback(
                                on = feedbackOn,
                                waiting = feedbackWaiting,
                                saved = feedbackUi.justSaved,
                                onToggle = feedback::toggleMode,
                                onFeedback = ::openFeedback,
                            ),
                        agingFocus = agingFocus,
                        stampSeen = stampSeen,
                        agingSeen = agingSeen,
                        allWhatsNew = vm.allWhatsNew,
                    )
                }
                FeedbackSheet(feedbackUi, feedbackActions)
                val backgroundNotice by vm.messages.backgroundNotice.collectAsStateWithLifecycle()
                // At the first Run (before location), or for a player who imported first at the first land of mine on
                // the map: why, then Android's question; once
                val askDecided by graph.notificationAsk.decided.collectAsStateWithLifecycle()
                val runAskStep by vm.runAsk.step.collectAsStateWithLifecycle()
                if (runAskStep == RunAskStep.Asking) {
                    NotificationAskDialog(
                        beforeRun = true,
                        onAllow = {
                            if (vm.runAsk.allow(::launchNotificationRequest) == RunAskAction.Run) runWithPermission()
                        },
                        onNotNow = { if (vm.runAsk.notNow() == RunAskAction.Run) runWithPermission() },
                        onDismiss = vm.runAsk::dismiss,
                    )
                } else if (runAskStep == RunAskStep.Idle &&
                    ui.notificationAskDue(notificationsNeeded, askDecided, backgroundNotice != null)
                ) {
                    NotificationAskDialog(
                        beforeRun = false,
                        onAllow = {
                            graph.notificationAsk.decide()
                            launchNotificationRequest()
                        },
                        onNotNow = graph.notificationAsk::decide,
                        onDismiss = graph.notificationAsk::decide,
                    )
                }
                backgroundNotice?.let { notice ->
                    BackgroundNoticeDialog(
                        notice,
                        onContinue = { passBackgroundNotice(start = notice.beforeRun) },
                        onNeverAgain = {
                            graph.backgroundCheck.neverAgain()
                            passBackgroundNotice(start = notice.beforeRun)
                        },
                        onDismiss = vm.messages::closeBackgroundNotice,
                        onAllow = ::askForUnrestrictedBattery,
                        onBatterySettings = ::openBatterySettings,
                        onAppSettings = ::openAppSettings,
                        onHelp = ::openBackgroundHelp,
                    )
                }
            }
        }
        // Feedback mode: the trail follows the screens, dialogs, run and sync while it is on; only while the app is
        // started, so the screen state is not built in the background for it
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(vm.ui, vm.runs.myRuns, vm.messages.backgroundNotice, feedback.on) { ui, myRuns, notice, on ->
                    trailView(ui, myRunsConfirm = myRuns.confirm != null, backgroundNotice = notice != null) to on
                }.collect { (view, on) -> feedback.watch(view, on) }
            }
        }
        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) feedback.shown(true)
                if (event == Lifecycle.Event.ON_STOP && !isChangingConfigurations) feedback.shown(false)
            },
        )
        // Route consent asked for by the VM: Health Connect's dialog
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.imports.routeConsentRequests.collect { id ->
                    if (!launchSafely { routeConsent.launch(id) }) vm.imports.onRouteConsent(null)
                }
            }
        }
        // Polar's state while the import settings or Import show it: also anew when back from Polar's page in the browser
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.polarShown.collectLatest { shown ->
                    if (shown) {
                        // Where my Garmin key is may have changed in the web app meanwhile
                        vm.garmin.refresh()
                        vm.polar.watch()
                    } else {
                        vm.polar.left()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.garminServerShown.collectLatest { shown ->
                    if (shown) vm.garminServer.watch() else vm.garminServer.left()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.polar.pages.collect { page -> open(Intent(Intent.ACTION_VIEW, page.toUri())) }
            }
        }
        // The Import screen lists what the Garmin and Polar checks skipped: their notifications go when it
        // opens, and when the app comes back on screen with it open
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.imports.open.collect { open -> if (open) graph.garminNotifier.clearSkipped() }
            }
        }
        // Sync while visible: now (coming on screen included), then every minute, backing off while syncs fail
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { pollSync() }
        }
    }

    /**
     * Syncs, then waits [SyncPolling.delayMs] after the failures in a row; the network coming back (the default
     * network's callback) ends a backed-off wait at once. The count starts over each time the app comes on screen.
     */
    private suspend fun pollSync() {
        val graph = graph
        graph.ready.await()
        val regained = Channel<Unit>(Channel.CONFLATED)
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    regained.trySend(Unit)
                }
            }
        val registered =
            try {
                connectivity?.registerDefaultNetworkCallback(callback)
                connectivity != null
            } catch (_: RuntimeException) {
                // Too many callbacks or no permission: the back-off alone
                false
            }
        try {
            var failures = 0
            while (true) {
                val okBefore = graph.sync.lastOkMs.value
                graph.sync.syncNow()
                val okMoved = graph.sync.lastOkMs.value != okBefore
                failures = SyncPolling.failuresAfter(failures, graph.sync.status.value, okMoved)
                // A callback during the sync (also the first one, sent on registering) is not news
                regained.tryReceive()
                val until = SystemClock.elapsedRealtime() + SyncPolling.delayMs(failures)
                while (true) {
                    val left = until - SystemClock.elapsedRealtime()
                    if (left <= 0 || withTimeoutOrNull(left) { regained.receive() } == null) break
                    if (failures > 0) {
                        failures = 0
                        break
                    }
                }
            }
        } finally {
            if (registered) connectivity?.unregisterNetworkCallback(callback)
        }
    }

    /** What only the activity can do: permissions, pickers and system screens. */
    private fun systemActions() =
        SystemActions(
            onRun = ::onRun,
            onContinueInterrupted = ::continueInterruptedRun,
            onFinishInterrupted = ::finishInterruptedRun,
            onTurnOnLocation = ::openLocationSettings,
            onChooseGpx = ::chooseGpx,
            onInstallHealth = ::installHealthConnect,
            onAllowHealth = { launchSafely { healthPermission.launch(setOf(HealthConnectSource.READ_PERMISSION)) } },
            onDownloadUpdate = ::openReleases,
            onOpenAppSettings = ::openAppSettings,
            onAllowBackground = ::askForUnrestrictedBattery,
            onBatterySettings = ::openBatterySettings,
            onBackgroundHelp = ::openBackgroundHelp,
            onNotificationSettings = ::openNotificationSettings,
            onOpenUrl = { open(Intent(Intent.ACTION_VIEW, it.toUri())) },
            onAskNotifications = ::askNotifications,
        )

    private val feedbackActions by lazy {
        FeedbackActions(
            onPick = feedback::pick,
            onType = feedback::type,
            onIncludePicture = feedback::includePicture,
            onIncludeRun = feedback::includeRun,
            onMarkUp = feedback::markUp,
            onDraw = feedback::draw,
            onUndo = feedback::undo,
            onClear = feedback::clear,
            onCancelMarks = feedback::cancelMarks,
            onDoneMarks = feedback::doneMarks,
            onCancel = feedback::cancel,
            onSend = feedback::send,
        )
    }

    /** Feedback tapped on [screen]: the details as of now, and the [picture] being made. */
    private fun openFeedback(
        screen: String,
        picture: Deferred<Picture?>,
    ) {
        val ui = vm.ui.value
        val diagnostics =
            collectDiagnostics(
                this,
                screen,
                ui.syncStatus,
                graph.sync.lastOkMs.value,
                ui.pendingCount,
                ui.recording,
                ui.identity,
                garmin = graph.garmin.diagnostics(),
            )
        feedback.open(diagnostics, picture)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * "We didn't run together" or a join request from a notification: the app asks to confirm first; the season
     * wrap-up opens the standings of its season, a landmark proposal the Landmarks screen, a reaction its photo, a Garmin import its run's
     * detail, a skipped Garmin activity the Import screen. Handled once: not again when the task is relaunched from
     * Recents (which redelivers the intent), and the action is cleared afterwards.
     */
    private fun handleIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in HANDLED_ACTIONS) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (action == ACTION_DISPUTE) {
            val seq = intent.getLongExtra(EXTRA_DISPUTE_SEQ, 0L)
            val notice = intent.getLongExtra(EXTRA_NOTICE_SEQ, 0L)
            if (seq > 0) vm.join.requestDispute(seq, notice.takeIf { it > 0 })
        } else if (action == ACTION_SEASON) {
            intent.getStringExtra(EXTRA_SEASON)?.takeIf { Season.parse(it) != null }?.let { key ->
                vm.recap.openedFromNotice(key)
                vm.nav.openRecapFromNotice(key)
            }
        } else if (action == ACTION_LANDMARKS) {
            vm.nav.openLandmarksFromNotice()
        } else if (action == ACTION_LANDMARK) {
            intent.getStringExtra(EXTRA_LANDMARK_ID)?.let {
                vm.openLandmarkFromNotice(it, intent.getStringExtra(EXTRA_PICTURE_ID))
            }
        } else if (action == ACTION_RUN) {
            intent.getStringExtra(EXTRA_RUN_ID)?.let(vm.nav::openRunFromNotice)
        } else if (action == ACTION_OTHER_RUN) {
            intent.getStringExtra(EXTRA_RUN_ID)?.let(vm::openOtherRunFromNotice)
        } else if (action == ACTION_IMPORT) {
            vm.nav.openImportFromNotice()
        } else {
            // Accept, Decline or a tap: the same prompt with both answers
            intent.getStringExtra(EXTRA_JOIN_REQUEST)?.let(vm.join::promptJoin)
        }
        setIntent(Intent(intent).setAction(null))
    }

    override fun onStart() {
        super.onStart()
        // On screen: land taken shows as a notice here; what was taken meanwhile has now been seen
        graph.foreground = true
        val graph = graph
        // Coming on screen: the next sync asks for the version and the players too
        graph.sync.wantFullSync()
        graph.appScope.launch {
            graph.ready.await()
            graph.sync.appOpened()
        }
        // New Garmin runs (at most every 10 minutes): uploaded with the next sync, a line on the map says so
        lifecycleScope.launch {
            graph.ready.await()
            val imported =
                guarded("Garmin check", GarminCheck.NONE) { graph.garmin.check(GarminTrigger.Foreground) }.imported
            if (imported.isNotEmpty()) {
                graph.sync.requestSync()
                vm.messages.show(UiMessage.GarminImported(imported.size, imported.last().distanceM))
            }
        }
    }

    override fun onStop() {
        // A configuration change stops this activity and starts the next at once: the app stays on screen meanwhile
        if (!isChangingConfigurations) {
            graph.foreground = false
            vm.onBackground()
        }
        super.onStop()
    }

    /** Following a player asks for what it needs: Android's question while notifications are not allowed. */
    private fun askNotifications() {
        if (!graph.notificationAsk.needed()) {
            // Not a question of the permission: turned off in the system settings
            if (!graph.notifier.allowed()) vm.messages.show(UiMessage.NotificationsOff, NOTIFICATIONS_OFF_MS)
            return
        }
        // Asked now, so the question about my land need not follow
        graph.notificationAsk.decide()
        launchNotificationRequest()
    }

    /** Android's notification question; false when it could not open (Android below 13, or no such screen). */
    private fun launchNotificationRequest(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            launchSafely { notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS) }

    override fun onResume() {
        super.onResume()
        vm.onResume()
        // Allowed or taken away in the system settings meanwhile
        notificationsNeeded = graph.notificationAsk.needed()
        notificationsOn = graph.notifier.allowed()
        // Back from the settings the notice and the You screen link to: show what changed
        val status = graph.backgroundCheck.status()
        backgroundStatus = status
        if (vm.messages.backgroundNotice.value != null) vm.messages.refreshBackgroundNotice(status)
        // The recorder restores a run cut off by the process dying off the main thread: decide once that is done
        resumeJob?.cancel()
        resumeJob =
            lifecycleScope.launch {
                graph.recorder.isRestored.first { it }
                onResumeRestored()
            }
    }

    override fun onPause() {
        resumeJob?.cancel()
        resumeJob = null
        super.onPause()
    }

    private fun onResumeRestored() {
        val recording = graph.recorder.state.value is RecordingState.Recording
        // No run records (stopped meanwhile): a "Run interrupted" left over is stale
        if (!recording) graph.interruptNotifier.cancel()
        if (!hasFineLocation()) {
            // A run restored after the permission was taken away records nothing: say so on the Run screen
            if (recording) {
                graph.recorder.setGpsOff(true)
                vm.messages.showPermissionProblem(openSettings = true)
            }
            return
        }
        vm.messages.clearPermissionProblem()
        // After the process died during a run the recorder restored it; the service was not restarted (it removes
        // the "Run interrupted" notification once it runs). Long after the run's last fix it does not start unasked:
        // the session asks first (Continue or Finish run), and nothing records until that is answered
        if (recording && vm.session.askOrRecordOn(LocationService.running)) LocationService.start(this)
    }

    /** Continue on the "Run interrupted" question: the service starts again and the run records on. */
    private fun continueInterruptedRun() {
        val app = applicationContext
        vm.session.continueInterrupted { LocationService.start(app) }
    }

    /**
     * Finish run on the "Run interrupted" question: the run ends at its last fix. The service, which removes the
     * notification when it starts, never ran for it, so the notification goes here once the run is over.
     */
    private fun finishInterruptedRun() {
        val notifier = graph.interruptNotifier
        vm.session.finishInterrupted(notifier::cancel)
    }

    /**
     * Run: first the battery and background notice when it is due ([de.gebites.app.run.RecordingNotices]), then the
     * notification question once (the first run), then location, then the run.
     */
    private fun onRun() {
        val check = graph.backgroundCheck
        val status = check.status()
        val now = graph.clock()
        if (check.dueBeforeRun(status, now)) {
            check.shown(now)
            vm.messages.showBackgroundNotice(status, beforeRun = true)
            return
        }
        askThenRun()
    }

    /** The notice is passed (Start run, Don't show again, Close): the run starts if it was shown before one. */
    private fun passBackgroundNotice(start: Boolean) {
        vm.messages.closeBackgroundNotice()
        if (start) askThenRun()
    }

    /** The notification question before the first run, when it is due; then (or else) location and the run. */
    private fun askThenRun() {
        if (vm.runAsk.run(graph.notificationAsk.needed()) == RunAskAction.Run) runWithPermission()
    }

    private fun runWithPermission() {
        if (hasFineLocation()) {
            startRun()
            return
        }
        // Location only: notifications were asked for before (askThenRun), with a word on why
        permissionRequest.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    private fun startRun() {
        val app = applicationContext
        vm.session.startRun { LocationService.start(app) }
    }

    private fun hasFineLocation(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    /**
     * The system's one-tap prompt to turn battery optimisation off for gebites; the battery settings where a phone
     * lacks it. The answer shows in onResume, which reads the status again. Lint's BatteryLife is about Google Play's
     * policy for this prompt, and gebites is not distributed there.
     */
    @SuppressLint("BatteryLife")
    private fun askForUnrestrictedBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
        } catch (_: ActivityNotFoundException) {
            openBatterySettings()
        }
    }

    /** The list of apps and their battery optimisation; the app's own details where a phone lacks it. */
    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openAppSettings()
        }
    }

    /** Android's page for this app's notifications: allowed or not, and each kind on its own. */
    private fun openNotificationSettings() {
        val page = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        if (!launchSafely { startActivity(page) }) openAppSettings()
    }

    private fun openBackgroundHelp() {
        open(Intent(Intent.ACTION_VIEW, DONT_KILL_MY_APP_URL.toUri()))
    }

    /** Download: the newest release's page in the browser. */
    private fun openReleases() {
        open(Intent(Intent.ACTION_VIEW, RELEASES_URL.toUri()))
    }

    private fun openLocationSettings() {
        open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    private fun chooseGpx() {
        launchSafely { gpxPicker.launch(arrayOf("*/*")) }
    }

    /** The Health Connect app in the Play Store (API 29 to 33, or an update). */
    private fun installHealthConnect() {
        val uri =
            "market://details"
                .toUri()
                .buildUpon()
                .appendQueryParameter("id", HealthConnectSource.PROVIDER_PACKAGE)
                .appendQueryParameter("url", "healthconnect://onboarding")
                .build()
        open(Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.vending").putExtra("overlay", true))
    }

    /** Runs a launcher; false when no activity handles it. */
    private inline fun launchSafely(launch: () -> Unit): Boolean =
        try {
            launch()
            true
        } catch (_: ActivityNotFoundException) {
            false
        }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // No settings screen for it on this device
        }
    }

    companion object {
        /** The action of the "We didn't run together" notification button. */
        const val ACTION_DISPUTE = "de.gebites.app.action.DISPUTE"

        /** The claim seq whose link to void. */
        const val EXTRA_DISPUTE_SEQ = "de.gebites.app.extra.DISPUTE_SEQ"

        /** The claim seq of the "shared" notification, removed once the dispute went through. */
        const val EXTRA_NOTICE_SEQ = "de.gebites.app.extra.NOTICE_SEQ"

        /** A join request notification: tapped, Accept or Decline. Each opens the in-app prompt. */
        const val ACTION_JOIN_OPEN = "de.gebites.app.action.JOIN_OPEN"
        const val ACTION_JOIN_ACCEPT = "de.gebites.app.action.JOIN_ACCEPT"
        const val ACTION_JOIN_DECLINE = "de.gebites.app.action.JOIN_DECLINE"

        /** The join request id. */
        const val EXTRA_JOIN_REQUEST = "de.gebites.app.extra.JOIN_REQUEST"

        /** The season's notification: opens the recap of [EXTRA_SEASON]. */
        const val ACTION_SEASON = "de.gebites.app.action.SEASON"

        /** The season's key, like "2026-11". */
        const val EXTRA_SEASON = "de.gebites.app.extra.SEASON"

        /** A landmark proposal's notification: opens the Landmarks screen. */
        const val ACTION_LANDMARKS = "de.gebites.app.action.LANDMARKS"

        /** A reaction's notification: opens the card of landmark [EXTRA_LANDMARK_ID] with [EXTRA_PICTURE_ID] whole. */
        const val ACTION_LANDMARK = "de.gebites.app.action.LANDMARK"
        const val EXTRA_LANDMARK_ID = "de.gebites.app.extra.LANDMARK_ID"
        const val EXTRA_PICTURE_ID = "de.gebites.app.extra.PICTURE_ID"

        /** A Garmin import's notification: opens the detail of run [EXTRA_RUN_ID]. */
        const val ACTION_RUN = "de.gebites.app.action.RUN"
        const val EXTRA_RUN_ID = "de.gebites.app.extra.RUN_ID"

        /** The notification of a followed player's run: opens the detail of run [EXTRA_RUN_ID], as the server knows it. */
        const val ACTION_OTHER_RUN = "de.gebites.app.action.OTHER_RUN"

        /** A skipped Garmin activity's notification: opens the Import screen, where its row has Import anyway. */
        const val ACTION_IMPORT = "de.gebites.app.action.IMPORT"

        /** How long the line on turning notifications on in Android's settings shows. */
        private const val NOTIFICATIONS_OFF_MS = 8_000L

        /** Maker-specific steps to keep apps running in the background. */
        private const val DONT_KILL_MY_APP_URL = "https://dontkillmyapp.com"

        private val HANDLED_ACTIONS =
            setOf(
                ACTION_DISPUTE,
                ACTION_JOIN_OPEN,
                ACTION_JOIN_ACCEPT,
                ACTION_JOIN_DECLINE,
                ACTION_SEASON,
                ACTION_LANDMARKS,
                ACTION_LANDMARK,
                ACTION_RUN,
                ACTION_OTHER_RUN,
                ACTION_IMPORT,
            )
    }
}
