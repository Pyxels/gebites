package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.imports.ImportSource
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.whatsnew.WhatsNewEntry
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.landmark.Landmarks
import de.gebites.core.version.Verdict

/**
 * The transient message of the moment, for the screens that place it in their own layout ([ScreenMessage]): never
 * over their buttons. The Map, History and Run screens place [UiState.message] themselves.
 */
val LocalScreenMessage = compositionLocalOf<UiMessage?> { null }

/** A message the run summary and the run detail already show in the run's facts ("Request sent to Cleo", "Run alone"). */
val UiMessage.shownInRunFacts: Boolean
    get() = this == UiMessage.Disputed || this == UiMessage.JoinSent

/** The screen's message from [LocalScreenMessage], if any; with [runFacts] not those the run's facts already show. */
@Composable
fun ScreenMessage(
    modifier: Modifier = Modifier,
    runFacts: Boolean = false,
) {
    val message = LocalScreenMessage.current ?: return
    if (runFacts && message.shownInRunFacts) return
    MessageCard(message, modifier)
}

/** A notice on the map. They are shown in the order of [mapNotices]. */
sealed interface MapNotice {
    /** The server answered 401: this phone's account is gone there. */
    data object Unauthorized : MapNotice

    data class Update(
        val update: Verdict.UpdateAvailable,
    ) : MapNotice

    data class Permission(
        val problem: PermissionProblem,
    ) : MapNotice

    data class Join(
        val request: JoinRequestUi,
    ) : MapNotice

    data class Message(
        val message: UiMessage,
    ) : MapNotice

    /** What changed since the last look, or what a notification told: land taken or shared, a join accepted; stays until put away. */
    data class News(
        val news: MapNews,
    ) : MapNotice

    /** A new month has begun and last month is provisional: once. */
    data class MonthStart(
        val start: MonthStartUi,
    ) : MapNotice

    /** What changed for the player since they last looked (after an update). */
    data class WhatsNew(
        val entries: List<WhatsNewEntry>,
    ) : MapNotice

    /** No land and no run yet: what to do first, and "How it works" (see [showsWelcome]). */
    data object Welcome : MapNotice
}

/**
 * The map's notices by importance: no account first, then the transient [message] (it is gone in seconds, so it
 * never waits behind "+N"), then the first of the [news] (what a notification told, so tapping one never leads to a
 * bare map; land taken shows as this card, not as a message), then an update, a problem with what a run needs (location permission), join requests
 * (newest first, they expire), the rest of the news, the new month's card ([monthStart]), what changed with an update ([whatsNew]), and last the first steps for a player without land or runs
 * ([welcome]; not next to a new month's card for a player without land, see [MonthStartUi.welcome], which says it). The map shows them up to [foldedCount] and folds the rest
 * behind "+N".
 */
fun mapNotices(
    unauthorized: Boolean,
    update: Verdict,
    permission: PermissionProblem?,
    joinRequests: List<JoinRequestUi>,
    message: UiMessage?,
    monthStart: MonthStartUi? = null,
    welcome: Boolean = false,
    news: List<MapNews> = emptyList(),
    whatsNew: List<WhatsNewEntry> = emptyList(),
): List<MapNotice> =
    buildList {
        if (unauthorized) add(MapNotice.Unauthorized)
        message?.takeIf { it !is UiMessage.LandTaken }?.let { add(MapNotice.Message(it)) }
        news.firstOrNull()?.let { add(MapNotice.News(it)) }
        (update as? Verdict.UpdateAvailable)?.let { add(MapNotice.Update(it)) }
        permission?.let { add(MapNotice.Permission(it)) }
        // Oldest first from the server: the newest on top
        joinRequests.asReversed().forEach { add(MapNotice.Join(it)) }
        news.drop(1).forEach { add(MapNotice.News(it)) }
        monthStart?.let { add(MapNotice.MonthStart(it)) }
        if (whatsNew.isNotEmpty()) add(MapNotice.WhatsNew(whatsNew))
        // Without land and last month's points the new month's card says how to start: the first card's place
        if (welcome && monthStart?.welcome != true) add(MapNotice.Welcome)
    }

