package de.gebites.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.core.api.PlayerDto

/** What the page Followed players does. */
@Immutable
class FollowedActions(
    val onOpen: () -> Unit,
    val onClose: () -> Unit,
    val onSet: (FollowTap) -> Unit,
    /** The page shows, or somebody joined while it does: whom I follow is asked for again. */
    val onRefresh: () -> Unit,
    /** Android's page for this app's notifications. */
    val onNotifications: () -> Unit,
)

/**
 * Whom I follow (rule 45), from the You screen: everyone at once, whoever joins, and each other player ([players], me
 * [meId] among them) with the switch that is the bell on their card. While [notificationsOn] is false, a row on top
 * leads to Android's page for them.
 */
@Composable
fun FollowedScreen(
    follows: FollowsUi,
    players: List<PlayerDto>,
    meId: String,
    notificationsOn: Boolean?,
    actions: FollowedActions,
    modifier: Modifier = Modifier,
) {
    val others = remember(players, meId) { players.others(meId) }
    LaunchedEffect(others.size) { actions.onRefresh() }
    HeaderedScreen(stringResource(R.string.followed_title), actions.onClose, modifier) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            if (notificationsOn == false) {
                item(key = "notifications") {
                    Block(Modifier.padding(bottom = BLOCK_SPACE)) {
                        item {
                            LinkRow(
                                stringResource(R.string.followed_notifications_off),
                                actions.onNotifications,
                                icon = R.drawable.ic_bell,
                                subtitle = stringResource(R.string.followed_notifications_off_text),
                            )
                        }
                    }
                }
            }
            val newPlayers = follows.newPlayers
            // An older server has neither
            if (newPlayers != null) {
                item(key = "all") {
                    Block(Modifier.padding(bottom = BLOCK_SPACE)) {
                        // Nobody else plays yet: there is no everyone
                        if (others.isNotEmpty()) {
                            item {
                                val on = follows.everyone(others)
                                SwitchRow(
                                    stringResource(R.string.followed_everyone),
                                    on,
                                    { actions.onSet(FollowTap.Everyone(!on)) },
                                    text = stringResource(R.string.followed_everyone_text),
                                )
                            }
                        }
                        item {
                            SwitchRow(
                                stringResource(R.string.followed_new),
                                newPlayers,
                                { actions.onSet(FollowTap.NewPlayers(!newPlayers)) },
                                text = stringResource(R.string.followed_new_text),
                            )
                        }
                    }
                }
            }
            itemsIndexed(others, key = { _, p -> "player ${p.id}" }) { i, player ->
                BlockPart(i, others.size) {
                    val on = player.id in follows.players
                    val spoken = stringResource(R.string.follow_player, player.name)
                    SwitchRow(
                        player.name,
                        on,
                        { actions.onSet(FollowTap.Player(player.id, !on)) },
                        Modifier.semantics { contentDescription = spoken },
                        badge = { InitialBadge(player.name, player.colorIndex) },
                    )
                }
            }
        }
    }
}

/** Between two blocks of the page. */
private val BLOCK_SPACE = 14.dp

/**
 * The state of [follows] among the [others] in a few words: "Everyone", "3 players", "Nobody". The follows may be
 * known before the players (a new phone): they count alone then.
 */
@Composable
internal fun followedText(
    follows: FollowsUi,
    others: List<PlayerDto>,
): String {
    val count = if (others.isEmpty()) follows.players.size else others.count { it.id in follows.players }
    return when {
        count == 0 -> stringResource(R.string.followed_nobody)
        count == others.size -> stringResource(R.string.followed_everyone)
        else -> pluralStringResource(R.plurals.followed_players, count, count)
    }
}
