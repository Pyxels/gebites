package de.gebites.app.ui

import de.gebites.app.sync.SyncData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The bell on a player's card (rule 45): follows them, or no longer. The bell turns at once; when the server does not
 * take it, it turns back and a notice says so. Main thread only.
 */
class FollowController(
    private val scope: CoroutineScope,
    private val syncData: StateFlow<SyncData>,
    private val owners: StateFlow<Owners>,
    private val messages: MessageController,
    /** Whether Android shows this app's notifications now: only then a message promises them. */
    private val notificationsOn: () -> Boolean,
    /** Tells the server; false when it did not take it. */
    private val send: suspend (playerId: String, follow: Boolean) -> Boolean,
) {
    /** What was asked for and not answered yet, by player id. */
    private val asked = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** The players I follow; null while not known, or with an older server: then there is no bell. */
    val follows: Flow<Set<String>?> =
        combine(syncData, asked) { data, asked ->
            data.follows?.let { known ->
                known.keys.filter { asked[it] != false }.toSet() +
                    asked.filterValues { it }.keys
            }
        }.distinctUntilChanged()

    /** Follows [playerId] ([follow]) or no longer; a tap while an earlier one is not answered is sent after it. */
    fun set(
        playerId: String,
        follow: Boolean,
    ) {
        if (syncData.value.follows == null) return
        val waiting = playerId in asked.value
        asked.update { it + (playerId to follow) }
        if (waiting) return
        scope.launch {
            var sent = follow
            var ok: Boolean
            try {
                do {
                    sent = asked.value.getValue(playerId)
                    ok = send(playerId, sent)
                } while (ok && asked.value[playerId] != sent)
                // Not taken, but tapped back meanwhile: as it was, nothing to say
                if (asked.value[playerId] != sent) return@launch
            } finally {
                asked.update { it - playerId }
            }
            if (!ok) {
                messages.show(UiMessage.FollowFailed, LAND_MESSAGE_MS)
            } else if (sent && notificationsOn()) {
                messages.show(UiMessage.Following(owners.value.resolve(playerId).name), LAND_MESSAGE_MS)
            }
        }
    }
}
