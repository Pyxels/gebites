package de.gebites.app.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.feedback.FeedbackIcon
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

/** The sheet takes at most this share of the screen's height; the map above shows the run. */
private const val SHEET_MAX_SHARE = 0.58f

/**
 * One saved run over the map, which frames its track and land (concept, Look > Dock): Back, Replay and X floating over
 * the map, and a sheet with its date and times, the land it claimed in large light numbers, distance, times, pace and
 * loops, how much of it is still mine (a bar in the colour of [me]), from whom it took land, with whom it is shared,
 * its landmarks, "Close the loop" while offered ([onClose], rule 21) and Delete while that is possible, its source and
 * upload status. [onDispute] is "we didn't run together", [onAskJoin] "ran with someone?", as on the summary.
 * [onCloseToMap] is the X, straight to the map. [onCardSpace] gets the room the sheet takes at the bottom of the
 * screen. [onReplay] plays the run again on the map (Look > Motion), offered once its track is there and animations
 * are on.
 */
@Composable
fun RunDetailScreen(
    detail: RunDetailUi,
    me: OwnerUi,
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
    DetailSheet(onBack, onCloseToMap, onCardSpace, modifier, replay) {
        DetailBody(detail, me, onDelete, onDispute, onAskJoin, onClose)
    }
}

/** Replay run shows while animations are on: with them off the playback shows only its start and end (Look > Motion). */
private fun replayOffered(): Boolean = ValueAnimator.areAnimatorsEnabled()

/** Back, feedback (feedback mode), Replay ([onReplay], when given) and X over the map, and [body] in the run's sheet. */
@Composable
private fun DetailSheet(
    onBack: () -> Unit,
    onCloseToMap: () -> Unit,
    onCardSpace: (Dp) -> Unit,
    modifier: Modifier = Modifier,
    onReplay: (() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    RunSheet(
        onCardSpace,
        SHEET_MAX_SHARE,
        modifier = modifier,
        tools = {
            FloatingIconButton(R.drawable.ic_back, stringResource(R.string.back), onBack)
            Spacer(Modifier.weight(1f))
            FeedbackIcon(floating = true)
            onReplay?.let { FloatingIconButton(R.drawable.ic_replay, stringResource(R.string.replay_run), it) }
            FloatingIconButton(R.drawable.ic_close, stringResource(R.string.close), onCloseToMap)
        },
        body = body,
    )
}

/** Whose run and when, at the two ends of a line; the time goes below where both do not fit. */
@Composable
private fun RunTop(
    runner: OwnerUi,
    time: String,
) {
    val colors = LocalGebitesColors.current
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.padding(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OwnerBadge(runner)
            Text(
                runOf(runner),
                Modifier.semantics { heading() },
                style = boardText(16.sp, FontWeight.W900),
                color = colors.ink,
            )
        }
        Text(time, style = boardText(15.sp, FontWeight.W600), color = colors.inkSecondary)
    }
}

/**
 * Another player's run (or mine not on this phone) over the map, which frames its land and, once loaded, its track:
 * a sheet as my own run's, with its runner, date and times, the land it claimed, distance, duration and pace (from its track;
 * while it loads or when it cannot be had the sheet says so), the line back of a loop closed by hand, from whom it took
 * land and with whom it is shared. Nothing to change on it but "we didn't run together" ([onDispute]) when I ran it
 * with them; my run only on the server also says where it came from, as my own run's detail does, and has
 * "Ran with someone?" ([onAskJoin]) while someone can be asked, "Close the loop" ([onClose]) while offered and Delete
 * ([onDelete]) while it may be deleted. [onCloseToMap] is the X, straight to the map.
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
    DetailSheet(onBack, onCloseToMap, onCardSpace, modifier, replay) {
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
    val stats = run.stats
    RunTop(
        run.runner,
        if (stats != null) formatRunHeader(stats.startedAtMs, stats.endedAtMs) else formatDay(run.acceptedAtMs),
    )
    if (run.noLoop) {
        RunHeadline(stringResource(R.string.no_loop))
    } else {
        RunHeadline(R.string.run_detail_claimed, formatHa(run.claimM2))
    }
    when (run.track) {
        is OtherTrackUi.Loaded -> {
            stats?.let { RunFigures(it.distanceM, it.movingMs, it.paceMsPerKm, it.pausedMs, loops = null) }
        }

        OtherTrackUi.Loading -> {
            RunLine(stringResource(R.string.run_route_loading))
        }

        OtherTrackUi.Missing -> {
            RunLine(stringResource(R.string.run_route_missing))
        }
    }
    run.closed?.let { ClosedByHandLine(it) }
    val mine = run.mine
    val actions: (@Composable RowScope.() -> Unit)? =
        if (mine != null && (mine.deleting || mine.deletable || run.close != null || run.closing)) {
            {
                CloseLoopAction(run.close, run.closing, onClose)
                if (mine.deleting || mine.deletable) DeleteAction(mine.runId, mine.deleting, onDelete)
            }
        } else {
            null
        }
    ClaimFactsBlock(run.facts, onDispute, onAskJoin, actions = actions)
    if (mine != null) RunOriginLines(mine.source, mine.status, null, mine.acceptedAtMs)
}

/**
 * Delete at the end of a run's row of actions, in red (it cannot be undone; the dialog says what it does); a spinner
 * while it runs.
 */
