package de.gebites.app

import android.content.Context
import de.gebites.app.account.IdentityStore
import de.gebites.app.account.PrefsIdentityStore
import de.gebites.app.feedback.FeedbackQueue
import de.gebites.app.feedback.FeedbackSettings
import de.gebites.app.feedback.FeedbackTrail
import de.gebites.app.imports.HealthConnectSource
import de.gebites.app.imports.RunImporter
import de.gebites.app.net.ApiClient
import de.gebites.app.net.GebitesApi
import de.gebites.app.notify.AndroidLandNotifier
import de.gebites.app.notify.InterruptNotifier
import de.gebites.app.notify.NotificationAsk
import de.gebites.app.notify.SeasonNotifier
import de.gebites.app.notify.SeasonWrapUpStore
import de.gebites.app.run.BackgroundCheck
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.sync.SyncEngine
import de.gebites.app.sync.SyncStore
import de.gebites.app.update.UpdateNotice
import de.gebites.core.version.AppVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The app's long-lived objects, wired by hand. */
class AppGraph(
    context: Context,
) {
    private val filesDir = context.filesDir

    /** Wall clock for the live score and the sync. */
    val clock: () -> Long = System::currentTimeMillis

    /** Lives as long as the process: start-up loading and the sync loop. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val identity: IdentityStore = PrefsIdentityStore(context)
    val runStore = RunStore(filesDir)
    val claimLog = ClaimLog(filesDir, clock)
    val syncStore = SyncStore(filesDir, clock)
    val tombstones = Tombstones(filesDir, clock)
    val recorder = RunRecorder(filesDir, runStore)

    /** The API client for a server and token; a factory so tests can put in fakes. */
    val apiFor: (String, String?) -> GebitesApi = ::ApiClient

    val importer = RunImporter(runStore, tombstones, clock)
    val health = HealthConnectSource(context)

    /** Completed once the start-up loading of the claim log, sync file and runs is done; syncs wait for it. */
    val ready = CompletableDeferred<Unit>()

    /** True while the main activity is started: land taken then shows in the app, not as a notification. */
    @Volatile
    var foreground = false

    val notifier = AndroidLandNotifier(context)

    /** "Run interrupted": a recording run whose location service is gone. */
    val interruptNotifier = InterruptNotifier(context)

    /** Battery optimisation and background restriction, for the notice before runs. */
    val backgroundCheck = BackgroundCheck(context)

    /** Feedback mode: off by default; while on, the trail records and every screen has a Feedback button. */
    val feedbackSettings = FeedbackSettings(context)
    val feedbackTrail = FeedbackTrail(clock)

    /** This app's version for the version check (version.txt, checked by the build). */
    val appVersion: AppVersion? = AppVersion.parse(BuildConfig.VERSION_NAME)

    /** The update card's Later. */
    val updateNotice = UpdateNotice(context)

    /** The season wrap-up: which card was closed, which season notified. */
    val seasonWrapUps = SeasonWrapUpStore(context)

    /** Whether notifications were asked for (first run or first land). */
    val notificationAsk = NotificationAsk(context)

    /** "November is final", from the background sync. */
    val seasonNotifier = SeasonNotifier(context, seasonWrapUps)

    /** Reports waiting for the sync. */
    val feedbackQueue = FeedbackQueue(filesDir, clock)

    val sync =
        SyncEngine(
            identity,
            apiFor,
            runStore,
            claimLog,
            syncStore,
            tombstones,
            clock,
            appScope,
            notifier = notifier,
            isForeground = { foreground },
            feedback = feedbackQueue,
            appVersion = appVersion,
        )
}
