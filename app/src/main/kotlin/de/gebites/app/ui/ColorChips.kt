package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.PlayerColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto

private const val CHIPS_PER_ROW = 5

/**
 * The palette as chips; every colour can be picked, as colours may repeat. [usedBy] names who uses which colour
 * already: their initials show in the chip (see [chipInitials]) unless it is the [selected] one, the names in its description and in the line under
 * the chips.
 */
@Composable
fun ColorChips(
    selected: Int,
    usedBy: Map<Int, List<String>>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalGebitesColors.current
    val names = stringArrayResource(R.array.color_names)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        colors.players.withIndex().chunked(CHIPS_PER_ROW).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                row.forEach { (i, player) ->
                    ColorChip(
                        player,
                        name = names.getOrElse(i) { "" },
                        users = usedBy[i].orEmpty(),
                        selected = i == selected,
                        enabled = enabled,
                        onSelect = { onSelect(i) },
                    )
                }
            }
        }
        val sharing = usedBy[selected].orEmpty()
        if (sharing.isNotEmpty()) {
            Text(
                pluralStringResource(R.plurals.color_shared, sharing.size, sharing.joinToString()),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        }
    }
}

/** One colour: a check when it is the [selected] one, else the initials of its [users]. */
@Composable
private fun ColorChip(
    player: PlayerColors,
    name: String,
    users: List<String>,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val description = if (users.isEmpty()) name else stringResource(R.string.color_used_by, name, users.joinToString())
    val ring = if (selected) LocalGebitesColors.current.ink else Color.Transparent
    Box(
        Modifier
            .size(56.dp)
            .border(3.dp, ring, CircleShape)
            .padding(5.dp)
            .clip(CircleShape)
            .background(player.base)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(painterResource(R.drawable.ic_check), null, Modifier.size(22.dp), tint = player.badgeText)
        } else if (users.isNotEmpty()) {
            // The description names them already
            Text(
                chipInitials(users),
                Modifier.clearAndSetSemantics {},
                style = boardText(13.sp, FontWeight.W900),
                color = player.badgeText,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Palette index to the names of the [players] using it, without [exceptId] (the player choosing). */
fun usedBy(
    players: List<PlayerDto>,
    exceptId: String? = null,
): Map<Int, List<String>> = players.filter { it.id != exceptId }.groupBy({ it.colorIndex }, { it.name })

/**
 * The colour fewest players use by [counts] (per palette index, as `/colors` answers; missing ones count 0), the
 * lowest index on a tie: new players cycle through the palette.
 */
fun suggestedColor(counts: List<Int>): Int = PlayerPalette.colors.indices.minBy { counts.getOrElse(it) { 0 } }
