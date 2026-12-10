package de.gebites.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val ProposalCardShape = RoundedCornerShape(20.dp)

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
        ScreenMessage(Modifier.align(Alignment.TopCenter).padding(start = 14.dp, end = 14.dp, top = 64.dp))
        ProposalViewCard(
            view,
            onVote = onVote,
            onClose = onClose,
            onCardSpace = onCardSpace,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    // As the landmark card: as high as the bottom bar, clear of the map's attribution
                    .padding(start = 14.dp, end = 14.dp, bottom = 26.dp),
        )
    }
}

/**
 * The card of a pending proposal shown on the map: its hollow marker and name, who proposed it and the time left, the
 * approvals so far, and Close (back to the list). A proposal of somebody else carries the vote: Approve and Reject, or
 * my vote with the other one to change to; "Sending your vote…" while one is on its way. My own has none. [onCardSpace]
 * gets the room the card takes at the bottom of the screen.
 */
@Composable
fun ProposalViewCard(
    view: ProposalViewUi,
    onVote: (id: String, yes: Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onCardSpace: (Dp) -> Unit = {},
) {
    val colors = LocalGebitesColors.current
    val density = LocalDensity.current
    val p = view.proposal
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { card ->
                // From the card's top to the bottom of the screen: the map frames the spot above it
                val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                onCardSpace(with(density) { below.toDp() })
            }.boardCard(colors, ProposalCardShape)
            .padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProposalIcon(p.icon, Modifier.padding(top = 14.dp), size = 40.dp)
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f).padding(top = 14.dp)) {
                Text(
                    p.name,
                    style = boardText(18.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.landmark_proposed_line,
                        ownerName(p.proposer),
                        timeLeft(p.expiresAtMs, view.nowMs),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                modifier =
                    Modifier
                        .align(Alignment.Top)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose)
                        // 48 dp to tap
                        .padding(14.dp)
                        .size(20.dp),
                tint = colors.inkSecondary,
            )
        }
        Text(
            approvals(p),
            Modifier.padding(top = 6.dp, end = 14.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        val myVote = p.myVote
        when {
            // My own proposal: no vote, the card ends here
            p.mine -> {
                Spacer(Modifier.size(10.dp))
            }

            myVote == null -> {
                Box(Modifier.padding(top = 8.dp, end = 14.dp, bottom = 12.dp)) { VoteButtons(p, onVote) }
            }

            else -> {
                Text(
                    stringResource(if (myVote) R.string.landmark_voted_yes else R.string.landmark_voted_no),
                    Modifier.padding(end = 14.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
                ChangeVote(p, onVote)
            }
        }
    }
}
