package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.MS_PER_MINUTE
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.util.AffineTransformation
import java.util.IdentityHashMap
import kotlin.math.cos

/** Checkpoints kept whatever their size (see [CheckpointPolicy]). */
const val KEEP_NEWEST_CHECKPOINTS = 4

/** Metres per degree of latitude (and of longitude at the equator). */
private const val M_PER_DEGREE_LAT = 111_320.0

/** Lost land below this is a sliver along a border, not land taken. */
const val LOST_MIN_M2 = 200.0

/** Lost land that vanishes when shrunk by this much on every side (narrower than twice it) is a border strip. */
const val LOST_MIN_HALF_WIDTH_M = 2.0

/**
 * How a [World] keeps territory checkpoints for its [WorldHistory]: one every [every] applied claims, at most
 * [maxCount] of them holding at most [maxCoords] coordinates in all (a geometry shared by several counts once). Over
 * either limit older checkpoints are dropped, old ones before recent ones, so the spacing grows with age. The newest
 * [KEEP_NEWEST_CHECKPOINTS] (at most [maxCount]) always stay, even over [maxCoords], so recent states (the last week
 * for lost land) stay cheap. That only changes speed, never results.
 */
data class CheckpointPolicy(
    val every: Int = 8,
    val maxCount: Int = 128,
    val maxCoords: Int = 250_000,
) {
    init {
        require(every >= 1) { "checkpoints need a spacing of at least 1" }
        require(maxCount >= 1) { "checkpoints need room for at least 1" }
    }
}

/**
 * Who held a point or a landmark from claim [fromSeq] (accepted at [fromMs]) on. For a point, [lastSeq] is the latest
 * claim of that holding that covers it; for a landmark it is [fromSeq]. [untilSeq] and [untilMs] name the claim that
 * ended it, null while it still holds. A landmark's next holding may start later than the last one ended (nobody held
 * it in between).
 */
data class Holding(
    val owners: OwnerSet,
    val fromSeq: Long,
    val fromMs: Long,
    val lastSeq: Long,
    val untilSeq: Long? = null,
    val untilMs: Long? = null,
)

/** The territory after the first [index] applied claims. Never changed: users take a [Territory.snapshot]. */
internal class Checkpoint(
    val index: Int,
    val territory: Territory,
)

/**
 * The past of a [World]: its applied claims in order (retracted ones are not among them), so the territory after
 * any prefix can be rebuilt from the nearest checkpoint, and the owners of a point can be read from the claims that
 * cover it. Link events are settled as in the world, for the whole log. Immutable.
 */
