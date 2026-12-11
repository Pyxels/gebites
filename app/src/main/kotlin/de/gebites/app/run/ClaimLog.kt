package de.gebites.app.run

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.ReplayInputs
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

/** The most claims the world takes before its snapshot is saved again, whatever else saves it. */
private const val SNAPSHOT_EVERY = 256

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
 * A claim or link event of the server that the phone cannot replay ([cause] says why): the log took none of it, so
 * the next sync asks for the same again. An [IOException], as a file that cannot be written is: either way the log
 * did not take what the server sent, and whoever pulls into the log handles both the same.
 */
class ReplayFailedException(
    message: String,
    cause: RuntimeException,
) : IOException(message, cause)

/**
 * The phone's copy of the server's claim log in `claims.json` under [filesDir]: claims are only ever appended as the
 * server hands them out ([append]), in seq order, and replayed with core into the territory. The phone never claims
 * itself (rule 7). The link events (disputes and joins of joint runs, deleted runs) live in `links.json`
 * ([addLinkEvents]); they change the past, so a new one replays everything. The approved [landmarks] (kept with the
 * sync data) add to the scores: the log replays with them, and again when they change ([refreshLandmarks]; a replay
 * for link events takes them along). Blocking; call it off the main thread.
 *
 * The files only ever hold what the world took: a claim is applied before it is written, link events are replayed
 * before they are written. So the world and the published state are always the replay of what is held, [lastSeq] and
 * [lastLinkSeq] never pass a claim or event the phone could not replay, and the next sync asks for it again.
 *
 * Replaying a long log takes long, and the log only grows. So the world is kept in the [snapshot] file too, and a
 * start takes it from there and applies only the claims that came after ([WorldSnapshotFile]). The file is saved
 * when a start or new link events or landmarks built a world it does not hold, at the latest every [SNAPSHOT_EVERY]
 * claims, and when asked ([saveSnapshot], at the end of each sync). It never decides anything: it is taken only when
 * it is the snapshot of exactly the claims, link events and landmarks held (anything else replays in full), and
 * whether it can be saved or deleted changes nothing here.
 */
