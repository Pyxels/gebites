package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.zIndex
import de.gebites.app.R
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.RunRefusals

/** Why the server refused a run, from its refusal [code] (see [RunRefusals]); a general line for an unknown one. */
@StringRes
internal fun rejectedReason(code: String?): Int =
    when (code) {
        RunRefusals.STALE_IMPORT -> R.string.stale_import
        RunRefusals.BAD_RUN -> R.string.rejected_bad_run
        RunRefusals.TOO_LARGE -> R.string.rejected_too_large
        RunRefusals.RUN_CONFLICT -> R.string.rejected_run_conflict
        else -> R.string.summary_rejected
    }

/**
 * A player's round badge in their colour: their initial, or "You" for the own player, as on the map's badges (the one
 * way the app marks me).
 */
@Composable
internal fun OwnerBadge(
    owner: OwnerUi,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(30.dp)
            .background(Color(owner.color.base), CircleShape)
            .border(2.dp, colors.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (owner.isMe) {
            Text(
                stringResource(R.string.you),
                style = boardText(9.sp, FontWeight.W900),
                color = Color(owner.color.badgeText),
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Text(
                initialOf(owner.name.orEmpty()),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
                color = Color(owner.color.badgeText),
            )
        }
    }
}

/** [owners]' badges side by side, overlapping, each over the next, so the first ("You") reads whole. */
@Composable
internal fun OverlappingBadges(
    owners: List<OwnerUi>,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
        owners.forEachIndexed { i, owner -> OwnerBadge(owner, Modifier.zIndex((owners.size - i).toFloat())) }
    }
}

/** A small grey pill with [text], such as a run's status. */
@Composable
internal fun RunPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/** "Waiting for upload": the numbers above are a preview until the server took the run. */
@Composable
internal fun WaitingPill(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.waiting_for_upload),
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/** Where a run came from, in words. */
@Composable
internal fun sourceLabel(source: RunSource): String =
    stringResource(
        when (source) {
            RunSource.Recorded -> R.string.run_source_recorded
            RunSource.Gpx -> R.string.run_source_gpx
            RunSource.HealthConnect -> R.string.run_source_health
            RunSource.Garmin -> R.string.run_source_garmin
        },
    )

/**
 * Where a run stands with the server, in words; a pending run whose last upload the server answered with an error
 * ([uploadFailedStatus]) says so, with the HTTP status.
 */
@Composable
internal fun statusLabel(
    status: RunStatus,
    uploadFailedStatus: Int?,
): String =
    if (status == RunStatus.Pending && uploadFailedStatus != null) {
        stringResource(R.string.run_status_upload_failed, uploadFailedStatus)
    } else {
        stringResource(
            when (status) {
                RunStatus.Pending -> R.string.run_status_pending
                RunStatus.Uploaded -> R.string.run_status_uploaded
                RunStatus.Rejected -> R.string.run_status_rejected
                RunStatus.Deleted -> R.string.run_status_deleted
            },
        )
    }