class WorldHistory internal constructor(
    private val applied: List<ClaimDto>,
    private val envelopes: List<Envelope>,
    private val minutes: LongArray,
    private val jointTargets: Map<Long, JointTarget>,
    private val roots: Map<Long, Long>,
    private val checkpoints: List<Checkpoint>,
    private val landmarks: Map<String, List<Holding>> = emptyMap(),
    private val moved: Map<Long, List<Pair<OwnerSet, MultiPolygon>>> = emptyMap(),
) {
    /** The number of applied claims. */
    val size: Int get() = applied.size

    /** The seq of the claim applied as number [index] (from 0). */
    fun seqAt(index: Int): Long = applied[index].seq

    /** The claim applied as number [index], with its joint target, its group's root and the box of its land. */
    internal fun claimOf(index: Int): ClaimDto = applied[index]

    internal fun jointOf(index: Int): JointTarget? = jointTargets[applied[index].seq]

    internal fun rootOf(index: Int): Long? = roots[applied[index].seq]

    internal fun envelopeOf(index: Int): Envelope = envelopes[index]

    /** The number (from 0) the claim [seq] was applied as, so [territoryAt] it is the land just before it; -1 if not applied. */
    fun indexOf(seq: Long): Int = applied.binarySearch { it.seq.compareTo(seq) }.coerceAtLeast(-1)

    /**
     * How many applied claims have a seq of at most [seq], so [territoryAt] it is the land once claim [seq] showed,
     * also when [seq] itself was never applied (retracted) or lies beyond the last claim.
     */
    fun countUpTo(seq: Long): Int {
        val i = applied.binarySearch { it.seq.compareTo(seq) }
        return if (i >= 0) i + 1 else -(i + 1)
    }

    /** When the claim applied as number [index] (from 0) was accepted. */
    fun timeAt(index: Int): Long = applied[index].acceptedAtMs

    /** From when the claim applied as number [index] shows: its minute, clamped as in [indexAt]. */
    fun shownFrom(index: Int): Long = minutes[index] * MS_PER_MINUTE

    /**
     * How many claims show at [tMs]: those whose minute, clamped to never go back (as scoring does), is at or before
     * the minute of [tMs].
     */
    fun indexAt(tMs: Long): Int {
        val m = Math.floorDiv(tMs, MS_PER_MINUTE)
        var lo = 0
        var hi = minutes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (minutes[mid] <= m) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** A fresh territory after the first [index] claims: the nearest checkpoint, then the claims after it. */
    fun territoryAt(index: Int): Territory {
        require(index in 0..size) { "index $index outside 0..$size" }
        val start = checkpointAt(index)
        val t = start?.territory?.snapshot() ?: Territory()
        for (i in (start?.index ?: 0) until index) applyTo(t, i)
        return t
    }

    /**
     * The land claim [seq] moved by rule 33 (strips beside it, gaps nobody held, a joint claim's thin extra land),
     * together; empty for none. With the claim's own land it is the land the claim took.
     */
    fun movedLand(seq: Long): MultiPolygon {
        val list = moved[seq] ?: return Geo.EMPTY
        return list.singleOrNull()?.second ?: Geo.unionAll(list.map { it.second })
    }

    /** [own], the land of [claim]'s loop, with the land it moved by rule 33 ([movedLand]). */
    fun claimLand(
        claim: ClaimDto,
        own: MultiPolygon = GeoCodec.fromCoords(claim.coordinates),
    ): MultiPolygon {
        val extra = movedLand(claim.seq)
        return if (extra.isEmpty) own else Geo.union(own, extra)
    }

    /** A cursor to move a territory through the history step by step. */
    fun cursor(): TerritoryCursor = TerritoryCursor(this)

    /**
     * Who held the point ([lon], [lat]) among the first [upTo] claims, oldest first, consecutive equal owners merged.
     * The latest claim covering a point sets its owners: the claimer, or for a joint claim its owners when the point
     * lies in the group's land at the time. Land a claim moved by rule 33 (strips next to it, gaps nobody held, a joint
     * claim's thin extra land) counts as covered by it, with the owners it went to.
     */
    fun pointHistory(
        lon: Double,
        lat: Double,
        upTo: Int = size,
    ): List<Holding> {
        val pt = Geo.FACTORY.createPoint(Coordinate(lon, lat))
        val out = ArrayList<Holding>()
        for (i in 0 until minOf(upTo, size)) {
            if (!envelopes[i].covers(lon, lat)) continue
            val c = applied[i]
            // Land rule 33 moved goes to whom it moved to, in the claim or next to it
            val owners =
                moved[c.seq]?.firstOrNull { it.second.covers(pt) }?.first
                    ?: if (parse(c).covers(pt)) ownersAt(c, pt) else continue
            val last = out.lastOrNull()
            if (last != null && last.owners == owners) {
                out[out.size - 1] = last.copy(lastSeq = c.seq)
            } else {
                if (last != null) out[out.size - 1] = last.copy(untilSeq = c.seq, untilMs = c.acceptedAtMs)
                out += Holding(owners, c.seq, c.acceptedAtMs, c.seq)
            }
        }
        return out
    }

    /** The ids of the landmarks the world was replayed with: only these have [landmarkHoldings]. */
    val landmarkIds: Set<String> get() = landmarks.keys

    /**
     * Who held landmark [id] among the first [upTo] claims, oldest first, by the rule of [World]: kept by the world
     * as it replayed, so empty for a landmark it was not replayed with. A holding that ended after those claims is
     * open.
     */
    fun landmarkHoldings(
        id: String,
        upTo: Int = size,
    ): List<Holding> {
        val all = landmarks[id].orEmpty()
        if (upTo >= size) return all
        if (upTo <= 0) return emptyList()
        val last = seqAt(upTo - 1)
        return all
            .filter { it.fromSeq <= last }
            .map { if (it.untilSeq != null && it.untilSeq > last) it.copy(untilSeq = null, untilMs = null) else it }
    }

    /**
     * The land [me] held at some time from [sinceMs] on but no longer holds in [now] nor in [alsoMine] (such as runs
     * not uploaded yet), without slivers: polygons below [minM2] or narrower than twice [minHalfWidthM]. Held: my land
     * as of [sinceMs] (see [indexAt]), each claim of mine after it, and the shared part of each joint claim after it
     * that made me an owner.
     */
    fun lostLand(
        me: String,
        sinceMs: Long,
        now: Territory,
        alsoMine: List<Geometry> = emptyList(),
        minM2: Double = LOST_MIN_M2,
        minHalfWidthM: Double = LOST_MIN_HALF_WIDTH_M,
    ): MultiPolygon {
        val from = indexAt(sinceMs)
        val held = ArrayList<Geometry>()
        territoryAt(from).byOwner.forEach { (owners, land) -> if (me in owners) held += land }
        for (i in from until size) {
            val c = applied[i]
            val joint = jointTargets[c.seq]
            when {
                c.playerId == me -> held += parse(c)
                joint != null && me in joint.owners -> held += Geo.intersection(parse(c), joint.union)
            }
            moved[c.seq]?.forEach { (owners, land) -> if (me in owners) held += land }
        }
        if (held.isEmpty()) return Geo.EMPTY
        val mine =
            now.byOwner
                .filterKeys { me in it }
                .values
                .toList()
        val lost = Geo.difference(Geo.unionAll(held), Geo.unionAll(mine + alsoMine))
        return withoutSlivers(lost, minM2, minHalfWidthM)
    }

    /** How many claims [territoryAt] ([index]) applies after its checkpoint. */
    internal fun replayCost(index: Int): Int = index - (checkpointAt(index)?.index ?: 0)

    private fun ownersAt(
        c: ClaimDto,
        pt: Geometry,
    ): OwnerSet = jointTargets[c.seq]?.takeIf { it.union.covers(pt) }?.owners ?: OwnerSet.solo(c.playerId)

    /** The latest checkpoint at or before [index], or null for the start. */
    internal fun checkpointAt(index: Int): Checkpoint? {
        var lo = 0
        var hi = checkpoints.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (checkpoints[mid].index <= index) lo = mid + 1 else hi = mid
        }
        return checkpoints.getOrNull(lo - 1)
    }

    /** Applies claim number [i] to [t] with the same arguments the world used. */
    internal fun applyTo(
        t: Territory,
        i: Int,
    ) {
        val c = applied[i]
        val joint = jointTargets[c.seq]
        t.apply(c.seq, c.playerId, parse(c), joint, joint?.let { roots[c.seq] }, c.acceptedAtMs)
    }

    private fun parse(c: ClaimDto): MultiPolygon = GeoCodec.fromCoords(c.coordinates)

    companion object {
        val EMPTY = WorldHistory(emptyList(), emptyList(), LongArray(0), emptyMap(), emptyMap(), emptyList())
    }
}

