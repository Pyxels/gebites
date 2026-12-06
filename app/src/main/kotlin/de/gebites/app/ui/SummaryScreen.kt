package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.gebites.app.R
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val SummaryCardShape = RoundedCornerShape(20.dp)

/**
 * After a saved run: the land it gained, from whom, with whom it is shared, and Done. The map behind frames the run.
 * [onDispute] is "we didn't run together" for the shared run's link, [onAskJoin] "ran with someone?" for a solo one.
 */
@Composable
fun SummaryScreen(
    summary: RunSummary,
    onDone: () -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .boardCard(colors, SummaryCardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(
                    when (summary.kind) {
                        SummaryKind.Recorded -> R.string.summary_title
                        SummaryKind.Imported -> R.string.summary_title_imported
                        SummaryKind.AlreadyImported -> R.string.summary_title_already_imported
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkSecondary,
            )
            val status = summary.status
            if (status is SummaryStatus.Rejected) {
                Text(
                    stringResource(
                        if (status.code == STALE_IMPORT) R.string.stale_import else R.string.summary_rejected,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.ink,
                )
            } else if (summary.loops > 0 && allYours(summary)) {
                // A loop inside your own land: nothing new, nobody notified
                Text(
                    stringResource(R.string.summary_all_yours),
                    style = ButtonTextStyle.copy(fontSize = 32.sp),
                    color = colors.primary,
                )
                if (status == SummaryStatus.Pending) WaitingPill()
            } else if (summary.loops > 0) {
                val pending = status == SummaryStatus.Pending
                Text(
                    stringResource(
                        if (pending) R.string.summary_preview else R.string.ha_gained,
                        formatHa(summary.gainedM2),
                    ),
                    style = ButtonTextStyle.copy(fontSize = if (pending) 32.sp else 44.sp),
                    color = colors.primary,
                )
                if (pending) WaitingPill()
            } else {
                Text(
                    stringResource(R.string.no_loop),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.ink,
                )
            }
            Text(
                pluralStringResource(
                    R.plurals.summary_stats,
                    summary.loops,
                    formatKm(summary.distanceM),
                    formatDuration(summary.durationMs),
                    summary.loops,
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
            )
            if (summary.loops == 0 && status !is SummaryStatus.Rejected) {
                Text(
                    stringResource(R.string.no_loop_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            if (summary.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2) {
                Text(
                    stringResource(R.string.already_yours, formatHa(summary.alreadyOwnedM2)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            if (summary.takenFrom.isNotEmpty()) {
                Text(
                    stringResource(R.string.taken_from),
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkSecondary,
                )
                summary.takenFrom.forEach { (owner, m2) -> TakenRow(owner, m2) }
            }
            if (summary.sharedWith.isNotEmpty()) {
                SharedRow(summary.sharedWith, summary.sharedM2, Modifier.padding(top = 6.dp))
                val seq = summary.disputeSeq
                if (seq != null && summary.disputable) {
                    TextButton(onClick = { onDispute(seq) }, Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.dispute_action), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (summary.disputed) {
                Text(
                    stringResource(R.string.summary_disputed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            summary.outgoingJoins.forEach { OutgoingJoinRow(it) }
            val askSeq = summary.askJoinSeq
            if (askSeq != null) {
                TextButton(onClick = { onAskJoin(askSeq) }, Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.join_ask), style = MaterialTheme.typography.labelLarge)
                }
            }
            DoneButton(onDone, Modifier.padding(top = 10.dp))
        }
    }
}

/** "Waiting for sync": the numbers above are a preview until the server took the run. */
@Composable
private fun WaitingPill(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.waiting_for_sync),
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/** The server's code for an import that ended 24 hours ago or earlier. */
private const val STALE_IMPORT = "stale_import"

/** Below this the "already yours" line would read 0.00 ha. */
private const val ALREADY_OWNED_MIN_M2 = 50.0

/** The claim lay within your own land: below 0.01 ha new, the rest yours already. */
private fun allYours(summary: RunSummary) =
    summary.gainedM2 < ALREADY_OWNED_MIN_M2 && summary.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2

@Composable
private fun TakenRow(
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
        Box(
            Modifier
                .size(30.dp)
                .background(Color(owner.color.base), CircleShape)
                .border(2.dp, colors.surface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.take(1).uppercase(),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
                color = Color(owner.color.badgeText),
            )
        }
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
private fun SharedRow(
    partners: List<OwnerUi>,
    m2: Double,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val you = stringResource(R.string.you)
    val pairFormat = stringResource(R.string.names_pair)
    val names =
        joinNames(partners.map { it.name ?: you }) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            partners.forEach { owner ->
                Box(
                    Modifier
                        .size(30.dp)
                        .background(Color(owner.color.base), CircleShape)
                        .border(2.dp, colors.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (owner.name ?: you).take(1).uppercase(),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
                        color = Color(owner.color.badgeText),
                    )
                }
            }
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

/** Confirms "we didn't run together" before the link is voided. */
@Composable
fun DisputeDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, SummaryCardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.dispute_confirm_title),
                style = boardText(22.sp, FontWeight.W900),
                color = colors.ink,
            )
            Text(
                stringResource(R.string.dispute_confirm_text),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink,
            )
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = onConfirm) {
                    Text(stringResource(R.string.dispute_confirm), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun DoneButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(CircleShape)
            .background(colors.primary)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.done), style = MaterialTheme.typography.titleMedium, color = colors.surface)
    }
}