/** The [notices] (from [mapNotices]) that stay while a card is open on the map: no account and the passing message. */
fun besideCard(notices: List<MapNotice>): List<MapNotice> =
    notices.filter { it == MapNotice.Unauthorized || it is MapNotice.Message }

/**
 * How many of [notices] (from [mapNotices]) show while folded: those that never fold (no account, the transient
 * message, the first news) and the first of the others.
 */
fun foldedCount(notices: List<MapNotice>): Int {
    val first = notices.takeWhile { it == MapNotice.Unauthorized || it is MapNotice.Message }.size
    val pinned = if (notices.getOrNull(first) is MapNotice.News) first + 1 else first
    return minOf(notices.size, pinned + 1)
}

/** What the map's notices can do. */
class NoticeActions(
    val onJoinAgain: () -> Unit,
    val onDownloadUpdate: () -> Unit,
    val onLaterUpdate: () -> Unit,
    val onOpenAppSettings: () -> Unit,
    val onAcceptJoin: (String) -> Unit,
    val onDeclineJoin: (String) -> Unit,
    /** The news cards; Show moves the camera to the land one tells of. */
    val news: NewsActions = NewsActions(),
    /** "November standings" on the new month's card: that month in the leaderboard. */
    val onOpenMonthStart: (MonthStartUi) -> Unit = {},
    /** Got it on the new month's card: it does not come back. */
    val onCloseMonthStart: (MonthStartUi) -> Unit = {},
    /** The aging step on the new month's card: the card goes, the map shows that land. */
    val onShowMonthStartAging: (MonthStartUi) -> Unit = {},
    /** "How it works" on the first card. */
    val onHowItWorks: () -> Unit = {},
    val whatsNew: WhatsNewActions = WhatsNewActions(),
)

/**
 * The first of [notices] (with the ones that never fold, see [foldedCount]) and, with more, a "+N" pill that unfolds
 * the rest below it (and folds them again). Each card and the pill are polite live regions, so a screen reader reads
 * a notice when it appears, and says "2 more notices" when one more arrives folded.
 */
