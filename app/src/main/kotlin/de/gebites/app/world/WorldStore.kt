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
        publish(null, null, null)
    }

    /**
     * Asks the server for what changed and publishes it once all of it is in, so the map, the lists and the notices
     * never show different worlds; an [ApiError] on the way changes nothing. The land lost ([withLost]) is only for
     * the map on screen.
     */
    fun pull(
        api: GebitesApi,
        withLost: Boolean,
    ) {
        load()
        val before = Triple(map, facts, lost)
        var nextFacts = ask(facts) { api.factsView(it) }
        val nextMap = ask(map) { api.mapView(it) }
        // A claim came in between the two
        if (nextMap.body.lastSeq > nextFacts.lastSeq) nextFacts = ask(nextFacts) { api.factsView(it) }
        val nextScores = ask(score) { api.scoresView(it) }
        val nextLost = if (withLost) ask(lost) { api.lostView(it) } else lost
        save(MAP, MapViewDto.serializer(), map, nextMap)
        save(FACTS, ClaimFactsDto.serializer(), facts, nextFacts)
        save(SCORES, ScoresDto.serializer(), score, nextScores)
        if (nextLost != null) save(LOST, LostDto.serializer(), lost, nextLost)
        synchronized(this) {
            map = nextMap
            facts = nextFacts
            score = nextScores
            lost = nextLost
            publish(before.first, before.second, before.third)
        }
        deleteClaimLog()
    }

    private val SavedView<ClaimFactsDto>.lastSeq get() = body.claims.lastOrNull()?.seq ?: 0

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
        publish(null, null, null)
    }

    /** [state] and [scores] from what is held; what did not change since the answers given keeps its objects. */
    private fun publish(
        oldMap: SavedView<MapViewDto>?,
        oldFacts: SavedView<ClaimFactsDto>?,
        oldLost: SavedView<LostDto>?,
    ) {
        mutableScores.value = score?.body
        val m = map?.body
        val f = facts?.body
        if (m == null || f == null) {
            mutableState.value = ServerWorld.UNKNOWN
            return
        }
        val held = mutableState.value
        if (held.known && map === oldMap && facts === oldFacts && lost === oldLost) return
        mutableState.value =
            ServerWorld(
                facts = if (held.known && facts === oldFacts) held else ClaimFacts.of(f),
                lands = if (held.known && map === oldMap) held.lands else LandMap.of(m.lands, m.badges, m.atMs),
                landmarkHolders =
                    m.holders.associate { it.landmarkId to LandmarkHolder(OwnerSet.of(it.owners), it.sinceMs) },
                landmarks = m.landmarks,
                players = m.players,
                lost =
                    if (held.known && lost === oldLost) held.lost else LandGeometry.of(lost?.body?.polygons.orEmpty()),
                joinRequests = f.joinRequests,
            )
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
        const val TAG = "WorldStore"
        const val MAP = "map.json"
        const val FACTS = "facts.json"
        const val SCORES = "scores.json"
        const val LOST = "lost.json"
        val OLD_FILES = listOf("claims.json", "links.json", "world.snapshot")
    }
}
