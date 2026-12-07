package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import de.gebites.app.R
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

/** A player's round badge with their initial. */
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
        Text(
            (owner.name ?: stringResource(R.string.you)).take(1).uppercase(),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
            color = Color(owner.color.badgeText),
        )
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
        },
    )

/** Where a run stands with the server, in words. */
@Composable
internal fun statusLabel(status: RunStatus): String =
    stringResource(
        when (status) {
            RunStatus.Pending -> R.string.run_status_pending
            RunStatus.Uploaded -> R.string.run_status_uploaded
            RunStatus.Rejected -> R.string.run_status_rejected
            RunStatus.Deleted -> R.string.run_status_deleted
        },
    )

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

/** "Shared with Bob": the partners' badges side by side, their names, and the shared hectares. */
@Composable
internal fun SharedRow(
    partners: List<OwnerUi>,
    m2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val names = ownerNames(partners)
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            partners.forEach { OwnerBadge(it) }
        }
        Text(
            stringResource(R.string.shared_with, names),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
        )
        Text(
            stringResource(R.string.ha_value, formatHa(m2)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
}

/**
 * A run's claim facts, the same on its summary and its detail: from whom it took land, with whom it is shared (with
 * "We didn't run together" while possible), who keeps the land in common after a dispute, the requests sent, and a
 * last row with "Ran with someone?" when offered, followed by the screen's own [actions].
 */
@Composable
internal fun ColumnScope.ClaimFactsBlock(
    facts: RunClaimFacts,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    if (facts.takenFrom.isNotEmpty()) {
        Text(
            stringResource(R.string.taken_from),
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkSecondary,
        )
        facts.takenFrom.forEach { (owner, m2) -> TakenRow(owner, m2) }
    }
    if (facts.sharedWith.isNotEmpty()) {
        SharedRow(facts.sharedWith, facts.sharedM2, Modifier.padding(top = 6.dp))
        val open = facts.disputes.filter { it.disputable }
        open.forEach { dispute ->
            val label =
                if (facts.disputes.size == 1) {
                    stringResource(R.string.dispute_action)
                } else {
                    stringResource(R.string.dispute_action_with, ownerNames(dispute.partners))
                }
            TextButton(onClick = { onDispute(dispute.seq) }, Modifier.align(Alignment.End)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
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
    val askSeq = facts.askJoinSeq
    if (askSeq != null || actions != null) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
