package de.gebites.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import java.util.Locale

private val PlayerCardShape = RoundedCornerShape(20.dp)
private val RunRowShape = RoundedCornerShape(14.dp)

/** The list scrolls within this height, so the map keeps room for the player's land. */
private val RUN_LIST_MAX = 240.dp

/** What the player view's card does; [onCardSpace] gets the room the card takes at the bottom of the screen. */
class PlayerViewActions(
    val onSelectRun: (Long) -> Unit = {},
    val onClose: () -> Unit = {},
    val onCardSpace: (Dp) -> Unit = {},
    /** The bell: follow the player of that id, or no longer. */
    val onFollow: (playerId: String, follow: Boolean) -> Unit = { _, _ -> },
)

/**
 * The player view's card: the player's badge, name, rank, points and land now ([standing], their row of this season's
 * standings; without one the land alone), the bell that follows them ([following], null without one: my own card, or
 * an older server), Close, and their runs that claimed land and the land others took from them,
 * newest first, in a list that scrolls; a tap on an entry frames it on the map.
 */
@Composable
fun PlayerViewCard(
    view: PlayerViewUi,
    standing: StandingUi?,
    actions: PlayerViewActions,
    modifier: Modifier = Modifier,
    following: Boolean? = null,
) {
    val colors = LocalGebitesColors.current
    val density = LocalDensity.current
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { card ->
                // From the card's top to the bottom of the screen: the map frames the land above it
                val below = card.findRootCoordinates().size.height - card.positionInRoot().y
                actions.onCardSpace(with(density) { below.toDp() })
            }.boardCard(colors, PlayerCardShape)
            .padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OwnerBadge(view.player)
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f).padding(top = 14.dp)) {
                Text(
                    ownerName(view.player),
                    style = boardText(18.sp, FontWeight.W900),
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val ha = formatHa(view.heldM2)
                Text(
                    if (standing != null && standing.ranked) {
                        stringResource(R.string.player_stats, standing.rank, formatPoints(standing.pointsTenths), ha)
                    } else if (standing != null) {
                        // No points yet: no rank either (rule 5)
                        stringResource(R.string.player_stats_unranked, ha)
                    } else {
                        stringResource(R.string.ha_value, ha)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            following?.let { on ->
                FollowBell(
                    ownerName(view.player),
                    on,
                    onChange = { actions.onFollow(view.player.id, it) },
                    Modifier.align(Alignment.Top),
                )
            }
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                modifier =
                    Modifier
                        .align(Alignment.Top)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = actions.onClose)
                        // 48 dp to tap
                        .padding(14.dp)
                        .size(20.dp),
                tint = colors.inkSecondary,
            )
        }
        // The signed rows say what they are; the list keeps "Land claimed and lost" as its spoken name
        val listName = stringResource(R.string.player_runs)
        if (view.entries.isEmpty()) {
            Text(
                stringResource(R.string.player_runs_empty),
                Modifier.padding(end = 14.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
        } else {
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = RUN_LIST_MAX)
                    .padding(top = 4.dp, end = 10.dp)
                    .semantics { contentDescription = listName },
            ) {
                items(view.entries, key = { it.seq }) { entry ->
                    PlayerEntryRow(
                        entry,
                        selected = entry.seq == view.selectedSeq,
                        onClick = { actions.onSelectRun(entry.seq) },
                    )
                }
            }
        }
    }
}

/** The bell that follows the player called [name]: filled while [on]. A switch for a screen reader. */
@Composable
private fun FollowBell(
    name: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Icon(
        painterResource(if (on) R.drawable.ic_bell_on else R.drawable.ic_bell),
        contentDescription = stringResource(R.string.follow_player, name),
        modifier =
            modifier
                .clip(CircleShape)
                .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
                // 48 dp to tap
                .padding(14.dp)
                .size(20.dp),
        tint = if (on) colors.primary else colors.inkSecondary,
    )
}

/**
 * An entry in the list: when; for a run whom it took land from, with whom it is shared and the land it claimed; for a
 * loss who took it and how much.
 */
@Composable
private fun PlayerEntryRow(
    entry: PlayerEntryUi,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RunRowShape)
            .background(if (selected) colors.ground else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.player_run_show), onClick = onClick)
            .semantics { this.selected = selected }
            .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(formatRunTime(entry.atMs), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            val facts =
                when (entry) {
                    is PlayerRunUi -> runFacts(entry)
                    is PlayerLossUi -> stringResource(R.string.player_loss_by, namesOf(entry.takers))
                }
            facts?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.inkSecondary)
            }
        }
        Text(
            when (entry) {
                is PlayerRunUi -> stringResource(R.string.player_run_land, formatHa(entry.claimM2))
                is PlayerLossUi -> stringResource(R.string.player_loss_land, formatHa(entry.takenM2))
            },
            style = boardText(16.sp, FontWeight.W900),
            color = if (entry is PlayerLossUi) colors.inkSecondary else colors.ink,
            maxLines = 1,
        )
    }
}

/**
 * "From you and Bob · shared with Cat", either part alone, or null when the run took from nobody and ran alone; a
 * loop closed by hand adds "· closed by hand" ("Closed by hand" alone).
 */
@Composable
private fun runFacts(run: PlayerRunUi): String? {
    val from = run.takenFrom.takeIf { it.isNotEmpty() }?.let { namesOf(it) }
    val shared = run.sharedWith.takeIf { it.isNotEmpty() }?.let { namesOf(it) }
    val facts =
        when {
            from != null && shared != null -> stringResource(R.string.player_run_from_shared, from, shared)
            from != null -> stringResource(R.string.player_run_from, from)
            shared != null -> stringResource(R.string.shared_with, shared)
            else -> null
        }
    return when {
        !run.closedByHand -> facts
        facts != null -> stringResource(R.string.player_run_closed_after, facts)
        else -> stringResource(R.string.player_run_closed)
    }
}

/** "you", "Bob", "you and Bob": in the middle of a sentence. */
@Composable
private fun namesOf(owners: List<OwnerUi>): String {
    val you = stringResource(R.string.player_you)
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(owners.map { it.name ?: you }) { a, b -> String.format(Locale.ROOT, pairFormat, a, b) }
}
