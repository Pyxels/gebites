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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.Landmarks

private val CardShape = RoundedCornerShape(20.dp)

/** Expired and rejected proposals of mine are greyed out to this. */
private const val ENDED_ALPHA = 0.5f

/** A rejection pip: a square, so it differs from the round approval pips by shape as well as colour. */
private val RejectionPipShape = RoundedCornerShape(2.dp)

/** How much of a proposal's hollow ring its icon takes. */
private const val ICON_SHARE = 0.6f

/**
 * The Landmarks screen: the open proposals (those that need my vote with a map of the spot, Approve and Reject; those
 * I voted on after them, with the vote to change; my own last, without a vote), the approved landmarks (a tap returns
 * to the map with it framed and its card open), my own past proposals (expired and rejected ones greyed out), and
 * Propose; a section without anything in it does not show. A tap on the map of a proposal, or on the row of one I
 * voted on or of a pending one of mine, shows it on the map ([onOpenProposal]); [listState] is the list's place,
 * which the caller keeps while a proposal shows there.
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
    HeaderedScreen(stringResource(R.string.landmarks_title), onBack, modifier, pale = true) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // A section shows only with something in it; with nothing at all, one line and Propose
            val needsVote = state.needsVote
            val open = needsVote.isNotEmpty() || state.voted.isNotEmpty() || state.mine.isNotEmpty()
            val nothing = !open && state.approved.isEmpty() && state.ended.isEmpty()
            if (nothing) empty("empty", R.string.landmarks_approved_empty)
            if (open) section("vote", R.string.landmarks_open)
            items(needsVote, key = { "vote:${it.id}" }) {
                VoteCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
            }
            items(state.voted, key = { "voted:${it.id}" }) {
                VotedCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
            }
            items(state.mine, key = { "mine:${it.id}" }) {
                MineCard(it, state.nowMs, onOpen = { onOpenProposal(it.id) })
            }
            if (state.approved.isNotEmpty()) section("approved", R.string.landmarks_approved)
            items(state.approved, key = { "approved:${it.id}" }) { ApprovedRow(it, onOpen = { onOpenLandmark(it.id) }) }
            if (state.ended.isNotEmpty()) section("ended", R.string.landmarks_mine)
            items(state.ended, key = { "ended:${it.id}" }) { EndedRow(it) }
            item(key = "propose") {
                PrimaryPillButton(
                    stringResource(R.string.landmarks_propose),
                    onPropose,
                    Modifier.padding(top = 4.dp),
                    compact = true,
                )
            }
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

/** "4 days left", "5 hours left"; [short] for a chip, "4 d left", "5 h left". */
@Composable
internal fun timeLeft(
    expiresAtMs: Long,
    nowMs: Long,
    short: Boolean = false,
): String =
    when (val left = TimeLeft.of(expiresAtMs, nowMs)) {
        is TimeLeft.Days -> {
            val id = if (short) R.plurals.landmark_days_left_short else R.plurals.landmark_days_left
            pluralStringResource(id, left.days, left.days)
        }

        is TimeLeft.Hours -> {
            val id = if (short) R.plurals.landmark_hours_left_short else R.plurals.landmark_hours_left
            pluralStringResource(id, left.hours, left.hours)
        }
    }

/** "1 of 2 approvals". */
@Composable
internal fun approvals(p: ProposalUi): String =
    pluralStringResource(R.plurals.landmark_approvals, Landmarks.YES_VOTES, p.approvals, Landmarks.YES_VOTES)

/** "1 of 2 rejections". */
@Composable
internal fun rejections(p: ProposalUi): String =
    pluralStringResource(R.plurals.landmark_rejections, Landmarks.NO_VOTES, p.rejections, Landmarks.NO_VOTES)

/**
 * Where a pending proposal stands, in one row: my vote as a check or a cross ([vote], read out "You approved"), its
 * approvals as round pips (filled per approval, read out "1 of 2 approvals"), its rejections as square red pips
 * (read out "1 of 2 rejections") and the time left as a chip.
 */
@Composable
internal fun ProposalStatus(
    p: ProposalUi,
    nowMs: Long,
    modifier: Modifier = Modifier,
    vote: Boolean? = null,
) {
    val colors = LocalGebitesColors.current
    val spokenApprovals = approvals(p)
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        vote?.let { yes ->
            Icon(
                painterResource(if (yes) R.drawable.ic_check else R.drawable.ic_close),
                contentDescription =
                    stringResource(if (yes) R.string.landmark_voted_yes else R.string.landmark_voted_no),
                modifier = Modifier.size(18.dp),
                tint = if (yes) OkColor else colors.danger,
            )
        }
        Row(
            Modifier.clearAndSetSemantics { contentDescription = spokenApprovals },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(Landmarks.YES_VOTES) { i ->
                val filled = i < p.approvals
                Box(
                    Modifier
                        .size(10.dp)
                        .border(1.5.dp, colors.ink, CircleShape)
                        .background(if (filled) colors.ink else colors.surface, CircleShape),
                )
            }
        }
        val spokenRejections = rejections(p)
        Row(
            Modifier.clearAndSetSemantics { contentDescription = spokenRejections },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(Landmarks.NO_VOTES) { i ->
                val filled = i < p.rejections
                Box(
                    Modifier
                        .size(10.dp)
                        .border(1.5.dp, colors.danger, RejectionPipShape)
                        .background(if (filled) colors.danger else colors.surface, RejectionPipShape),
                )
            }
        }
        InfoChip(timeLeft(p.expiresAtMs, nowMs, short = true), spoken = timeLeft(p.expiresAtMs, nowMs))
    }
}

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
                    stringResource(R.string.landmark_proposed_by, ownerName(p.proposer)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
                ProposalStatus(p, nowMs)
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
                ProposalStatus(p, nowMs, Modifier.padding(top = 2.dp), vote = yes)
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
 * yet"); its holding's photo as a thumbnail at the end, when it has one (read out "With a photo").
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
                            R.string.landmark_held_line,
                            ownerNames(holder.members),
                            formatShortDay(since),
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
        LandmarkPhotoThumb(l, Modifier.padding(start = 8.dp))
        ShowOnMapChevron()
    }
}

/**
 * A pending proposal of mine, last among the open ones: who proposed it ("You"), its approvals, rejections and time
 * left, and no vote. A tap shows it on the map ([onOpen]).
 */
@Composable
private fun MineCard(
    p: ProposalUi,
    nowMs: Long,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .clip(CardShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.landmark_show), onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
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
                stringResource(R.string.landmark_proposed_by, ownerName(p.proposer)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            ProposalStatus(p, nowMs, Modifier.padding(top = 2.dp))
        }
        ShowOnMapChevron(Modifier.padding(start = 8.dp))
    }
}

/**
 * One of my proposals that expired or was rejected lately, greyed out; it is on no map any more, so it does not open.
 */
@Composable
private fun EndedRow(p: ProposalUi) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .alpha(ENDED_ALPHA),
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
                stringResource(if (p.rejected) R.string.landmark_rejected else R.string.landmark_expired),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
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
