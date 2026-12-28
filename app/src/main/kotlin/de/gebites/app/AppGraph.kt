package de.gebites.app

import android.content.Context
import android.os.Build
import de.gebites.app.account.IdentityStore
import de.gebites.app.account.PrefsIdentityStore
import de.gebites.app.account.deviceLabel
import de.gebites.app.feedback.FeedbackQueue
import de.gebites.app.feedback.FeedbackSettings
import de.gebites.app.feedback.FeedbackTrail
import de.gebites.app.imports.HealthConnectSource
import de.gebites.app.imports.RunImporter
import de.gebites.app.imports.garmin.GarminKeyPlace
import de.gebites.app.imports.garmin.GarminSecrets
import de.gebites.app.imports.garmin.GarminStateStore
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.imports.garmin.KeystoreSecretBox
import de.gebites.app.imports.garmin.PrefsStringStore
import de.gebites.app.landmark.PhotoCache
import de.gebites.app.landmark.PhotoQueue
import de.gebites.app.net.ApiClient
import de.gebites.app.net.GebitesApi
import de.gebites.app.notify.AndroidLandNotifier
import de.gebites.app.notify.GarminNotifier
import de.gebites.app.notify.InterruptNotifier
import de.gebites.app.notify.NotificationAsk
import de.gebites.app.notify.SeasonNotifier
import de.gebites.app.notify.SeasonRecapStore
import de.gebites.app.run.BackgroundCheck
import de.gebites.app.run.ClaimLog
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunRecorder
import de.gebites.app.run.RunStore
import de.gebites.app.run.Tombstones
import de.gebites.app.run.WorldSnapshotFile
import de.gebites.app.sync.OldRunPoints
import de.gebites.app.sync.Recaps
import de.gebites.app.sync.SyncEngine
import de.gebites.app.sync.SyncStore
import de.gebites.app.ui.AgingReminders
import de.gebites.app.ui.serverServesTracks
import de.gebites.app.update.UpdateNotice
import de.gebites.app.whatsnew.whatsNewOf
import de.gebites.core.garmin.HttpGarminApi
import de.gebites.core.landmark.Landmarks
import de.gebites.core.version.AppVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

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
    val syncStore = SyncStore(filesDir, clock)

    /**
     * The claims, replayed with the approved landmarks of the sync data (loaded first when need be). Their world is
     * kept in `world.snapshot` for the next start, also across app updates that replay as before.
     */
    val claimLog =
        ClaimLog(
            filesDir,
            landmarks = {
                syncStore.load()
                Landmarks.scored(syncStore.state.value.landmarks)
            },
            snapshot = WorldSnapshotFile(File(filesDir, WORLD_SNAPSHOT_FILE), WORLD_SNAPSHOT_BUILD),
            clock = clock,
        )
    val tombstones = Tombstones(filesDir, clock)
    val recorder = RunRecorder(filesDir, runStore)

    /** This phone's name in the list of my devices ("Pixel 8"), sent when it joins. */
    val deviceLabel = deviceLabel(Build.MANUFACTURER, Build.MODEL)

    /** The API client for a server and token; a factory so tests can put in fakes. */
    val apiFor: (String, String?) -> GebitesApi = ::ApiClient

    val importer = RunImporter(runStore, tombstones, clock)
    val health = HealthConnectSource(context)

    /**
     * The Garmin Connect import with the player's own Personal API key: checked in the background job and when the
     * app comes on screen. The key and token are sealed with a Keystore key and go only to Garmin.
     */
    private val garminSecrets = GarminSecrets(PrefsStringStore(context, GarminSecrets.PREFS), KeystoreSecretBox())

    /**
     * Where my Garmin key is (rule 27): the server hears whether this phone holds one, and says when it holds my key
     * itself; then this phone checks Garmin no more.
     */
    val garminPlace =
        GarminKeyPlace(
            PrefsStringStore(context, GarminKeyPlace.PREFS),
            server = { identity.identity.value?.let { apiFor(it.serverUrl, it.token) } },
            hasKey = garminSecrets::hasKey,
            account = { identity.identity.value?.let { "${it.serverUrl} ${it.playerId} ${it.token.hashCode()}" } },
            clock = clock,
        )

    val garmin =
        GarminSync(
            HttpGarminApi(),
            garminSecrets,
            GarminStateStore(filesDir),
            importer,
            runs = { runStore.runs.value },
            recording = { recorder.state.value is RecordingState.Recording },
            me = { identity.identity.value?.playerId },
            clock = clock,
            blocked = { garminPlace.onServer.value },
        )

    /** "Garmin run imported" and "Garmin run skipped", from the background job. */
    val garminNotifier = GarminNotifier(context)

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

    /** Feedback mode: on by default; while on, the trail records and every screen has a Feedback button. */
    val feedbackSettings = FeedbackSettings(context)
    val feedbackTrail = FeedbackTrail(clock)

    /** The "Aging reminders" switch and the land let age. */
    val agingReminders = AgingReminders(context.getSharedPreferences("aging", Context.MODE_PRIVATE))

    /** This app's version for the version check (version.txt, checked by the build). */
    val appVersion: AppVersion? = AppVersion.parse(BuildConfig.VERSION_NAME)

    /** The update card's Later. */
    val updateNotice = UpdateNotice(context)

    /** The season wrap-up: which card was closed, which season notified. */
    val seasonRecaps = SeasonRecapStore(context)

    /** What changed for the player since they last looked. */
    val whatsNew = whatsNewOf(context)

    /** Whether notifications were asked for (first run or first land). */
    val notificationAsk = NotificationAsk(context)

    /** "November is final", from the background sync. */
    val seasonNotifier = SeasonNotifier(context, seasonRecaps)

    /** Reports waiting for the sync. */
    val feedbackQueue = FeedbackQueue(filesDir, clock)

    /** Landmark photo changes waiting for the sync. */
    val photoQueue = PhotoQueue(filesDir)

    init {
        // A camera's original (with its location) left behind when the app stopped while the camera was open: its
        // result is lost with the card that asked for it
        appScope.launch { File(context.cacheDir, "camera").listFiles()?.forEach { it.delete() } }
        appScope.launch { whatsNew.watch(identity.identity.map { it != null }) }
    }

    /** The landmark pictures seen, from the server with this player's token. */
    val photoCache =
        PhotoCache(context.cacheDir) {
            identity.identity.value?.let { apiFor(it.serverUrl, it.token) }
        }

    /** The recaps of final seasons, from the server. */
    val recaps = Recaps(filesDir, identity.identity, apiFor, appScope, BuildConfig.VERSION_NAME)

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
            afterSync = garminPlace::syncBlocking,
            feedback = feedbackQueue,
            photos = photoQueue,
            photoCache = photoCache,
            recaps = recaps,
            appVersion = appVersion,
            oldRuns =
                OldRunPoints(
                    runStore,
                    tombstones,
                    clock,
                    recording = { recorder.state.value !is RecordingState.Idle },
                    serverServes = ::serverServesTracks,
                ),
        )
}

private const val WORLD_SNAPSHOT_FILE = "world.snapshot"

/**
 * The app's part of what the world snapshot is bound to. Core binds it to how claims replay
 * ([de.gebites.core.territory.WorldSnapshot.REPLAY]), so an update keeps the snapshot unless it replays differently.
 * Raise this only for an app change that makes the same claims, link events and landmarks replay differently without
 * a change to core (none is known).
 */
private const val WORLD_SNAPSHOT_BUILD = "app-1"