@Composable
fun NoticeStack(
    notices: List<MapNotice>,
    actions: NoticeActions,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val folded = foldedCount(notices)
    val hidden = notices.size - folded
    // Nothing folded any more: the next time there is, it starts folded
    LaunchedEffect(hidden <= 0) { if (hidden <= 0) expanded = false }
    if (notices.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val shown = if (expanded) notices else notices.take(folded)
        shown.forEach { notice ->
            // Not the card of what changed: its points grow while it shows, and each time would be read out
            val quiet = notice is MapNotice.News && notice.news is MapNews.Visit
            val live = if (quiet) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            MapNoticeCard(notice, actions, live)
        }
        if (hidden > 0) {
            MorePill(
                text =
                    if (expanded) {
                        stringResource(R.string.notices_fewer)
                    } else {
                        stringResource(R.string.notices_more, hidden)
                    },
                description =
                    if (expanded) {
                        stringResource(R.string.notices_fewer)
                    } else {
                        pluralStringResource(R.plurals.notices_more_description, hidden, hidden)
                    },
                onClick = { expanded = !expanded },
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

@Composable
private fun MapNoticeCard(
    notice: MapNotice,
    actions: NoticeActions,
    modifier: Modifier = Modifier,
) {
    when (notice) {
        MapNotice.Unauthorized -> {
            UnauthorizedCard(actions.onJoinAgain, modifier)
        }

        is MapNotice.Update -> {
            UpdateCard(
                notice.update.latest,
                actions.onDownloadUpdate,
                actions.onLaterUpdate,
                modifier,
            )
        }

        is MapNotice.Permission -> {
            PermissionCard(notice.problem, actions.onOpenAppSettings, modifier)
        }

        is MapNotice.Join -> {
            val id = notice.request.id
            JoinRequestCard(
                notice.request,
                onAccept = { actions.onAcceptJoin(id) },
                onDecline = { actions.onDeclineJoin(id) },
                modifier = modifier,
            )
        }

        is MapNotice.Message -> {
            MessageCard(notice.message, modifier)
        }

        is MapNotice.News -> {
            MapNewsCard(notice.news, actions.news, modifier)
        }

        is MapNotice.MonthStart -> {
            val start = notice.start
            MonthStartCard(
                start,
                MonthStartActions(
                    onDone = { actions.onCloseMonthStart(start) },
                    onOpenStandings = { actions.onOpenMonthStart(start) },
                    onShowAging = { actions.onShowMonthStartAging(start) },
                    onHowItWorks = actions.onHowItWorks,
                ),
                modifier = modifier,
            )
        }

        is MapNotice.WhatsNew -> {
            WhatsNewCard(notice.entries, actions.whatsNew, modifier)
        }

        MapNotice.Welcome -> {
            WelcomeCard(actions.onHowItWorks, modifier)
        }
    }
}

/** "+2" (or "Fewer"): unfolds the notices behind the first. */
@Composable
private fun MorePill(
    text: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .minimumInteractiveComponentSize()
            .boardCard(colors, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            }.padding(horizontal = 14.dp, vertical = 6.dp),
        style = boardText(13.sp, FontWeight.W900),
        color = colors.ink,
    )
}

/** A one-shot notice card, read out politely when it appears. */
@Composable
fun MessageCard(
    message: UiMessage,
    modifier: Modifier = Modifier,
) {
    // A deletion done says so with a check, apart from the cards of what is still to do
    NoticeCard(messageText(message), modifier, icon = R.drawable.ic_check.takeIf { message == UiMessage.RunDeleted })
}

/** The words of [message]. */
@Composable
internal fun messageText(message: UiMessage): String =
    when (message) {
        UiMessage.TooShort -> {
            stringResource(R.string.run_too_short)
        }

        UiMessage.SaveFailed -> {
            stringResource(R.string.run_save_failed)
        }

        UiMessage.StartFailed -> {
            stringResource(R.string.run_start_failed)
        }

        UiMessage.RecapFailed -> {
            stringResource(R.string.error_recap)
        }

        UiMessage.ColorChangeFailed -> {
            stringResource(R.string.error_color_change)
        }

        is UiMessage.LoopClosed -> {
            if (message.m2 > 0) {
                stringResource(R.string.loop_closed_message, formatHa(message.m2))
            } else {
                stringResource(R.string.loop_closed_plain)
            }
        }

        is UiMessage.LandTaken -> {
            if (message.takers == 1) {
                val pairFormat = stringResource(R.string.names_pair)
                val names =
                    joinNames(message.names) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
                stringResource(
                    R.string.land_taken_by,
                    names.ifEmpty { stringResource(R.string.land_taken_someone) },
                    formatHa(message.m2),
                )
            } else {
                pluralStringResource(
                    R.plurals.land_taken_many,
                    message.takers,
                    message.takers,
                    formatHa(message.m2),
                )
            }
        }

        is UiMessage.Following -> {
            stringResource(R.string.following_message, message.name ?: stringResource(R.string.land_taken_someone))
        }

        UiMessage.FollowingEveryone -> {
            stringResource(R.string.following_everyone_message)
        }

        UiMessage.FollowFailed -> {
            stringResource(R.string.follow_failed_message)
        }

        UiMessage.Disputed -> {
            stringResource(R.string.disputed_message)
        }

        UiMessage.DisputeClosed -> {
            stringResource(R.string.dispute_closed_message)
        }

        UiMessage.RunDeleted -> {
            stringResource(R.string.run_deleted_message)
        }

        UiMessage.DeleteClosed -> {
            stringResource(R.string.delete_closed_message)
        }

        UiMessage.Offline, UiMessage.DeleteOffline -> {
            stringResource(R.string.offline)
        }

        UiMessage.PhotoUnreadable -> {
            stringResource(R.string.landmark_photo_unreadable)
        }

        is UiMessage.PhotoRefused -> {
            val name = message.name ?: stringResource(R.string.landmark_photo_that_landmark)
            when (message.code) {
                LandmarkRefusals.TOO_MANY_PHOTOS -> stringResource(R.string.landmark_photo_too_many, name)
                LandmarkRefusals.NO_PHOTO -> stringResource(R.string.landmark_photo_gone, name)
                LandmarkRefusals.NOT_HOLDER -> stringResource(R.string.landmark_photo_refused, name)
                else -> stringResource(R.string.landmark_photo_unusable, name)
            }
        }

        is UiMessage.LoopClosedByHand -> {
            stringResource(R.string.loop_closed_by_hand, formatHa(message.m2))
        }

        UiMessage.CloseNothing -> {
            stringResource(R.string.close_nothing)
        }

        UiMessage.CloseClosed -> {
            stringResource(R.string.close_closed)
        }

        UiMessage.CloseRunDeleted -> {
            stringResource(R.string.close_run_deleted)
        }

        UiMessage.CloseOffline -> {
            stringResource(R.string.offline)
        }

        UiMessage.CloseFailed -> {
            stringResource(R.string.close_failed)
        }

        UiMessage.ReactionPhotoGone -> {
            stringResource(R.string.reaction_photo_gone)
        }

        UiMessage.DisputeFailed, UiMessage.JoinFailed, UiMessage.DeleteFailed, UiMessage.ReactionFailed -> {
            stringResource(R.string.dispute_failed_message)
        }

        UiMessage.JoinSent -> {
            stringResource(R.string.join_sent_message)
        }

        UiMessage.JoinAccepted -> {
            stringResource(R.string.join_accepted_message)
        }

        UiMessage.JoinDeclined -> {
            stringResource(R.string.join_declined_message)
        }

        UiMessage.JoinClosed -> {
            stringResource(R.string.join_closed_message)
        }

        UiMessage.JoinNotPossible -> {
            stringResource(R.string.join_not_possible_message)
        }

        UiMessage.NotificationsOff -> {
            stringResource(R.string.notifications_off_message)
        }

        is UiMessage.LandmarkProposed -> {
            stringResource(R.string.landmark_proposed_message, message.name)
        }

        UiMessage.LandmarkLimit -> {
            pluralStringResource(R.plurals.landmark_limit_message, Landmarks.MAX_PENDING, Landmarks.MAX_PENDING)
        }

        UiMessage.LandmarkApproved -> {
            stringResource(R.string.landmark_approved_message)
        }

        UiMessage.LandmarkRejected -> {
            stringResource(R.string.landmark_rejected_message)
        }

        is UiMessage.LandmarkVoteRefused -> {
            when (message.code) {
                LandmarkRefusals.OWN_PROPOSAL -> stringResource(R.string.landmark_vote_own)
                LandmarkRefusals.NO_LANDMARK -> stringResource(R.string.landmark_vote_gone)
                else -> stringResource(R.string.landmark_vote_not_pending)
            }
        }

        UiMessage.LandmarkVoteOffline -> {
            stringResource(R.string.offline)
        }

        UiMessage.LandmarkVoteFailed -> {
            stringResource(R.string.landmark_error_failed)
        }

        is UiMessage.AgingShown -> {
            val step = message.step
            stringResource(R.string.aging_chip, formatHa(step.m2), step.percent, formatShortDay(step.atMs))
        }

        is UiMessage.GarminImported -> {
            if (message.count == 1) {
                stringResource(R.string.garmin_imported_message, formatKm(message.distanceM))
            } else {
                pluralStringResource(R.plurals.garmin_imported_many_message, message.count, message.count)
            }
        }

        UiMessage.PolarConnected -> {
            stringResource(R.string.polar_connected_message)
        }

        is UiMessage.FetchImported -> {
            val garmin = message.source == ImportSource.Garmin
            val withKm = if (garmin) R.string.garmin_imported_message else R.string.polar_imported_km_message
            val plain = if (garmin) R.string.garmin_imported_title else R.string.polar_imported_message
            message.distanceM?.let { stringResource(withKm, formatKm(it)) } ?: stringResource(plain)
        }
    }

/** A white card with one notice, read out politely when it appears; with [icon] before it (a check for one done). */
@Composable
fun NoticeCard(
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(22.dp), tint = colors.bonus)
        }
        Text(text, style = MaterialTheme.typography.titleMedium, color = colors.ink)
    }
}

/** What stands in the way ([text]) and, when something can be done about it, the button that does it ([action]). */
@Composable
internal fun AskCard(
    text: String,
    action: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text, style = boardText(16.sp, FontWeight.W600), color = colors.ink)
        action?.let { SmallButton(it, onAction, Modifier.align(Alignment.End)) }
    }
}
