package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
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
import androidx.compose.ui.draw.clip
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
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Above the card, never over Done; not what the run's facts below say already
            ScreenMessage(runFacts = true)
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = this@BoxWithConstraints.maxHeight * CARD_MAX_SHARE)
                    .boardCard(colors, SummaryCardShape)
                    .padding(vertical = 20.dp),
            ) {
                // The facts scroll (large fonts, many partners); Done stays in reach below them
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SummaryBody(summary, onDispute, onAskJoin)
                }
                DoneButton(onDone, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp))
            }
        }
    }
}

/** The summary card takes at most this share of the screen's height; the map above shows the run. */
private const val CARD_MAX_SHARE = 0.75f

@Composable
private fun ColumnScope.SummaryBody(
    summary: RunSummary,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(
            when (summary.kind) {
                SummaryKind.Recorded -> R.string.summary_title
                SummaryKind.Imported -> R.string.summary_title_imported
            },
        ),
        style = MaterialTheme.typography.titleMedium,
        color = colors.inkSecondary,
    )
    val status = summary.status
    val facts = summary.facts
    if (status is SummaryStatus.Rejected) {
        Text(
            stringResource(rejectedReason(status.code)),
            style = MaterialTheme.typography.titleLarge,
            color = colors.ink,
        )
    } else if (summary.loopsUnknown) {
        // The phone could not count them: not "No loop closed", the upload tells
        Text(
            stringResource(R.string.loops_on_upload),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink,
        )
        if (status == SummaryStatus.Pending) WaitingPill()
    } else if (summary.loops > 0 && allYours(facts)) {
        // A loop inside your own land: nothing new, nobody notified
        Text(
            stringResource(R.string.summary_all_yours),
            style = ButtonTextStyle.copy(fontSize = 32.sp),
            color = colors.ink,
        )
        if (status == SummaryStatus.Pending) WaitingPill()
    } else if (summary.loops > 0) {
        val pending = status == SummaryStatus.Pending
        Text(
            stringResource(
                if (pending) R.string.summary_preview else R.string.ha_gained,
                formatHa(facts.gainedM2),
            ),
            style = ButtonTextStyle.copy(fontSize = if (pending) 32.sp else 44.sp),
            color = colors.ink,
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
        if (summary.loopsUnknown) {
            stringResource(
                R.string.summary_stats_plain,
                formatKm(summary.distanceM),
                formatDuration(summary.durationMs),
            )
        } else {
            pluralStringResource(
                R.plurals.summary_stats,
                summary.loops,
                formatKm(summary.distanceM),
                formatDuration(summary.durationMs),
                summary.loops,
            )
        },
        style = MaterialTheme.typography.bodyLarge,
        color = colors.ink,
    )
    if (summary.loops == 0 && !summary.loopsUnknown && status !is SummaryStatus.Rejected) {
        Text(
            stringResource(R.string.no_loop_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    if (facts.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2) {
        Text(
            stringResource(R.string.already_yours, formatHa(facts.alreadyOwnedM2)),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    ClaimFactsBlock(facts, onDispute, onAskJoin)
}

/** Below this the "already yours" line would read 0.00 ha. */
private const val ALREADY_OWNED_MIN_M2 = 50.0

/** The claim lay within your own land: below 0.01 ha new, the rest yours already. */
private fun allYours(facts: RunClaimFacts) =
    facts.gainedM2 < ALREADY_OWNED_MIN_M2 && facts.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2

/** Confirms "we didn't run together" before the link is voided, saying who keeps the land in common then. */
@Composable
fun DisputeDialog(
    confirm: DisputeConfirmUi,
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
            val keeper = confirm.keeper
            Text(
                when {
                    keeper == null -> stringResource(R.string.dispute_confirm_text)
                    keeper.isMe -> stringResource(R.string.dispute_confirm_text_you)
                    else -> stringResource(R.string.dispute_confirm_text_other, keeper.name.orEmpty())
                },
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
