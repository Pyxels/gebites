package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.sync.MyStanding
import de.gebites.app.sync.SyncData
import de.gebites.app.sync.VisitMark
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.ScoresDto
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.SharedNotices
import de.gebites.core.notify.TakenNotices
import de.gebites.core.story.ClaimFacts
import de.gebites.core.territory.OwnerSet
import java.util.Locale

/**
 * What a notification told, on the map until it is put away. Worked out from what the claims did and the marks in [SyncData],
 * so a run deleted or disputed meanwhile takes its card along.
 */
@Immutable
sealed interface MapNews {
    /** Land others took from me, all of it since the card was last put away, with the claims [seqs] (oldest first). */
    data class Taken(
        val message: UiMessage.LandTaken,
        val seqs: List<Long>,
        /** The badges of the one who took it (or the group run together); empty for several. */
        val takers: List<OwnerUi> = emptyList(),
    ) : MapNews

    /**
     * What changed since the map was last looked at ([sinceMs]): my points of this season grew by [pointsTenths], my
     * [rank], the land [taken] from me and the land others [claimed]. [claimSeq] is the newest claim it knows of.
     */
    data class Visit(
        val sinceMs: Long,
        val pointsTenths: Long,
        val rank: RankChange?,
        val taken: Taken?,
        val claimed: Claimed?,
        val claimSeq: Long,
        /** My row now, for the next card to compare with; null when not known. */
        val standing: MyStanding? = null,
    ) : MapNews

