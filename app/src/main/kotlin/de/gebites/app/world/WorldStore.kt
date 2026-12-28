package de.gebites.app.world

import de.gebites.app.logWarn
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.app.net.Tagged
import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.LostDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.ScoresDto
import de.gebites.core.geo.LandGeometry
import de.gebites.core.story.ClaimFacts
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * An answer of the server as kept: its [body] with the [etag] it came with, by the app [version]. Another version of
 * the app asks for it anew: this one may have dropped what it did not know.
 */
@Serializable
internal data class SavedView<T>(
    val version: String,
    val etag: String? = null,
    val body: T,
)

/**
 * The world as the server tells it ([state]) and the standings ([scores]), kept in `world/` under [filesDir] so the
 * map, the lists and the standings show at once at the next start and offline: one file per answer, with its `ETag`,
 * so an unchanged one costs a `304` ([pull]). The files are only a copy: one that cannot be read or written is
 * fetched again. Blocking; call it off the main thread, and [pull] and [reset] one at a time (the sync's lock).
 */
class WorldStore(
    private val filesDir: File,
    private val appVersion: String,
) {
    private val dir = File(filesDir, "world")
    private var loaded = false
    private var map: SavedView<MapViewDto>? = null
    private var facts: SavedView<ClaimFactsDto>? = null
    private var score: SavedView<ScoresDto>? = null
    private var lost: SavedView<LostDto>? = null

    /** The [facts] as read: never a [ServerWorld] made of them, which would keep the land of its time in memory. */
    private var claimFacts: ClaimFacts? = null
    private val mutableState = MutableStateFlow(ServerWorld.UNKNOWN)

    /** The world as of the last sync; [ServerWorld.UNKNOWN] before the first one. */
    val state: StateFlow<ServerWorld> = mutableState.asStateFlow()

    private val mutableScores = MutableStateFlow<ScoresDto?>(null)

    /** The standings as of the last sync, apart from [state] as they change every minute; null before the first one. */
    val scores: StateFlow<ScoresDto?> = mutableScores.asStateFlow()

    /** Reads what the last sync left, once. */
    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        map = read(MAP, MapViewDto.serializer())
        facts = read(FACTS, ClaimFactsDto.serializer())
        score = read(SCORES, ScoresDto.serializer())
        lost = read(LOST, LostDto.serializer())
        try {
            show(worldOf(ServerWorld.UNKNOWN, map, facts, lost), facts, score)
        } catch (e: RuntimeException) {
            // Read, but no world comes of it: as if nothing was kept, the next pull asks for all of it
            logWarn(TAG, "The world kept makes no sense", e)
            map = null
            facts = null
            score = null
            lost = null
            show(null, null, null)
        }
    }

    /**
     * Asks the server for what changed and publishes it once all of it is in, so the map, the lists and the notices
     * never show different worlds; an [ApiError] on the way changes nothing. The land lost ([withLost]) is only for
     * the map on screen: without an answer the one before stays, and the rest is published.
     */
    fun pull(
        api: GebitesApi,
        withLost: Boolean,
    ) {
        load()
        var nextFacts = ask(facts) { api.factsView(it) }
        var nextMap = ask(map) { api.mapView(it) }
        // Another map: the log may have moved between the two. Once more, until neither did (a 304 each, mostly)
        var tries = 0
        while (nextMap !== map && tries++ < AGREE_TRIES) {
            val again = ask(nextFacts) { api.factsView(it) }
            if (again === nextFacts) break
            nextFacts = again
            nextMap = ask(nextMap) { api.mapView(it) }
        }
        val nextScores = ask(score) { api.scoresView(it) }
        val nextLost = if (withLost) askLost(api) else lost
        // Before anything is kept: an answer no world comes of fails this sync and is asked for again
        val next = worldOf(state.value, nextMap, nextFacts, nextLost)
        save(MAP, MapViewDto.serializer(), map, nextMap)
        save(FACTS, ClaimFactsDto.serializer(), facts, nextFacts)
        save(SCORES, ScoresDto.serializer(), score, nextScores)
        if (nextLost != null) save(LOST, LostDto.serializer(), lost, nextLost)
        synchronized(this) {
            map = nextMap
            facts = nextFacts
            score = nextScores
            lost = nextLost
            show(next, nextFacts, nextScores)
        }
        deleteClaimLog()
    }

    /** Forgets everything: another account's world is none of this one's. */
    @Synchronized
    @Throws(IOException::class)
    fun reset() {
        loaded = true
        for (name in listOf(MAP, FACTS, SCORES, LOST)) {
            val file = File(dir, name)
            if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
        }
        map = null
        facts = null
        score = null
        lost = null
        show(null, null, null)
    }

    private fun show(
        world: ServerWorld?,
        facts: SavedView<ClaimFactsDto>?,
        score: SavedView<ScoresDto>?,
    ) {
        claimFacts = if (facts == null) null else world?.facts
        mutableScores.value = score?.body
        mutableState.value = world ?: ServerWorld.UNKNOWN
    }

    /**
     * The world of the answers given, null without a map or facts. What is the same as [held] has keeps its objects;
     * the world itself when all of it is.
     */
    private fun worldOf(
        held: ServerWorld,
        nextMap: SavedView<MapViewDto>?,
        nextFacts: SavedView<ClaimFactsDto>?,
        nextLost: SavedView<LostDto>?,
    ): ServerWorld? {
        val m = nextMap?.body ?: return null
        val f = nextFacts?.body ?: return null
        val old = held.takeIf { it.known }
        val sameMap = old != null && nextMap === map
        val sameFacts = old != null && nextFacts === facts
        val sameLost = old != null && nextLost === lost
        if (sameMap && sameFacts && sameLost) return old
        return ServerWorld(
            facts = claimFacts?.takeIf { sameFacts } ?: ClaimFacts.of(f),
            lands = old?.lands?.takeIf { sameMap } ?: LandMap.of(m.lands, m.badges, m.atMs),
            landmarkHolders =
                m.holders.associate { it.landmarkId to LandmarkHolder(OwnerSet.of(it.owners), it.sinceMs) },
            landmarks = m.landmarks,
            players = m.players,
            lost = old?.lost?.takeIf { sameLost } ?: LandGeometry.of(nextLost?.body?.polygons.orEmpty()),
            joinRequests = f.joinRequests,
        )
    }

    private fun askLost(api: GebitesApi): SavedView<LostDto>? =
        try {
            ask(lost) { api.lostView(it) }
        } catch (e: ApiError) {
            if ((e as? ApiError.Http)?.status == UNAUTHORIZED) throw e
            logWarn(TAG, "Land lost not fetched", e)
            lost
        }

    /** What [ask] answers to the tag of [old]: [old] itself when the server says it still holds. */
    private fun <T> ask(
        old: SavedView<T>?,
        ask: (String?) -> Tagged<T>?,
    ): SavedView<T> {
        val tag = old?.takeIf { it.version == appVersion }?.etag
        val answer = ask(tag)
        if (answer != null) return SavedView(appVersion, answer.etag, answer.body)
        return old ?: throw ApiError.Network(IOException("Not modified, but nothing is held"))
    }

    private fun <T> read(
        name: String,
        body: KSerializer<T>,
    ): SavedView<T>? {
        val file = File(dir, name)
        if (!file.isFile) return null
        return try {
            GebitesJson.decodeFromString(SavedView.serializer(body), file.readText())
        } catch (e: IOException) {
            logWarn(TAG, "$name not read", e)
            null
        } catch (e: IllegalArgumentException) {
            // SerializationException included: fetched again
            logWarn(TAG, "$name not read", e)
            null
        }
    }

    /** Writes [next] when it is not [old]; when it cannot be written the next start only asks for more. */
    private fun <T> save(
        name: String,
        body: KSerializer<T>,
        old: SavedView<T>?,
        next: SavedView<T>,
    ) {
        if (next === old) return
        try {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
            val tmp = File(dir, "$name.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(GebitesJson.encodeToString(SavedView.serializer(body), next).toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(File(dir, name))) {
                tmp.delete()
                throw IOException("cannot rename $tmp")
            }
        } catch (e: IOException) {
            logWarn(TAG, "$name not kept", e)
        }
    }

    /**
     * The claim log earlier versions replayed on the phone, once this one has the world from the server. The server
     * has every claim: an older app installed again fetches them.
     */
    private fun deleteClaimLog() {
        filesDir.listFiles { f -> OLD_FILES.any { f.name.startsWith(it) } }?.forEach { it.delete() }
    }

    private companion object {
        /** How often a pull asks again for facts and map that do not go together, before the next sync does. */
        const val AGREE_TRIES = 3
        const val UNAUTHORIZED = 401
        const val TAG = "WorldStore"
        const val MAP = "map.json"
        const val FACTS = "facts.json"
        const val SCORES = "scores.json"
        const val LOST = "lost.json"
        val OLD_FILES = listOf("claims.json", "links.json", "world.snapshot")
    }
}
