package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto

/** A land owner as shown: [name] is null for the own player, who shows as "You". */
@Immutable
data class OwnerUi(
    val id: String,
    val name: String?,
    val colorIndex: Int,
    val isMe: Boolean,
) {
    val color get() = PlayerPalette[colorIndex.mod(PlayerPalette.size)]
}

/** The name shown for an owner the player list does not know (yet). */
const val UNKNOWN_NAME = "?"

/**
 * Who is who, from the server's [players]. [me] is this phone's player (from the identity, so it resolves before the
 * player list has it, and a colour change shows at once); an id nobody knows shows as "?" in the last palette colour.
 */
@Immutable
class Owners(
    players: List<PlayerDto>,
    private val me: PlayerDto?,
) {
    private val byId = players.associateBy { it.id }

    val meId: String? get() = me?.id

    /** Every known player id, me included. */
    val ids: Set<String> = byId.keys + listOfNotNull(me?.id)

    fun resolve(id: String): OwnerUi {
        if (id == me?.id) return OwnerUi(id, null, me.colorIndex, true)
        val p = byId[id] ?: return OwnerUi(id, UNKNOWN_NAME, PlayerPalette.colors.lastIndex, false)
        return OwnerUi(id, p.name, p.colorIndex, false)
    }

    companion object {
        val EMPTY = Owners(emptyList(), null)
    }
}
