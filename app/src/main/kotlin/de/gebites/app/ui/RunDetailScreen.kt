package de.gebites.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
 * didn't run together", [onAskJoin] "ran with someone?", as on the summary. [onCloseToMap] is the card's X, straight to
 * the map. [onCardSpace] gets the room the card takes at the bottom of the screen.
 */
@Composable
fun RunDetailScreen(
    detail: RunDetailUi,
    onBack: () -> Unit,
    onCloseToMap: () -> Unit,
    onDelete: (String) -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    onClose: (RunCloseUi) -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    DetailScaffold(onBack, onCloseToMap, onCardSpace, modifier) {
        DetailBody(detail, onDelete, onDispute, onAskJoin, onClose)
    }
}

/**
 * Back and a run's card over the map: [body] in the card, which takes at most [CARD_MAX_SHARE] of the screen and
 * scrolls, with an X at its top right ([onCloseToMap]). [onCardSpace] gets the room the card takes at the bottom.
 */
@Composable
private fun DetailScaffold(
    onBack: () -> Unit,
    onCloseToMap: () -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    body: @Composable ColumnScope.() -> Unit,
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
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight * CARD_MAX_SHARE)
                .onGloballyPositioned { card ->
                    // From the card's top to the bottom of the screen: the map frames the run above it
                    val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                    onCardSpace(with(density) { below.toDp() })
                }.boardCard(colors, DetailCardShape),
        ) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = body,
            )
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onCloseToMap)
                        // 48 dp to tap
                        .padding(14.dp)
                        .size(20.dp),
                tint = colors.inkSecondary,
            )
        }
    }
}

/** Room at the end of a card's first line for its X. */
private val CloseSpace = 32.dp

/**
 * Another player's run (or mine not on this phone) over the map, which frames its land and, once loaded, its track:
 * Back, and a card with its runner, date and times, the land it claimed, distance, duration and pace (from its track;
 * while it loads or when it cannot be had the card says so), the line back of a loop closed by hand, from whom it took
 * land and with whom it is shared. Nothing to change on it but "we didn't run together" ([onDispute]) when I ran it
 * with them; my run only on the server also says where it came from, as my own run's detail does, and has Delete
 * ([onDelete]) while it may be deleted. [onCloseToMap] is the card's X, straight to the map.
 */
@Composable
fun OtherRunDetailScreen(
    run: OtherRunUi,
    onBack: () -> Unit,
    onCloseToMap: () -> Unit,
    onDispute: (Long) -> Unit,
    onDelete: (String) -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    DetailScaffold(onBack, onCloseToMap, onCardSpace, modifier) {
        OtherRunBody(run, onDispute, onDelete)
    }
}

@Composable
private fun ColumnScope.OtherRunBody(
    run: OtherRunUi,
    onDispute: (Long) -> Unit,
    onDelete: (String) -> Unit,
) {
    val colors = LocalGebitesColors.current
    val runner = run.runner
    Row(
        Modifier.padding(end = CloseSpace),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OwnerBadge(runner)
        Text(
            if (runner.isMe) {
                stringResource(R.string.land_run_yours_plain)
            } else {
                stringResource(R.string.land_run_of_plain, runner.name ?: UNKNOWN_NAME)
            },
            style = boardText(20.sp, FontWeight.W900),
            color = colors.ink,
        )
    }
    val stats = run.stats
    Text(
        stringResource(R.string.run_detail_title, formatDay(stats?.startedAtMs ?: run.acceptedAtMs)),
        style = MaterialTheme.typography.titleMedium,
        color = colors.ink,
    )
    if (stats != null) {
        Text(
            stringResource(R.string.run_detail_times, formatClock(stats.startedAtMs), formatClock(stats.endedAtMs)),
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkSecondary,
        )
    }
    Text(
        stringResource(R.string.run_detail_claimed, formatHa(run.claimM2)),
        style = ButtonTextStyle.copy(fontSize = 32.sp),
        color = colors.ink,
    )
    when (run.track) {
        is OtherTrackUi.Loaded -> {
            if (stats != null) TrackStatsLines(stats)
        }

        OtherTrackUi.Loading -> {
            Text(
                stringResource(R.string.run_route_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }

        OtherTrackUi.Missing -> {
            Text(
                stringResource(R.string.run_route_missing),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
    }
    run.closed?.let { ClosedByHandLine(it) }
    val mine = run.mine
    if (mine != null) {
        FlowRow(
            Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RunPill(sourceLabel(mine.source))
            RunPill(statusLabel(mine.status, null))
        }
    }
    val actions: (@Composable RowScope.() -> Unit)? =
        if (mine != null && (mine.deleting || mine.deletable)) {
            { DeleteAction(mine.runId, mine.deleting, onDelete) }
        } else {
            null
        }
    ClaimFactsBlock(run.facts, onDispute, onAskJoin = {}, actions)
}

/** Delete on a run's detail, in red (it cannot be undone; the dialog says what it does); a spinner while it runs. */
@Composable
private fun DeleteAction(
    runId: String,
    deleting: Boolean,
    onDelete: (String) -> Unit,
) {
    val colors = LocalGebitesColors.current
    if (deleting) {
        CircularProgressIndicator(
            Modifier
                .padding(12.dp)
                .size(22.dp),
            color = colors.ink,
            strokeWidth = 3.dp,
        )
    } else {
        TextButton(
            onClick = { onDelete(runId) },
            colors = ButtonDefaults.textButtonColors(contentColor = colors.danger),
        ) {
            Text(stringResource(R.string.delete_run), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** "5.20 km · 31:12" and "Pace 6:00 · paused 2:00" from a run's track. */
@Composable
private fun ColumnScope.TrackStatsLines(stats: TrackStatsUi) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.summary_stats_plain, formatKm(stats.distanceM), formatDuration(stats.movingMs)),
        style = MaterialTheme.typography.bodyLarge,
        color = colors.ink,
    )
    val pace = stats.paceMsPerKm?.let { stringResource(R.string.run_detail_pace, formatPace(it)) }
    val paused =
        stringResource(R.string.run_detail_paused, formatDuration(stats.pausedMs)).takeIf { stats.pausedMs > 0 }
    listOfNotNull(pace, paused).takeIf { it.isNotEmpty() }?.let {
        Text(it.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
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
        Modifier.padding(end = CloseSpace),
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
    // The run's file could not be read: its facts stand, the map has no track to show
    if (detail.routeMissing) {
        Text(
            stringResource(R.string.run_route_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    detail.closed?.let { ClosedByHandLine(it) }
    detail.heldNowM2?.let {
        Text(
            stringResource(R.string.run_detail_held, formatHa(it)),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    // A FlowRow: the status of a failed upload is long, and next to "Health Connect" it needs a second line
    FlowRow(
        Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RunPill(sourceLabel(detail.source))
        RunPill(statusLabel(detail.status, detail.uploadFailedStatus))
    }
    val closes = detail.close != null || detail.closing
    val actions: (@Composable RowScope.() -> Unit)? =
        if (detail.deleting || detail.deletable || closes) {
            {
                CloseLoopAction(detail.close, detail.closing, onClose)
                if (detail.deleting || detail.deletable) DeleteAction(detail.runId, detail.deleting, onDelete)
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
