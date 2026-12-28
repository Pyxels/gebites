package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.PlayerPalette
import de.gebites.core.api.PlayerDto
import de.gebites.core.territory.OwnerSet
import java.text.BreakIterator
import java.util.Locale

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

/**
 * The owners of a piece of land as shown: one member for solo land, several for co-owned land, ordered with the own
 * player first, then by name. [key] is the [OwnerSet.key].
 */
@Immutable
data class OwnerGroupUi(
    val key: String,
    val members: List<OwnerUi>,
) {
    val isSolo: Boolean get() = members.size == 1
}

/** From this many members land shows the first and a count ("You+3"). */
const val GROUP_COUNT_FROM = 4

/**
 * The parts of a group's name on land: "You" for the own player, else the initial; from [GROUP_COUNT_FROM] members the
 * first member and the count of the others.
 */
fun groupSegments(
    members: List<OwnerUi>,
    you: String,
): List<String> {
    val parts =
        members.map {
            if (it.isMe) {
                you
            } else {
                initialOf(it.name.orEmpty())
            }
        }
    return if (members.size >= GROUP_COUNT_FROM) listOf(parts.first(), "${members.size - 1}") else parts
}

/** The first character of [name] as the eye sees it (a whole emoji or accented letter), upper case; "" for none. */
fun initialOf(name: String): String {
    val text = name.trim()
    if (text.isEmpty()) return ""
    val chars = BreakIterator.getCharacterInstance(Locale.ROOT)
    chars.setText(text)
    val end = chars.next().takeIf { it != BreakIterator.DONE } ?: text.length
    return text.substring(0, end).uppercase(Locale.ROOT)
}

/**
 * Who uses a colour, as short as a colour chip holds: one or two initials ("A", "AB"), else the first and how many
 * more ("A+2").
 */
fun chipInitials(names: List<String>): String {
    val initials = names.map(::initialOf).filter { it.isNotEmpty() }
    return when {
        initials.size <= 2 -> initials.joinToString("")
        else -> "${initials.first()}+${initials.size - 1}"
    }
}

/** Longer names on land end in "…", so a name stays on its land. */
private const val LAND_NAME_MAX = 14

/** What stands on the land of [members]: "You" or the name, for shared land the short parts ("You + T", "You + 3"). */
fun landLabel(
    members: List<OwnerUi>,
    you: String,
): String {
    if (members.size > 1) return groupSegments(members, you).joinToString(" + ")
    val owner = members.first()
    if (owner.isMe) return you
    val name = owner.name.orEmpty()
    if (name.codePointCount(0, name.length) <= LAND_NAME_MAX) return name
    return name.substring(0, name.offsetByCodePoints(0, LAND_NAME_MAX - 1)).trimEnd() + "…"
}

/** The name shown for an owner the player list does not know (yet). */
const val UNKNOWN_NAME = "?"

/**
 * Who is who, from the server's [players]. [me] is this phone's player (from the identity, so it resolves before the
 * player list has it, and a colour change shows at once); an id nobody knows shows as "?" in slate.
 */
@Immutable
class Owners(
    players: List<PlayerDto>,
    private val me: PlayerDto?,
) {
    private val byId = players.associateBy { it.id }

    val meId: String? get() = me?.id

    /** When player [id] joined the game, null when not known (an older server). */
    fun joinedAt(id: String): Long? = byId[id]?.createdAtMs ?: me?.takeIf { it.id == id }?.createdAtMs

    /** Every known player id, me included. */
    val ids: Set<String> = byId.keys + listOfNotNull(me?.id)

    fun resolve(id: String): OwnerUi {
        if (id == me?.id) return OwnerUi(id, null, me.colorIndex, true)
        val p = byId[id] ?: return OwnerUi(id, UNKNOWN_NAME, PlayerPalette.UNKNOWN_INDEX, false)
        return OwnerUi(id, p.name, p.colorIndex, false)
    }

    /** The owners of [set]: the own player first, then by name. */
    fun resolveGroup(set: OwnerSet): OwnerGroupUi =
        OwnerGroupUi(
            set.key,
            set.ids
                .map(::resolve)
                .sortedWith(compareBy<OwnerUi>({ !it.isMe }, { it.name?.lowercase(Locale.ROOT) }, { it.id })),
        )

    companion object {
        val EMPTY = Owners(emptyList(), null)
    }
}
