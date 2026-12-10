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
import androidx.core.content.edit
import de.gebites.app.MainActivity
import de.gebites.app.R
import de.gebites.app.run.RecordingNotices
import de.gebites.app.run.RecordingState

/**
 * "Run interrupted: tap to resume": a run still records but its location service is gone (the process died). Tapping
 * opens the app, which restores the run and starts the service again (long after the run's last fix it asks first:
 * Continue or Finish run). Once per interruption ([RecordingNotices.interruptToNotify]); the key notified last is kept
 * in SharedPreferences "recording_notices".
 */
class InterruptNotifier(
    context: Context,
) {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Creates the channel; call once at start-up. */
    fun createChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.interrupted_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.interrupted_channel_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** Posts the notification when [state] is an interrupted run not notified yet. */
    fun check(
        state: RecordingState,
        serviceRunning: Boolean,
        foreground: Boolean,
    ) {
        val key =
            RecordingNotices.interruptToNotify(state, serviceRunning, foreground, prefs.getString(KEY_LAST, null))
                ?: return
        // Remembered even when notifications are off: nothing to catch up on later
        prefs.edit { putString(KEY_LAST, key) }
        if (!allowed()) return
        val tap =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val n =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_run)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentTitle(context.getString(R.string.interrupted_title))
                .setContentText(context.getString(R.string.interrupted_text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        try {
            manager.notify(TAG, ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    /**
     * Removes the notification (the service runs again, or no run records) and forgets the key: a later interruption
     * notifies again, even with the same last fix (the service may die before a new fix comes).
     */
    fun cancel() {
        manager.cancel(TAG, ID)
        prefs.edit { remove(KEY_LAST) }
    }

    private fun allowed(): Boolean {
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return granted && manager.areNotificationsEnabled()
    }

    private companion object {
        const val PREFS = "recording_notices"
        const val KEY_LAST = "interrupt_last_key"
        const val CHANNEL_ID = "run_interrupted"
        const val TAG = "run_interrupted"
        const val ID = 1003
    }
}
