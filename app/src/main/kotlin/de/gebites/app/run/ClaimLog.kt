package de.gebites.app.run

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.Territory
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import de.gebites.core.territory.WorldHistory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

private const val FILE_NAME = "claims.json"
private const val LINKS_FILE_NAME = "links.json"

/**
 * The claim log as published: the claims, a [territory] snapshot that later claims do not change, the effect of each
 * claim by seq, the area [timeline] (a copy, one entry per claim and per landmark approval, the landmark bonus
 * included) for scoring, and a [version] that grows with each change. Joint runs: the [links] events held, the
 * [groups] (root seq to member seqs) and when each member was [linkedAt]. Deleted runs: their [retracted] claims.
 * The [history] rebuilds any past state and a point's owners. [landmarkHolders] holds who holds each approved landmark
 * (by id) now, as scoring counts it, of the approved landmarks the log was replayed with ([landmarkIds]).
 */
class ClaimState(
    val claims: List<ClaimDto>,
    val territory: Territory,
    val effects: Map<Long, ClaimEffect>,
    val timeline: List<TimelineEntry>,
    val version: Long,
    val links: List<LinkEventDto> = emptyList(),
    val groups: Map<Long, List<Long>> = emptyMap(),
    val linkedAt: Map<Long, Long> = emptyMap(),
    /** The claims of runs their owner deleted: still in [claims], but replay skips them. */
    val retracted: Set<Long> = emptySet(),
    val history: WorldHistory = WorldHistory.EMPTY,
    val landmarkHolders: Map<String, LandmarkHolder> = emptyMap(),
    val landmarkIds: Set<String> = emptySet(),
) {
    /** The claims by seq. */
    val claimsBySeq: Map<Long, ClaimDto> by lazy { claims.associateBy { it.seq } }

    /**
     * The closing claims ([ClaimDto.closing], rule 21) by run id, retracted ones included: callers check the player
     * and [retracted].
     */
    val closingByRun: Map<String, ClaimDto> by lazy { claims.filter { it.closing }.associateBy { it.runId } }

    private val roots: Map<Long, Long> by lazy {
        groups.entries.flatMap { (root, members) -> members.map { it to root } }.toMap()
    }

    /** The group root of claim [seq] as replayed: [seq] itself unless it is a joint member. */
    fun rootOf(seq: Long): Long = roots[seq] ?: seq
}

/**
 * The phone's copy of the server's claim log in `claims.json` under [filesDir]: claims are only ever appended as the
 * server hands them out ([append]), in seq order, and replayed with core into the territory. The phone never claims
 * itself (rule 7). The link events (disputes and joins of joint runs, deleted runs) live in `links.json`
 * ([addLinkEvents]); they change the past, so a new one replays everything. The approved [landmarks] (kept with the
 * sync data) add to the scores: the log replays with them, and again when they change ([refreshLandmarks]; a replay
 * for link events takes them along). Blocking; call it off the main thread.
 */