/**
 * Moves one territory through a [WorldHistory]: [seek] sets a target, each [step] applies one claim toward it, so a
 * caller can yield between steps. Not thread-safe.
 */
class TerritoryCursor internal constructor(
    private val history: WorldHistory,
) {
    private var territory = Territory()

    /** How many claims the territory holds now. */
    var index: Int = 0
        private set

    /** Where [step] goes. */
    var target: Int = 0
        private set

    /**
     * Prepares to reach [target]: goes on from here when that takes no more claims than from the nearest checkpoint,
     * else restarts from that checkpoint (a snapshot copy).
     */
    fun seek(target: Int) {
        require(target in 0..history.size) { "target $target outside 0..${history.size}" }
        this.target = target
        val start = history.checkpointAt(target)
        val startIndex = start?.index ?: 0
        if (index <= target && target - index <= target - startIndex) return
        territory = start?.territory?.snapshot() ?: Territory()
        index = startIndex
    }

    /** Applies the next claim toward the target; false when already there. */
    fun step(): Boolean {
        if (index >= target) return false
        history.applyTo(territory, index)
        index++
        return true
    }

    /** Applies claim number [index] and returns the territory itself after it, for reading before the next move. */
    internal fun applyNext(): Territory {
        history.applyTo(territory, index)
        index++
        return territory
    }

    /** The land by owner set at [index]; for reading before the next [seek] or [step]. */
    val byOwner: Map<OwnerSet, MultiPolygon> get() = territory.byOwner

    /** The territory at [index], a copy later steps do not change. */
    fun snapshot(): Territory = territory.snapshot()
}