    /**
     * Land others claimed, not from me: [m2] in all, by [names] (who claimed the most; empty when not known) and
     * [others] more players, with the claims [seqs] (oldest first).
     */
    @Immutable
    data class Claimed(
        val names: List<String>,
        val others: Int,
        val m2: Double,
        val seqs: List<Long>,
        /** The badges of [names]. */
        val owners: List<OwnerUi> = emptyList(),
    )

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

/** The claims whose land the card outlines on Show (see [RecapController.showNews]). */
val MapNews.landSeqs: List<Long>
    get() =
        when (this) {
            is MapNews.Visit -> taken?.seqs.orEmpty() + claimed?.seqs.orEmpty()
            is MapNews.Taken -> seqs
            is MapNews.Shared, is MapNews.Accepted -> emptyList()
        }

/** My rank went from [from] (null: none yet) to [to]. */
@Immutable
data class RankChange(
    val from: Int?,
    val to: Int,
) {
    val better: Boolean get() = from == null || to < from
}

/**
 * The news of [data]'s marks as of [nowMs], with the standings the server told last ([scores]): what changed since the last look at the map (with the land taken, see
 * [visitNews]) or else the land taken alone, then the oldest run shared, then the oldest join accepted;
 * putting one of these away brings the next. None without an account, or before the first sync set the marks.
 */
fun mapNewsOf(
    claims: ClaimFacts,
    data: SyncData,
    owners: Owners,
    nowMs: Long,
    scores: ScoresDto? = null,
): List<MapNews> {
    val me = owners.meId ?: return emptyList()
    val taken = data.newsTakenSeq?.let { takenNews(claims, me, it, owners) }
    return listOfNotNull(
        visitNews(claims, scores, data.visit, owners, nowMs, taken) ?: taken,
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
    claims: ClaimFacts,
    meId: String,
    after: Long,
    owners: Owners,
): MapNews.Taken? {
    val effects = claims.effects.values
    val totals = TakenNotices.collect(effects, meId, after)
    val message = landTakenMessage(totals, owners) ?: return null
    val takers =
        totals.keys
            .singleOrNull()
            ?.let { OwnerSet.parse(it).ids }
            .orEmpty()
    return MapNews.Taken(message, TakenNotices.claimSeqs(effects, meId, after), takers.map(owners::resolve))
}

/** These marks with [news] put away at [nowMs]: what came after it still shows, and a mark never goes back. */
fun SyncData.without(
    news: MapNews,
    nowMs: Long,
): SyncData =
    when (news) {
        is MapNews.Visit -> {
            val seq = maxOf(visit?.claimSeq ?: 0, news.claimSeq)
            (news.taken?.let { without(it, nowMs) } ?: this).copy(visit = VisitMark(nowMs, seq, news.standing))
        }

        is MapNews.Taken -> {
            copy(newsTakenSeq = maxOf(newsTakenSeq ?: 0, news.seqs.max()))
        }

        is MapNews.Shared -> {
            copy(newsSharedSeq = maxOf(newsSharedSeq ?: 0, news.claimSeq))
        }

        is MapNews.Accepted -> {
            copy(newsLinkSeq = maxOf(newsLinkSeq ?: 0, news.eventSeq))
        }
    }

/** What a news card can do: [onDismiss] puts it away, [onShow] shows the land it tells of (the card stays). */
class NewsActions(
    val onDismiss: (MapNews) -> Unit = {},
    val onShow: (MapNews) -> Unit = {},
    val onDispute: (MapNews.Shared) -> Unit = {},
)

/** The card of [news] on the map, with its X. Show moves the map to the land it tells of, outlined until the card goes. */
@Composable
fun MapNewsCard(
    news: MapNews,
    actions: NewsActions,
    modifier: Modifier = Modifier,
) {
    val dismiss = { actions.onDismiss(news) }
    when (news) {
        is MapNews.Visit -> {
            VisitCard(news, dismiss, onShow = { actions.onShow(news) }, modifier)
        }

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

/**
 * What changed since the last look: my rank large with the points gained, then who took land from me and who claimed
 * land elsewhere, each with their badges and how much.
 */
@Composable
private fun VisitCard(
    news: MapNews.Visit,
    onDismiss: () -> Unit,
    onShow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val rank =
        news.rank?.let {
            stringResource(if (it.better) R.string.visit_rank_up else R.string.visit_rank_down, formatOrdinal(it.to))
        }
    val points =
        news.pointsTenths.takeIf { it > 0 }?.let {
            pluralStringResource(R.plurals.visit_points, pointsQuantity(it), formatPoints(it))
        }
    Column(modifier.fillMaxWidth().boardCard(colors).padding(start = 18.dp, end = 8.dp, top = 4.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.visit_title, formatRunTime(news.sinceMs)),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            IconTap(R.drawable.ic_close, stringResource(R.string.close), onDismiss, size = 20.dp)
        }
        if (rank != null || points != null) {
            FlowRow(
                Modifier.padding(end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                rank?.let { Text(it, style = boardText(25.sp, FontWeight.W900), color = colors.ink) }
                points?.let { Text(it, style = boardText(17.sp, FontWeight.W800), color = colors.bonus) }
            }
        }
        if (news.taken != null || news.claimed != null) {
            val show = stringResource(R.string.land_taken_show)
            if (textWidthDp() < STACKED_DP) {
                VisitFacts(news, Modifier.padding(top = 6.dp, end = 10.dp))
                SmallButton(show, onShow, Modifier.align(Alignment.End).padding(top = 6.dp, end = 10.dp))
            } else {
                Row(
                    Modifier.padding(top = 6.dp, end = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // A group, or TalkBack reads the button, which stands beside both rows, between them
                    VisitFacts(news, Modifier.weight(1f).semantics { isTraversalGroup = true })
                    SmallButton(show, onShow)
                }
            }
        }
    }
}

/** Below this width (at the font's size) Show stands under the land rows, so they keep room for whole words. */
private const val STACKED_DP = 300f

@Composable
private fun VisitFacts(
    news: MapNews.Visit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val pair = stringResource(R.string.names_pair)
    val someone = stringResource(R.string.land_taken_someone)
    val named = { names: List<String> ->
        joinNames(names) { a, b -> String.format(Locale.ROOT, pair, a, b) }.ifEmpty { someone }
    }
    Column(modifier) {
        news.taken?.let { taken ->
            val m = taken.message
            val text =
                if (m.takers == 1) {
                    stringResource(R.string.visit_took, named(m.names))
                } else {
                    pluralStringResource(R.plurals.visit_took_many, m.takers, m.takers)
                }
            VisitFact(taken.takers, text, m.m2, colors.danger)
        }
        news.claimed?.let { c ->
            val text =
                if (c.others == 0) {
                    stringResource(R.string.visit_claimed, named(c.names))
                } else {
                    pluralStringResource(R.plurals.visit_claimed_more, c.others, named(c.names), c.others)
                }
            VisitFact(c.owners, text, c.m2, colors.ink)
        }
    }
}

@Composable
private fun VisitFact(
    owners: List<OwnerUi>,
    text: String,
    m2: Double,
    color: Color,
) {
    Row(
        Modifier.heightIn(min = 36.dp).padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (owners.isNotEmpty()) OverlappingBadges(owners)
        // The land goes under the text when both do not fit in one line
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                Modifier.padding(end = 9.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = LocalGebitesColors.current.ink,
            )
            Text(
                stringResource(R.string.ha_value, formatHa(m2)),
                style = boardText(16.sp, FontWeight.W900),
                color = color,
            )
        }
    }
}

/**
 * A card with one thing to tell and an X: [title] over [text], and [action] as a small button, in one row with
 * the X when there is no [text].
 */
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
            .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            owner?.let { OwnerBadge(it) }
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary) }
            }
            if (text == null) action?.let { SmallButton(it, onAction) }
            IconTap(
                R.drawable.ic_close,
                stringResource(R.string.close),
                onDismiss,
                Modifier.align(if (text == null) Alignment.CenterVertically else Alignment.Top),
                size = 20.dp,
            )
        }
        if (text != null) {
            action?.let { SmallButton(it, onAction, Modifier.align(Alignment.End).padding(end = 10.dp, bottom = 8.dp)) }
        }
    }
}
