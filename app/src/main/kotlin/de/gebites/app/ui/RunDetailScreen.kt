package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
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
 * shared, "Close the loop" while offered ([onClose], rule 21) and Delete while that is possible. [onDispute] is "we
 * didn't run together", [onAskJoin] "ran with someone?", as on the summary. [onCardSpace] gets the room the card takes
 * at the bottom of the screen.
 */
@Composable
fun RunDetailScreen(
    detail: RunDetailUi,
    onBack: () -> Unit,
    onDelete: (String) -> Unit,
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
        HeaderButton(R.drawable.ic_back, stringResource(R.string.back), onBack, Modifier.align(Alignment.TopStart))
        // Under Back, over the map: never over the card's buttons; not what the run's facts say already
        ScreenMessage(Modifier.align(Alignment.TopCenter).padding(top = 64.dp), runFacts = true)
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
            DetailBody(detail, onDelete, onDispute, onAskJoin, onClose)
        }
    }
}

@Composable
private fun ColumnScope.DetailBody(
    detail: RunDetailUi,
    onDelete: (String) -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    onClose: (RunCloseUi) -> Unit,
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
    if (detail.alreadyImported) {
        Text(
            stringResource(R.string.run_detail_already_imported),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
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
    detail.closed?.let { ClosedByHandLine(it) }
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
    val closes = detail.close != null || detail.closing
    val actions: (@Composable RowScope.() -> Unit)? =
        if (detail.deleting || detail.deletable || closes) {
            {
                CloseLoopAction(detail.close, detail.closing, onClose)
                if (detail.deleting) {
                    CircularProgressIndicator(
                        Modifier
                            .padding(12.dp)
                            .size(22.dp),
                        color = colors.ink,
                        strokeWidth = 3.dp,
                    )
                } else if (detail.deletable) {
                    // Red: it cannot be undone (the dialog says what it does)
                    TextButton(
                        onClick = { onDelete(detail.runId) },
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.danger),
                    ) {
                        Text(stringResource(R.string.delete_run), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        } else {
            null
        }
    ClaimFactsBlock(facts, onDispute, onAskJoin, actions)
}

/** The big line: the land claimed, or why there is none. */
@Composable
private fun Headline(detail: RunDetailUi) {
    val colors = LocalGebitesColors.current
    val claimM2 = detail.claimM2
    when {
        detail.status == RunStatus.Rejected -> {
            Text(
                stringResource(rejectedReason(detail.rejectedCode)),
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

        (detail.loops == 0 && detail.closed == null) || claimM2 == null -> {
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
                color = colors.ink,
            )
        }
    }
}
