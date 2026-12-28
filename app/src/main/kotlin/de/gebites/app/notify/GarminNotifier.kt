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
import de.gebites.app.imports.ImportSource
import de.gebites.app.imports.garmin.GarminOutcome
import de.gebites.app.imports.garmin.GarminSeen
import de.gebites.app.imports.garmin.GarminSync
import de.gebites.app.sync.SyncData
import de.gebites.app.ui.formatDistance
import de.gebites.app.ui.formatHa
import de.gebites.app.ui.formatKm
import de.gebites.app.ui.formatOrdinal
import de.gebites.app.ui.formatRunTime
import de.gebites.app.ui.joinNames
import de.gebites.app.ui.serverCanClose
import de.gebites.core.RecordedRun
import de.gebites.core.RunDeletion
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.imports.Imports
import de.gebites.core.notify.ImportNotices
import de.gebites.core.notify.OpenLoop
import de.gebites.core.story.ClaimFacts

/** What a tap on "run imported" opens: the run on this phone, the run only on the server, or the Import screen. */
enum class NoticeTarget { MyRun, ServerRun, Import }

/**
 * What a notification about a Garmin or Polar import says: the run's distance and, once its claim is in, the land. [noLoop]
 * when the server took it and it closed none. Then either the loop it left open ([openLoop]) or what its claim changed:
 * the new [rank], the names of the [landmarks] it took, and whom it took the most land from ([takenFrom] with
 * [takenM2]; no name for a player this phone does not know).
 */
data class GarminImportNotice(
    val runId: String,
    val distanceM: Double,
    val claimM2: Double?,
    val noLoop: Boolean = false,
    val openLoop: OpenLoop? = null,
    val rank: Int? = null,
    val landmarks: List<String> = emptyList(),
    val takenM2: Double? = null,
    val takenFrom: String? = null,
    val source: ImportSource = ImportSource.Garmin,
    val opens: NoticeTarget = NoticeTarget.MyRun,
)

/**
 * The notice for [run] of [meId] at [nowMs] given what the claims did ([state]) and the sync's [data]: the land of its claim
 * when the sync brought one back, and what the server says it changed. The open loop only for a run the server took
 * and can still close. Replays the run: off the main thread.
 */
fun garminImportNotice(
    run: RecordedRun,
    state: ClaimFacts,
    data: SyncData = SyncData(),
    meId: String? = null,
    nowMs: Long = 0,
): GarminImportNotice {
    // The land of the import itself, not of closing its loop by hand later (rule 21)
    val claim = state.claims.lastOrNull { it.runId == run.id && !it.closing && it.seq !in state.retracted }
    val m2 = claim?.let { state.effects[it.seq]?.claimM2 }?.takeIf { it > 0 }
    val result = data.results[run.id]?.takeIf { !it.deleted }
    val closed = state.closingByRun[run.id] != null
    val plain = GarminImportNotice(run.id, run.distanceM, m2, noLoop = result?.loops == 0 && !closed)
    val acceptedAtMs = result?.claim?.acceptedAtMs ?: result?.acceptedAtMs
    val closable =
        serverCanClose(data) && acceptedAtMs != null && RunDeletion.isOpen(acceptedAtMs, nowMs) && !closed
    if (closable) {
        val own = result?.claim?.let { GeoCodec.fromCoords(it.coordinates) } ?: Geo.EMPTY
        ImportNotices.openLoop(run, own)?.let { return plain.copy(openLoop = it) }
    }
    return if (claim == null || meId == null) plain else plain.withNews(state, claim, data, meId)
}

/** With what [claim] of [meId] changed, as the server says. */
internal fun GarminImportNotice.withNews(
    state: ClaimFacts,
    claim: ClaimDto,
    data: SyncData,
    meId: String,
): GarminImportNotice {
    val news = state.news[claim.seq]?.takeIf { claim.playerId == meId } ?: return this
    val names = data.landmarks.associate { it.id to it.name }
    return copy(
        rank = news.rank,
        landmarks = news.landmarks.mapNotNull(names::get),
        takenM2 = news.takenM2.takeIf { news.takenFrom != null },
        takenFrom = news.takenFrom?.let { id -> data.players.firstOrNull { it.id == id }?.name },
    )
}

/** More landmarks than this taken by one run are counted, not named. */
private const val MAX_LANDMARK_NAMES = 2

/**
 * What a notification about a skipped Garmin or Polar activity says: why it was not imported ([ride] at [kmh], else a run on
 * the phone started at [overlapStartMs] covers it; the numbers null when unknown), and until when Import anyway works.
 */
