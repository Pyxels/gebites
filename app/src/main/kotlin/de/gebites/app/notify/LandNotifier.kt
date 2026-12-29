package de.gebites.app.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.gebites.app.MainActivity
import de.gebites.app.R
import de.gebites.app.ui.formatHa
import de.gebites.app.ui.joinNames
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.notify.AcceptedNotice
import de.gebites.core.notify.FollowNotice
import de.gebites.core.notify.JoinNotice
import de.gebites.core.notify.LandmarkNotice
import de.gebites.core.notify.ReactionNotice
import de.gebites.core.notify.SharedNotice
import de.gebites.core.territory.OwnerSet

/** Tells the player that land was taken while the app was not open, and that land is shared with others. */
interface LandNotifier {
    /**
     * Shows the land taken since the app was last open: [totals] per taker key (m²; a player id, or "id1+id2" for a
     * joint run), of which the takers in [fresh] took more since the last call (only they alert again). Names come
     * from [players].
     */
    fun show(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    )

    /**
     * "Shared with Bob": a run of others was matched as run together with this player's. Shown whether or not the
     * app is open (the runner of the group's first run can also dispute from its detail); [clear] leaves it.
     */
    fun showShared(
        notice: SharedNotice,
        players: List<PlayerDto>,
    )

    /** "Ann says you ran together": an incoming join request, with Accept and Decline (they open the app). */
    fun showJoinRequest(
        notice: JoinNotice,
        players: List<PlayerDto>,
    )

    /** "Bob accepted": a request of this player was accepted, the runs are shared now. */
    fun showJoinAccepted(
        notice: AcceptedNotice,
        players: List<PlayerDto>,
    )

    /** Removes the "accepted" notification of link event [eventSeq] (put away on the map). */
    fun cancelJoined(eventSeq: Long)

    /**
     * "Lena ran" with the land it claimed (rule 45), whether or not the app is open: nothing on the map says it. A tap
     * opens the run's detail.
     */
    fun showFollowed(
        notice: FollowNotice,
        players: List<PlayerDto>,
    )

    /** Removes the notification of join request [id] (it was answered). */
    fun cancelJoinRequest(id: String)

    /** "Lena proposed Westertoren": a proposal that needs this player's vote; a tap opens the Landmarks screen. */
    fun showLandmarkProposal(
        notice: LandmarkNotice,
        players: List<PlayerDto>,
    )

    /**
     * "Westertoren was rejected": one of this player's own proposals got its second no; a tap opens the Landmarks
     * screen.
     */
    fun showLandmarkRejected(notice: LandmarkNotice)

    /**
     * "Bug from Lena" with the preview of its words: reports of others for a feedback admin, [told] oldest first, one
     * notification each, grouped under "3 new feedback reports" once there are two or more; a tap opens the app. The
     * words never show on the lock screen. Of many at once only the newest few post; the rest count in the summary.
     */
    fun showFeedback(told: List<FeedbackNoticeDto>)

    /** Removes every feedback report's notification (registering or rejoining: another account's reports). */
    fun clearFeedback()

    /**
     * "Viola reacted" with the emoji, "To your photo of Siegestor" (rule 47), whether or not the app is open; a tap
     * opens the landmark's card with that photo full screen.
     */
    fun showReaction(
        notice: ReactionNotice,
        players: List<PlayerDto>,
    )

    /** Removes every reaction's notification (registering or rejoining: another account's photos). */
    fun clearReactions()

    /** Removes the notification of landmark proposal [id] (voted on, or no longer pending). */
    fun cancelLandmark(id: String)

    /** Removes every landmark proposal's notification (registering or rejoining). */
    fun clearLandmarks()

    /** Removes the "shared" notification of claim [claimSeq] (its link was disputed). */
    fun cancelShared(claimSeq: Long)

    /** Removes the land taken notifications (the app is open). */
    fun clear()
}

/**
 * [LandNotifier] with local notifications on the `land_taken` channel: one per taker, plus a summary for two or more;
 * shared land and join requests on `land_shared`, runs of followed players on `followed`, landmark proposals and rejections on `landmarks`, reactions to
 * photos on `reactions`, feedback reports for a feedback admin on `feedback`.
 */
