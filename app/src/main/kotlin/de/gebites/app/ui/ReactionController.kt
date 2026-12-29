package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.sync.ReactOutcome
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.landmark.Reaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A photo's chip (rule 47): who chose [reaction], me first, then in the order they reacted; [mine]: I am among them. */
@Immutable
data class ReactionChipUi(
    val reaction: Reaction,
    val players: List<OwnerUi>,
    val mine: Boolean,
)

/** The chips of every landmark photo, each in the emojis' order; a photo without any has none. */
@Immutable
data class ReactionsUi(
    private val byPicture: Map<String, List<ReactionChipUi>> = emptyMap(),
) {
    fun of(pictureId: String): List<ReactionChipUi> = byPicture[pictureId].orEmpty()
}

/**
 * The reactions under a landmark's photo (rule 47). A tap changes the chips at once and goes to the server, one at a
 * time per photo, so the last of quick taps is what the server ends up with. When it does not take one the chips turn
 * back to what it last said and a notice says so; nothing is queued. Main thread only.
 */
class ReactionController(
    private val scope: CoroutineScope,
    /** What the server last said; null from one that knows no reactions: then none show. */
    private val known: StateFlow<List<PhotoReactionsDto>?>,
    private val owners: StateFlow<Owners>,
    private val messages: MessageController,
    /** Tells the server for the account of that player id; [known] has the answer once it returns. */
    private val send: suspend (account: String, pictureId: String, reaction: Reaction?) -> ReactOutcome,
) {
    /** What I tapped as [account] and the server has not answered yet: my reaction by picture, null for none. */
    private data class Waiting(
        val account: String? = null,
        val mine: Map<String, Reaction?> = emptyMap(),
    )

    private val waiting = MutableStateFlow(Waiting())

    /** The pictures a tap is on its way for. */
    private val sending = HashMap<String, Job>()

    /** Null while not known: then nothing of reactions shows. */
    val reactions: StateFlow<ReactionsUi?> =
        combine(known, waiting, owners, ::shown).stateIn(scope, SharingStarted.Eagerly, shownNow())

    private fun shownNow() = shown(known.value, waiting.value, owners.value)

    private fun shown(
        known: List<PhotoReactionsDto>?,
        waiting: Waiting,
        owners: Owners,
    ): ReactionsUi? {
        known ?: return null
        val taps = waiting.mine.takeIf { waiting.account == owners.meId }.orEmpty()
        val byPicture = known.associate { it.pictureId to it.byPlayer() }
        return ReactionsUi(
            (byPicture.keys + taps.keys).associateWith { id ->
                val all = LinkedHashMap(byPicture[id].orEmpty())
                val me = owners.meId
                if (me != null && id in taps) taps[id]?.let { all[me] = it } ?: all.remove(me)
                chipsOf(all, owners)
            },
        )
    }

    /** My reaction to [pictureId] as the chips show it now. */
    private fun mineNow(pictureId: String): Reaction? = shownNow()?.of(pictureId)?.firstOrNull { it.mine }?.reaction

    /** A tap on [reaction] for the photo [pictureId]: mine now, or taken back when it was already. */
    fun tap(
        pictureId: String,
        reaction: Reaction,
    ) {
        if (known.value == null) return
        val account = owners.value.meId ?: return
        if (waiting.value.account != account) {
            // Still sending for the account before this one: nothing of that may touch this one's
            sending.values.forEach { it.cancel() }
            sending.clear()
            waiting.value = Waiting(account)
        }
        val mine = reaction.takeIf { it != mineNow(pictureId) }
        waiting.update { it.copy(mine = it.mine + (pictureId to mine)) }
        if (sending[pictureId]?.isActive == true) return
        sending[pictureId] = scope.launch { sendAll(account, pictureId) }
    }

    private suspend fun sendAll(
        account: String,
        pictureId: String,
    ) {
        while (pictureId in waiting.value.mine) {
            val mine = waiting.value.mine[pictureId]
            val outcome = send(account, pictureId, mine)
            // Another account since: its first tap starts anew
            if (owners.value.meId != account || waiting.value.account != account) return
            if (outcome != ReactOutcome.Ok) {
                val before = mineNow(pictureId)
                waiting.update { it.copy(mine = it.mine - pictureId) }
                // Tapped back meanwhile: as it was, nothing to say
                if (mineNow(pictureId) != before) messages.show(messageOf(outcome))
                return
            }
            // Not tapped again meanwhile
            if (waiting.value.mine[pictureId] == mine) waiting.update { it.copy(mine = it.mine - pictureId) }
        }
    }

    private fun messageOf(outcome: ReactOutcome): UiMessage =
        when {
            outcome == ReactOutcome.Offline -> UiMessage.Offline
            (outcome as? ReactOutcome.Refused)?.code == LandmarkRefusals.NO_PHOTO -> UiMessage.ReactionPhotoGone
            else -> UiMessage.ReactionFailed
        }
}

/** Who reacted with what, the first first; without those taken back and the emojis of a newer server. */
private fun PhotoReactionsDto.byPlayer(): Map<String, Reaction> =
    reactions.mapNotNull { r -> Reaction.of(r.emoji)?.let { r.playerId to it } }.toMap()

private fun chipsOf(
    byPlayer: Map<String, Reaction>,
    owners: Owners,
): List<ReactionChipUi> =
    Reaction.entries.mapNotNull { reaction ->
        val ids = byPlayer.filterValues { it == reaction }.keys
        if (ids.isEmpty()) return@mapNotNull null
        val mine = owners.meId in ids
        val meFirst = ids.sortedByDescending { it == owners.meId }
        ReactionChipUi(reaction, meFirst.map(owners::resolve), mine)
    }
