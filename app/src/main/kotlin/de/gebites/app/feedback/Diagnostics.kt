package de.gebites.app.feedback

import android.content.Context
import android.os.Build
import de.gebites.app.BuildConfig
import de.gebites.app.account.Identity
import de.gebites.app.run.RecordingState
import de.gebites.app.sync.SyncStatus
import de.gebites.core.api.FeedbackDiagnostics
import java.time.ZoneId
import java.util.Locale

/**
 * The app and phone details for a report taken on [screen] (see [trailName]): version, device, display, language,
 * time zone, the sync ([sync], [lastSyncOkMs], [pendingRuns]), the run ([run]), the player ([identity], no token) and
 * the Garmin import ([garmin]: on or off and its status, never the key).
 */
fun collectDiagnostics(
    context: Context,
    screen: String,
    sync: SyncStatus,
    lastSyncOkMs: Long?,
    pendingRuns: Int,
    run: RecordingState,
    identity: Identity?,
    mapInPicture: Boolean? = null,
    garmin: String? = null,
): FeedbackDiagnostics {
    val metrics = context.resources.displayMetrics
    return FeedbackDiagnostics(
        appVersion = BuildConfig.VERSION_NAME,
        appVersionCode = BuildConfig.VERSION_CODE,
        sdkInt = Build.VERSION.SDK_INT,
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        screenWidthPx = metrics.widthPixels,
        screenHeightPx = metrics.heightPixels,
        densityDpi = metrics.densityDpi,
        fontScale = context.resources.configuration.fontScale,
        locale = Locale.getDefault().toLanguageTag(),
        zone = ZoneId.systemDefault().id,
        screen = screen,
        syncStatus = sync.trailName(),
        offlineSinceMs = (sync as? SyncStatus.Failed)?.sinceMs,
        lastSyncOkMs = lastSyncOkMs,
        pendingRuns = pendingRuns,
        runState = run.trailName(),
        runPoints = (run as? RecordingState.Recording)?.points?.size ?: 0,
        playerId = identity?.playerId,
        playerName = identity?.name,
        mapInPicture = mapInPicture,
        garmin = garmin,
    )
}
