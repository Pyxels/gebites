package de.gebites.app.ui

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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.run.ClaimState
import de.gebites.app.sync.SyncData
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.SharedNotices
import de.gebites.core.notify.TakenNotices

/**
 * What a notification told, on the map until it is put away. Worked out from the claim log and the marks in [SyncData],
 * so a run deleted or disputed meanwhile takes its card along.
 */
@Immutable
sealed interface MapNews {
    /** Land others took from me, all of it since the card was last put away, with the claims [seqs] (oldest first). */
    data class Taken(
        val message: UiMessage.LandTaken,
        val seqs: List<Long>,
    ) : MapNews

    /**
     * A run of [partners] was found to be run together with mine: [m2] are ours together through claim [claimSeq].
     * [disputeSeq] is the link "we didn't run together" voids, null once it is too late.
     */
    data class Shared(
        val partners: List<OwnerUi>,
        val m2: Double,
        val claimSeq: Long,
        val disputeSeq: Long?,
    ) : MapNews

    /** [partner] accepted my "we ran together" with link event [eventSeq]. */
    data class Accepted(
        val partner: OwnerUi,
        val eventSeq: Long,
    ) : MapNews
}

/**
 * The news of [data]'s marks as of [nowMs]: the land taken, then the oldest run shared, then the oldest join accepted;
 * putting one of these away brings the next. None without an account, or before the first sync set the marks.
 */
fun mapNewsOf(
    claims: ClaimState,
    data: SyncData,
    owners: Owners,
    nowMs: Long,
): List<MapNews> {
    val me = owners.meId ?: return emptyList()
    return listOfNotNull(
        data.newsTakenSeq?.let { takenNews(claims, me, it, owners) },
        data.newsSharedSeq?.let { after ->
            SharedNotices.matched(claims, me, after, nowMs).firstOrNull()?.let { s ->
                val partners = s.partnerIds.map(owners::resolve)
                MapNews.Shared(partners, s.m2, s.claimSeq, s.disputeSeq.takeIf { s.disputable })
            }
        },
        data.newsLinkSeq?.let { after ->
            JoinNotices.acceptedStanding(claims, me, after).firstOrNull()?.let {
                MapNews.Accepted(owners.resolve(it.partnerId), it.eventSeq)
            }
        },
    )
}

private fun takenNews(
    claims: ClaimState,
    meId: String,
    after: Long,
    owners: Owners,
): MapNews.Taken? {
    val effects = claims.effects.values
    val message = landTakenMessage(TakenNotices.collect(effects, meId, after), owners) ?: return null
    return MapNews.Taken(message, TakenNotices.claimSeqs(effects, meId, after))
}

/** These marks with [news] put away: what came after it still shows, and a mark never goes back. */
fun SyncData.without(news: MapNews): SyncData =
    when (news) {
        is MapNews.Taken -> copy(newsTakenSeq = maxOf(newsTakenSeq ?: 0, news.seqs.max()))
        is MapNews.Shared -> copy(newsSharedSeq = maxOf(newsSharedSeq ?: 0, news.claimSeq))
        is MapNews.Accepted -> copy(newsLinkSeq = maxOf(newsLinkSeq ?: 0, news.eventSeq))
    }

/** What a news card can do: [onDismiss] puts it away, [onShow] shows the land taken and puts it away. */
class NewsActions(
    val onDismiss: (MapNews) -> Unit = {},
    val onShow: (MapNews.Taken) -> Unit = {},
    val onDispute: (MapNews.Shared) -> Unit = {},
)

/** The card of [news] on the map, with its X. Show on land taken moves the map there and puts the card away. */
@Composable
fun MapNewsCard(
    news: MapNews,
    actions: NewsActions,
    modifier: Modifier = Modifier,
) {
    val dismiss = { actions.onDismiss(news) }
    when (news) {
        is MapNews.Taken -> {
            NewsCard(
                title = messageText(news.message),
                onDismiss = dismiss,
                modifier = modifier,
                action = stringResource(R.string.land_taken_show),
                onAction = { actions.onShow(news) },
            )
        }

        is MapNews.Shared -> {
            NewsCard(
                title = stringResource(R.string.shared_with, ownerNames(news.partners)),
                onDismiss = dismiss,
                modifier = modifier,
                text = stringResource(R.string.shared_text, formatHa(news.m2)),
                owner = news.partners.singleOrNull(),
                action = stringResource(R.string.dispute_action).takeIf { news.disputeSeq != null },
                onAction = { actions.onDispute(news) },
            )
        }

        is MapNews.Accepted -> {
            val name = ownerName(news.partner)
            NewsCard(
                title = stringResource(R.string.join_accepted_title, name),
                onDismiss = dismiss,
                modifier = modifier,
                text = stringResource(R.string.shared_with, name),
                owner = news.partner,
            )
        }
    }
}

@Composable
internal fun NewsCard(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    owner: OwnerUi? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    val colors = LocalGebitesColors.current
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(start = 20.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            owner?.let { OwnerBadge(it) }
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary) }
            }
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                modifier =
                    Modifier
                        .align(Alignment.Top)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        // 48 dp to tap
                        .padding(14.dp)
                        .size(20.dp),
                tint = colors.inkSecondary,
            )
        }
        action?.let {
            TextButton(onClick = onAction, Modifier.align(Alignment.End).padding(end = 8.dp)) {
                Text(it, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
