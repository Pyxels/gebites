package de.gebites.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

private val FieldShape = RoundedCornerShape(14.dp)

/** The name of a field, over it. */
@Composable
internal fun FieldLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, style = boardText(14.sp, FontWeight.W800), color = LocalGebitesColors.current.ink)
}

/** What is wrong with a field or a form, in red; read out when it appears. */
@Composable
internal fun FieldError(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = boardText(14.sp, FontWeight.W700),
        color = LocalGebitesColors.current.danger,
    )
}

/**
 * A field to type in, [label] over it: white with a grey edge, blue with the focus and red with an [error], which
 * stands under it in place of the [hint]. One line, or at least [minLines] of them.
 */
@Composable
internal fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    minLines: Int = 1,
    monospace: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val colors = LocalGebitesColors.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val style = boardText(17.sp, FontWeight.W600).copy(color = colors.ink)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The field itself says its name to a screen reader
        FieldLabel(label, Modifier.clearAndSetSemantics {})
        BasicTextField(
            value,
            onValueChange,
            Modifier.fillMaxWidth().semantics {
                contentDescription = label
                error?.let { error(it) }
            },
            enabled = enabled,
            textStyle = if (monospace) style.copy(fontFamily = FontFamily.Monospace) else style,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = minLines == 1,
            minLines = minLines,
            visualTransformation = visualTransformation,
            interactionSource = source,
            cursorBrush = SolidColor(colors.primary),
        ) { field ->
            val edge =
                when {
                    error != null -> colors.danger
                    focused -> colors.primary
                    else -> colors.line
                }
            Box(
                Modifier
                    .alpha(if (enabled) 1f else DISABLED)
                    .border(2.dp, edge, FieldShape)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = if (minLines == 1) 8.dp else 12.dp),
                contentAlignment = if (minLines == 1) Alignment.CenterStart else Alignment.TopStart,
            ) { field() }
        }
        when {
            error != null -> FieldError(error)
            hint != null -> Text(hint, style = boardText(13.sp, FontWeight.W600), color = colors.inkSecondary)
        }
    }
}
