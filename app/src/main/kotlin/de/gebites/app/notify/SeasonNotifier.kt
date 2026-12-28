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
import de.gebites.app.ui.formatMonth
import de.gebites.app.ui.formatPoints
import de.gebites.core.api.ScoresDto
import de.gebites.core.notify.SeasonNotice
import de.gebites.core.notify.SeasonResult
import de.gebites.core.notify.advanceSeen
import de.gebites.core.notify.seasonNotice
import de.gebites.core.score.Season
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val PREFS = "season"
private const val DISMISSED = "wrap_up_dismissed"
private const val NOTIFIED = "wrap_up_notified"
private const val MONTH_START_DISMISSED = "month_start_dismissed"

/**
 * The season recap's memory in SharedPreferences, as keys like "2026-11": the newest season whose recap opened by
 * itself or from its notification, or that was before this player joined ([dismissed]), the newest one notified, and
 * the newest one whose new month's card was put away ([monthStartDismissed]). An older season never comes back once a
 * newer one is in.
 */
class SeasonRecapStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableDismissed = MutableStateFlow(prefs.getString(DISMISSED, null))
    val dismissed: StateFlow<String?> = mutableDismissed.asStateFlow()
    private val mutableMonthStart = MutableStateFlow(prefs.getString(MONTH_START_DISMISSED, null))
    val monthStartDismissed: StateFlow<String?> = mutableMonthStart.asStateFlow()

    /** The newest season notified, null before any. */
    val notified: String? get() = prefs.getString(NOTIFIED, null)

    /** The recap of season [key] opened (or is not this player's); never goes back ([advanceSeen]). */
    @Synchronized
    fun dismiss(key: String) {
        val next = advanceSeen(mutableDismissed.value, key)
        if (next == mutableDismissed.value) return
        prefs.edit { putString(DISMISSED, next) }
        mutableDismissed.value = next
    }

    /** The new month's card about season [key] was put away; never goes back ([advanceSeen]). */
    @Synchronized
    fun dismissMonthStart(key: String) {
        val next = advanceSeen(mutableMonthStart.value, key)
        if (next == mutableMonthStart.value) return
        prefs.edit { putString(MONTH_START_DISMISSED, next) }
        mutableMonthStart.value = next
    }

    /**
     * Season [key] was notified, or needs no notification (its recap was on screen, it is old news, or notifications
     * are off): not again. Never goes back ([advanceSeen]).
     */
    @Synchronized
    fun notified(key: String) {
        val current = notified
        val next = advanceSeen(current, key)
        if (next != current) prefs.edit { putString(NOTIFIED, next) }
    }
}

/**
 * Posts "November is final" once per season from the background sync, on its own channel, as [seasonNotice]
 * decides: only after a sync made once the season was final, within a day of that, when the player scored in it, not
 * while the app is on screen (its recap opens there) and not without the permission. A tap opens the recap of that
 * season.
 */
class SeasonNotifier(
    context: Context,
    private val store: SeasonRecapStore,
) {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Creates the channel; call once at start-up. */
    fun createChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.season_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.season_channel_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /**
     * After a background sync (the last successful one at [lastSyncOkMs], which brought the [scores]): tells
     * [meId] about last month once it is
     * final at [nowMs] (see [seasonNotice]).
     */
    fun check(
        scores: ScoresDto?,
        meId: String?,
        nowMs: Long,
        lastSyncOkMs: Long?,
        foreground: Boolean,
    ) {
        val me = meId ?: return
        val notice =
            seasonNotice(
                nowMs,
                lastSyncOkMs,
                store.notified,
                store.dismissed.value,
                foreground,
                allowed(),
            ) { season -> seasonResultOf(scores, season, me) }
        when (notice) {
            SeasonNotice.Wait -> {
                Unit
            }

            is SeasonNotice.MarkOnly -> {
                store.notified(notice.season.key)
            }

            is SeasonNotice.Post -> {
                store.notified(notice.result.season.key)
                post(notice.result)
            }
        }
    }

    private fun allowed(): Boolean {
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return granted && manager.areNotificationsEnabled()
    }

    private fun post(result: SeasonResult) {
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction(MainActivity.ACTION_SEASON)
                .putExtra(MainActivity.EXTRA_SEASON, result.season.key)
        val tap =
            PendingIntent.getActivity(
                context,
                result.season.year * 100 + result.season.month,
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val month = formatMonth(result.season)
        val n =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setContentTitle(context.getString(R.string.wrap_up_title, month))
                .setContentText(
                    context.getString(
                        R.string.wrap_up_notification_text,
                        result.rank,
                        formatPoints(result.pointsTenths),
                    ),
                ).build()
        try {
            manager.notify(TAG_PREFIX + result.season.key, NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    private companion object {
        const val CHANNEL_ID = "season"
        const val TAG_PREFIX = "season:"
        const val NOTIFICATION_ID = 1003
    }
}

/** My place in [season] by the standings told ([scores]); null when I scored nothing in it. */
internal fun seasonResultOf(
    scores: ScoresDto?,
    season: Season,
    meId: String,
): SeasonResult? =
    scores
        ?.past
        ?.firstOrNull { it.season == season.key }
        ?.rows
        ?.firstOrNull { it.playerId == meId }
        ?.let { SeasonResult(season, it.rank, it.shownTenths ?: (it.points * 10)) }
