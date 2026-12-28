package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.map.LandmarkDrawables
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.Landmarks

private val CardShape = RoundedCornerShape(28.dp)

/** The part of a proposal's card a tap opens on the map: rounded for its ripple. */
private val OpenShape = RoundedCornerShape(20.dp)

/** Expired and rejected proposals of mine are greyed out to this. */
private const val ENDED_ALPHA = 0.55f

/** A rejection pip: a square, so it differs from the round approval pips by shape as well as colour. */
private val RejectionPipShape = RoundedCornerShape(2.dp)

/** How much of a landmark's marker its icon takes. */
internal const val ICON_SHARE = 0.54f

/** The least contrast of text on white. */
private const val TEXT_CONTRAST = 4.5f

/** The list fades out over this height above "Propose a landmark". */
private val FootFade = 24.dp

/**
 * The Landmarks screen: the open proposals, a card each (those that need my vote with a map of the spot and Reject and
 * Approve; those I voted on after them, with the vote to change; my own last, without a vote), the approved landmarks
 * in one card (a tap returns to the map with it framed and its card open), and my own past proposals (expired and
 * rejected ones greyed out); a section without anything in it does not show. "Propose a landmark" stays at the bottom
 * while the list scrolls. A tap on a proposal shows it on the map ([onOpenProposal]); [listState] is the list's place,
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
    HeaderedScreen(
        stringResource(R.string.landmarks_title),
        onBack,
        modifier,
        pale = true,
        lightTitle = true,
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val density = LocalDensity.current
        val start = padding.calculateStartPadding(direction)
        val end = padding.calculateEndPadding(direction)
        // The button at the bottom, higher with large fonts: the list ends above it
        var foot by remember { mutableStateOf(0.dp) }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding =
                    PaddingValues(start = start, end = end, top = padding.calculateTopPadding(), bottom = foot),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                landmarkSections(state, onVote, onOpenLandmark, onOpenProposal)
            }
            ProposeFoot(
                onPropose,
                PaddingValues(
                    start = start + 4.dp,
                    end = end + 4.dp,
                    top = FootFade,
                    bottom = padding.calculateBottomPadding(),
                ),
                Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { foot = with(density) { it.height.toDp() } },
            )
        }
    }
}

/** A section shows only with something in it; with nothing at all, one line. */
private fun LazyListScope.landmarkSections(
    state: LandmarksUi,
    onVote: (id: String, yes: Boolean) -> Unit,
    onOpenLandmark: (String) -> Unit,
    onOpenProposal: (String) -> Unit,
) {
    val needsVote = state.needsVote
    val open = needsVote.isNotEmpty() || state.voted.isNotEmpty() || state.mine.isNotEmpty()
    if (!open && state.approved.isEmpty() && state.ended.isEmpty()) {
        item(key = "empty") {
            Text(
                stringResource(R.string.landmarks_approved_empty),
                style = boardText(16.sp, FontWeight.W600),
                color = LocalGebitesColors.current.inkSecondary,
            )
        }
    }
    if (open) section("vote", R.string.landmarks_open)
    items(needsVote, key = { "vote:${it.id}" }) {
        ProposalCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
    }
    items(state.voted, key = { "voted:${it.id}" }) {
        ProposalCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
    }
    items(state.mine, key = { "mine:${it.id}" }) {
        ProposalCard(it, state.nowMs, onVote, onOpen = { onOpenProposal(it.id) })
    }
    if (state.approved.isNotEmpty()) {
        section("approved", R.string.landmarks_approved)
        item(key = "approved list") {
            ListCard(state.approved) { l -> ApprovedRow(l, onOpen = { onOpenLandmark(l.id) }) }
        }
    }
    if (state.ended.isNotEmpty()) {
        section("ended", R.string.landmarks_mine)
        item(key = "ended list") { ListCard(state.ended) { EndedRow(it) } }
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
                .padding(top = 8.dp)
                .semantics { heading() },
            style = boardText(15.sp, FontWeight.W800),
            color = LocalGebitesColors.current.inkSecondary,
        )
    }
}

/** "Propose a landmark" over the end of the list, which fades out behind it. */
@Composable
private fun ProposeFoot(
    onPropose: () -> Unit,
    padding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val ground = LocalGebitesColors.current.ground
    val fade = with(LocalDensity.current) { FootFade.toPx() }
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), endY = fade))
            .padding(padding),
    ) {
        BigButton(stringResource(R.string.landmark_propose), onPropose, Modifier.fillMaxWidth())
    }
}

