package de.gebites.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.gebites.app.MainActivity
import de.gebites.app.R
import de.gebites.app.ui.formatHa
import de.gebites.core.api.PlayerDto

/** Tells the player that land was taken while the app was not open. */
interface LandNotifier {
    /**
     * Shows the land taken since the app was last open: [totals] per taker id (m²), of which the takers in [fresh]
     * took more since the last call (only they alert again). Names come from [players].
     */
    fun show(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    )

    /** Removes the land notifications (the app is open). */
    fun clear()
}

/** [LandNotifier] with local notifications on the `land_taken` channel: one per taker, plus a summary for two or more. */
class AndroidLandNotifier(
    context: Context,
) : LandNotifier {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Creates the channel; call once at start-up, before the first [show]. */
    fun createChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.land_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.land_channel_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun show(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    ) {
        if (totals.isEmpty()) return
        // Not allowed or turned off: skip silently (the seq has advanced anyway, nothing piles up)
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted || !manager.areNotificationsEnabled()) return
        try {
            post(totals, fresh, players)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun post(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    ) {
        val names = players.associate { it.id to it.name }
        // Taker id to "Ann took 3.20 ha from you", largest first
        val lines =
            totals.entries
                .sortedByDescending { it.value }
                .map { (id, m2) ->
                    val name = names[id] ?: context.getString(R.string.land_taken_someone)
                    id to context.getString(R.string.land_taken_by, name, formatHa(m2))
                }
        val tap =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        for ((id, text) in lines) {
            if (id !in fresh) continue
            val n =
                builder(tap)
                    .setContentTitle(text)
                    .setContentText(context.getString(R.string.land_taken_hint))
                    .build()
            manager.notify(tagOf(id), TAKER_ID, n)
        }
        if (lines.size >= 2) {
            val style = NotificationCompat.InboxStyle()
            lines.forEach { style.addLine(it.second) }
            val title = context.getString(R.string.land_taken_summary)
            val summary =
                builder(tap)
                    .setContentTitle(title)
                    .setContentText(lines.first().second)
                    .setStyle(style.setBigContentTitle(title))
                    .setGroupSummary(true)
                    .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                    .build()
            manager.notify(SUMMARY_TAG, SUMMARY_ID, summary)
        }
    }

    private fun builder(tap: PendingIntent): NotificationCompat.Builder =
        NotificationCompat
            .Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_land)
            .setColor(ContextCompat.getColor(context, R.color.primary))
            .setGroup(GROUP)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)

    override fun clear() {
        // Only the land notifications (by tag); the run recording's stays
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (tag == SUMMARY_TAG || tag.startsWith(TAKER_TAG_PREFIX)) manager.cancel(tag, n.id)
        }
    }

    private companion object {
        const val CHANNEL_ID = "land_taken"
        const val GROUP = "land_taken"
        const val SUMMARY_TAG = "land_taken"
        const val TAKER_TAG_PREFIX = "land_taken:"
        const val SUMMARY_ID = 1000
        const val TAKER_ID = 1001

        /** The taker's full player id is in the tag, so two takers never share a notification. */
        fun tagOf(takerId: String): String = TAKER_TAG_PREFIX + takerId
    }
}
