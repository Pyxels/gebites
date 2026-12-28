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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.AppSheet
import de.gebites.app.ui.AppTextField
import de.gebites.app.ui.BigButton
import de.gebites.app.ui.Block
import de.gebites.app.ui.FieldError
import de.gebites.app.ui.SectionNote
import de.gebites.app.ui.Segments
import de.gebites.app.ui.SmallButton
import de.gebites.app.ui.SwitchRow
import de.gebites.app.ui.formatRunTime
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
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
@Composable
fun FeedbackSheet(
    ui: FeedbackUi,
    actions: FeedbackActions,
    modifier: Modifier = Modifier,
) {
    if (!ui.open) return
    val colors = LocalGebitesColors.current
    AppSheet(stringResource(R.string.feedback_title), actions.onCancel, modifier) {
        Segments(
            FeedbackKind.entries.map { it to stringResource(kindLabel(it)) },
            ui.kind,
            actions.onPick,
        )
        AppTextField(
            ui.text,
            actions.onType,
            label = stringResource(R.string.feedback_text),
            minLines = 3,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Block {
            item {
                SwitchRow(
                    stringResource(R.string.feedback_with_picture),
                    on = ui.includePicture,
                    onToggle = { actions.onIncludePicture(!ui.includePicture) },
                )
            }
            if (ui.includePicture) item { PictureRow(ui, actions.onMarkUp) }
            // Without a run there is nothing to include: no switch
            ui.runOffer?.let { offer ->
                item {
                    SwitchRow(
                        if (offer.current) {
                            pluralStringResource(R.plurals.feedback_with_current_run, offer.points, offer.points)
                        } else {
                            stringResource(R.string.feedback_with_last_run, formatRunTime(offer.startedAtMs))
                        },
                        on = ui.includeRun,
                        onToggle = { actions.onIncludeRun(!ui.includeRun) },
                    )
                }
            }
        }
        Text(
            stringResource(R.string.feedback_details),
            style = boardText(14.sp, FontWeight.W600),
            color = colors.inkSecondary,
        )
        ui.line?.let {
            FieldError(
                stringResource(
                    when (it) {
                        FeedbackLine.QueueFull -> R.string.feedback_queue_full
                        FeedbackLine.Failed -> R.string.feedback_failed
                    },
                ),
            )
        }
        BigButton(
            stringResource(if (ui.sending) R.string.feedback_sending else R.string.feedback_send),
            actions.onSend,
            Modifier.fillMaxWidth(),
            enabled = ui.canSend,
        )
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
    val picture = ui.picture
    when {
        ui.capturing -> {
            SectionNote(stringResource(R.string.feedback_picture_pending), modifier)
        }

        picture == null -> {
            SectionNote(stringResource(R.string.feedback_picture_none), modifier)
        }

        else -> {
            Row(
                modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MarkedPicture(
                    picture,
                    ui.strokes,
                    stringResource(R.string.feedback_picture),
                    Modifier.heightIn(max = 160.dp).clip(RoundedCornerShape(14.dp)),
                )
                SmallButton(
                    stringResource(
                        if (ui.strokes.isEmpty()) R.string.feedback_mark_up else R.string.feedback_mark_change,
                    ),
                    onMarkUp,
                    Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

private fun kindLabel(kind: FeedbackKind): Int =
    when (kind) {
        FeedbackKind.Bug -> R.string.feedback_bug
        FeedbackKind.Idea -> R.string.feedback_idea
        FeedbackKind.Other -> R.string.feedback_other
    }