/** One white card with a row per item of [rows], a thin line between each two. */
@Composable
private fun <T> ListCard(
    rows: List<T>,
    row: @Composable (T) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .boardCard(LocalGebitesColors.current, CardShape)
            .clip(CardShape)
            .padding(vertical = 4.dp),
    ) {
        rows.forEachIndexed { i, item ->
            if (i > 0) BlockDivider()
            row(item)
        }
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

/** The dots of a vote: [filled] of [needed], round for approvals, square and red for [rejections]. */
@Composable
internal fun Pips(
    filled: Int,
    needed: Int,
    rejections: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val color = if (rejections) colors.danger else colors.inkSecondary
    val shape = if (rejections) RejectionPipShape else CircleShape
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(needed) { i ->
            Box(
                Modifier
                    .size(10.dp)
                    .background(if (i < filled) color else colors.surface, shape)
                    .border(2.dp, color, shape),
            )
        }
    }
}

/**
 * Where a pending proposal stands, in one row: my vote as a check or a cross (read out "You approved"), its approvals
 * as round pips (filled per approval, read out "1 of 2 approvals") and its rejections as square red pips (read out "1
 * of 2 rejections").
 */
@Composable
private fun ProposalStatus(
    p: ProposalUi,
    modifier: Modifier = Modifier,
) {
    val spokenApprovals = approvals(p)
    val spokenRejections = rejections(p)
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        p.myVote.takeUnless { p.mine }?.let { yes ->
            Icon(
                painterResource(if (yes) R.drawable.ic_check else R.drawable.ic_close),
                contentDescription =
                    stringResource(if (yes) R.string.landmark_voted_yes else R.string.landmark_voted_no),
                modifier = Modifier.size(16.dp),
                tint = LocalGebitesColors.current.ink,
            )
        }
        Pips(
            p.approvals,
            Landmarks.YES_VOTES,
            rejections = false,
            Modifier.clearAndSetSemantics { contentDescription = spokenApprovals },
        )
        Pips(
            p.rejections,
            Landmarks.NO_VOTES,
            rejections = true,
            Modifier.clearAndSetSemantics { contentDescription = spokenRejections },
        )
    }
}

/**
 * A pending proposal: who proposed it and the time left, how the votes stand, and the vote ([VoteActions]; none on my
 * own). One that needs my vote has a small map of the spot, the others their hollow marker. A tap above the buttons
 * shows it on the map ([onOpen]).
 */
@Composable
private fun ProposalCard(
    p: ProposalUi,
    nowMs: Long,
    onVote: (String, Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val needsVote = !p.mine && p.myVote == null
    Column(
        Modifier
            .fillMaxWidth()
            .boardCard(colors, CardShape)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(OpenShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.landmark_show), onClick = onOpen),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (needsVote) {
                LandmarkSnippet(p.id, p.lon, p.lat, p.icon, Modifier.size(104.dp), opens = true)
            } else {
                ProposalIcon(p.icon, size = 46.dp)
            }
            Column(
                Modifier.weight(1f).align(if (needsVote) Alignment.CenterVertically else Alignment.Top),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(p.name, style = boardText(18.sp, FontWeight.W900), color = colors.ink)
                val by = ownerName(p.proposer)
                val spoken = stringResource(R.string.landmark_by_left, by, timeLeft(p.expiresAtMs, nowMs))
                Text(
                    stringResource(R.string.landmark_by_left, by, timeLeft(p.expiresAtMs, nowMs, short = true)),
                    Modifier.clearAndSetSemantics { contentDescription = spoken },
                    style = boardText(16.sp, FontWeight.W600),
                    color = colors.inkSecondary,
                )
                ProposalStatus(p, Modifier.padding(top = 4.dp))
            }
            // The small map has its own mark that it opens
            if (!needsVote) {
                Icon(
                    painterResource(R.drawable.ic_chevron_end),
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.CenterVertically).size(20.dp),
                    tint = colors.inkSecondary,
                )
            }
        }
        VoteActions(p, onVote)
    }
}

/**
 * The vote on a proposal of somebody else, nothing for my own: Reject and Approve, or the other vote for one I voted
 * on ("Reject instead", "Approve instead"). While a vote is on its way the buttons wait under "Sending your vote…".
 * [large] on the map's card, with Approve as the main button there.
 */
