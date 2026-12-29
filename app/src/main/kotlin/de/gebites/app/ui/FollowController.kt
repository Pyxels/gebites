package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.sync.SyncData
import de.gebites.core.api.PlayerDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Whom I follow (rule 45): [players], and with [newPlayers] whoever joins from now on. [newPlayers] is null on an older
 * server, which knows only one player at a time: then there are no switches for that and for everyone.
 */
@Immutable
data class FollowsUi(
    val players: Set<String>,
    val newPlayers: Boolean? = null,
) {
    /** Every one of the [others] is followed; never without others. */
    fun everyone(others: List<PlayerDto>): Boolean = others.isNotEmpty() && others.all { it.id in players }
}

/** The players but me ([meId]), by name as in every list of players. */
fun List<PlayerDto>.others(meId: String?): List<PlayerDto> =
    filter { it.id != meId }.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id }))

/** A switch or bell turned [on] or off. */
sealed interface FollowTap {
    val on: Boolean

    /** The bell or switch of one player. */
    data class Player(
        val id: String,
        override val on: Boolean,
    ) : FollowTap

    /** All other players there are. */
    data class Everyone(
        override val on: Boolean,
    ) : FollowTap

    /** Whoever joins from now on. */
    data class NewPlayers(
        override val on: Boolean,
    ) : FollowTap
}

/** These follows once the server took [tap]; [others] are the ids of all players but me. */
private fun FollowsUi.after(
    tap: FollowTap,
    others: Set<String>,
): FollowsUi =
    when (tap) {
        is FollowTap.Player -> copy(players = if (tap.on) players + tap.id else players - tap.id)
        is FollowTap.Everyone -> copy(players = if (tap.on) players + others else emptySet())
        is FollowTap.NewPlayers -> copy(newPlayers = tap.on)
    }

/**
 * The bell on a player's card and the page Followed players (rule 45). A switch turns at once; the taps are sent one
 * after the other in their order, as each may change what the one before did. When the server does not take one, all
 * still waiting go too: the switches turn back to what the server last said and a notice says so. Main thread only.
 */
class FollowController(
    private val scope: CoroutineScope,
    private val syncData: StateFlow<SyncData>,
    private val owners: StateFlow<Owners>,
    private val messages: MessageController,
    /** Whether Android shows this app's notifications now: only then a message promises them. */
    private val notificationsOn: () -> Boolean,
    /** Tells the server for the account of that player id; false when it did not take it. */
    private val send: suspend (account: String, tap: FollowTap) -> Boolean,
) {
    /** The taps of [account] not answered yet, the first of them on its way. */
    private data class Waiting(
        val account: String? = null,
        val taps: List<FollowTap> = emptyList(),
    )

    private val waiting = MutableStateFlow(Waiting())
    private var sending: Job? = null

    /** Whom I follow; null while not known: then there is no bell and no page. */
    val follows: Flow<FollowsUi?> = combine(syncData, waiting, owners, ::shown).distinctUntilChanged()

    private fun shown(
        data: SyncData,
        waiting: Waiting,
        owners: Owners,
    ): FollowsUi? {
        val known = data.follows?.let { FollowsUi(it.keys, data.followsNew) } ?: return null
        if (waiting.account != owners.meId) return known
        val others = owners.ids - setOfNotNull(owners.meId)
        return waiting.taps.fold(known) { follows, tap -> follows.after(tap, others) }
    }

    private fun shownNow(): FollowsUi? = shown(syncData.value, waiting.value, owners.value)

    fun set(tap: FollowTap) {
        if (syncData.value.follows == null) return
        val account = owners.value.meId ?: return
        val now = waiting.value
        if (now.account == account && now.taps.isNotEmpty()) {
            waiting.value = now.copy(taps = now.taps + tap)
            return
        }
        // Still sending for the account before this one: nothing of that may touch this one's
        sending?.cancel()
        waiting.value = Waiting(account, listOf(tap))
        sending = scope.launch { sendAll(account) }
    }

    private suspend fun sendAll(account: String) {
        while (true) {
            val tap = waiting.value.taps.firstOrNull() ?: return
            val ok = send(account, tap)
            if (owners.value.meId != account) {
                waiting.value = Waiting()
                return
            }
            if (!ok) {
                val before = shownNow()
                waiting.value = Waiting()
                // Tapped back meanwhile: as it was, nothing to say
                if (shownNow() != before) messages.show(UiMessage.FollowFailed, LAND_MESSAGE_MS)
                return
            }
            waiting.update { it.copy(taps = it.taps.drop(1)) }
            announce(tap)
        }
    }

    /** Says what [tap] brings, unless it was turned off again meanwhile. */
    private fun announce(tap: FollowTap) {
        if (!tap.on || !notificationsOn()) return
        val shown = shownNow() ?: return
        if (shown.after(tap, owners.value.ids - setOfNotNull(owners.value.meId)) != shown) return
        when (tap) {
            is FollowTap.Player -> UiMessage.Following(owners.value.resolve(tap.id).name)

            is FollowTap.Everyone -> UiMessage.FollowingEveryone

            // Its row says it
            is FollowTap.NewPlayers -> null
        }?.let { messages.show(it, LAND_MESSAGE_MS) }
    }
}
