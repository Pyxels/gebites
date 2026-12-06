package de.gebites.app.run

import de.gebites.core.GebitesJson
import de.gebites.core.RecordedRun
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.LoopDetector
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

/** The player id of the local solo claim log (M2, M3); M4 replaces it with the server's. */
const val LOCAL_PLAYER_ID = "local"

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
 * The local solo claim log in `claims.json` under [filesDir]: one claim per saved run with a loop, in save order
 * (rule 7: accepted at save time). Replayed with core into the territory. Blocking; call it off the main thread.
 */
class ClaimLog(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(filesDir, FILE_NAME)
    private val serializer = ListSerializer(ClaimDto.serializer())
    private var loaded = false

    /** The file could neither be read nor moved aside: claiming would overwrite land, so it fails. */
    private var broken = false
    private var claims: List<ClaimDto> = emptyList()
    private var world = World()
    private val mutableState =
        MutableStateFlow(ClaimState(emptyList(), world.territory.snapshot(), emptyMap(), emptyList(), 0))
    val state: StateFlow<ClaimState> = mutableState.asStateFlow()

    /** Reads and replays the log, once. An unreadable file is renamed aside, never overwritten: it holds land. */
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

    /** Whether [runId] has been claimed already (an earlier stop got that far). */
    @Synchronized
    fun hasClaim(runId: String): Boolean {
        load()
        return claims.any { it.runId == runId }
    }

    private fun setAside() {
        broken = !file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
    }

    /**
     * Claims the land of [run]'s loops (final detection on the saved points) and returns the effect; null when the
     * run closed no loop. Idempotent per run id: a run claimed before returns its earlier effect.
     */
    @Synchronized
    @Throws(IOException::class)
    fun claimRun(run: RecordedRun): ClaimEffect? {
        load()
        if (broken) throw IOException("$file is unreadable and could not be moved aside")
        claims.firstOrNull { it.runId == run.id }?.let { return world.effects[it.seq] }
        val loops = LoopDetector.detect(run.points)
        if (loops.isEmpty()) return null
        val geometry = LoopDetector.claimGeometry(loops)
        val dto =
            ClaimDto(
                seq = (claims.lastOrNull()?.seq ?: 0) + 1,
                playerId = LOCAL_PLAYER_ID,
                runId = run.id,
                acceptedAtMs = clock(),
                coordinates = GeoCodec.toCoords(geometry),
            )
        write(claims + dto)
        claims = claims + dto
        val effect = world.apply(dto)
        publish()
        return effect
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