@Composable
internal fun VoteActions(
    p: ProposalUi,
    onVote: (String, Boolean) -> Unit,
    large: Boolean = false,
) {
    if (p.mine) return
    if (p.sending) {
        Text(
            stringResource(R.string.landmark_sending_vote),
            style = boardText(14.sp, FontWeight.W600),
            color = LocalGebitesColors.current.inkSecondary,
        )
    }

    @Composable
    fun Vote(
        yes: Boolean,
        label: Int,
    ) {
        val text = stringResource(label)
        val send = { onVote(p.id, yes) }
        if (large) {
            val look = if (yes && p.myVote == null) ButtonLook.MAIN else ButtonLook.TINT
            BigButton(text, send, look = look, enabled = !p.sending)
        } else {
            SmallButton(text, send, enabled = !p.sending)
        }
    }
    ButtonRow {
        when (p.myVote) {
            null -> {
                Vote(false, R.string.landmark_reject)
                Vote(true, R.string.landmark_approve)
            }

            true -> {
                Vote(false, R.string.landmark_change_to_reject)
            }

            false -> {
                Vote(true, R.string.landmark_change_to_approve)
            }
        }
    }
}

/** Buttons side by side, equally wide and high; one under the other where large fonts leave a word no room. */
@Composable
internal fun ButtonRow(
    modifier: Modifier = Modifier,
    buttons: @Composable () -> Unit,
) {
    Layout(buttons, modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 10.dp.roundToPx()
        val count = measurables.size.coerceAtLeast(1)
        val column = (constraints.maxWidth - gap * (count - 1)) / count
        // The least width of a button is its longest word's
        val stacked = measurables.any { it.minIntrinsicWidth(Constraints.Infinity) > column }
        val width = if (stacked) constraints.maxWidth else column
        val height = measurables.maxOfOrNull { it.minIntrinsicHeight(width) } ?: 0
        val placed = measurables.map { it.measure(Constraints(width, width, minHeight = height)) }
        val step = placed.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, if (stacked) step * count + gap * (count - 1) else step) {
            placed.forEachIndexed { i, button ->
                if (stacked) button.placeRelative(0, i * (step + gap)) else button.placeRelative(i * (width + gap), 0)
            }
        }
    }
}

/** Whether [color] reads as text on white; the light player colours (amber, lime, cyan) do not. */
internal fun readsOnWhite(color: Color): Boolean = 1.05f / (color.luminance() + 0.05f) >= TEXT_CONTRAST

/** The colour of a holder's name on white: theirs (the first one's on shared land) where it reads, else ink. */
private fun GebitesColors.holderText(holder: OwnerGroupUi?): Color =
    holder
        ?.members
        ?.firstOrNull()
        ?.let { Color(it.color.base) }
        ?.takeIf(::readsOnWhite) ?: ink

/**
 * An approved landmark: its marker, its name, and who holds it since when in their colour ("Nobody yet"); its
 * holding's photo as a thumbnail at the end, when it has one (read out "With a photo").
 */
@Composable
private fun ApprovedRow(
    l: LandmarkUi,
    onOpen: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val holder = l.holder
    val since = l.sinceMs
    ListRow(
        l.name,
        if (holder != null && since != null) {
            stringResource(R.string.landmark_held_line, ownerNames(holder.members), formatShortDay(since))
        } else {
            stringResource(R.string.landmark_nobody_yet)
        },
        FontWeight.W800,
        colors.holderText(holder),
        { LandmarkMarkerView(l, size = 44.dp) },
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = stringResource(R.string.landmark_show),
            onClick = onOpen,
        ),
    ) {
        LandmarkPhotoThumb(l)
    }
}

/**
 * One of my proposals that expired or was rejected lately, greyed out; it is on no map any more, so it does not open.
 */
@Composable
private fun EndedRow(p: ProposalUi) {
    ListRow(
        p.name,
        stringResource(if (p.rejected) R.string.landmark_rejected else R.string.landmark_expired),
        FontWeight.W600,
        LocalGebitesColors.current.inkSecondary,
        { ProposalIcon(p.icon, size = 44.dp) },
        Modifier.alpha(ENDED_ALPHA),
    )
}

/** A row of a [ListCard]: a landmark's [marker], its [name] over a [line], and what stands at its [end]. */
@Composable
private fun ListRow(
    name: String,
    line: String,
    lineWeight: FontWeight,
    lineColor: Color,
    marker: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        marker()
        Column(Modifier.weight(1f)) {
            Text(name, style = boardText(16.sp, FontWeight.W800), color = LocalGebitesColors.current.ink)
            Text(line, style = boardText(13.sp, lineWeight), color = lineColor)
        }
        end()
    }
}

/** A proposal's icon in a hollow ring of [size], as the map draws pending proposals. */
@Composable
internal fun ProposalIcon(
    icon: String,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    Box(
        modifier
            .size(size)
            .background(LocalGebitesColors.current.surface, CircleShape)
            .border(size * RING_SHARE, Color(UNHELD_LANDMARK_FILL), CircleShape),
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

/** How much of a hollow marker its ring takes. */
private const val RING_SHARE = 0.066f
