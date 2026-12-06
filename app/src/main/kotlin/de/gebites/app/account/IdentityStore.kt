package de.gebites.app.account

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** This phone's account on [serverUrl]: the player and its bearer [token]. */
data class Identity(
    val serverUrl: String,
    val playerId: String,
    val token: String,
    val name: String,
    val colorIndex: Int,
) {
    // The token never shows up in logs or crash reports
    override fun toString(): String = "Identity(serverUrl=$serverUrl, playerId=$playerId, name=$name)"
}

/** What First start shows filled in: the last server, name and colour. */
data class Prefill(
    val serverUrl: String?,
    val name: String?,
    val colorIndex: Int?,
)

/** Where the account lives; null [identity] means not registered (First start shows). */
interface IdentityStore {
    val identity: StateFlow<Identity?>

    fun save(identity: Identity)

    /** Forgets the account; with [keepPrefill] the server, name and colour stay for First start. */
    fun clear(keepPrefill: Boolean = true)

    fun prefill(): Prefill
}

/** The account in the SharedPreferences "identity", written with `commit()` (it must be on disk before syncing). */
class PrefsIdentityStore(
    context: Context,
) : IdentityStore {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    override val identity: StateFlow<Identity?> = mutable.asStateFlow()

    private fun read(): Identity? {
        val url = prefs.getString(URL, null) ?: return null
        val id = prefs.getString(PLAYER_ID, null) ?: return null
        val token = prefs.getString(TOKEN, null) ?: return null
        val name = prefs.getString(NAME, null) ?: return null
        return Identity(url, id, token, name, prefs.getInt(COLOR, 0))
    }

    @Synchronized
    override fun save(identity: Identity) {
        prefs.edit(commit = true) {
            putString(URL, identity.serverUrl)
            putString(PLAYER_ID, identity.playerId)
            putString(TOKEN, identity.token)
            putString(NAME, identity.name)
            putInt(COLOR, identity.colorIndex)
        }
        mutable.value = identity
    }

    @Synchronized
    override fun clear(keepPrefill: Boolean) {
        prefs.edit(commit = true) {
            if (keepPrefill) {
                remove(PLAYER_ID)
                remove(TOKEN)
            } else {
                clear()
            }
        }
        mutable.value = null
    }

    override fun prefill(): Prefill =
        Prefill(prefs.getString(URL, null), prefs.getString(NAME, null), prefs.getInt(COLOR, -1).takeIf { it >= 0 })

    private companion object {
        const val PREFS = "identity"
        const val URL = "serverUrl"
        const val PLAYER_ID = "playerId"
        const val TOKEN = "token"
        const val NAME = "name"
        const val COLOR = "colorIndex"
    }
}