data class GarminSkipNotice(
    val activityId: String,
    val ride: Boolean,
    val kmh: Int?,
    val overlapStartMs: Long?,
    /** 7 days after the activity ended (rule 8): Import anyway is gone then, and so is the notification. */
    val untilMs: Long,
    val source: ImportSource = ImportSource.Garmin,
    /** The server skipped it, not this phone's check. */
    val onServer: Boolean = false,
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
        activityId = seen.id.toString(),
        ride = seen.outcome == GarminOutcome.SkippedFast,
        kmh = seen.kmh,
        overlapStartMs = seen.overlapStartMs,
        untilMs = seen.endMs + Imports.MAX_AGE_MS,
    )
}

/**
 * The notifications about runs that come in by themselves, from this phone's Garmin check and the server's Polar and
 * Garmin checks (Polar named in place of Garmin), posted by the background job on one channel: not while the app is on screen
 * and not without the permission.
 * - "Garmin run imported" with the distance (and once claimed the land and what it changed), or "Close the loop of your
 *   Garmin run?" for one that left its loop open, for each run the check imported (on screen the map tells); a tap
 *   opens the run's detail.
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

    /** Removes the "run skipped" notifications (the Import screen is open: its cards list them). */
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
                .setAction(
                    when (notice.opens) {
                        NoticeTarget.MyRun -> MainActivity.ACTION_RUN
                        NoticeTarget.ServerRun -> MainActivity.ACTION_OTHER_RUN
                        NoticeTarget.Import -> MainActivity.ACTION_IMPORT
                    },
                ).putExtra(MainActivity.EXTRA_RUN_ID, notice.runId)
        val tap =
            PendingIntent.getActivity(
                context,
                notice.runId.hashCode(),
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val text = importedText(notice)
        val title =
            when (notice.source) {
                ImportSource.Garmin -> {
                    if (notice.openLoop == null) R.string.garmin_imported_title else R.string.garmin_open_title
                }

                ImportSource.Polar -> {
                    if (notice.openLoop == null) R.string.polar_imported_message else R.string.polar_open_title
                }
            }
        val n =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentTitle(context.getString(title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .build()
        try {
            manager.notify(TAG_PREFIX + notice.runId, NOTIFICATION_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    /** The words about an imported run; the server's push says the same (`PushService`). */
    private fun importedText(notice: GarminImportNotice): String {
        val km = formatKm(notice.distanceM)
        val run =
            when {
                notice.claimM2 != null -> {
                    context.getString(R.string.garmin_imported_text_land, km, formatHa(notice.claimM2))
                }

                notice.noLoop -> {
                    context.getString(R.string.garmin_imported_text_no_loop, km)
                }

                else -> {
                    context.getString(R.string.garmin_imported_text, km)
                }
            }
        notice.openLoop?.let {
            val text = if (it.toRunStart) R.string.garmin_open_text else R.string.garmin_open_text_part
            return context.getString(text, run, formatDistance(it.lineM), formatHa(it.addedM2))
        }
        val taken =
            notice.takenM2?.let {
                val name = notice.takenFrom ?: context.getString(R.string.land_taken_someone)
                context.getString(R.string.garmin_imported_taken, run, formatHa(it), name)
            } ?: run
        val holds =
            if (notice.landmarks.size > MAX_LANDMARK_NAMES) {
                context.resources.getQuantityString(
                    R.plurals.garmin_imported_landmarks,
                    notice.landmarks.size,
                    notice.landmarks.size,
                )
            } else {
                joinNames(notice.landmarks) { a, b -> context.getString(R.string.names_pair, a, b) }
            }
        val rank = notice.rank?.let(::formatOrdinal)
        return when {
            rank != null && holds.isNotEmpty() -> {
                context.getString(R.string.garmin_imported_rank_holds, taken, rank, holds)
            }

            rank != null -> {
                context.getString(R.string.garmin_imported_rank, taken, rank)
            }

            holds.isNotEmpty() -> {
                context.getString(R.string.garmin_imported_holds, taken, holds)
            }

            else -> {
                taken
            }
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
        // The words of the Import screen's card for the row
        val reason =
            if (notice.ride) {
                notice.kmh?.let { context.getString(R.string.garmin_outcome_fast, it) }
                    ?: context.getString(R.string.garmin_outcome_fast_plain)
            } else {
                notice.overlapStartMs?.let {
                    context.getString(R.string.garmin_outcome_duplicate, formatRunTime(it, nowMs))
                } ?: context.getString(
                    if (notice.onServer) {
                        R.string.fetch_outcome_duplicate_plain
                    } else {
                        R.string.garmin_outcome_duplicate_plain
                    },
                )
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
                .setContentTitle(
                    context.getString(
                        when (notice.source) {
                            ImportSource.Garmin -> R.string.garmin_skipped_title
                            ImportSource.Polar -> R.string.polar_skipped_title
                        },
                    ),
                ).setContentText(text)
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
