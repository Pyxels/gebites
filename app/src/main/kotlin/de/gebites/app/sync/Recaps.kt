package de.gebites.app.sync

import de.gebites.app.account.Identity
import de.gebites.app.logWarn
import de.gebites.app.net.ApiError
import de.gebites.core.GebitesJson
import de.gebites.core.api.RecapDto
import de.gebites.core.notify.wrapUpSeason
import de.gebites.core.score.Season
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Where the recaps of final seasons come from: held on the phone, else fetched. */
interface RecapSource {
    /** The recaps loaded or fetched so far, by season key ("2026-11"). */
    val recaps: Flow<Map<String, RecapDto>>

    /**
     * Has [season]'s recap in [recaps]: at once when this phone holds it, else once the server gave it; false when
     * neither gives it now.
     */
    suspend fun ensure(season: Season): Boolean
}

/**
 * The recaps of final seasons as the server worked them out (`GET /view/recap`), one file each in `recaps/` under
 * [filesDir]: a final season never changes, so one that was fetched shows offline too. What a server update adds to
 * one still comes: each is asked for again once per process, in the background ([scope]), with its `ETag`. A file is of
 * the account it was fetched for; another account's is fetched anew. So is one that another version of this app
 * ([appVersion]) kept, which may have dropped what it did not know.
 */
class Recaps(
    filesDir: File,
    private val identity: StateFlow<Identity?>,
    private val apiFor: ApiFactory,
    private val scope: CoroutineScope,
    private val appVersion: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : RecapSource {
    /** A recap as kept: of [account], with the [etag] it came with, by the app [version]. */
    @Serializable
    private data class Held(
        val account: String,
        val version: String,
        val etag: String? = null,
        val recap: RecapDto,
    )

    private val dir = File(filesDir, "recaps")
    private val held = MutableStateFlow<Map<String, Held>>(emptyMap())

    /** The recaps asked for in this process, as account and season key. */
    private val asked: MutableSet<Pair<String, String>> = ConcurrentHashMap.newKeySet()

    /** One per season key: a recap is asked for once at a time, and never waits for another one. */
    private val asking = ConcurrentHashMap<String, Any>()

    override val recaps: Flow<Map<String, RecapDto>> =
        combine(held, identity) { all, me ->
            all.filterValues { it.account == me?.account }.mapValues { it.value.recap }
        }

    override suspend fun ensure(season: Season): Boolean {
        val me = identity.value ?: return false
        val known = withContext(io) { load(me, season.key) }
        // Not in the caller's own scope: who stops waiting (the recap closed) does not have to wait for the network
        val fetched = scope.async(io) { fetch(me, season.key) }
        return known != null || fetched.await()
    }

    /**
     * Last month's recap once it is final at [nowMs], so it is there when it opens by itself or from its notification.
     * Blocking; at the end of each sync. No answer changes nothing: the next sync asks again.
     */
    fun pullLast(nowMs: Long) {
        val me = identity.value ?: return
        wrapUpSeason(nowMs)?.let { fetch(me, it.key) }
    }

    /** What this phone holds of the season [key] for [me], from memory or its file; then it is in [recaps]. */
    private fun load(
        me: Identity,
        key: String,
    ): Held? {
        held.value[key]?.takeIf { it.account == me.account }?.let { return it }
        val kept = read(key)?.takeIf { it.account == me.account } ?: return null
        // One fetched meanwhile is newer
        return held
            .updateAndGet { all -> if (all[key]?.account == me.account) all else all + (key to kept) }
            .getValue(key)
    }

    /** Asks the server for the season [key] unless this process did; whether this phone holds it then. */
    private fun fetch(
        me: Identity,
        key: String,
    ): Boolean =
        synchronized(asking.computeIfAbsent(key) { Any() }) {
            val known = load(me, key)
            if (known != null && me.account to key in asked) return true
            try {
                val etag = known?.etag?.takeIf { known.version == appVersion }
                val answer = apiFor(me.serverUrl, me.token).recap(key, etag)
                // Another account by now: what is held is theirs
                if (identity.value?.account != me.account) return false
                asked += me.account to key
                if (answer == null) return known != null
                // What ages next changes with the days: the phone works it out from its own land
                val next = Held(me.account, appVersion, answer.etag, answer.body.copy(nextAging = null))
                held.update { it + (key to next) }
                write(key, next)
                return true
            } catch (e: ApiError) {
                warn("Recap of $key not fetched", e)
            } catch (e: IOException) {
                // Shown all the same; fetched again after the next start
                warn("Recap of $key not kept", e)
                return true
            }
            return known != null
        }

    private fun read(key: String): Held? {
        val file = fileOf(key)
        if (!file.isFile) return null
        return try {
            GebitesJson.decodeFromString(Held.serializer(), file.readText())
        } catch (e: IOException) {
            warn("Recap of $key not read", e)
            null
        } catch (e: IllegalArgumentException) {
            // SerializationException included: fetched again
            warn("Recap of $key not read", e)
            null
        }
    }

    private fun write(
        key: String,
        recap: Held,
    ) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
        val tmp = File(dir, "$key.json.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(Held.serializer(), recap).toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(fileOf(key))) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }

    private fun fileOf(key: String) = File(dir, "$key.json")

    private val Identity.account get() = "$serverUrl $playerId"

    private fun warn(
        text: String,
        e: Exception,
    ) = logWarn("Recaps", text, e)
}