/** Keeps a world's applied claims and checkpoints by [policy] (see [CheckpointPolicy]). */
internal class CheckpointKeeper(
    private val policy: CheckpointPolicy,
) {
    private val applied = ArrayList<ClaimDto>()
    private val envelopes = ArrayList<Envelope>()
    private val jointTargets = HashMap<Long, JointTarget>()
    private val moved = HashMap<Long, List<Pair<OwnerSet, MultiPolygon>>>()
    private val checkpoints = ArrayList<Checkpoint>()
    private val refs = IdentityHashMap<MultiPolygon, Int>()
    private var coords = 0L

    /**
     * Records claim [c] (parsed as [g], joint by [joint]) just applied to [territory], which moved [moved] by rule 33
     * (see [Territory.lastMoved]).
     */
    fun add(
        c: ClaimDto,
        g: MultiPolygon,
        joint: JointTarget?,
        territory: Territory,
        moved: List<Pair<OwnerSet, MultiPolygon>> = emptyList(),
    ) {
        applied += c
        val envelope = Envelope(g.envelopeInternal)
        for ((_, land) in moved) envelope.expandToInclude(land.envelopeInternal)
        envelopes += envelope
        if (joint != null) jointTargets[c.seq] = joint
        if (moved.isNotEmpty()) this.moved[c.seq] = moved
        if (applied.size % policy.every != 0) return
        val cp = Checkpoint(applied.size, territory.snapshot())
        checkpoints += cp
        count(cp, +1)
        val keep = minOf(KEEP_NEWEST_CHECKPOINTS, policy.maxCount)
        while (checkpoints.size > keep && (checkpoints.size > policy.maxCount || coords > policy.maxCoords)) thin(keep)
    }

    /** Takes over what [from] keeps; only for a keeper that is still empty. */
    fun take(from: CheckpointKeeper) {
        check(applied.isEmpty() && checkpoints.isEmpty()) { "only an empty keeper takes over" }
        applied += from.applied
        envelopes += from.envelopes
        jointTargets += from.jointTargets
        moved += from.moved
        checkpoints += from.checkpoints
        refs += from.refs
        coords = from.coords
    }

    /**
     * Drops one checkpoint other than the [keep] newest: the one whose gap after dropping, relative to its age
     * (claims since it), is smallest, the oldest on a tie. So gaps grow with age and recent states stay cheap.
     */
    private fun thin(keep: Int) {
        val newest = checkpoints.last().index
        var best = 0
        var bestScore = Double.MAX_VALUE
        for (k in 0 until checkpoints.size - keep) {
            val before = if (k == 0) 0 else checkpoints[k - 1].index
            val gap = checkpoints[k + 1].index - before
            val score = gap.toDouble() / (newest - checkpoints[k].index)
            if (score < bestScore) {
                bestScore = score
                best = k
            }
        }
        count(checkpoints.removeAt(best), -1)
    }

    private fun count(
        cp: Checkpoint,
        by: Int,
    ) {
        // The land by owner set, and the same land again by claim (the pieces)
        val lands =
            cp.territory.byOwner.values
                .asSequence() +
                cp.territory.pieces
                    .asSequence()
                    .map { it.land }
        for (land in lands) {
            val before = refs[land] ?: 0
            val after = before + by
            if (after == 0) refs.remove(land) else refs[land] = after
            if (before == 0) coords += land.numPoints
            if (after == 0) coords -= land.numPoints
        }
    }

    /**
     * Writes what replay built here and the claims do not give again: each claim's envelope, the joint targets, the
     * land rule 33 moved and the checkpoints. The claims themselves stay with the log.
     */
    fun write(out: SnapshotWriter) {
        out.count(envelopes.size)
        envelopes.forEach(out::envelope)
        out.sorted(jointTargets) { seq, target ->
            out.long(seq)
            out.owners(target.owners)
            out.geometry(target.union)
        }
        out.sorted(moved) { seq, list ->
            out.long(seq)
            out.count(list.size)
            for ((owners, land) in list) {
                out.owners(owners)
                out.geometry(land)
            }
        }
        out.count(checkpoints.size)
        for (cp in checkpoints) {
            out.count(cp.index)
            cp.territory.write(out)
        }
    }

    /**
     * Takes what [write] wrote, for the applied claims [claims] in order; only for a keeper that is still empty. The
     * coordinates the checkpoints hold are counted again as [add] counts them, each geometry once.
     */
    fun read(
        input: SnapshotReader,
        claims: List<ClaimDto>,
    ) {
        check(applied.isEmpty() && checkpoints.isEmpty()) { "only an empty keeper is read into" }
        applied += claims
        input.expect(input.count() == applied.size) { "envelopes for other claims" }
        repeat(applied.size) { envelopes += input.envelope() }
        repeat(input.count()) { jointTargets[input.long()] = JointTarget(input.owners(), input.geometry()) }
        repeat(input.count()) {
            val seq = input.long()
            moved[seq] = List(input.count()) { input.owners() to input.geometry() }
        }
        repeat(input.count()) {
            val cp = Checkpoint(input.number(), Territory().also { it.read(input) })
            val after = checkpoints.lastOrNull()?.index ?: 0
            input.expect(cp.index > after && cp.index <= applied.size && cp.index % policy.every == 0) {
                "a checkpoint after ${cp.index} claims"
            }
            checkpoints += cp
            count(cp, +1)
        }
    }

    fun history(
        roots: Map<Long, Long>,
        landmarks: Map<String, List<Holding>>,
    ): WorldHistory {
        val minutes = LongArray(applied.size)
        var last = Long.MIN_VALUE
        for (i in applied.indices) {
            last = maxOf(last, Math.floorDiv(applied[i].acceptedAtMs, MS_PER_MINUTE))
            minutes[i] = last
        }
        return WorldHistory(
            applied.toList(),
            envelopes.toList(),
            minutes,
            HashMap(jointTargets),
            roots,
            checkpoints.toList(),
            landmarks,
            HashMap(moved),
        )
    }
}

