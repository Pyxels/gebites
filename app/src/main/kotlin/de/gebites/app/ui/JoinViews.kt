package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.core.api.JoinStatus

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
    AppDialog(
        stringResource(R.string.join_prompt_title, name),
        onDismiss,
        buttons = {
            DialogButton(stringResource(R.string.join_later), onDismiss)
            DialogButton(stringResource(R.string.join_decline), onDecline)
            DialogButton(stringResource(R.string.join_accept), onAccept)
        },
    ) {
        InfoChip(stringResource(R.string.join_request_text, formatHa(request.overlapM2)))
        Text(
            stringResource(R.string.join_prompt_text),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink,
        )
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
    AppDialog(
        stringResource(R.string.join_ask),
        onDismiss,
        buttons = { DialogButton(stringResource(R.string.cancel), onDismiss) },
    ) {
        val candidates = sheet.candidates
        // The rule only with someone to ask; else the empty line alone
        if (!candidates.isNullOrEmpty()) {
            Text(
                stringResource(R.string.join_sheet_text),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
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
