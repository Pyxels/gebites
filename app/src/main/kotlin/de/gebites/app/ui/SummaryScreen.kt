package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.feedback.FeedbackIcon
import de.gebites.app.ui.theme.Effect
import de.gebites.app.ui.theme.EffectChip
import de.gebites.app.ui.theme.InfoChip
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

/** The sheet takes at most this share of the screen's height; the map above shows the run. */
private const val SHEET_MAX_SHARE = 0.75f

/**
 * After a saved run, a sheet over the map as a run's detail: the land it gained in large light numbers, its distance,
 * time and loops, from whom it took land, with whom it is shared, and Done. The map behind frames the run.
 * [onDispute] is "we didn't run together" for the shared run's link, [onAskJoin] "ran with someone?" for a solo one,
 * [onClose] "Close the loop" (rule 21) once the server took a run that does not end at its start. [onCardSpace] gets
 * the room the sheet takes at the bottom of the screen.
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
    RunSheet(
        onCardSpace,
        SHEET_MAX_SHARE,
        modifier = modifier,
        tools = {
            Spacer(Modifier.weight(1f))
            FeedbackIcon(floating = true)
        },
        // The facts scroll (large fonts, many partners); Done stays in reach below them
        footer = { BigButton(stringResource(R.string.done), onDone, Modifier.fillMaxWidth()) },
    ) {
        SummaryBody(summary, onDispute, onAskJoin, onClose)
    }
}

@Composable
private fun ColumnScope.SummaryBody(
    summary: RunSummary,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    onClose: (RunCloseUi) -> Unit,
) {
    val status = summary.status
    val facts = summary.facts
    val pending = status == SummaryStatus.Pending
    Text(
        stringResource(
            when (summary.kind) {
                SummaryKind.Recorded -> R.string.summary_title
                SummaryKind.Imported -> R.string.summary_title_imported
            },
        ),
        Modifier.semantics { heading() },
        style = boardText(16.sp, FontWeight.W900),
        color = LocalGebitesColors.current.ink,
    )
    if (status is SummaryStatus.Rejected) {
        RunHeadline(stringResource(rejectedReason(status.code)))
    } else if (summary.loopsUnknown) {
        // The phone could not count them: not "No loop closed", the upload tells
        RunHeadline(stringResource(R.string.loops_on_upload))
        if (pending) WaitingPill()
    } else if (claimed(summary) && allYours(facts)) {
        // A loop inside your own land: nothing new, nobody notified
        RunHeadline(stringResource(R.string.summary_all_yours))
        if (pending) WaitingPill()
    } else if (claimed(summary)) {
        RunHeadline(if (pending) R.string.summary_preview else R.string.ha_gained, formatHa(facts.gainedM2))
        if (pending) WaitingPill()
    } else {
        RunHeadline(stringResource(R.string.no_loop))
    }
    Figures(
        listOfNotNull(
            Figure(formatKm(summary.distanceM), stringResource(R.string.figure_km)),
            // With a pause as in the run detail; without one the time is simply the time
            Figure(
                formatDuration(summary.durationMs),
                stringResource(if (summary.pausedMs > 0) R.string.figure_moving else R.string.figure_time),
            ),
            pausedFigure(summary.pausedMs),
            if (summary.loopsUnknown) {
                null
            } else {
                Figure("${summary.loops}", pluralStringResource(R.plurals.figure_loops, summary.loops))
            },
        ),
    )
    if (!claimed(summary) && !summary.loopsUnknown && status !is SummaryStatus.Rejected) {
        RunLine(stringResource(R.string.no_loop_hint))
    }
    summary.closed?.let { ClosedByHandLine(it) }
    if (facts.alreadyOwnedM2 >= ALREADY_OWNED_MIN_M2) {
        RunLine(stringResource(R.string.already_yours, formatHa(facts.alreadyOwnedM2)))
    }
    val actions: (@Composable RowScope.() -> Unit)? =
        if (summary.close != null || summary.closing) {
            { CloseLoopAction(summary.close, summary.closing, onClose) }
        } else {
            null
        }
    ClaimFactsBlock(facts, onDispute, onAskJoin, actions = actions)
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
            DialogButton(stringResource(R.string.close_loop_confirm), onConfirm, look = ButtonLook.MAIN)
        },
    ) {
        // The numbers as chips: the line back, the land it adds
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            InfoChip(stringResource(R.string.close_loop_back, formatDistance(offer.lineM)))
            EffectChip(stringResource(R.string.ha_gained, formatHa(offer.addedM2)), Effect.BONUS)
        }
        Text(
            stringResource(if (offer.toRunStart) R.string.close_loop_text else R.string.close_loop_text_part),
            style = boardText(16.sp, FontWeight.W600),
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
            DialogButton(stringResource(R.string.dispute_confirm), onConfirm, look = ButtonLook.MAIN)
        },
    ) {
        val keeper = confirm.keeper
        Text(
            when {
                keeper == null -> stringResource(R.string.dispute_confirm_text)
                keeper.isMe -> stringResource(R.string.dispute_confirm_text_you)
                else -> stringResource(R.string.dispute_confirm_text_other, keeper.name.orEmpty())
            },
            style = boardText(16.sp, FontWeight.W600),
            color = colors.ink,
        )
    }
}
