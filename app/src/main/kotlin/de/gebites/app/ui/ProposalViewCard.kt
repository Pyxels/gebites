package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.Landmarks

/**
 * A pending proposal over the map, which shows its spot framed under its hollow marker: the proposal's card at the
 * bottom, where the landmark card is on the Map screen, and above it the message of the moment (what became of a
 * vote), clear of the card's buttons. The rest of the screen is the map's, to pan and zoom. [onCardSpace] gets the room
 * the card takes at the bottom.
 */
@Composable
fun ProposalViewScreen(
    view: ProposalViewUi,
    onVote: (id: String, yes: Boolean) -> Unit,
    onClose: () -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        // Below the Feedback button of feedback mode, which sits in the top corner
        ScreenMessage(Modifier.align(Alignment.TopCenter).padding(start = CARD_SIDES, end = CARD_SIDES, top = 72.dp))
        ProposalViewCard(
            view,
            onVote = onVote,
            onClose = onClose,
            onCardSpace = onCardSpace,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    // As the landmark card: over the gutter with the map's attribution
                    .padding(start = CARD_SIDES, end = CARD_SIDES, bottom = DOCK_GUTTER),
        )
    }
}

/**
 * The card of a pending proposal shown on the map, as a landmark's with a hollow marker: who proposed it and the time
 * left, its approvals and rejections as rows, and Close (back to the list). A proposal of somebody else carries the
 * vote ([VoteActions]). [onCardSpace] gets the room the card takes at the bottom of the screen.
 */
@Composable
fun ProposalViewCard(
    view: ProposalViewUi,
    onVote: (id: String, yes: Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onCardSpace: (Dp) -> Unit = {},
) {
    val p = view.proposal
    val by = if (p.mine) stringResource(R.string.player_you) else ownerName(p.proposer)
    LandmarkCard(
        marker = { ProposalIcon(p.icon, size = 44.dp) },
        name = p.name,
        line =
            stringResource(R.string.landmark_proposed_by_left, by, timeLeft(p.expiresAtMs, view.nowMs, short = true)),
        spokenLine = stringResource(R.string.landmark_proposed_by_left, by, timeLeft(p.expiresAtMs, view.nowMs)),
        onClose = onClose,
        onCardSpace = onCardSpace,
        modifier = modifier,
    ) {
        val vote = p.myVote.takeUnless { p.mine }
        Block {
            item {
                VoteRow(
                    R.drawable.ic_check,
                    R.string.landmark_votes_yes,
                    p.approvals,
                    Landmarks.YES_VOTES,
                    withMine = vote == true,
                    rejections = false,
                    spoken =
                        listOfNotNull(
                            approvals(p),
                            stringResource(R.string.landmark_voted_yes).takeIf {
                                vote ==
                                    true
                            },
                        ),
                )
            }
            item {
                VoteRow(
                    R.drawable.ic_close,
                    R.string.landmark_votes_no,
                    p.rejections,
                    Landmarks.NO_VOTES,
                    withMine = vote == false,
                    rejections = true,
                    spoken =
                        listOfNotNull(
                            rejections(p),
                            stringResource(R.string.landmark_voted_no).takeIf {
                                vote ==
                                    false
                            },
                        ),
                )
            }
        }
        VoteActions(p, onVote, large = true)
    }
}

/** "Approvals", "with yours" when my vote is among them, its pips and "1 of 2"; read out as [spoken]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoteRow(
    @DrawableRes icon: Int,
    @StringRes title: Int,
    votes: Int,
    needed: Int,
    withMine: Boolean,
    rejections: Boolean,
    spoken: List<String>,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = spoken.joinToString(". ") }
            .heightIn(min = 52.dp)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = colors.inkSecondary)
        // The count goes below the word where large fonts leave them no room beside each other
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.padding(end = 12.dp)) {
                Text(stringResource(title), style = boardText(16.sp, FontWeight.W800), color = colors.ink)
                if (withMine) {
                    Text(
                        stringResource(R.string.landmark_votes_mine),
                        style = boardText(13.sp, FontWeight.W600),
                        color = colors.inkSecondary,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Pips(votes, needed, rejections)
                Text(
                    stringResource(R.string.landmark_votes_count, votes, needed),
                    style = boardText(16.sp, FontWeight.W600),
                    color = colors.ink,
                )
            }
        }
    }
}