/** The polygons of [land] that are no slivers: at least [minM2] and nowhere only narrower than twice [minHalfWidthM]. */
fun withoutSlivers(
    land: MultiPolygon,
    minM2: Double = LOST_MIN_M2,
    minHalfWidthM: Double = LOST_MIN_HALF_WIDTH_M,
): MultiPolygon {
    val kept =
        (0 until land.numGeometries)
            .map { land.getGeometryN(it) as Polygon }
            .filter { Areas.m2(it) >= minM2 && wideEnough(it, minHalfWidthM) }
    return if (kept.size == land.numGeometries) land else Geo.FACTORY.createMultiPolygon(kept.toTypedArray())
}

/** Whether [p] keeps some area when shrunk by [halfWidthM] on every side (in a local metric frame). */
private fun wideEnough(
    p: Polygon,
    halfWidthM: Double,
): Boolean {
    if (halfWidthM <= 0) return true
    val centre = p.envelopeInternal.centre()
    // Degrees of longitude to the length of degrees of latitude, so the buffer is round on the ground
    val scale = cos(Math.toRadians(centre.y))
    val local = AffineTransformation.scaleInstance(scale, 1.0).transform(p)
    return !local.buffer(-halfWidthM / M_PER_DEGREE_LAT).isEmpty
}
