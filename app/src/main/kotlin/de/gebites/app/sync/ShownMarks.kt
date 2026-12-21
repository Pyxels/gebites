package de.gebites.app.sync

import de.gebites.app.account.Identity
import java.io.IOException

/**
 * The map's marks (Look > Motion) in [store]: what it showed last of the claims and of the aging steps. A mark is
 * asked for on the main thread ([ask]) and written later off it ([write]); a write whose account is gone by then (a
 * join, rejoin or handover reset the store, or [identity] is another player or server) is dropped, so the old world's
 * mark never lands in the new account.
 */
class ShownMarks(
    private val store: SyncStore,
    private val identity: () -> Identity?,
) {
    /** Whom a mark asked for now belongs to: the store's [SyncStore.resets] and the account. */
    data class Ask(
        val resets: Long,
        val account: Pair<String, String>?,
    )

    private fun account(): Pair<String, String>? = identity()?.let { it.serverUrl to it.playerId }

    /** Whom a mark asked for now belongs to; read it when the map shows the land. */
    fun ask(): Ask = Ask(store.resets, account())

    /** Saves [change] when [ask] still holds; blocking. Throws [IOException] when it cannot be written. */
    @Throws(IOException::class)
    fun write(
        ask: Ask,
        change: (SyncData) -> SyncData,
    ) {
        if (ask.account == null) return
        store.updateSince(ask.resets) { if (account() == ask.account) change(it) else it }
    }
}
