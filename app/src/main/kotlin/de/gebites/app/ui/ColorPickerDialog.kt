package de.gebites.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.gebites.app.R
import de.gebites.core.api.PlayerDto

/** "Your colour": the palette with who uses what; a tap picks the colour and closes. */
@Composable
fun ColorPickerDialog(
    current: Int,
    meId: String,
    players: List<PlayerDto>,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        stringResource(R.string.color_picker_title),
        onDismiss,
        buttons = { DialogButton(stringResource(R.string.close), onDismiss) },
    ) {
        ColorChips(
            selected = current,
            usedBy = usedBy(players, exceptId = meId),
            onSelect = {
                if (it != current) onPick(it)
                onDismiss()
            },
        )
    }
}