class AndroidLandNotifier(
    context: Context,
) : LandNotifier {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Creates the channels; call once at start-up, before the first [show]. */
    fun createChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.land_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.land_channel_description) }
        val shared =
            NotificationChannel(
                SHARED_CHANNEL_ID,
                context.getString(R.string.shared_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.shared_channel_description) }
        val followed =
            NotificationChannel(
                FOLLOWED_CHANNEL_ID,
                context.getString(R.string.followed_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.followed_channel_description) }
        val landmarks =
            NotificationChannel(
                LANDMARK_CHANNEL_ID,
                context.getString(R.string.landmark_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.landmark_channel_description) }
        val reactions =
            NotificationChannel(
                REACTION_CHANNEL_ID,
                context.getString(R.string.reaction_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.reaction_channel_description) }
        val feedback =
            NotificationChannel(
                FEEDBACK_CHANNEL_ID,
                context.getString(R.string.feedback_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.feedback_channel_description) }
        context
            .getSystemService(NotificationManager::class.java)
            .createNotificationChannels(listOf(channel, shared, followed, landmarks, reactions, feedback))
    }

    /** Whether notifications may be posted; not allowed or turned off is skipped silently (nothing piles up). */
    fun allowed(): Boolean {
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return granted && manager.areNotificationsEnabled()
    }

    override fun show(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    ) {
        if (totals.isEmpty() || !allowed()) return
        try {
            post(totals, fresh, players)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    override fun showShared(
        notice: SharedNotice,
        players: List<PlayerDto>,
    ) {
        if (!allowed()) return
        val names = namesOf(notice.partnerIds, players)
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val requestCode = notice.claimSeq.toInt()
        val tap = PendingIntent.getActivity(context, requestCode, open, PendingIntent.FLAG_IMMUTABLE)
        val builder =
            NotificationCompat
                .Builder(context, SHARED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setGroup(SHARED_GROUP)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setContentTitle(context.getString(R.string.shared_with, names))
                .setContentText(context.getString(R.string.shared_text, formatHa(notice.m2)))
        if (notice.disputable) {
            // The dispute itself happens in the app, after a confirmation (no network work in a receiver)
            val dispute =
                PendingIntent.getActivity(
                    context,
                    requestCode,
                    // Its own action, so it is not the same PendingIntent as the tap (extras do not count)
                    Intent(open)
                        .setAction(MainActivity.ACTION_DISPUTE)
                        .putExtra(MainActivity.EXTRA_DISPUTE_SEQ, notice.disputeSeq)
                        .putExtra(MainActivity.EXTRA_NOTICE_SEQ, notice.claimSeq),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            builder.addAction(0, context.getString(R.string.dispute_action), dispute)
        }
        try {
            manager.notify(SHARED_TAG_PREFIX + notice.claimSeq, SHARED_ID, builder.build())
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    /** "Ann", "Ann and Bob": the players of a taker key or id list; unknown ones are "Someone". */
    private fun namesOf(
        ids: List<String>,
        players: List<PlayerDto>,
    ): String {
        val byId = players.associate { it.id to it.name }
        val names = ids.map { byId[it] ?: context.getString(R.string.land_taken_someone) }
        return joinNames(names) { a, b -> context.getString(R.string.names_pair, a, b) }
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun post(
        totals: Map<String, Double>,
        fresh: Set<String>,
        players: List<PlayerDto>,
    ) {
        // Taker key to "Ann took 3.20 ha from you" ("Ann and Bob took ..." for a joint run), largest first
        val lines =
            totals.entries
                .sortedByDescending { it.value }
                .map { (key, m2) ->
                    val name = namesOf(OwnerSet.parse(key).ids, players)
                    key to context.getString(R.string.land_taken_by, name, formatHa(m2))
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

    override fun showJoinRequest(
        notice: JoinNotice,
        players: List<PlayerDto>,
    ) {
        if (!allowed()) return
        val name = namesOf(listOf(notice.fromPlayerId), players)
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val requestCode = notice.requestId.hashCode()

        // Each action its own action string, so the PendingIntents differ (extras do not count)
        fun answer(action: String) =
            PendingIntent.getActivity(
                context,
                requestCode,
                Intent(open).setAction(action).putExtra(MainActivity.EXTRA_JOIN_REQUEST, notice.requestId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat
                .Builder(context, SHARED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setGroup(SHARED_GROUP)
                .setContentIntent(answer(MainActivity.ACTION_JOIN_OPEN))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setContentTitle(context.getString(R.string.join_request_title, name))
                .setContentText(context.getString(R.string.join_request_text, formatHa(notice.overlapM2)))
                .addAction(0, context.getString(R.string.join_accept), answer(MainActivity.ACTION_JOIN_ACCEPT))
                .addAction(0, context.getString(R.string.join_decline), answer(MainActivity.ACTION_JOIN_DECLINE))
                .build()
        try {
            manager.notify(JOIN_TAG_PREFIX + notice.requestId, SHARED_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    override fun showJoinAccepted(
        notice: AcceptedNotice,
        players: List<PlayerDto>,
    ) {
        if (!allowed()) return
        val name = namesOf(listOf(notice.partnerId), players)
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
                .Builder(context, SHARED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setGroup(SHARED_GROUP)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setContentTitle(context.getString(R.string.join_accepted_title, name))
                .setContentText(context.getString(R.string.shared_with, name))
                .build()
        try {
            manager.notify(JOINED_TAG_PREFIX + notice.eventSeq, SHARED_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    override fun cancelJoined(eventSeq: Long) {
        manager.cancel(JOINED_TAG_PREFIX + eventSeq, SHARED_ID)
    }

    override fun showFollowed(
        notice: FollowNotice,
        players: List<PlayerDto>,
    ) {
        if (!allowed()) return
        val tap =
            PendingIntent.getActivity(
                context,
                // The run is an extra, which does not count for telling PendingIntents apart
                notice.runId.hashCode(),
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .setAction(MainActivity.ACTION_OTHER_RUN)
                    .putExtra(MainActivity.EXTRA_RUN_ID, notice.runId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat
                .Builder(context, FOLLOWED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setContentTitle(context.getString(R.string.followed_ran, namesOf(listOf(notice.playerId), players)))
                .setContentText(context.getString(R.string.followed_claimed, formatHa(notice.m2)))
                .build()
        try {
            manager.notify(FOLLOWED_TAG_PREFIX + notice.runId, FOLLOWED_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    override fun cancelJoinRequest(id: String) {
        manager.cancel(JOIN_TAG_PREFIX + id, SHARED_ID)
    }

    override fun showLandmarkProposal(
        notice: LandmarkNotice,
        players: List<PlayerDto>,
    ) {
        if (!allowed()) return
        val name = namesOf(listOf(notice.proposerId), players)
        showLandmark(
            notice.landmarkId,
            context.getString(R.string.landmark_proposal_title, name, notice.name),
            context.getString(R.string.landmark_proposal_text),
        )
    }

    override fun showLandmarkRejected(notice: LandmarkNotice) {
        if (!allowed()) return
        showLandmark(
            notice.landmarkId,
            context.getString(R.string.landmark_rejected_title, notice.name),
            context.getString(R.string.landmark_rejected_text),
        )
    }

    /** A notification about landmark proposal [landmarkId] on the landmark channel; a tap opens Landmarks. */
    private fun showLandmark(
        landmarkId: String,
        title: String,
        text: String,
    ) {
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction(MainActivity.ACTION_LANDMARKS)
        val tap =
            PendingIntent.getActivity(
                context,
                landmarkId.hashCode(),
                open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat
                .Builder(context, LANDMARK_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setContentTitle(title)
                .setContentText(text)
                .build()
        try {
            manager.notify(LANDMARK_TAG_PREFIX + landmarkId, LANDMARK_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    override fun showFeedback(told: List<FeedbackNoticeDto>) {
        if (told.isEmpty() || !allowed()) return
        val tap =
            PendingIntent.getActivity(
                context,
                FEEDBACK_ID,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        // Other players' words: on the lock screen only that there is one
        val title = context.resources.getQuantityString(R.plurals.feedback_notice_several, 1, 1)
        val hidden = feedbackBuilder(tap).setContentTitle(title).build()
        // A long list at once is noise: the newest few, the rest only in the summary's count
        val posted = told.takeLast(MAX_FEEDBACK_POSTS)
        try {
            for (notice in posted) {
                val kind =
                    when (notice.kind) {
                        FeedbackKind.Bug -> R.string.feedback_notice_bug
                        FeedbackKind.Idea -> R.string.feedback_notice_idea
                        FeedbackKind.Other -> R.string.feedback_notice_other
                    }
                val words = notice.preview.ifEmpty { context.getString(R.string.feedback_notice_no_words) }
                val n =
                    feedbackBuilder(tap)
                        .setContentTitle(context.getString(kind, notice.playerName))
                        .setContentText(words)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(words))
                        .setPublicVersion(hidden)
                        .build()
                manager.notify(FEEDBACK_TAG_PREFIX + notice.id, FEEDBACK_ID, n)
            }
            // Two or more: a summary with their count, those told before and still there included, and those only
            // counted (never posted) as long as the summary they went into is there
            val ids = posted.mapTo(HashSet()) { FEEDBACK_TAG_PREFIX + it.id }
            val active = manager.activeNotifications
            val before = active.count { n -> n.tag?.startsWith(FEEDBACK_TAG_PREFIX) == true && n.tag !in ids }
            val summaryBefore = active.firstOrNull { it.tag == FEEDBACK_SUMMARY_TAG }?.notification
            val folded = (summaryBefore?.extras?.getInt(FEEDBACK_FOLDED) ?: 0) + told.size - posted.size
            val shown = before + posted.size + folded
            if (shown >= 2) {
                val several = context.resources.getQuantityString(R.plurals.feedback_notice_several, shown, shown)
                val newest = told.last()
                val summary =
                    feedbackBuilder(tap)
                        .setContentTitle(several)
                        .setContentText(
                            context.getString(
                                R.string.feedback_notice_from,
                                newest.playerName,
                                newest.preview.ifEmpty { context.getString(R.string.feedback_notice_no_words) },
                            ),
                        ).setPublicVersion(feedbackBuilder(tap).setContentTitle(several).build())
                        .setGroupSummary(true)
                        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                        .addExtras(Bundle().apply { putInt(FEEDBACK_FOLDED, folded) })
                        .build()
                manager.notify(FEEDBACK_SUMMARY_TAG, FEEDBACK_ID, summary)
            }
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    /** A notification on the feedback channel, in its group, hiding its words on the lock screen. */
    private fun feedbackBuilder(tap: PendingIntent): NotificationCompat.Builder =
        NotificationCompat
            .Builder(context, FEEDBACK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_land)
            .setColor(ContextCompat.getColor(context, R.color.primary))
            .setGroup(FEEDBACK_GROUP)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    override fun clearFeedback() {
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (tag == FEEDBACK_SUMMARY_TAG || tag.startsWith(FEEDBACK_TAG_PREFIX)) manager.cancel(tag, n.id)
        }
    }

    override fun showReaction(
        notice: ReactionNotice,
        players: List<PlayerDto>,
    ) {
        if (!allowed()) return
        val tap =
            PendingIntent.getActivity(
                context,
                // The photo is an extra, which does not count for telling PendingIntents apart
                notice.id.hashCode(),
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .setAction(MainActivity.ACTION_LANDMARK)
                    .putExtra(MainActivity.EXTRA_LANDMARK_ID, notice.landmarkId)
                    .putExtra(MainActivity.EXTRA_PICTURE_ID, notice.pictureId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val name = namesOf(listOf(notice.playerId), players)
        val n =
            NotificationCompat
                .Builder(context, REACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_land)
                .setColor(ContextCompat.getColor(context, R.color.primary))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setContentTitle(context.getString(R.string.reaction_notice_title, name, notice.reaction.emoji))
                .setContentText(context.getString(R.string.reaction_notice_text, notice.landmarkName))
                .build()
        try {
            manager.notify(REACTION_TAG_PREFIX + notice.id, REACTION_ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away in between
        }
    }

    override fun clearReactions() {
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (tag.startsWith(REACTION_TAG_PREFIX)) manager.cancel(tag, n.id)
        }
    }

    override fun cancelLandmark(id: String) {
        manager.cancel(LANDMARK_TAG_PREFIX + id, LANDMARK_ID)
    }

    override fun clearLandmarks() {
        for (n in manager.activeNotifications) {
            val tag = n.tag ?: continue
            if (tag.startsWith(LANDMARK_TAG_PREFIX)) manager.cancel(tag, n.id)
        }
    }

    override fun cancelShared(claimSeq: Long) {
        manager.cancel(SHARED_TAG_PREFIX + claimSeq, SHARED_ID)
    }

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
        const val SHARED_CHANNEL_ID = "land_shared"
        const val SHARED_GROUP = "land_shared"
        const val SHARED_TAG_PREFIX = "shared:"
        const val JOIN_TAG_PREFIX = "join:"
        const val JOINED_TAG_PREFIX = "joined:"
        const val SHARED_ID = 1002
        const val FOLLOWED_CHANNEL_ID = "followed"
        const val FOLLOWED_TAG_PREFIX = "followed:"
        const val FOLLOWED_ID = 1007
        const val LANDMARK_CHANNEL_ID = "landmarks"
        const val LANDMARK_TAG_PREFIX = "landmark:"
        const val LANDMARK_ID = 1005
        const val REACTION_CHANNEL_ID = "reactions"
        const val REACTION_TAG_PREFIX = "reaction:"
        const val REACTION_ID = 1008
        const val FEEDBACK_CHANNEL_ID = "feedback"
        const val FEEDBACK_GROUP = "feedback"
        const val FEEDBACK_SUMMARY_TAG = "feedback"
        const val FEEDBACK_TAG_PREFIX = "feedback:"
        const val FEEDBACK_ID = 1006

        /** Feedback notifications posted at once at most; the rest only count in the summary. */
        const val MAX_FEEDBACK_POSTS = 4

        /** The summary's extra: how many reports it counts that were never posted on their own. */
        const val FEEDBACK_FOLDED = "de.gebites.feedback_folded"

        /** The taker's full key is in the tag, so two takers never share a notification. */
        fun tagOf(takerId: String): String = TAKER_TAG_PREFIX + takerId
    }
}