class ClaimLog(
    filesDir: File,
    private val landmarks: () -> List<LandmarkPoint> = { emptyList() },
    /** Replays the log anew with landmarks; a seam for tests of a replay that fails. */
    private val replay: (List<ClaimDto>, List<LinkEventDto>, List<LandmarkPoint>) -> World = { c, l, p ->
        World.replay(c, l, CHECKPOINTS, p)
    },
    /** Where the world is kept between starts; null: nowhere, and every start replays the whole log. */
    private val snapshot: WorldSnapshotFile? = null,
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

    /** How many of the claims the world took the [snapshot] file lacks: all of them after a replay of the whole log. */
    private var unsaved = 0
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
     * Reads the log and builds its world, once: from the snapshot and the claims after it, or by replaying it all;
     * a world the snapshot file does not hold is saved to it, so the next start has less to do. An unreadable file, or
     * one that does not replay, is renamed aside (the next sync fetches it all again); an unreadable `links.json` too,
     * and the claims replay without it until the sync brings the events back.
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
                claims = GebitesJson.decodeFromString(serializer, file.readText()).sortedBy { it.seq }
            } catch (_: IOException) {
                setAside()
            } catch (_: RuntimeException) {
                // Broken JSON
                setAside()
            }
        }
        replayHeld()
        if (claims.isNotEmpty() || links.isNotEmpty() || scored.isNotEmpty()) publish()
        loaded = true
        save()
    }

    /**
     * The world anew from exactly what is held: the claims, the link events and the landmarks it was last built with.
     * From the snapshot when it is one of these (see [restoreHeld]), else replayed from the first claim. Claims that
     * do not replay (a seq twice, geometry JTS cannot handle) are set aside as an unreadable file is, and the world
     * starts without them. Not published, and not saved as the next snapshot: that is the caller's or the next
     * [saveSnapshot]'s.
     */
    private fun replayHeld() {
        if (claims.isNotEmpty()) {
            if (restoreHeld()) return
            try {
                world = World.replay(claims, links, CHECKPOINTS, scored)
                unsaved = claims.size
                return
            } catch (_: RuntimeException) {
                setAside()
                claims = emptyList()
            }
        }
        // Without claims the world still needs the events, for the claims appended later
        world = World.replay(emptyList(), links, CHECKPOINTS, scored)
        // And no snapshot: one left behind is of claims set aside, or of a claims file that is gone
        unsaved = 0
        snapshot?.delete()
    }

    /**
     * Takes the world from the snapshot file and applies the held claims after it; false when there is no snapshot of
     * what is held (the file then deletes it), or one of those claims does not apply (the replay of the whole log
     * then says what becomes of the log). The result is the replay of what is held, as [WorldSnapshotFile] holds a
     * world only for exactly the claims, link events and landmarks it was replayed from.
     */
    private fun restoreHeld(): Boolean {
        val hit = snapshot?.restore(inputs()) ?: return false
        try {
            hit.tail.forEach(hit.world::apply)
        } catch (_: RuntimeException) {
            return false
        }
        world = hit.world
        unsaved = hit.tail.size
        return true
    }

    /** What [world] is the replay of. */
    private fun inputs() = ReplayInputs(claims, links, CHECKPOINTS, scored)

    /**
     * Saves the world as the snapshot for the next start, unless the file holds it already. For whoever knows a good
     * moment (the end of a sync): the log itself saves only at its start, after a replay for new link events or
     * landmarks, and every [SNAPSHOT_EVERY] claims. Never throws; a save that fails is tried again the next time.
     */
    @Synchronized
    fun saveSnapshot() {
        if (loaded) save()
    }

    private fun save() {
        if (snapshot == null || unsaved == 0 || claims.isEmpty()) return
        if (snapshot.save(world, inputs())) unsaved = 0
    }

    private fun setAside() {
        broken = !moveAside(file)
    }

    private fun setLinksAside() {
        links = emptyList()
        if (!moveAside(linksFile)) linksFile.delete()
    }

    /**
     * Renames [target] to `<name>.corrupt-<ms>`; false when that failed. Only this newest copy is kept: older ones of
     * the same file are deleted, so a file set aside again and again never fills the phone.
     */
    private fun moveAside(target: File): Boolean {
        val prefix = "${target.name}.corrupt-"
        val copy = File(target.parentFile, prefix + clock())
        if (!target.renameTo(copy)) return false
        target.parentFile
            ?.listFiles { _, name -> name.startsWith(prefix) && name != copy.name }
            ?.forEach { it.delete() }
        return true
    }

    /**
     * Appends a page of the server's claims: those at or below [lastSeq] are dropped (already held), the rest are
     * applied to the world one by one (without the land of those retracted by an event held already), then written to
     * the file once and published.
     *
     * A claim that does not apply ends the page with a [ReplayFailedException]: the claims before it are kept, it and
     * those after it are not, so [lastSeq] stays before it and the next sync asks for it again. When the file cannot
     * be written nothing of the page is kept. Either way the world is replayed from what is held, so it is never left
     * partly applied or ahead of the file.
     */
    @Synchronized
    @Throws(IOException::class)
    fun append(page: List<ClaimDto>) {
        load()
        if (broken) throw IOException("$file is unreadable and could not be moved aside")
        val held = claims
        val last = held.lastOrNull()?.seq ?: 0
        val gone = LinkEvents.retracted(links)
        val fresh =
            page
                .filter { it.seq > last }
                .sortedBy { it.seq }
                .distinctBy { it.seq }
                .map { blankIf(it, gone) }
        if (fresh.isEmpty()) return
        // Applied before anything is written: a claim in the file is one the next sync no longer asks for
        val applied = ArrayList<ClaimDto>(fresh.size)
        var failure: IOException? = null
        try {
            for (c in fresh) {
                world.apply(c)
                applied += c
            }
        } catch (e: RuntimeException) {
            // Geometry JTS cannot handle, a claim over the size limits, a replay this app version gets wrong
            failure = ReplayFailedException("claim ${fresh[applied.size].seq} does not apply", e)
        }
        if (applied.isNotEmpty()) {
            try {
                write(file, serializer, held + applied)
                claims = held + applied
            } catch (e: IOException) {
                failure = e
            }
        }
        if (failure != null) {
            // The world is partly applied (the claim that threw) or ahead of the file (the write): anew from what is
            // held. Published only when claims were kept: otherwise the published state is that replay already, and
            // a claim that fails at every sync would have every reader of the state work again each time
            replayHeld()
            if (claims !== held) publish()
            throw failure
        }
        unsaved += applied.size
        publish()
        // A long catch-up (a new phone, weeks away) is not all replayed again when the app dies in the middle of it
        if (unsaved >= SNAPSHOT_EVERY) save()
    }

    /**
     * Adds the server's link events: those already held (by seq) are dropped, with the rest the whole log is replayed
     * from the start (an event changes the past, so no snapshot helps), then they are written and the replay is
     * published. An event for a claim not held yet is kept and applies when the claim arrives. A retracted claim's
     * land is dropped from the file (see [append]).
     *
     * A replay that throws ends in a [ReplayFailedException] and leaves the files, the log and the published state as
     * they were: [lastLinkSeq] stays, and the next sync asks for the same events again.
     */
    @Synchronized
    @Throws(IOException::class)
    fun addLinkEvents(events: List<LinkEventDto>) {
        load()
        val known = links.mapTo(HashSet()) { it.seq }
        val fresh = events.filter { it.seq !in known }.distinctBy { it.seq }
        if (fresh.isEmpty()) return
        val all = (links + fresh).sortedBy { it.seq }
        val held = claims
        val gone = LinkEvents.retracted(all)
        val blanked = held.map { blankIf(it, gone) }
        // Replayed before anything is written: events in the file are events the next sync no longer asks for. With
        // the landmarks as they are now, so a sync that brings both replays once; they are taken with the replay
        val next = landmarks()
        val replayed =
            try {
                replay(blanked, all, next)
            } catch (e: RuntimeException) {
                throw ReplayFailedException("the log does not replay with link events ${fresh.map { it.seq }}", e)
            }
        try {
            // A deleted run's land is nobody's business any more: kept here without it, as the server serves it.
            // First, so a failure in between leaves the claim marked (skipped) rather than readable
            if (blanked != held) {
                write(file, serializer, blanked)
                claims = blanked
            }
            write(linksFile, linksSerializer, all)
        } catch (e: IOException) {
            // In between: the claims are held without the land, the events are not. The world as that replays
            if (claims !== held) {
                replayHeld()
                publish()
            }
            throw e
        }
        links = all
        world = replayed
        scored = next
        unsaved = claims.size
        publish()
        save()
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
        unsaved = claims.size
        publish()
        save()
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
        unsaved = 0
        snapshot?.delete()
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
