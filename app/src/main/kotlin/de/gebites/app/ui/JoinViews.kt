package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.JoinStatus

private val JoinDialogShape = RoundedCornerShape(20.dp)

/** An incoming "we ran together" request on the map: who, which run of mine, the overlap, Accept and Decline. */
@Composable
fun JoinRequestCard(
    request: JoinRequestUi,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val name = request.from.name ?: stringResource(R.string.you)
    Column(
        modifier
            .fillMaxWidth()
            .boardCard(colors)
            .padding(start = 20.dp, end = 20.dp, top = 14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OwnerBadge(request.from)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.join_request_title, name),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.ink,
                )
                Text(
                    stringResource(
                        R.string.join_card_meta,
                        formatRunTime(request.myRunAtMs),
                        formatHa(request.overlapM2),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }
        Row(Modifier.align(Alignment.End)) {
            TextButton(onClick = onDecline) {
                Text(stringResource(R.string.join_decline), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = onAccept) {
                Text(stringResource(R.string.join_accept), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** A join request opened from its notification: accept, decline, or later. */
@Composable
fun JoinPromptDialog(
    request: JoinRequestUi,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val name = request.from.name ?: stringResource(R.string.you)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, JoinDialogShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.join_prompt_title),
                style = boardText(22.sp, FontWeight.W900),
                color = colors.ink,
            )
            Text(
                stringResource(R.string.join_prompt_text, name, formatHa(request.overlapM2)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink,
            )
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.join_later), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = onDecline) {
                    Text(stringResource(R.string.join_decline), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = onAccept) {
                    Text(stringResource(R.string.join_accept), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** "Ran with someone?": the runs of others that may have been run with mine; Ask sends the request. */
@Composable
fun JoinCandidatesDialog(
    sheet: JoinSheet,
    onAsk: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, JoinDialogShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.join_ask),
                style = boardText(22.sp, FontWeight.W900),
                color = colors.ink,
            )
            Text(
                stringResource(R.string.join_sheet_text),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            val candidates = sheet.candidates
            when {
                candidates == null -> {
                    Text(
                        stringResource(R.string.join_sheet_looking),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.ink,
                    )
                }

                candidates.isEmpty() -> {
                    Text(
                        stringResource(R.string.join_sheet_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.ink,
                    )
                }

                else -> {
                    Column(
                        Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        candidates.forEach { CandidateRow(it, onAsk = { onAsk(it.seq) }) }
                    }
                }
            }
            TextButton(onClick = onDismiss, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.cancel), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun CandidateRow(
    candidate: JoinCandidateUi,
    onAsk: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OwnerBadge(candidate.owner)
        Column(Modifier.weight(1f)) {
            Text(
                candidate.owner.name ?: stringResource(R.string.you),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            Text(
                stringResource(
                    R.string.join_candidate_meta,
                    formatRunTime(candidate.atMs),
                    formatHa(candidate.overlapM2),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
        TextButton(onClick = onAsk) {
            Text(stringResource(R.string.join_ask_send), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** What came of a request I sent: sent, declined or expired. */
@Composable
fun OutgoingJoinRow(
    outgoing: OutgoingJoinUi,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val name = outgoing.to.name ?: stringResource(R.string.you)
    val text =
        when (outgoing.status) {
            JoinStatus.DECLINED -> stringResource(R.string.join_status_declined, name)
            JoinStatus.EXPIRED -> stringResource(R.string.join_status_expired, name)
            else -> stringResource(R.string.join_status_open, name)
        }
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
}

/** A player's round badge with their initial. */
@Composable
private fun OwnerBadge(owner: OwnerUi) {
    val colors = LocalGebitesColors.current
    Box(
        Modifier
            .size(30.dp)
            .background(Color(owner.color.base), CircleShape)
            .border(2.dp, colors.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (owner.name ?: stringResource(R.string.you)).take(1).uppercase(),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
            color = Color(owner.color.badgeText),
        )
    }
}
