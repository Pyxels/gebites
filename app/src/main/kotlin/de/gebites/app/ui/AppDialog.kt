package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

private val AppDialogShape = RoundedCornerShape(20.dp)

/** A disabled primary button that dims shows at this opacity. */
private const val DISABLED_ALPHA = 0.4f

/**
 * The app's dialog: a white card with its [title], the [content] below, and the [buttons] in a row at the end (see
 * [DialogButton]). Outside taps and Back call [onDismiss].
 */
@Composable
fun AppDialog(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalGebitesColors.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, AppDialogShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = boardText(22.sp, FontWeight.W900), color = colors.ink)
            content()
            Row(Modifier.align(Alignment.End), content = buttons)
        }
    }
}

/** A text button of [AppDialog] or a card; [danger] for a final step (Delete), in red. */
@Composable
fun DialogButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    val red = if (danger) LocalGebitesColors.current.danger else null
    val colors = red?.let { ButtonDefaults.textButtonColors(contentColor = it) } ?: ButtonDefaults.textButtonColors()
    TextButton(onClick = onClick, modifier, colors = colors) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * The primary action: a full-width pill in the primary colour, 52 dp high for a screen's main action, at least 48 dp
 * when [compact] (in a card). Disabled it does nothing, and with [dimWhenDisabled] it fades.
 */
@Composable
fun PrimaryPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    dimWhenDisabled: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .fillMaxWidth()
            .then(if (compact) Modifier.heightIn(min = 48.dp) else Modifier.height(52.dp))
            .then(if (dimWhenDisabled && !enabled) Modifier.alpha(DISABLED_ALPHA) else Modifier)
            .clip(CircleShape)
            .background(colors.primary)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = colors.surface,
            textAlign = TextAlign.Center,
        )
    }
}
