package de.gebites.app.run

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimDto
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.Territory
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

private const val FILE_NAME = "claims.json"

/**
 * The claim log as published: the claims, a [territory] snapshot that later claims do not change, the effect of each
 * claim by seq, the area [timeline] (a copy, one entry per claim) for scoring, and a [version] that grows with each
 * change.
 */
class ClaimState(
    val claims: List<ClaimDto>,
    val territory: Territory,
    val effects: Map<Long, ClaimEffect>,
    val timeline: List<TimelineEntry>,
    val version: Long,
)

/**
 * The phone's copy of the server's claim log in `claims.json` under [filesDir]: claims are only ever appended as the
 * server hands them out ([append]), in seq order, and replayed with core into the territory. The phone never claims
 * itself (rule 7). Blocking; call it off the main thread.
 */
class ClaimLog(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(filesDir, FILE_NAME)
    private val serializer = ListSerializer(ClaimDto.serializer())
    private var loaded = false

    /** The file could neither be read nor moved aside: appending would overwrite it, so it fails. */
    private var broken = false
    private var claims: List<ClaimDto> = emptyList()
    private var world = World()
    private val mutableState =
        MutableStateFlow(ClaimState(emptyList(), world.territory.snapshot(), emptyMap(), emptyList(), 0))
    val state: StateFlow<ClaimState> = mutableState.asStateFlow()

    /** The highest seq held; the next sync asks the server for claims after it. */
    val lastSeq: Long
        @Synchronized get() {
            load()
            return claims.lastOrNull()?.seq ?: 0
        }

    /** Reads and replays the log, once. An unreadable file is renamed aside (the next sync fetches it all again). */
    @Synchronized
    fun load() {
        if (loaded) return
        if (file.isFile) {
            try {
                val read = GebitesJson.decodeFromString(serializer, file.readText())
                val replayed = World.replay(read)
                claims = read.sortedBy { it.seq }
                world = replayed
                publish()
            } catch (_: IOException) {
                setAside()
            } catch (_: RuntimeException) {
                // Broken JSON, a seq out of order, or geometry JTS cannot handle
                setAside()
            }
        }
        loaded = true
    }

    private fun setAside() {
        broken = !file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
    }

    /**
     * Appends a page of the server's claims: those at or below [lastSeq] are dropped (already held), the rest are
     * written to the file once, then replayed and published.
     */
    @Synchronized
    @Throws(IOException::class)
    fun append(page: List<ClaimDto>) {
        load()
        if (broken) throw IOException("$file is unreadable and could not be moved aside")
        val last = claims.lastOrNull()?.seq ?: 0
        val fresh = page.filter { it.seq > last }.sortedBy { it.seq }.distinctBy { it.seq }
        if (fresh.isEmpty()) return
        write(claims + fresh)
        claims = claims + fresh
        fresh.forEach(world::apply)
        publish()
    }

    /**
     * Empties the log. With [backup] the file is kept as `claims-solo-<ms>.json` (the land of the M2/M3 solo log is
     * never silently deleted), else it is deleted.
     */
    @Synchronized
    @Throws(IOException::class)
    fun reset(backup: Boolean) {
        if (file.exists()) {
            val gone =
                if (backup) file.renameTo(File(file.parentFile, "claims-solo-${clock()}.json")) else file.delete()
            if (!gone) throw IOException("cannot move $file out of the way")
        }
        loaded = true
        broken = false
        claims = emptyList()
        world = World()
        publish()
    }

    private fun write(all: List<ClaimDto>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(serializer, all).toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot rename $tmp")
        }
    }

    private fun publish() {
        mutableState.value =
            ClaimState(
                claims,
                world.territory.snapshot(),
                world.effects.toMap(),
                world.timeline.toList(),
                mutableState.value.version + 1,
            )
    }
}