@Composable
private fun RowScope.DeleteAction(
    runId: String,
    deleting: Boolean,
    onDelete: (String) -> Unit,
) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
        if (deleting) {
            ActionSpinner()
        } else {
            TextAction(stringResource(R.string.delete_run), onClick = {
                onDelete(runId)
            }, color = LocalGebitesColors.current.danger)
        }
    }
}

/**
 * How much of the run's [claimM2] is still mine ([heldM2]): a bar in the colour of [me] over "6.90 of 9.57 ha still
 * yours"; nothing when all of it is (the headline says it).
 */
@Composable
private fun HeldBar(
    heldM2: Double,
    claimM2: Double?,
    me: OwnerUi,
) {
    val colors = LocalGebitesColors.current
    if (claimM2 == null || claimM2 <= 0.0 || formatHa(heldM2) == formatHa(claimM2)) return
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(8.dp).background(colors.line, CircleShape)) {
            Box(
                Modifier
                    .fillMaxWidth((heldM2 / claimM2).toFloat().coerceIn(0f, 1f))
                    .height(8.dp)
                    .background(
                        Brush.horizontalGradient(listOf(Color(me.color.pastel), Color(me.color.base))),
                        CircleShape,
                    ),
            )
        }
        val part = stringResource(R.string.run_held_part, formatHa(heldM2), formatHa(claimM2))
        val text = stringResource(R.string.run_held, part)
        val at = text.indexOf(part)
        Text(
            buildAnnotatedString {
                append(text)
                addStyle(SpanStyle(fontWeight = FontWeight.W900), at, at + part.length)
            },
            style = boardText(14.sp, FontWeight.W600),
            color = colors.ink,
        )
    }
}

@Composable
private fun ColumnScope.DetailBody(
    detail: RunDetailUi,
    me: OwnerUi,
    onDelete: (String) -> Unit,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    onClose: (RunCloseUi) -> Unit,
) {
    RunTop(me, formatRunHeader(detail.startedAtMs, detail.endedAtMs))
    if (detail.alreadyImported) RunPill(stringResource(R.string.run_detail_already_imported))
    Headline(detail)
    RunFigures(detail.distanceM, detail.movingMs, detail.paceMsPerKm, detail.pausedMs, detail.loops)
    // The run's file could not be read: its facts stand, the map has no track to show
    if (detail.routeMissing) RunLine(stringResource(R.string.run_route_missing))
    detail.closed?.let { ClosedByHandLine(it) }
    detail.heldNowM2?.let { HeldBar(it, detail.claimM2, me) }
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
    // The landmarks its land holds now each have their photo or "Add a photo" (rule 38)
    ClaimFactsBlock(detail.facts, onDispute, onAskJoin, detail.landmarks, actions)
    // Plain grey lines, not pills: none of it can be tapped
    RunOriginLines(detail.source, detail.status, detail.uploadFailedStatus, detail.acceptedAtMs)
}

/** The big line: the land claimed, or why there is none. */
@Composable
private fun Headline(detail: RunDetailUi) {
    val claimM2 = detail.claimM2
    when {
        detail.status == RunStatus.Rejected -> {
            RunHeadline(stringResource(rejectedReason(detail.rejectedCode)))
        }

        detail.status == RunStatus.Deleted -> {
            RunHeadline(stringResource(R.string.run_detail_deleted))
        }

        (detail.loops == 0 && detail.closed == null) || claimM2 == null -> {
            RunHeadline(stringResource(R.string.no_loop))
        }

        else -> {
            RunHeadline(
                if (detail.landIsPreview) R.string.run_detail_preview else R.string.run_detail_claimed,
                formatHa(claimM2),
            )
        }
    }
}
