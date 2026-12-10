package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.Landmarks

private val CardShape = RoundedCornerShape(20.dp)

/** Expired proposals of mine are greyed out to this. */
private const val EXPIRED_ALPHA = 0.5f

/** How much of a proposal's hollow ring its icon takes. */
private const val ICON_SHARE = 0.6f

/**
 * The Landmarks screen: the proposals that need my vote (a map of the spot, Approve and Reject; those I voted on
 * after them, with the vote to change), the approved landmarks (a tap returns to the map with it framed and its card
 * open), my own proposals (pending, then expired ones greyed out), and how to add one with Propose. A tap on the map
 * of a proposal, or on the row of one I voted on or of a pending one of mine, shows it on the map
 * ([onOpenProposal]); [listState] is the list's place, which the caller keeps while a proposal shows there.
 */
@Composable
fun LandmarksScreen(
    state: LandmarksUi,
    onBack: () -> Unit,
    onVote: (id: String, yes: Boolean) -> Unit,
    onOpenLandmark: (String) -> Unit,
    onPropose: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenProposal: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    HeaderedScreen(stringResource(R.string.landmarks_title), onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            section("vote", R.string.landmarks_needs_vote)
            val needsVote = state.needsVote
            if (needsVote.isEmpty()) empty("vote-empty", R.string.landmarks_needs_vote_empty)
            items(needsVote, key = { "vote:${it.id}" }) {
                VoteCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
            }
            items(state.voted, key = { "voted:${it.id}" }) {
                VotedCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
            }
            section("approved", R.string.landmarks_approved)
            if (state.approved.isEmpty()) empty("approved-empty", R.string.landmarks_approved_empty)
            items(state.approved, key = { "approved:${it.id}" }) { ApprovedRow(it, onOpen = { onOpenLandmark(it.id) }) }
            section("mine", R.string.landmarks_mine)
            if (state.mine.isEmpty()) empty("mine-empty", R.string.landmarks_mine_empty)
            items(state.mine, key = { "mine:${it.id}" }) {
                MineRow(it, state.nowMs, onOpen = { onOpenProposal(it.id) })
            }
            item(key = "howto") { HowToCard(onPropose) }
        }
    }
}

private fun LazyListScope.section(
    key: String,
    title: Int,
) {
    item(key = key) {
        Text(
            stringResource(title),
            Modifier
                .padding(top = 4.dp)
                .semantics { heading() },
            style = boardText(14.sp, FontWeight.W800),
            color = LocalGebitesColors.current.inkSecondary,
        )
    }
}

private fun LazyListScope.empty(
    key: String,
    text: Int,
) {
    item(key = key) {
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyLarge,
            color = LocalGebitesColors.current.inkSecondary,
        )
    }
}

/** "4 days left", "5 hours left". */
@Composable
internal fun timeLeft(
    expiresAtMs: Long,
    nowMs: Long,
): String =
    when (val left = TimeLeft.of(expiresAtMs, nowMs)) {
        is TimeLeft.Days -> pluralStringResource(R.plurals.landmark_days_left, left.days, left.days)
        is TimeLeft.Hours -> pluralStringResource(R.plurals.landmark_hours_left, left.hours, left.hours)
    }

/** "1 of 2 approvals". */
@Composable
internal fun approvals(p: ProposalUi): String =
    pluralStringResource(R.plurals.landmark_approvals, Landmarks.YES_VOTES, p.approvals, Landmarks.YES_VOTES)

/**
 * A proposal that needs my vote: a map of the spot (a tap shows the proposal on the map, [onOpen]), who proposed it,
 * the time left, the approvals, and the vote.
 */
@Composable
private fun VoteCard(
    p: ProposalUi,
    nowMs: Long,
    onVote: (String, Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LandmarkSnippet(p.id, p.lon, p.lat, p.icon, Modifier.size(104.dp), onOpen = onOpen)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProposalIcon(p.icon)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        p.name,
                        style = boardText(17.sp, FontWeight.W900),
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(
                        R.string.landmark_proposed_line,
                        ownerName(p.proposer),
                        timeLeft(p.expiresAtMs, nowMs),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
                Text(approvals(p), style = boardText(13.sp, FontWeight.W800), color = colors.ink)
            }
        }
        VoteButtons(p, onVote)
    }
}

/** Approve and Reject, side by side; a spinner instead while the vote is on its way. */
@Composable
internal fun VoteButtons(
    p: ProposalUi,
    onVote: (String, Boolean) -> Unit,
) {
    val colors = LocalGebitesColors.current
    if (p.sending) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(22.dp), color = colors.ink, strokeWidth = 3.dp)
            Spacer(Modifier.size(10.dp))
            Text(stringResource(R.string.landmark_sending_vote), color = colors.inkSecondary)
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = { onVote(p.id, false) },
            Modifier.weight(1f).heightIn(min = 48.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.danger),
        ) {
            Text(stringResource(R.string.landmark_reject), style = MaterialTheme.typography.labelLarge)
        }
        PrimaryPillButton(
            stringResource(R.string.landmark_approve),
            onClick = { onVote(p.id, true) },
            Modifier.weight(1f),
            compact = true,
        )
    }
}

