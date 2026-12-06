package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.core.api.PlayerDto

private val PickerShape = RoundedCornerShape(20.dp)

/** "Your colour": the palette with who uses what; a tap picks the colour and closes. */
@Composable
fun ColorPickerDialog(
    current: Int,
    meId: String,
    players: List<PlayerDto>,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .boardCard(colors, PickerShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.color_picker_title),
                style = boardText(22.sp, FontWeight.W900),
                color = colors.ink,
            )
            ColorChips(
                selected = current,
                usedBy = usedBy(players, exceptId = meId),
                onSelect = {
                    if (it != current) onPick(it)
                    onDismiss()
                },
            )
            TextButton(onClick = onDismiss, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.close), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
