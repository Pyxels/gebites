package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val RunCardShape = RoundedCornerShape(20.dp)

/** "My runs": the runs saved on this phone, newest first, each with Delete while that is possible. */
@Composable
fun MyRunsScreen(
    state: MyRunsUi,
    onBack: () -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    LazyColumn(
        modifier
            .fillMaxSize()
            .background(colors.ground),
        contentPadding =
            PaddingValues(
                start = insets.calculateStartPadding(layoutDirection) + 16.dp,
                top = insets.calculateTopPadding() + 16.dp,
                end = insets.calculateEndPadding(layoutDirection) + 16.dp,
                bottom = insets.calculateBottomPadding() + 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") { ScreenHeader(stringResource(R.string.my_runs_title), onBack) }
        item(key = "hint") {
            Text(
                stringResource(R.string.my_runs_hint),
                Modifier
                    .fillMaxWidth()
                    .boardCard(colors)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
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
        items(state.runs, key = { it.runId }) { run -> RunCard(run, onDelete = { onDelete(run.runId) }) }
    }
}

@Composable
private fun RunCard(
    run: MyRunUi,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val source =
        stringResource(
            when (run.source) {
                RunSource.Recorded -> R.string.run_source_recorded
                RunSource.Gpx -> R.string.run_source_gpx
                RunSource.HealthConnect -> R.string.run_source_health
            },
        )
    val details =
        run.claimM2?.let { stringResource(R.string.run_details_land, formatKm(run.distanceM), formatHa(it), source) }
            ?: stringResource(R.string.run_details, formatKm(run.distanceM), source)
    Row(
        modifier
            .fillMaxWidth()
            .boardCard(colors, RunCardShape)
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(formatRunTime(run.startedAtMs), style = boardText(16.sp, FontWeight.W800), color = colors.ink)
            Text(details, style = boardText(12.sp, FontWeight.W700), color = colors.inkSecondary)
            Text(
                stringResource(
                    when (run.status) {
                        RunStatus.Pending -> R.string.run_status_pending
                        RunStatus.Uploaded -> R.string.run_status_uploaded
                        RunStatus.Rejected -> R.string.run_status_rejected
                        RunStatus.Deleted -> R.string.run_status_deleted
                    },
                ),
                Modifier
                    .background(colors.ground, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = boardText(12.sp, FontWeight.W800),
                color = colors.inkSecondary,
            )
        }
        when {
            run.deleting -> {
                CircularProgressIndicator(
                    Modifier
                        .padding(12.dp)
                        .size(22.dp),
                    color = colors.primary,
                    strokeWidth = 3.dp,
                )
            }

            run.deletable -> {
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.delete_run), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** "Delete this run?": final, so it asks first. */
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
                TextButton(onClick = onConfirm) {
                    Text(stringResource(R.string.delete_run_confirm), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