class ClaimLog(
    filesDir: File,
    private val landmarks: () -> List<LandmarkPoint> = { emptyList() },
    /** Replays the log anew with landmarks; a seam for tests of a replay that fails. */
    private val replay: (List<ClaimDto>, List<LinkEventDto>, List<LandmarkPoint>) -> World = { c, l, p ->
        World.replay(c, l, CHECKPOINTS, p)
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(filesDir, FILE_NAME)
    private val linksFile = File(filesDir, LINKS_FILE_NAME)
    private val serializer = ListSerializer(ClaimDto.serializer())
    private val linksSerializer = ListSerializer(LinkEventDto.serializer())
    private var loaded = false

    /** The file could neither be read nor moved aside: appending would overwrite it, so it fails. */
    private var broken = false
    private var claims: List<ClaimDto> = emptyList()
    private var links: List<LinkEventDto> = emptyList()

    /** The approved landmarks the world was built with. */
    private var scored: List<LandmarkPoint> = emptyList()
    private var world = newWorld()
    private val mutableState =
        MutableStateFlow(ClaimState(emptyList(), world.territory.snapshot(), emptyMap(), emptyList(), 0))
    val state: StateFlow<ClaimState> = mutableState.asStateFlow()

    /** The highest seq held; the next sync asks the server for claims after it. */
    val lastSeq: Long
        @Synchronized get() {
            load()
            return claims.lastOrNull()?.seq ?: 0
        }

    /** The highest link event seq held; the next sync asks for the events after it. */
    val lastLinkSeq: Long
        @Synchronized get() {
            load()
            return links.lastOrNull()?.seq ?: 0
        }

    /**
     * Reads and replays the log, once. An unreadable file is renamed aside (the next sync fetches it all again); an
     * unreadable `links.json` too, and the claims replay without it until the sync brings the events back.
     */
    @Synchronized
    fun load() {
        if (loaded) return
        scored = landmarks()
        if (linksFile.isFile) {
            try {
                links = GebitesJson.decodeFromString(linksSerializer, linksFile.readText()).sortedBy { it.seq }
            } catch (_: IOException) {
                setLinksAside()
            } catch (_: RuntimeException) {
                setLinksAside()
            }
        }
        if (file.isFile) {
            try {
                val read = GebitesJson.decodeFromString(serializer, file.readText())
                val replayed = World.replay(read, links, CHECKPOINTS, scored)
                claims = read.sortedBy { it.seq }
                world = replayed
            } catch (_: IOException) {
                setAside()
            } catch (_: RuntimeException) {
                // Broken JSON, a seq out of order, or geometry JTS cannot handle
                setAside()
            }
        }
        // Without claims the world still needs the events, for the claims appended later
        if (claims.isEmpty()) world = World.replay(emptyList(), links, CHECKPOINTS, scored)
        if (claims.isNotEmpty() || links.isNotEmpty() || scored.isNotEmpty()) publish()
        loaded = true
    }

    private fun setAside() {
        broken = !file.renameTo(File(file.parentFile, "$FILE_NAME.corrupt-${clock()}"))
    }

    private fun setLinksAside() {
        links = emptyList()
        if (!linksFile.renameTo(File(linksFile.parentFile, "$LINKS_FILE_NAME.corrupt-${clock()}"))) linksFile.delete()
    }

    /**
     * Appends a page of the server's claims: those at or below [lastSeq] are dropped (already held), the rest are
     * written to the file once (without the land of those retracted by an event held already), then replayed and
     * published.
     */
    @Synchronized
    @Throws(IOException::class)
    fun append(page: List<ClaimDto>) {
        load()
        if (broken) throw IOException("$file is unreadable and could not be moved aside")
        val last = claims.lastOrNull()?.seq ?: 0
        val gone = LinkEvents.retracted(links)
        val fresh =
            page
                .filter { it.seq > last }
                .sortedBy { it.seq }
                .distinctBy { it.seq }
                .map { blankIf(it, gone) }
        if (fresh.isEmpty()) return
        write(file, serializer, claims + fresh)
        claims = claims + fresh
        fresh.forEach(world::apply)
        publish()
    }

    /**
     * Adds the server's link events: those already held (by seq) are dropped, the rest are written, then the whole
     * log is replayed from the start (an event changes the past) and published. An event for a claim not held yet
     * is kept and applies when the claim arrives. A retracted claim's land is dropped from the file (see [append]).
     */
    @Synchronized
    @Throws(IOException::class)
    fun addLinkEvents(events: List<LinkEventDto>) {
        load()
        val known = links.mapTo(HashSet()) { it.seq }
        val fresh = events.filter { it.seq !in known }.distinctBy { it.seq }
        if (fresh.isEmpty()) return
        val all = (links + fresh).sortedBy { it.seq }
        // A deleted run's land is nobody's business any more: kept here without it, as the server serves it. First,
        // so a failure in between leaves the claim marked (skipped) rather than readable
        val gone = LinkEvents.retracted(all)
        val blanked = claims.map { blankIf(it, gone) }
        if (blanked != claims) {
            write(file, serializer, blanked)
            claims = blanked
        }
        write(linksFile, linksSerializer, all)
        links = all
        // The landmarks as they are now, so a sync that brings both replays once; taken only once the replay went
        // through, so a replay that throws is tried again by the next refresh
        val next = landmarks()
        world = replay(claims, links, next)
        scored = next
        publish()
    }

    /**
     * Takes the approved landmarks again: when they changed (a new approval), the whole log is replayed (an approval
     * changes the scores from its minute on, and the holders follow the land from the start) and published. A replay
     * that throws leaves the log as it was and is tried again at the next call.
     */
    @Synchronized
    fun refreshLandmarks() {
        load()
        val next = landmarks()
        if (next.toSet() == scored.toSet()) return
        // Taken only once the replay went through: one that throws is tried again next time
        world = replay(claims, links, next)
        scored = next
        publish()
    }

    /**
     * Empties the log. With [backup] the file is kept as `claims-solo-<ms>.json` (the land of the M2/M3 solo log is
     * never silently deleted), else it is deleted.
     */
    @Synchronized
    @Throws(IOException::class)
    fun reset(backup: Boolean) {
        val stamp = clock()
        if (file.exists()) {
            val gone = if (backup) file.renameTo(File(file.parentFile, "claims-solo-$stamp.json")) else file.delete()
            if (!gone) throw IOException("cannot move $file out of the way")
        }
        if (linksFile.exists()) {
            val gone =
                if (backup) linksFile.renameTo(File(file.parentFile, "links-solo-$stamp.json")) else linksFile.delete()
            if (!gone) throw IOException("cannot move $linksFile out of the way")
        }
        loaded = true
        broken = false
        claims = emptyList()
        links = emptyList()
        scored = landmarks()
        world = newWorld()
        publish()
    }

    /** [c] without its land (marked retracted) when its seq is in [gone]. */
    private fun blankIf(
        c: ClaimDto,
        gone: Set<Long>,
    ): ClaimDto = if (c.seq in gone && !c.retracted) c.copy(coordinates = emptyList(), retracted = true) else c

    private fun <T> write(
        target: File,
        serializer: kotlinx.serialization.KSerializer<T>,
        value: T,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(GebitesJson.encodeToString(serializer, value).toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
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
                links,
                world.groups.mapValues { it.value.toList() },
                world.groups.values
                    .flatten()
                    .mapNotNull { seq -> world.linkedAt(seq)?.let { seq to it } }
                    .toMap(),
                LinkEvents.retracted(links) + claims.filter { it.retracted }.map { it.seq },
                world.history(),
                world.landmarkHolders(),
                scored.mapTo(HashSet()) { it.id },
            )
    }

    private fun newWorld() = World(checkpoints = CHECKPOINTS, landmarks = scored)

    private companion object {
        /** The phone keeps territory checkpoints, for the land story and the timeline. */
        val CHECKPOINTS = CheckpointPolicy()
    }
}
