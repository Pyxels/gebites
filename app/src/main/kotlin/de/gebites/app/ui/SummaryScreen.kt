package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.Effect
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard

private val SummaryCardShape = RoundedCornerShape(20.dp)

/**
 * After a saved run: the land it gained, from whom, with whom it is shared, and Done. The map behind frames the run.
 * [onDispute] is "we didn't run together" for the shared run's link, [onAskJoin] "ran with someone?" for a solo one,
 * [onClose] "Close the loop" (rule 21) once the server took a run that does not end at its start. [onCardSpace] gets
 * the room the card takes at the bottom of the screen.
 */
@Composable
fun SummaryScreen(
    summary: RunSummary,
    onDone: () -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    onClose: (RunCloseUi) -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val density = LocalDensity.current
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
                    .onGloballyPositioned { card ->
                        // From the card's top to the bottom of the screen: the map frames the run above it
                        val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                        onCardSpace(with(density) { below.toDp() })
                    }.boardCard(colors, SummaryCardShape)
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
                    SummaryBody(summary, onDispute, onAskJoin, onClose)
                }
                PrimaryPillButton(
                    stringResource(R.string.done),
                    onDone,
                    Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp),
                )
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
    onClose: (RunCloseUi) -> Unit,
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
    } else if (claimed(summary) && allYours(facts)) {
        // A loop inside your own land: nothing new, nobody notified
        Text(
            stringResource(R.string.summary_all_yours),
            style = ButtonTextStyle.copy(fontSize = 32.sp),
            color = colors.ink,
        )
        if (status == SummaryStatus.Pending) WaitingPill()
    } else if (claimed(summary)) {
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
    if (!claimed(summary) && !summary.loopsUnknown && status !is SummaryStatus.Rejected) {
        Text(
            stringResource(R.string.no_loop_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    summary.closed?.let { ClosedByHandLine(it) }
    if (facts.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2) {
        Text(
            stringResource(R.string.already_yours, formatHa(facts.alreadyOwnedM2)),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    val actions: (@Composable RowScope.() -> Unit)? =
        if (summary.close != null || summary.closing) {
            { CloseLoopAction(summary.close, summary.closing, onClose) }
        } else {
            null
        }
    ClaimFactsBlock(facts, onDispute, onAskJoin, actions)
}

/** The run closed a loop, or its loop was closed by hand. */
private fun claimed(summary: RunSummary) = summary.loops > 0 || summary.closed != null

/** Below this the "already yours" line would read 0.00 ha. */
private const val ALREADY_OWNED_MIN_M2 = 50.0

/** The claim lay within your own land: below 0.01 ha new, the rest yours already. */
private fun allYours(facts: RunClaimFacts) =
    facts.gainedM2 < ALREADY_OWNED_MIN_M2 && facts.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2

/**
 * "Close the loop?": the length of the line back and the land it adds (as this phone works it out) as chips, then what
 * closing a run by hand does (rule 21); Cancel or Close.
 */
@Composable
fun CloseLoopDialog(
    offer: RunCloseUi,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        stringResource(R.string.close_loop_title),
        onDismiss,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onDismiss)
            DialogButton(stringResource(R.string.close_loop_confirm), onConfirm)
        },
    ) {
        // The numbers as chips: the line back, the land it adds
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InfoChip(stringResource(R.string.close_loop_back, formatDistance(offer.lineM)))
            EffectChip(stringResource(R.string.ha_gained, formatHa(offer.addedM2)), Effect.BONUS)
        }
        Text(
            stringResource(if (offer.toRunStart) R.string.close_loop_text else R.string.close_loop_text_part),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalGebitesColors.current.ink,
        )
    }
}

/** Confirms "we didn't run together" before the link is voided, saying who keeps the land in common then. */
@Composable
fun DisputeDialog(
    confirm: DisputeConfirmUi,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    AppDialog(
        stringResource(R.string.dispute_confirm_title),
        onDismiss,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onDismiss)
            DialogButton(stringResource(R.string.dispute_confirm), onConfirm)
        },
    ) {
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
    }
}
