package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val AppDialogShape = RoundedCornerShape(30.dp)

/**
 * The app's dialog: a white card with its [title], the [content] below, which scrolls when it is higher than the
 * screen, and the [buttons] at the bottom (see [DialogButton]). Outside taps and Back call [onDismiss].
 */
@Composable
fun AppDialog(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable () -> Unit,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = LocalGebitesColors.current
    // Wider than Android makes a dialog, so two buttons keep their words on one line
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(20.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .boardCard(colors, AppDialogShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = boardText(20.sp, FontWeight.W900),
                color = colors.ink,
            )
            content?.let {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = it,
                )
            }
            DialogButtons(buttons)
        }
    }
}

/** The [buttons] in one width and height side by side, or one under the other where a word of one does not fit so. */
@Composable
private fun DialogButtons(buttons: @Composable () -> Unit) {
    Layout(buttons, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 10.dp.roundToPx()
        val width = constraints.maxWidth
        val count = measurables.size.coerceAtLeast(1)
        val each = (width - gap * (count - 1)) / count
        val beside = measurables.all { it.minIntrinsicWidth(Constraints.Infinity) <= each }
        val wide = if (beside) each else width
        val high = measurables.maxOfOrNull { it.minIntrinsicHeight(wide) } ?: 0
        val placed = measurables.map { it.measure(Constraints.fixed(wide, high)) }
        val height = if (beside) high else high * count + gap * (count - 1)
        layout(width, height) {
            placed.forEachIndexed { i, button ->
                if (beside) button.placeRelative(i * (each + gap), 0) else button.placeRelative(0, i * (high + gap))
            }
        }
    }
}

/** What a dialog says, in its body. */
@Composable
fun DialogText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, style = boardText(16.sp, FontWeight.W600), color = LocalGebitesColors.current.ink)
}

/** A button of an [AppDialog], as wide as the ones beside it: tinted, blue for its main one, red for a final one. */
@Composable
fun DialogButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    look: ButtonLook = ButtonLook.TINT,
    enabled: Boolean = true,
) {
    SmallButton(label, onClick, modifier, look = look, enabled = enabled)
}
