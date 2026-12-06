package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto

/**
 * The palette as chips; every colour can be picked, as colours may repeat. [usedBy] names who uses which colour
 * already (for the descriptions and the line under the chips).
 */
@Composable
fun ColorChips(
    selected: Int,
    usedBy: Map<Int, List<String>>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val names = stringArrayResource(R.array.color_names)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            colors.players.forEachIndexed { i, player ->
                val users = usedBy[i].orEmpty()
                val label = names.getOrElse(i) { "" }
                val description =
                    if (users.isEmpty()) label else stringResource(R.string.color_used_by, label, users.joinToString())
                val ring = if (i == selected) colors.primary else Color.Transparent
                Box(
                    Modifier
                        .size(52.dp)
                        .border(3.dp, ring, CircleShape)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(player.base)
                        .selectable(
                            selected = i == selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(i) },
                        ).semantics { contentDescription = description },
                )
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
