package de.gebites.app.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.style.TextOverflow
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
 * the map. [onCardSpace] gets the room the card takes at the bottom of the screen. [onReplay] plays the run again on the
 * map (Look > Motion), offered once its track is there and animations are on.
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
    onReplay: () -> Unit = {},
) {
    val replay = onReplay.takeIf { detail.track.isNotEmpty() && replayOffered() }
    DetailScaffold(onBack, onCloseToMap, onCardSpace, modifier, replay) {
        DetailBody(detail, onDelete, onDispute, onAskJoin, onClose)
    }
}

/** Replay run shows while animations are on: with them off the playback shows only its start and end (Look > Motion). */
private fun replayOffered(): Boolean = ValueAnimator.areAnimatorsEnabled()

/**
 * Back and a run's card over the map: [body] in the card, which takes at most [CARD_MAX_SHARE] of the screen and
 * scrolls, with an X at its top right ([onCloseToMap]). [onCardSpace] gets the room the card takes at the bottom.
 * [onReplay], when given, is an icon button at the top right that plays the run again ("Replay run").
 */
@Composable
private fun DetailScaffold(
    onBack: () -> Unit,
    onCloseToMap: () -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    onReplay: (() -> Unit)? = null,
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
        FloatingIconButton(
            R.drawable.ic_back,
            stringResource(R.string.back),
            onBack,
            Modifier.align(Alignment.TopStart),
        )
        if (onReplay != null) {
            FloatingIconButton(
                R.drawable.ic_replay,
                stringResource(R.string.replay_run),
                onReplay,
                Modifier.align(Alignment.TopEnd),
            )
        }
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
 * with them; my run only on the server also says where it came from, as my own run's detail does, and has
 * "Ran with someone?" ([onAskJoin]) while someone can be asked, "Close the loop" ([onClose]) while offered and Delete
 * ([onDelete]) while it may be deleted. [onCloseToMap] is the card's X, straight to the map.
 * [onReplay] plays the run again once its track is loaded, as on my own run's detail.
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
    onAskJoin: (Long) -> Unit = {},
    onClose: (RunCloseUi) -> Unit = {},
    onReplay: () -> Unit = {},
) {
    val replay = onReplay.takeIf { run.trackUi?.points?.isNotEmpty() == true && replayOffered() }
    DetailScaffold(onBack, onCloseToMap, onCardSpace, modifier, replay) {
        OtherRunBody(run, onDispute, onAskJoin, onDelete, onClose)
    }
}

@Composable
private fun ColumnScope.OtherRunBody(
    run: OtherRunUi,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    onDelete: (String) -> Unit,
    onClose: (RunCloseUi) -> Unit,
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
        if (stats != null) formatRunHeader(stats.startedAtMs, stats.endedAtMs) else formatDay(run.acceptedAtMs),
        style = MaterialTheme.typography.titleMedium,
        color = colors.ink,
    )
    if (run.noLoop) {
        Text(
            stringResource(R.string.no_loop),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.ink,
        )
    } else {
        Text(
            stringResource(R.string.run_detail_claimed, formatHa(run.claimM2)),
            style = ButtonTextStyle.copy(fontSize = 32.sp),
            color = colors.ink,
        )
    }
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
    if (mine != null) RunOriginLines(mine.source, mine.status, null, mine.acceptedAtMs)
    val actions: (@Composable RowScope.() -> Unit)? =
        if (mine != null && (mine.deleting || mine.deletable || run.close != null || run.closing)) {
            {
                CloseLoopAction(run.close, run.closing, onClose)
                if (mine.deleting || mine.deletable) DeleteAction(mine.runId, mine.deleting, onDelete)
            }
        } else {
            null
        }
    ClaimFactsBlock(run.facts, onDispute, onAskJoin, actions)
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

/** "5.20 km · 31:12 · 6:00 /km · paused 2:00" from a run's track. */
@Composable
private fun TrackStatsLines(stats: TrackStatsUi) {
    StatsLine(stats.distanceM, stats.movingMs, stats.paceMsPerKm, stats.pausedMs, loops = null)
}

/**
 * A run's numbers in one line, "2.36 km · 10:48 · 4:35 /km · 1 loop" ("/km" says it is the pace), with the time
 * paused at the end when there was any; [loops] left out when not known.
 */
@Composable
private fun StatsLine(
    distanceM: Double,
    movingMs: Long,
    paceMsPerKm: Long?,
    pausedMs: Long,
    loops: Int?,
) {
    val parts =
        listOfNotNull(
            stringResource(R.string.km_value, formatKm(distanceM)),
            formatDuration(movingMs),
            paceMsPerKm?.let(::formatPace),
            loops?.let { pluralStringResource(R.plurals.run_loops, it, it) },
            stringResource(R.string.run_detail_paused, formatDuration(pausedMs)).takeIf { pausedMs > 0 },
        )
    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = LocalGebitesColors.current.ink)
}

/**
 * How much of the run's [claimM2] is still mine ([heldM2]): "6.90 of 9.57 ha still yours" over a thin bar, its part
 * in ink; nothing when all of it is (the headline says it).
 */
@Composable
private fun HeldLine(
    heldM2: Double,
    claimM2: Double?,
) {
    val colors = LocalGebitesColors.current
    if (claimM2 == null || claimM2 <= 0.0 || formatHa(heldM2) == formatHa(claimM2)) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.run_detail_held, formatHa(heldM2), formatHa(claimM2)),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(colors.line, CircleShape),
        ) {
            Box(
                Modifier
                    .fillMaxWidth((heldM2 / claimM2).toFloat().coerceIn(0f, 1f))
                    .height(4.dp)
                    .background(colors.ink, CircleShape),
            )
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
        formatRunHeader(detail.startedAtMs, detail.endedAtMs),
        Modifier.padding(end = CloseSpace),
        style = boardText(20.sp, FontWeight.W900),
        color = colors.ink,
    )
    if (detail.alreadyImported) {
        Text(
            stringResource(R.string.run_detail_already_imported),
            style = MaterialTheme.typography.titleMedium,
            color = colors.ink,
        )
    }
    Headline(detail)
    StatsLine(detail.distanceM, detail.movingMs, detail.paceMsPerKm, detail.pausedMs, detail.loops)
    // The run's file could not be read: its facts stand, the map has no track to show
    if (detail.routeMissing) {
        Text(
            stringResource(R.string.run_route_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
    }
    detail.closed?.let { ClosedByHandLine(it) }
    detail.heldNowM2?.let { HeldLine(it, detail.claimM2) }
    // The landmarks its land holds now, each with its photo or "Add a photo" (rule 38)
    for (landmark in detail.landmarks) RunLandmark(landmark)
    // Plain grey lines, not pills: none of it can be tapped
    RunOriginLines(detail.source, detail.status, detail.uploadFailedStatus, detail.acceptedAtMs)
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

/** A landmark the run's land holds now: its marker and name, its photo, and "Add a photo" for its holders. */
@Composable
private fun RunLandmark(landmark: LandmarkUi) {
    val colors = LocalGebitesColors.current
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LandmarkMarkerView(landmark)
            Text(
                landmark.name,
                Modifier.weight(1f).padding(start = 10.dp),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            AddLandmarkPhotoButton(landmark)
        }
        LandmarkPhoto(landmark)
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
