package de.gebites.app.world

import de.gebites.app.logWarn
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.GebitesJson
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.geo.LandGeometry
import de.gebites.core.story.ClaimFacts
import de.gebites.core.sync.SyncParts
import de.gebites.core.sync.SyncedWorld
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** A [part] as kept, by the app [version]. Another version asks for it anew: this one may have dropped some of it. */
@Serializable
internal data class SavedPart(
    val version: String,
    val part: SyncPartDto,
)

/**
 * The world as the server tells it ([state]) and the standings ([scores]), kept in `world/` under [filesDir] so the
 * map, the lists and the standings show at once at the next start and offline: one file per part ([SyncPartDto]), so
 * only what changed is sent and written ([pull]), and an index of the parts that make up the world. The files are
 * only a copy: one that cannot be read or written is fetched again. Blocking; call it off the main thread, and [pull]
 * and [reset] one at a time (the sync's lock).
 */
class WorldStore(
    private val filesDir: File,
    private val appVersion: String,
) {
    private val dir = File(filesDir, "world")
    private var loaded = false

    /** The parts held, by name; those of another version of the app only show until the next pull. */
    private var parts: Map<String, SyncPartDto> = emptyMap()

    /** What of [parts] the server need not send again. */
    private var current: Set<String> = emptySet()

    /** The files of parts this version wrote or found; one that failed to be written is not among them. */
    private val onDisk = HashSet<String>()

    /** The index as this start wrote or read it; null when it has to be written. */
    private var written: Map<String, String>? = null

    /** [parts] put together; the same objects as long as what they were made of is the same. */
    private var synced: SyncedWorld? = null

    /** The facts as read: never a [ServerWorld] made of them, which would keep the land of its time in memory. */
    private var claimFacts: ClaimFacts? = null
    private val mutableState = MutableStateFlow(ServerWorld.UNKNOWN)

    /** The world as of the last sync; [ServerWorld.UNKNOWN] before the first one. */
    val state: StateFlow<ServerWorld> = mutableState.asStateFlow()

    private val mutableScores = MutableStateFlow<ScoresDto?>(null)

    /** The standings as of the last sync, apart from [state] as they change every minute; null before the first one. */
    val scores: StateFlow<ScoresDto?> = mutableScores.asStateFlow()

    private val mutableReactions = MutableStateFlow<List<PhotoReactionsDto>?>(null)

    /**
     * The reactions to landmark photos (rule 47) as of the last sync, with those the server answered to my own taps
     * since ([reacted]); null before the first one and from a server that knows none.
     */
    val reactions: StateFlow<List<PhotoReactionsDto>?> = mutableReactions.asStateFlow()

    /**
     * The answers to my taps no pull asked for after them has brought yet, by picture. They only show with a world, so
     * those of before a [reset] never do: the pull that brings the next world drops them.
     */
    private val answered = LinkedHashMap<String, PhotoReactionsDto>()

    /** The server took my reaction: [answer] is what the picture has now. A sync under way may not know it yet. */
    @Synchronized
    fun reacted(answer: PhotoReactionsDto) {
        answered[answer.pictureId] = answer
        showReactions()
    }

    private fun showReactions() {
        val told = synced?.reactions
        mutableReactions.value = told?.let { all -> all.filter { it.pictureId !in answered } + answered.values }
    }

    /** Reads what the last sync left, once. */
    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        val index = readFile(INDEX, indexSerializer) ?: return
        val saved =
            index
                .filter { (name, tag) -> SyncParts.isName(name) && SyncParts.isName(tag) }
                .mapNotNull { (name, tag) ->
                    val saved = readFile(fileOf(name, tag), SavedPart.serializer())
                    saved?.takeIf { it.part.tag == tag }?.let { name to it }
                }
        val held = saved.associate { (name, it) -> name to it.part }
        try {
            // A part missing: nothing shows without it, but the others need not be sent again
            if (index.keys == held.keys) {
                val world = SyncParts.world(held)
                show(worldOf(ServerWorld.UNKNOWN, world), world)
            }
        } catch (e: RuntimeException) {
            // Read, but no world comes of it: as if nothing was kept, the next pull asks for all of it
            logWarn(TAG, "The world kept makes no sense", e)
            show(null, null)
            return
        }
        parts = held
        current = saved.filter { it.second.version == appVersion }.mapTo(HashSet()) { it.first }
        written = index
        current.mapTo(onDisk) { fileOf(it, held.getValue(it).tag) }
    }

    /**
     * Asks the server for what changed and publishes it at once: the map, the lists and the notices are all of one
     * moment. An [ApiError] changes nothing. The land lost ([withLost]) is only for the map on screen; when it is not
     * asked for the one before stays.
     */
    fun pull(
        api: GebitesApi,
        withLost: Boolean,
    ) {
        load()
        val request = SyncRequest(parts.filterKeys { it in current }.mapValues { it.value.tag }, withLost)
        // What was answered before this pull asked is in what it gets; an answer from then on may not be
        val known = synchronized(this) { answered.toMap() }
        val answer = api.sync(request)
        val next =
            SyncParts.merge(parts, request, answer)
                ?: throw ApiError.Network(IOException("The answer has parts that are not held"))
        // Before anything is kept: an answer no world comes of fails this sync and is asked for again
        val nextSynced =
            shareWith(synced, SyncParts.world(next) ?: throw ApiError.Network(IOException("The answer is no world")))
        val world = worldOf(state.value, nextSynced)
        save(next, answer.parts.keys + current)
        synchronized(this) {
            // The land lost of another version stays, but is asked for again when it is needed
            current = answer.parts.keys + (current intersect next.keys)
            parts = next
            known.forEach { (id, of) -> if (answered[id] === of) answered.remove(id) }
            show(world, nextSynced)
        }
        deleteClaimLog()
    }

    /** Forgets everything: another account's world is none of this one's. */
    @Synchronized
    @Throws(IOException::class)
    fun reset() {
        loaded = true
        // The index first: without it the parts are nothing
        val files = listOf(File(dir, INDEX)) + dir.listFiles().orEmpty().filter { it.name != INDEX }
        for (file in files) {
            if (file.exists() && !file.delete()) throw IOException("cannot delete $file")
        }
        parts = emptyMap()
        current = emptySet()
        onDisk.clear()
        written = null
        show(null, null)
    }

    private fun show(
        world: ServerWorld?,
        from: SyncedWorld?,
    ) {
        synced = from.takeIf { world != null }
        claimFacts = world?.facts
        mutableScores.value = synced?.scores
        showReactions()
        mutableState.value = world ?: ServerWorld.UNKNOWN
    }

    /** [next] with the objects of [old] for what is the same in both. */
    private fun shareWith(
        old: SyncedWorld?,
        next: SyncedWorld,
    ): SyncedWorld {
        if (old == null) return next
        return SyncedWorld(
            map = if (next.map == old.map) old.map else next.map,
            facts = if (next.facts == old.facts) old.facts else next.facts,
            scores = if (next.scores == old.scores) old.scores else next.scores,
            lost = if (next.lost == old.lost) old.lost else next.lost,
            reactions = if (next.reactions == old.reactions) old.reactions else next.reactions,
        )
    }

    /**
     * The world of [next], null without it. What is the same as [held] has keeps its objects; the world itself when
     * all of it is.
     */
    private fun worldOf(
        held: ServerWorld,
        next: SyncedWorld?,
    ): ServerWorld? {
        if (next == null) return null
        val from = synced
        val old = held.takeIf { it.known && from != null }
        val sameMap = old != null && next.map === from?.map
        val sameFacts = old != null && next.facts === from?.facts
        val sameLost = old != null && next.lost === from?.lost
        if (sameMap && sameFacts && sameLost) return old
        val m = next.map
        return ServerWorld(
            facts = claimFacts?.takeIf { sameFacts } ?: ClaimFacts.of(next.facts),
            lands = old?.lands?.takeIf { sameMap } ?: LandMap.of(m.lands, m.badges, m.atMs),
            landmarkHolders =
                m.holders.associate { it.landmarkId to LandmarkHolder(OwnerSet.of(it.owners), it.sinceMs) },
            landmarks = m.landmarks,
            players = m.players,
            lost = old?.lost?.takeIf { sameLost } ?: LandGeometry.of(next.lost?.polygons.orEmpty()),
            joinRequests = next.facts.joinRequests,
        )
    }

    /**
     * Writes the parts of [next] that are not [onDisk] ([own]: those of this version, the others are as they were
     * read), then the index, and only then deletes the files it no longer names: until then the last index still
     * makes up a whole world. What fails is written with the next sync.
     */
    private fun save(
        next: Map<String, SyncPartDto>,
        own: Set<String>,
    ) {
        try {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create $dir")
            for ((name, part) in next) {
                val file = fileOf(name, part.tag)
                if (name !in own || file in onDisk) continue
                write(file, SavedPart.serializer(), SavedPart(appVersion, part))
                onDisk += file
            }
            val index = next.mapValues { it.value.tag }
            if (index == written) return
            write(INDEX, indexSerializer, index)
            written = index
            keepOnly(index.map { (name, tag) -> fileOf(name, tag) } + INDEX)
        } catch (e: IOException) {
            logWarn(TAG, "The world is not kept", e)
            // Not piled up while saving fails: only what the index on disk or the next save can use stays
            val named = next.map { (name, part) -> fileOf(name, part.tag) }
            keepOnly(named + INDEX + written.orEmpty().map { (name, tag) -> fileOf(name, tag) })
        }
    }

    private fun keepOnly(files: Collection<String>) {
        val kept = files.toHashSet()
        dir.listFiles { f -> f.name !in kept }?.forEach { it.delete() }
        onDisk.retainAll(kept)
    }

    private fun <T> readFile(
        name: String,
        body: KSerializer<T>,
    ): T? {
        val file = File(dir, name)
        if (!file.isFile) return null
        return try {
            GebitesJson.decodeFromString(body, file.readText())
        } catch (e: IOException) {
            logWarn(TAG, "$name not read", e)
            null
        } catch (e: IllegalArgumentException) {
            // SerializationException included: fetched again
            logWarn(TAG, "$name not read", e)
            null
        }
    }

    private fun <T> write(
        name: String,
        body: KSerializer<T>,
        value: T,
    ) {
        val tmp = File(dir, "$name.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(body, value).toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(File(dir, name))) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }

    private fun fileOf(
        part: String,
        tag: String,
    ) = "$part.$tag.json"

    /**
     * The claim log earlier versions replayed on the phone, once this one has the world from the server. The server
     * has every claim: an older app installed again fetches them.
     */
    private fun deleteClaimLog() {
        filesDir.listFiles { f -> OLD_FILES.any { f.name.startsWith(it) } }?.forEach { it.delete() }
    }

    private companion object {
        const val TAG = "WorldStore"

        /** The tag of each part of the world, by name; written after them. The files of parts have dots. */
        const val INDEX = "index"
        val indexSerializer = MapSerializer(String.serializer(), String.serializer())
        val OLD_FILES = listOf("claims.json", "links.json", "world.snapshot")
    }
}