/**
 * A proposal I voted on, still pending: my vote, the approvals and the time left, and the other vote. A tap on the
 * card shows the proposal on the map ([onOpen]).
 */
@Composable
private fun VotedCard(
    p: ProposalUi,
    nowMs: Long,
    onVote: (String, Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val yes = p.myVote == true
    Column(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .clip(CardShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.landmark_show), onClick = onOpen)
            .padding(start = 14.dp, top = 12.dp, end = 6.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProposalIcon(p.icon)
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    p.name,
                    style = boardText(16.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        if (yes) R.string.landmark_you_approved else R.string.landmark_you_rejected,
                        approvals(p),
                        timeLeft(p.expiresAtMs, nowMs),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            ShowOnMapChevron(Modifier.padding(start = 8.dp, end = 8.dp))
        }
        ChangeVote(p, onVote)
    }
}

/**
 * The other vote for a proposal I voted on ("Reject instead", "Approve instead"), at the end of its card; "Sending
 * your vote…" while one is on its way.
 */
@Composable
internal fun ColumnScope.ChangeVote(
    p: ProposalUi,
    onVote: (String, Boolean) -> Unit,
) {
    val yes = p.myVote == true
    if (p.sending) {
        Text(
            stringResource(R.string.landmark_sending_vote),
            Modifier.align(Alignment.End).padding(14.dp),
            color = LocalGebitesColors.current.inkSecondary,
        )
    } else {
        TextButton(onClick = { onVote(p.id, !yes) }, Modifier.align(Alignment.End)) {
            Text(
                stringResource(if (yes) R.string.landmark_change_to_reject else R.string.landmark_change_to_approve),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** The chevron at the end of a row that opens on the map. */
@Composable
private fun ShowOnMapChevron(modifier: Modifier = Modifier) {
    Icon(
        painterResource(R.drawable.ic_chevron_end),
        contentDescription = null,
        modifier = modifier.size(20.dp),
        tint = LocalGebitesColors.current.inkSecondary,
    )
}

/**
 * An approved landmark: its marker, its name, and who holds it since when, after a dot in their colour ("Nobody
 * yet").
 */
@Composable
private fun ApprovedRow(
    l: LandmarkUi,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val holder = l.holder
    val since = l.sinceMs
    Row(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .clip(CardShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.landmark_show), onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LandmarkMarkerView(l)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                l.name,
                style = boardText(16.sp, FontWeight.W900),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (holder != null && since != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).pieSlices(l.fills))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        stringResource(
                            R.string.landmark_holder_since,
                            ownerNames(holder.members),
                            formatRunTime(since),
                        ),
                        style = boardText(13.sp, FontWeight.W800),
                        // The dot carries the colour: some player colours are too light for text
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    stringResource(R.string.landmark_nobody_yet),
                    style = boardText(13.sp, FontWeight.W800),
                    color = colors.inkSecondary,
                )
            }
        }
        ShowOnMapChevron()
    }
}

/**
 * One of my proposals: pending with its approvals and time left (a tap shows it on the map, [onOpen]), or expired and
 * greyed out (it is on no map any more, so it does not open).
 */
@Composable
private fun MineRow(
    p: ProposalUi,
    nowMs: Long,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val opens =
        if (p.expired) {
            Modifier
        } else {
            Modifier
                .clip(CardShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.landmark_show), onClick = onOpen)
        }
    Row(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .then(opens)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .then(if (p.expired) Modifier.alpha(EXPIRED_ALPHA) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProposalIcon(p.icon)
        Spacer(Modifier.size(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                p.name,
                style = boardText(16.sp, FontWeight.W900),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (p.expired) {
                    stringResource(R.string.landmark_expired)
                } else {
                    stringResource(R.string.landmark_mine_line, approvals(p), timeLeft(p.expiresAtMs, nowMs))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        if (!p.expired) ShowOnMapChevron(Modifier.padding(start = 8.dp))
    }
}

/** How to add a landmark, and Propose (back to the map in picking mode). */
@Composable
private fun HowToCard(onPropose: () -> Unit) {
    val colors = LocalGebitesColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .boardCard(colors, CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.landmarks_howto), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        PrimaryPillButton(stringResource(R.string.landmarks_propose), onPropose, compact = true)
    }
}

/** A proposal's icon in a hollow ring of [size], as the map draws pending proposals. */
@Composable
internal fun ProposalIcon(
    icon: String,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(size)
            .background(colors.surface, CircleShape)
            .border(2.dp, Color(UNHELD_LANDMARK_FILL), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(LandmarkDrawables.of(icon)),
            contentDescription = null,
            modifier = Modifier.size(size * ICON_SHARE),
            tint = Color(UNHELD_LANDMARK_FILL),
        )
    }
}
