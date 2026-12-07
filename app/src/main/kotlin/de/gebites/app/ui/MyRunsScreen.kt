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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val RunCardShape = RoundedCornerShape(20.dp)

/**
 * "My runs": the runs saved on this phone, newest first, each with its status and with whom it is shared. A tap on a
 * run opens its detail ([onOpen]), which also has Delete.
 */
@Composable
fun MyRunsScreen(
    state: MyRunsUi,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    HeaderedScreen(stringResource(R.string.my_runs_title), onBack, modifier) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "hint") {
                Text(
                    stringResource(R.string.my_runs_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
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
                RunCard(run, onOpen = { onOpen(run.runId) })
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
    val details =
        run.claimM2?.let { stringResource(R.string.run_details_land, formatKm(run.distanceM), formatHa(it), source) }
            ?: stringResource(R.string.run_details, formatKm(run.distanceM), source)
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
                RunPill(statusLabel(run.status))
                if (run.sharedWith.isNotEmpty()) {
                    RunPill(stringResource(R.string.run_shared_with, ownerNames(run.sharedWith)))
                }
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

/** "Delete this run?": final, so it asks first, and says what it does; Delete in red. */
@Composable
fun DeleteRunDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, RunCardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.delete_run_title),
                style = boardText(22.sp, FontWeight.W900),
                color = colors.ink,
            )
            Text(
                stringResource(R.string.delete_run_text),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink,
            )
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel), style = MaterialTheme.typography.labelLarge)
                }
                TextButton(
                    onClick = onConfirm,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.danger),
                ) {
                    Text(stringResource(R.string.delete_run_confirm), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
