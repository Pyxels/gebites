package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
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
            .padding(start = 18.dp, end = 10.dp, top = 16.dp, bottom = 4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OwnerBadge(request.from)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.join_request_title, name),
                    style = boardText(16.sp, FontWeight.W900),
                    color = colors.ink,
                )
                Text(
                    stringResource(
                        R.string.join_card_meta,
                        formatRunTime(request.myRunAtMs),
                        formatHa(request.overlapM2),
                    ),
                    style = boardText(14.sp, FontWeight.W600),
                    color = colors.inkSecondary,
                )
            }
        }
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextAction(stringResource(R.string.join_decline), onDecline)
            TextAction(stringResource(R.string.join_accept), onAccept)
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
            CardButtons {
                TextAction(stringResource(R.string.join_later), onDismiss)
                SmallButton(stringResource(R.string.join_decline), onDecline)
                SmallButton(stringResource(R.string.join_accept), onAccept, look = ButtonLook.MAIN)
            }
        },
    ) {
        InfoChip(stringResource(R.string.join_request_text, formatHa(request.overlapM2)))
        Text(
            stringResource(R.string.join_prompt_text),
            style = boardText(16.sp, FontWeight.W600),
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
        buttons = { SmallButton(stringResource(R.string.cancel), onDismiss) },
    ) {
        val candidates = sheet.candidates
        // The rule only with someone to ask; else the empty line alone
        if (!candidates.isNullOrEmpty()) {
            Text(
                stringResource(R.string.join_sheet_text),
                style = boardText(16.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
        when {
            candidates == null -> {
                Text(
                    stringResource(R.string.join_sheet_looking),
                    style = boardText(16.sp, FontWeight.W600),
                    color = colors.ink,
                )
            }

            candidates.isEmpty() -> {
                Text(
                    stringResource(R.string.join_sheet_empty),
                    style = boardText(16.sp, FontWeight.W600),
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
                style = boardText(16.sp, FontWeight.W600),
                color = colors.ink,
            )
            Text(
                stringResource(
                    R.string.join_candidate_meta,
                    formatRunTime(candidate.atMs),
                    formatHa(candidate.overlapM2),
                ),
                style = boardText(14.sp, FontWeight.W600),
                color = colors.inkSecondary,
            )
        }
        TextAction(stringResource(R.string.join_ask_send), onAsk)
    }
}

/** What came of a request I sent: sent, declined or expired. */
@Composable
fun OutgoingJoinRow(
    outgoing: OutgoingJoinUi,
    modifier: Modifier = Modifier,
) {
    val name = outgoing.to.name ?: stringResource(R.string.you)
    val text =
        when (outgoing.status) {
            JoinStatus.DECLINED -> stringResource(R.string.join_status_declined, name)
            JoinStatus.EXPIRED -> stringResource(R.string.join_status_expired, name)
            else -> stringResource(R.string.join_status_open, name)
        }
    RunLine(text, modifier)
}

/** The buttons of a question at its end, side by side; they wrap when they do not fit on one line. */
@Composable
internal fun CardButtons(buttons: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { buttons() }
}
