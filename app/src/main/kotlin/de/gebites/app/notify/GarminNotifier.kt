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
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.formatHa
import de.gebites.app.ui.formatKm
import de.gebites.core.RecordedRun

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
 * "Garmin run imported" with the distance (and the land once claimed), posted by the background job for each run the
 * Garmin check imported: not while the app is on screen (the map tells then) and not without the permission. Its own
 * channel; a tap opens the run's detail.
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

    private companion object {
        const val CHANNEL_ID = "garmin"
        const val TAG_PREFIX = "garmin:"
        const val NOTIFICATION_ID = 1004
    }
}
