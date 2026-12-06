package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val DetailCardShape = RoundedCornerShape(20.dp)

/** The card takes at most this share of the screen's height; the map above shows the run. */
private const val CARD_MAX_SHARE = 0.55f

/**
 * One saved run over the map, which frames its track and land: Back, and a card with its date and times, the land it
 * claimed, distance, duration, pace and loops, source and upload status, from whom it took land, with whom it is
 * shared, and Delete while that is possible. [onDispute] is "we didn't run together", [onAskJoin] "ran with
 * someone?", as on the summary. [onCardSpace] gets the room the card takes at the bottom of the screen.
 */
@Composable
fun RunDetailScreen(
    detail: RunDetailUi,
    onBack: () -> Unit,
    onDelete: (String) -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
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
        HeaderButton(R.drawable.ic_back, stringResource(R.string.back), onBack, Modifier.align(Alignment.TopStart))
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight * CARD_MAX_SHARE)
                .onGloballyPositioned { card ->
                    // From the card's top to the bottom of the screen: the map frames the run above it
                    val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                    onCardSpace(with(density) { below.toDp() })
                }.boardCard(colors, DetailCardShape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DetailBody(detail, onDelete, onDispute, onAskJoin)
        }
    }
}

@Composable
private fun ColumnScope.DetailBody(
    detail: RunDetailUi,
    onDelete: (String) -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
) {
    val colors = LocalGebitesColors.current
    val facts = detail.facts
    Text(
        stringResource(R.string.run_detail_title, formatDay(detail.startedAtMs)),
        style = boardText(20.sp, FontWeight.W900),
        color = colors.ink,
    )
    Text(
        stringResource(R.string.run_detail_times, formatClock(detail.startedAtMs), formatClock(detail.endedAtMs)),
        style = MaterialTheme.typography.titleMedium,
        color = colors.inkSecondary,
    )
    Headline(detail)
    Text(
        pluralStringResource(
            R.plurals.summary_stats,
            detail.loops,
            formatKm(detail.distanceM),
            formatDuration(detail.movingMs),
            detail.loops,
        ),
        style = MaterialTheme.typography.bodyLarge,
        color = colors.ink,
    )
    val pace = detail.paceMsPerKm?.let { stringResource(R.string.run_detail_pace, formatPace(it)) }
    val paused =
        stringResource(R.string.run_detail_paused, formatDuration(detail.pausedMs)).takeIf {
            detail.pausedMs >
                0
        }
    listOfNotNull(pace, paused).takeIf { it.isNotEmpty() }?.let {
        Text(it.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
    }
    detail.heldNowM2?.let {
        Text(
            stringResource(R.string.run_detail_held, formatHa(it)),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RunPill(sourceLabel(detail.source))
        RunPill(statusLabel(detail.status))
    }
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
        val seq = facts.disputeSeq
        if (seq != null && facts.disputable) {
            TextButton(onClick = { onDispute(seq) }, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.dispute_action), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (facts.disputed) {
        Text(
            stringResource(R.string.summary_disputed),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    facts.outgoingJoins.forEach { OutgoingJoinRow(it) }
    // "Ran with someone?" and Delete share the last row
    val askSeq = facts.askJoinSeq.takeIf { detail.status == RunStatus.Uploaded }
    if (askSeq != null || detail.deleting || detail.deletable) {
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
            if (detail.deleting) {
                CircularProgressIndicator(
                    Modifier
                        .padding(12.dp)
                        .size(22.dp),
                    color = colors.primary,
                    strokeWidth = 3.dp,
                )
            } else if (detail.deletable) {
                TextButton(onClick = { onDelete(detail.runId) }) {
                    Text(stringResource(R.string.delete_run), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** The big line: the land claimed, or why there is none. */
@Composable
private fun Headline(detail: RunDetailUi) {
    val colors = LocalGebitesColors.current
    val claimM2 = detail.claimM2
    when {
        detail.status == RunStatus.Rejected -> {
            Text(
                stringResource(
                    if (detail.rejectedCode == STALE_IMPORT) R.string.stale_import else R.string.summary_rejected,
                ),
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
            )
        }

        detail.status == RunStatus.Deleted -> {
            Text(
                stringResource(R.string.run_detail_deleted),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.ink,
            )
        }

        detail.loops == 0 || claimM2 == null -> {
            Text(
                stringResource(R.string.no_loop),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.ink,
            )
        }

        else -> {
            Text(
                stringResource(
                    if (detail.landIsPreview) R.string.run_detail_preview else R.string.run_detail_claimed,
                    formatHa(claimM2),
                ),
                style = ButtonTextStyle.copy(fontSize = 32.sp),
                color = colors.primary,
            )
        }
    }
}
