package de.gebites.app.feedback

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.formatRunTime
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.core.api.FeedbackKind

/** What the sheet and its markup view call back. */
class FeedbackActions(
    val onPick: (FeedbackKind) -> Unit,
    val onType: (String) -> Unit,
    val onIncludePicture: (Boolean) -> Unit,
    val onIncludeRun: (Boolean) -> Unit,
    val onMarkUp: () -> Unit,
    val onDraw: (Stroke) -> Unit,
    val onUndo: () -> Unit,
    val onClear: () -> Unit,
    val onCancelMarks: () -> Unit,
    val onDoneMarks: () -> Unit,
    val onCancel: () -> Unit,
    val onSend: () -> Unit,
)

/**
 * The Feedback sheet: kind, words, the picture of the screen (with marks) and, when asked for, the current or last
 * run. Send puts the report in the queue the next sync sends; dismissing it is Cancel. Mark up opens the markup view
 * over it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedbackSheet(
    ui: FeedbackUi,
    actions: FeedbackActions,
    modifier: Modifier = Modifier,
) {
    if (!ui.open) return
    val colors = LocalGebitesColors.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = actions.onCancel,
        modifier = modifier,
        sheetState = state,
        containerColor = colors.ground,
        contentColor = colors.ink,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.feedback_title), style = MaterialTheme.typography.headlineMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FeedbackKind.entries.forEach { kind ->
                    FilterChip(
                        selected = ui.kind == kind,
                        onClick = { actions.onPick(kind) },
                        label = { Text(stringResource(kindLabel(kind))) },
                    )
                }
            }
            OutlinedTextField(
                value = ui.text,
                onValueChange = actions.onType,
                label = { Text(stringResource(R.string.feedback_text)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(stringResource(R.string.feedback_with_picture), ui.includePicture, actions.onIncludePicture)
            if (ui.includePicture) PictureRow(ui, actions.onMarkUp)
            val offer = ui.runOffer
            val runLabel =
                when {
                    offer == null -> {
                        stringResource(R.string.feedback_with_no_run)
                    }

                    offer.current -> {
                        pluralStringResource(
                            R.plurals.feedback_with_current_run,
                            offer.points,
                            offer.points,
                        )
                    }

                    else -> {
                        stringResource(R.string.feedback_with_last_run, formatRunTime(offer.startedAtMs))
                    }
                }
            SwitchRow(runLabel, ui.includeRun, actions.onIncludeRun, enabled = offer != null)
            Text(
                stringResource(R.string.feedback_details),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
            ui.line?.let {
                Text(
                    stringResource(
                        when (it) {
                            FeedbackLine.QueueFull -> R.string.feedback_queue_full
                            FeedbackLine.Failed -> R.string.feedback_failed
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = actions.onCancel, enabled = !ui.sending) {
                    Text(stringResource(R.string.cancel))
                }
                Button(onClick = actions.onSend, enabled = ui.canSend) {
                    Text(stringResource(if (ui.sending) R.string.feedback_sending else R.string.feedback_send))
                }
            }
        }
    }
    val marking = ui.marking
    val picture = ui.picture
    if (marking != null && picture != null) {
        MarkupView(
            picture,
            marking,
            onDraw = actions.onDraw,
            onUndo = actions.onUndo,
            onClear = actions.onClear,
            onCancel = actions.onCancelMarks,
            onDone = actions.onDoneMarks,
        )
    }
}

/** The thumbnail with its marks (or why there is none) and the button to the markup view. */
@Composable
private fun PictureRow(
    ui: FeedbackUi,
    onMarkUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val picture = ui.picture
    when {
        ui.capturing -> {
            Text(stringResource(R.string.feedback_picture_pending), modifier, color = colors.inkSecondary)
        }

        picture == null -> {
            Text(stringResource(R.string.feedback_picture_none), modifier, color = colors.inkSecondary)
        }

        else -> {
            val shape = RoundedCornerShape(8.dp)
            Row(
                modifier,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MarkedPicture(
                    picture,
                    ui.strokes,
                    stringResource(R.string.feedback_picture),
                    Modifier
                        .heightIn(max = 160.dp)
                        .clip(shape)
                        .border(1.dp, colors.inkSecondary, shape),
                )
                OutlinedButton(onClick = onMarkUp) {
                    Text(
                        stringResource(
                            if (ui.strokes.isEmpty()) R.string.feedback_mark_up else R.string.feedback_mark_change,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun kindLabel(kind: FeedbackKind): Int =
    when (kind) {
        FeedbackKind.Bug -> R.string.feedback_bug
        FeedbackKind.Idea -> R.string.feedback_idea
        FeedbackKind.Other -> R.string.feedback_other
    }
