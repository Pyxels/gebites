package de.gebites.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val RunCardShape = RoundedCornerShape(20.dp)

/**
 * "My runs": the runs saved on this phone and those of mine only on the server, newest first, each with its status and
 * with whom it is shared. A tap on a run opens its detail ([onOpen]): my run's own, with Delete, or for a run only on
 * the server the one of a run from a land story.
 */
@Composable
fun MyRunsScreen(
    state: MyRunsUi,
    onBack: () -> Unit,
    onOpen: (RunTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    HeaderedScreen(stringResource(R.string.my_runs_title), onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.runs.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.my_runs_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.inkSecondary,
                    )
                }
            }
            items(state.runs, key = { it.runId }) { run ->
                RunCard(run, onOpen = { onOpen(run.target) })
            }
        }
    }
}

@Composable
private fun RunCard(
    run: MyRunUi,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val source = sourceLabel(run.source)
    val distanceM = run.distanceM
    val claimM2 = run.claimM2
    val details =
        when {
            distanceM == null && (claimM2 == null || claimM2 <= 0) -> {
                stringResource(R.string.run_details_server_no_loop, source)
            }

            distanceM == null -> {
                stringResource(R.string.run_details_server, formatHa(claimM2 ?: 0.0), source)
            }

            claimM2 != null -> {
                stringResource(R.string.run_details_land, formatKm(distanceM), formatHa(claimM2), source)
            }

            else -> {
                stringResource(R.string.run_details, formatKm(distanceM), source)
            }
        }
    Row(
        modifier
            .fillMaxWidth()
            .boardCard(colors, RunCardShape)
            .clip(RunCardShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.run_open), onClick = onOpen)
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(formatRunTime(run.startedAtMs), style = boardText(16.sp, FontWeight.W800), color = colors.ink)
            Text(details, style = boardText(12.sp, FontWeight.W700), color = colors.inkSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Uploaded is the usual state: only the others show
                statusLabel(run.status, run.uploadFailedStatus)?.let { RunPill(it) }
                if (run.sharedWith.isNotEmpty()) {
                    RunPill(stringResource(R.string.run_shared_with, ownerNames(run.sharedWith)))
                }
                if (run.closedByHand) RunPill(stringResource(R.string.closed_by_hand))
            }
        }
        if (run.deleting) {
            CircularProgressIndicator(
                Modifier
                    .padding(12.dp)
                    .size(22.dp),
                color = colors.ink,
                strokeWidth = 3.dp,
            )
        }
    }
}

/**
 * "Delete the run of Jan 19?": final, so it asks first, and says what deleting [run] does: its land goes back and the
 * points are counted again, a loop closed by hand goes too, an import comes back only by hand; Delete in red.
 */
@Composable
fun DeleteRunDialog(
    run: MyRunUi,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    val claimM2 = run.claimM2
    // Two sentences at most: what goes, then that it is final (an import can still be imported again)
    val gone =
        when {
            claimM2 == null || claimM2 <= 0 -> stringResource(R.string.delete_run_no_land)
            run.closedByHand -> stringResource(R.string.delete_run_land_closed, formatHa(claimM2))
            else -> stringResource(R.string.delete_run_land, formatHa(claimM2))
        }
    val final =
        stringResource(if (run.source.imported) R.string.delete_run_undone_imported else R.string.delete_run_undone)
    val text = "$gone $final"
    AppDialog(
        stringResource(R.string.delete_run_title, formatShortDay(run.startedAtMs)),
        onDismiss,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onDismiss)
            DialogButton(stringResource(R.string.delete_run_confirm), onConfirm, danger = true)
        },
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
    }
}