/** One owner land was taken from: badge, name and hectares. */
@Composable
internal fun TakenRow(
    owner: OwnerUi,
    m2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val name = owner.name ?: stringResource(R.string.you)
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OwnerBadge(owner)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Text(
            stringResource(R.string.ha_value, formatHa(m2)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
}

/** One row under "Shared with": the partners' badges side by side, their names, and the shared hectares. */
@Composable
internal fun SharedRow(
    partners: List<OwnerUi>,
    m2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OverlappingBadges(partners)
        Text(ownerNames(partners), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
        Text(
            stringResource(R.string.ha_value, formatHa(m2)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
}

/** A small grey heading over a group of rows in [ClaimFactsBlock], with an [effect]'s chip after it when given. */
@Composable
private fun FactsHeading(
    text: String,
    effect: EffectUi? = null,
) {
    // The chip goes under the heading when both do not fit on one line (large fonts)
    FlowRow(
        Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = LocalGebitesColors.current.inkSecondary)
        effect?.label?.let { EffectChip(it, effect.effect) }
    }
}

/**
 * A run's claim facts, the same on its summary and its detail: from whom it took land (with the steal bonus it paid,
 * a "+12 steal" chip), with whom it is shared, who
 * keeps the land in common after a dispute, the requests sent, and a last row of buttons: "We didn't run together"
 * while possible, "Ran with someone?" when offered, then the screen's own [actions]. The buttons wrap when they do
 * not fit on one line.
 */
@Composable
internal fun ColumnScope.ClaimFactsBlock(
    facts: RunClaimFacts,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    val steal = facts.stealPoints?.let { stealEffect(scoreStrings(), it) }
    if (facts.takenFrom.isNotEmpty() || steal != null) {
        // With the steal bonus it paid for that land (rule 32) as a chip
        FactsHeading(stringResource(R.string.taken_from), steal)
        facts.takenFrom.forEach { (owner, m2) -> TakenRow(owner, m2) }
    }
    if (facts.sharedWith.isNotEmpty()) {
        FactsHeading(stringResource(R.string.shared_heading))
        SharedRow(facts.sharedWith, facts.sharedM2)
    }
    facts.disputedKeeper?.let { keeper ->
        Text(
            if (keeper.isMe) {
                stringResource(R.string.summary_disputed_you)
            } else {
                stringResource(R.string.summary_disputed_other, keeper.name.orEmpty())
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    facts.outgoingJoins.forEach { OutgoingJoinRow(it) }
    val disputes = if (facts.sharedWith.isNotEmpty()) facts.disputes.filter { it.disputable } else emptyList()
    val askSeq = facts.askJoinSeq
    if (disputes.isNotEmpty() || askSeq != null || actions != null) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            disputes.forEach { dispute ->
                val label =
                    if (facts.disputes.size == 1) {
                        stringResource(R.string.dispute_action)
                    } else {
                        stringResource(R.string.dispute_action_with, ownerNames(dispute.partners))
                    }
                TextButton(onClick = { onDispute(dispute.seq) }) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
            }
            if (askSeq != null) {
                TextButton(onClick = { onAskJoin(askSeq) }) {
                    Text(stringResource(R.string.join_ask), style = MaterialTheme.typography.labelLarge)
                }
            }
            actions?.invoke(this)
        }
    }
}

/** "Bob", "Bob and Cleo", "Bob, Cleo and Dan"; "You" for the own player. */
@Composable
internal fun ownerNames(owners: List<OwnerUi>): String {
    val you = stringResource(R.string.you)
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(owners.map { it.name ?: you }) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
}

/** "Loop closed by hand · 91 m back · +0.62 ha" under a closed run's numbers (rule 21). */
@Composable
internal fun ClosedByHandLine(closed: ClosedByHandUi) {
    val added = formatHa(closed.addedM2)
    Text(
        closed.lineM?.let { stringResource(R.string.closed_by_hand_line, formatDistance(it), added) }
            ?: stringResource(R.string.closed_by_hand_line_plain, added),
        style = MaterialTheme.typography.bodyMedium,
        color = LocalGebitesColors.current.inkSecondary,
    )
}

/** "Close the loop" while [offer]ed, a spinner while [closing]; nothing else. */
@Composable
internal fun CloseLoopAction(
    offer: RunCloseUi?,
    closing: Boolean,
    onClose: (RunCloseUi) -> Unit,
) {
    if (closing) {
        CircularProgressIndicator(
            Modifier
                .padding(12.dp)
                .size(22.dp),
            color = LocalGebitesColors.current.ink,
            strokeWidth = 3.dp,
        )
    } else if (offer != null) {
        TextButton(onClick = { onClose(offer) }) {
            Text(stringResource(R.string.close_loop), style = MaterialTheme.typography.labelLarge)
        }
    }
}
