package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.gebites.app.R
import de.gebites.app.ui.theme.GebitesColors
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.Reaction

/** The colours of the chips: on a white card, or [onBlack] under a photo shown whole. */
private class ReactionColors(
    val chip: Color,
    val ink: Color,
    val mineChip: Color,
    val mineRing: Color,
    val openRing: Color,
) {
    companion object {
        fun onCard(c: GebitesColors) = ReactionColors(c.ground, c.ink, c.primaryTint, c.primary, c.inkSecondary)

        val onBlack =
            ReactionColors(
                chip = Color(0xFF2F3542),
                ink = Color.White,
                mineChip = Color(0xFF1E3A8A),
                mineRing = Color(0xFF93B4FD),
                openRing = Color(0xFFAAB2C5),
            )
    }
}

/** What the line below the chips shows: the emojis to choose from, or who chose [Who.reaction]. */
private sealed interface Below {
    data object Choice : Below

    data class Who(
        val reaction: Reaction,
    ) : Below
}

/**
 * The reactions to [photo] (rule 47): "React" unless I added it, then a chip per emoji with how many chose it, mine
 * marked. A tap on one of them shows below the emojis to choose from, or who chose a chip's; one more puts it away.
 * Nothing on a server without reactions, for a photo still to be sent, and for mine while nobody reacted.
 */
@Composable
fun PhotoReactions(
    photo: LandmarkPhotoUi,
    modifier: Modifier = Modifier,
    onBlack: Boolean = false,
) {
    val pictureId = photo.pictureId ?: return
    val actions = LocalLandmarkPhotos.current
    val all by actions.reactions.collectAsStateWithLifecycle()
    val chips = all?.of(pictureId) ?: return
    if (photo.mine && chips.isEmpty()) return
    val board = LocalGebitesColors.current
    val colors = remember(onBlack, board) { if (onBlack) ReactionColors.onBlack else ReactionColors.onCard(board) }
    val align = if (onBlack) Alignment.CenterHorizontally else Alignment.Start
    var below by remember(pictureId) { mutableStateOf<Below?>(null) }
    val intoView = remember { BringIntoViewRequester() }
    // What opened may be below the end of a card that scrolls
    LaunchedEffect(below) {
        if (below == null) return@LaunchedEffect
        withFrameNanos { }
        intoView.bringIntoView()
    }

    fun toggle(what: Below) {
        below = what.takeIf { it != below }
    }

    Column(
        modifier.fillMaxWidth().bringIntoViewRequester(intoView),
        horizontalAlignment = align,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, align)) {
            if (!photo.mine) {
                ReactionPill(colors, mine = false, open = below == Below.Choice, { toggle(Below.Choice) }) {
                    Icon(
                        painterResource(R.drawable.ic_react),
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                    PillText(stringResource(R.string.reaction_react), colors)
                }
            }
            for (chip in chips) {
                val who = Below.Who(chip.reaction)
                val spoken = chipLabel(chip)
                ReactionPill(
                    colors,
                    chip.mine,
                    open = below == who,
                    onClick = { toggle(who) },
                    Modifier.semantics { contentDescription = spoken },
                ) {
                    Text(
                        chip.reaction.emoji,
                        Modifier.clearAndSetSemantics {},
                        style = boardText(17.sp, FontWeight.W400),
                    )
                    PillText("${chip.players.size}", colors, Modifier.clearAndSetSemantics {})
                }
            }
        }
        when (val open = below) {
            null -> {}

            Below.Choice -> {
                if (!photo.mine) {
                    ReactionChoice(chips.firstOrNull { it.mine }?.reaction, colors) {
                        below = null
                        actions.onReact(pictureId, it)
                    }
                }
            }

            is Below.Who -> {
                chips.firstOrNull { it.reaction == open.reaction }?.let { WhoReacted(it, colors, onBlack) }
            }
        }
    }
}

/** A round chip, 40 dp high in a tap area of 48. */
@Composable
private fun ReactionPill(
    colors: ReactionColors,
    mine: Boolean,
    open: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val ring =
        if (mine) {
            colors.mineRing
        } else if (open) {
            colors.openRing
        } else {
            Color.Transparent
        }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(if (mine) colors.mineChip else colors.chip)
            .border(BorderStroke(2.dp, ring), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun PillText(
    text: String,
    colors: ReactionColors,
    modifier: Modifier = Modifier,
) = Text(text, modifier, style = boardText(15.sp, FontWeight.W800), color = colors.ink)

/** The six emojis, [mine] marked; [onPick] gets the one tapped. */
@Composable
private fun ReactionChoice(
    mine: Reaction?,
    colors: ReactionColors,
    onPick: (Reaction) -> Unit,
) {
    // Pictures, not words: they grow with the font only as far as six fit a narrow screen
    val size = with(LocalDensity.current) { minOf(24.sp.toPx(), 30.dp.toPx()).toSp() }
    Row(
        Modifier.widthIn(max = 340.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (reaction in Reaction.entries) {
            val name = stringResource(nameOf(reaction))
            val chosen = reaction == mine
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(if (chosen) colors.mineChip else colors.chip)
                    .border(BorderStroke(2.dp, if (chosen) colors.mineRing else Color.Transparent), CircleShape)
                    .selectable(chosen, role = Role.Button) { onPick(reaction) }
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Text(reaction.emoji, Modifier.clearAndSetSemantics {}, style = boardText(size, FontWeight.W400))
            }
        }
    }
}

/** "You, Tom and Lena" after the emoji of [chip], read out when it opens. */
@Composable
private fun WhoReacted(
    chip: ReactionChipUi,
    colors: ReactionColors,
    centered: Boolean,
) {
    val names = ownerNames(chip.players)
    val spoken = stringResource(R.string.reaction_who, stringResource(nameOf(chip.reaction)), names)
    Text(
        "${chip.reaction.emoji}  $names",
        Modifier
            .padding(vertical = 4.dp)
            .clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        style = boardText(15.sp, FontWeight.W600),
        color = colors.ink,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
    )
}

/** "Heart, 2 reactions, one is yours". */
@Composable
private fun chipLabel(chip: ReactionChipUi): String {
    val name = stringResource(nameOf(chip.reaction))
    val n = chip.players.size
    return when {
        !chip.mine -> pluralStringResource(R.plurals.reaction_chip, n, name, n)
        n == 1 -> stringResource(R.string.reaction_chip_mine, name)
        else -> pluralStringResource(R.plurals.reaction_chip_with_mine, n, name, n)
    }
}

@StringRes
private fun nameOf(reaction: Reaction): Int =
    when (reaction) {
        Reaction.HEART -> R.string.reaction_heart
        Reaction.LAUGH -> R.string.reaction_laugh
        Reaction.FIRE -> R.string.reaction_fire
        Reaction.WOW -> R.string.reaction_wow
        Reaction.CLAP -> R.string.reaction_clap
        Reaction.MUSCLE -> R.string.reaction_muscle
    }
