package de.gebites.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.gebites.app.MainActivity
import de.gebites.app.R
import de.gebites.app.imports.garmin.GarminOutcome
import de.gebites.app.imports.garmin.GarminSeen
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.formatHa
import de.gebites.app.ui.formatKm
import de.gebites.app.ui.formatRunTime
import de.gebites.core.RecordedRun
import de.gebites.core.imports.Imports

/** What a notification about a Garmin import says: the run's distance and, once its claim is in, the land. */
data class GarminImportNotice(
    val runId: String,
    val distanceM: Double,
    val claimM2: Double?,
)

/** The notice for [run] given the claim log [state]: the land of its claim when the sync brought one back. */
fun garminImportNotice(
    run: RecordedRun,
    state: ClaimState,
): GarminImportNotice {
    // The land of the import itself, not of closing its loop by hand later (rule 21)
    val claim = state.claims.lastOrNull { it.runId == run.id && !it.closing && it.seq !in state.retracted }
    val m2 = claim?.let { state.effects[it.seq]?.claimM2 }?.takeIf { it > 0 }
    return GarminImportNotice(run.id, run.distanceM, m2)
}

/**
 * What a notification about a skipped Garmin activity says: why it was not imported ([ride] at [kmh], else a run on
 * the phone started at [overlapStartMs] covers it; the numbers null when unknown), and until when Import anyway works.
 */
data class GarminSkipNotice(
    val activityId: Long,
    val ride: Boolean,
    val kmh: Int?,
    val overlapStartMs: Long?,
    /** 24 hours after the activity ended (rule 8): Import anyway is gone then, and so is the notification. */
    val untilMs: Long,
)

/**
 * The notice for [seen], an activity a background check skipped ([GarminSync.check]); null when there is nothing to
 * say at [nowMs]: it is not a skip (any more), or too old for Import anyway.
 */
fun garminSkipNotice(
    seen: GarminSeen,
    nowMs: Long,
): GarminSkipNotice? {
    if (seen.outcome !in GarminSync.SKIPPED || !Imports.isFresh(seen.endMs, nowMs)) return null
    return GarminSkipNotice(
        activityId = seen.id,
        ride = seen.outcome == GarminOutcome.SkippedFast,
        kmh = seen.kmh,
        overlapStartMs = seen.overlapStartMs,
        untilMs = seen.endMs + Imports.MAX_AGE_MS,
    )
}

/**
 * The Garmin check's notifications, posted by the background job on one channel: not while the app is on screen and
 * not without the permission.
 * - "Garmin run imported" with the distance (and the land once claimed) for each run the check imported (on screen
 *   the map tells); a tap opens the run's detail.
 * - "Garmin run skipped" with the reason, in the words of the Import screen's Garmin card, for each activity the
 *   check did not import by itself; a tap opens the Import screen. It goes when Import opens, and by itself once the
 *   activity is too old for Import anyway.
 */
class GarminNotifier(
    context: Context,
) {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Creates the channel; call once at start-up. */
    fun createChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.garmin_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.garmin_channel_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun post(
        notices: List<GarminImportNotice>,
        foreground: Boolean,
    ) {
        if (foreground || notices.isEmpty() || !allowed()) return
        notices.forEach(::post)
    }

    /** "Garmin run skipped" for each of [notices], at [nowMs]; nothing while the app is on screen ([foreground]). */
    fun postSkipped(
        notices: List<GarminSkipNotice>,
        foreground: Boolean,
        nowMs: Long,
    ) {
        if (foreground || notices.isEmpty() || !allowed()) return
        notices.forEach { postSkipped(it, nowMs) }
    }

    /** Removes the "Garmin run skipped" notifications (the Import screen is open: its Garmin card lists them). */
    fun clearSkipped() {
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (tag.startsWith(SKIP_TAG_PREFIX)) manager.cancel(tag, n.id)
        }
    }

    private fun allowed(): Boolean {
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return granted && manager.areNotificationsEnabled()
    }

    private fun post(notice: GarminImportNotice) {
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction(MainActivity.ACTION_RUN)
                .putExtra(MainActivity.EXTRA_RUN_ID, notice.runId)
        val tap =
            PendingIntent.getActivity(
                context,
                notice.runId.hashCode(),
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val km = formatKm(notice.distanceM)
        val text =
            notice.claimM2?.let { context.getString(R.string.garmin_imported_text_land, km, formatHa(it)) }
                ?: context.getString(R.string.garmin_imported_text, km)
        val n =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentTitle(context.getString(R.string.garmin_imported_title))
                .setContentText(text)
                .build()
        try {
            manager.notify(TAG_PREFIX + notice.runId, NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    private fun postSkipped(
        notice: GarminSkipNotice,
        nowMs: Long,
    ) {
        val left = notice.untilMs - nowMs
        if (left <= 0) return
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction(MainActivity.ACTION_IMPORT)
        val tap =
            PendingIntent.getActivity(
                context,
                notice.activityId.hashCode(),
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        // The words of the Import screen's Garmin card for the row
        val reason =
            if (notice.ride) {
                notice.kmh?.let { context.getString(R.string.garmin_outcome_fast, it) }
                    ?: context.getString(R.string.garmin_outcome_fast_plain)
            } else {
                notice.overlapStartMs?.let {
                    context.getString(R.string.garmin_outcome_duplicate, formatRunTime(it, nowMs))
                } ?: context.getString(R.string.garmin_outcome_duplicate_plain)
            }
        val text = context.getString(R.string.garmin_skipped_text, reason, formatRunTime(notice.untilMs, nowMs))
        val n =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentTitle(context.getString(R.string.garmin_skipped_title))
                .setContentText(text)
                // Two sentences: shown in full when expanded
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                // Too old for Import anyway: Android removes it then by itself
                .setTimeoutAfter(left)
                .build()
        try {
            manager.notify(SKIP_TAG_PREFIX + notice.activityId, NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    private companion object {
        const val CHANNEL_ID = "garmin"
        const val TAG_PREFIX = "garmin:"

        /** Not starting with [TAG_PREFIX], so [clearSkipped] leaves the imports' notifications. */
        const val SKIP_TAG_PREFIX = "garmin_skip:"
        const val NOTIFICATION_ID = 1004
    }
}
