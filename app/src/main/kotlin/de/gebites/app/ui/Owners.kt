package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.LOCAL_PLAYER_ID
import de.gebites.core.PlayerPalette

/** A land owner as shown: [name] is null for the own player, who shows as "You". */
@Immutable
data class OwnerUi(
    val id: String,
    val name: String?,
    val colorIndex: Int,
    val isMe: Boolean,
) {
    val color get() = PlayerPalette[colorIndex % PlayerPalette.size]
}

/** Who is who. Solo in M2: only the local player; M4 resolves through the player list. */
object Owners {
    private val me = OwnerUi(LOCAL_PLAYER_ID, null, 0, true)

    fun resolve(id: String): OwnerUi = if (id == LOCAL_PLAYER_ID) me else OwnerUi(id, id, 1, false)
}
