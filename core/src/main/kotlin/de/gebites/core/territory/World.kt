package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.NearPoint
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LANDMARK_REACH_M
import de.gebites.core.landmark.LANDMARK_TAKE_M
import de.gebites.core.landmark.LandmarkPoint
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.prep.PreparedGeometryFactory
import java.util.TreeMap
import java.util.TreeSet

/**
 * How long a claim's takings are kept for a group it may become the root of (rule 32): a claim joins another synced
 * within 24 hours of it (rules 10 and 14), with room to spare.
 */
const val GROUP_STEAL_WINDOW_MS = 48 * 60 * 60_000L

/**
 * What a recent claim was paid the steal bonus for (rule 32): the land by the player it was taken from ([paid]), and
 * the index of its [entry] in the timeline, which changes with it.
 */
internal class StealRecord(
    val entry: Int,
    val paid: Map<String, MultiPolygon>,
)

/**
 * The land areas per player from [tMs] on: right after a claim accepted then, or at a landmark's approval. [bonusM2]
 * is the landmark bonus per player, in m² of land it scores like: [LANDMARK_M2] for each approved landmark the player
 * holds (each co-owner of co-owned land gets it in full). [areas] is land only.
 *
 * [land] is the same land by the claim minute it ages from and its co-owners ([Territory.earnings]), which scoring
 * ages (rule 30) and gives the group bonus (rule 31); null for a timeline made by hand, whose [areas] then earn in full.
 * [stealM2] is the land the claim of this entry took from other players, by its claimer (rule 32): the steal bonus,
 * paid once at this entry's minute.
 */
data class TimelineEntry(
    val tMs: Long,
    val areas: Map<String, Double>,
    val bonusM2: Map<String, Double> = emptyMap(),
    val land: Map<String, LandEarning>? = null,
    val stealM2: Map<String, Double> = emptyMap(),
)

/**
 * Who holds a landmark: [owners] (one player, or the co-owners of co-owned land) since [sinceMs], the later of the
 * claim that made them its holder and its approval.
 */
data class LandmarkHolder(
    val owners: OwnerSet,
    val sinceMs: Long,
) {
    companion object {
        /**
         * The holder of a landmark approved at [approvedAtMs] from its [holdings] (see
         * [WorldHistory.landmarkHoldings]): the last holding while it lasts, the same holder [World] sets; null when
         * nobody holds it.
         */
        fun of(
            holdings: List<Holding>,
            approvedAtMs: Long,
        ): LandmarkHolder? =
            holdings.lastOrNull()?.takeIf { it.untilSeq == null }?.let {
                LandmarkHolder(it.owners, maxOf(it.fromMs, approvedAtMs))
            }

        /**
         * The holder of a landmark approved at [approvedAtMs] once the claims up to seq [upToSeq] are applied (null:
         * none), from its [holdings] over a whole history (see [WorldHistory.landmarkHoldings]): the last holding begun
         * by then, found by binary search, unless it ended by then too, so one history serves every time. The same as
         * [of] on the holdings up to that claim.
         */
        fun at(
            holdings: List<Holding>,
            upToSeq: Long?,
            approvedAtMs: Long,
        ): LandmarkHolder? {
            if (upToSeq == null) return null
            var lo = 0
            var hi = holdings.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (holdings[mid].fromSeq <= upToSeq) lo = mid + 1 else hi = mid
            }
            val h = holdings.getOrNull(lo - 1) ?: return null
            if (h.untilSeq != null && h.untilSeq <= upToSeq) return null
            return LandmarkHolder(h.owners, maxOf(h.fromMs, approvedAtMs))
        }
    }
}

/**
 * The state after replaying the claim log: territory, the area timeline, the effect of each claim, and the groups of
 * joint runs.
 *
 * A claim's link target is its entry in [overrides] when it has one (null: solo), else its own
 * [ClaimDto.jointWith]. The target is followed to its group's root as the world stands when the claim is applied.
 * The claim is joint only when the target is a known earlier claim and the claim's player is not in that group yet;
 * otherwise it is solo. So replay is total and deterministic on any log. [joinedAtMs] holds the time of a manual join
 * per claim (see [linkedAt]).
 *
 * The [retracted] claims (runs their owner deleted), and claims marked [ClaimDto.retracted] (whose land the server no
 * longer hands out; their geometry is not read), are skipped entirely, as if they never existed: no territory, no
 * timeline entry, no effect, and a claim linked to one falls back to solo (its target is unknown). So the claim and
 * its `retract` event may arrive in either order.
 *
 * With a [checkpoints] policy the world also keeps what [history] needs: each applied claim with its envelope and
 * joint target, and a territory snapshot every few claims. Without one it keeps none of it.
 *
 * Approved [landmarks] earn their holder a bonus from their approval on (see [TimelineEntry.bonusM2]). The holder of a
 * landmark follows the claims: one whose land comes within [LANDMARK_TAKE_M] of its point takes it for the owners of
 * that land (see [takers]), even from land covering the point, and they hold it while they have land that near. Else
 * it follows the territory: the owners of the land nearest to its point, if within [LANDMARK_REACH_M] (land
 * covering the point is 0 m away). Distances are measured by [NearPoint] in whole millimetres. Of lands equally near
 * (the same millimetre), the one with the newer gain ([Territory.lastGainSeq]) holds it, then the first by key. With no
 * land that near, nobody holds it. A claim looks again only at the landmarks near the claim itself, and at those held
 * or tied for by owners whose land it rewrote. Each approval is an entry of the timeline
 * of its own, placed before the first claim accepted after it; approvals after the last claim end the timeline. So
 * replaying the same claims and landmarks gives the same timeline, at once or claim by claim.
 *
 * A replayed world can be kept as bytes and taken back as it was, to go on from there instead of replaying again (see
 * [WorldSnapshot]).
 */
class World private constructor(
    private val overrides: Map<Long, Long?>,
    private val joinedAtMs: Map<Long, Long>,
    private val retracted: Set<Long>,
    checkpoints: CheckpointPolicy?,
    landmarks: List<LandmarkPoint>,
    val territory: Territory,
) {
    constructor(
        overrides: Map<Long, Long?> = emptyMap(),
        joinedAtMs: Map<Long, Long> = emptyMap(),
        retracted: Set<Long> = emptySet(),
        checkpoints: CheckpointPolicy? = null,
        landmarks: List<LandmarkPoint> = emptyList(),
    ) : this(overrides, joinedAtMs, retracted, checkpoints, landmarks, Territory())

    private val mutableTimeline = ArrayList<TimelineEntry>()
    private val mutableEffects = LinkedHashMap<Long, ClaimEffect>()
    private var lastSeq = 0L
    private val refs = HashMap<Long, ClaimDto>()
    private val rootOfMember = HashMap<Long, Long>()
    private val members = LinkedHashMap<Long, MutableList<Long>>()
    private val unions = HashMap<Long, MultiPolygon>()
    private val linkTimes = HashMap<Long, Long>()
    private val markedRetracted = HashSet<Long>()

    /**
     * The land recent claims were paid the steal bonus for (rule 32), by seq: kept while their group may still grow,
     * until [GROUP_STEAL_WINDOW_MS] after its newest claim. A later member co-owns what its group took (and is paid for
     * it too), and what was taken from a player who joins the group later is no longer taken (see [StealRecord]).
     */
    private val stealRecords = TreeMap<Long, StealRecord>()

    /** The land recent claims cover as it was before them (rule 43), by seq: kept as long as [stealRecords]. */
    private val landRecords = TreeMap<Long, LandBefore>()

    /** The land of the last timeline entry, shared by the next while no claim changes it. */
    private var currentLand: Map<String, LandEarning> = emptyMap()
    private val policy = checkpoints
    private val keeper = checkpoints?.let(::CheckpointKeeper)

    /** The landmarks by approval, oldest first (ties by id), and their points. */
    private val approvals = approvalOrder(landmarks)
    private val landmarkPoints: List<NearPoint> = approvals.map { NearPoint(it.lon, it.lat, LANDMARK_REACH_M) }

    /** The same points with the reach of a claim that takes them. */
    private val takePoints: List<NearPoint> = approvals.map { NearPoint(it.lon, it.lat, LANDMARK_TAKE_M) }

    /** The box of each of [landmarkPoints] as a polygon, to test claims against. */
    private val landmarkBoxes = landmarkPoints.map { Geo.FACTORY.toGeometry(it.envelope) }

    /** Each landmark's holder (by index in [approvals]), from the start; absent while nobody holds it. */
    private val holders = HashMap<Int, OwnerSet>()

    /** When each landmark's holder (by index in [approvals]) became its holder: the claim that made them. */
    private val heldFrom = HashMap<Int, Long>()

    /** The owners tied for nearest to a landmark (by index in [approvals]) when its holder won by the newer gain. */
    private val tied = HashMap<Int, List<OwnerSet>>()

    /** The landmarks (by index in [approvals]) whose holder took them with a claim within [LANDMARK_TAKE_M]. */
    private val passed = TreeSet<Int>()

    /** The holdings of each landmark (by index in [approvals]) for [history]; null without a [CheckpointPolicy]. */
    private val holdingLog: HashMap<Int, ArrayList<Holding>>? = checkpoints?.let { HashMap() }

    /** How many of [approvals] have their entry in the timeline. */
    private var approvalsIn = 0

    /** The timeline with the entries of the approvals after the last claim; null until read after a change. */
    private var withTrailing: List<TimelineEntry>? = null

    /**
     * One entry per claim in seq order, and one per landmark approval before the first claim after it (see [World]).
     */
    val timeline: List<TimelineEntry>
        get() {
            if (approvalsIn == approvals.size) return mutableTimeline
            withTrailing?.let { return it }
            val areas = territory.areasM2.toMap()
            val land = currentLand
            val trailing =
                (approvalsIn until approvals.size).map {
                    TimelineEntry(
                        approvals[it].approvedAtMs,
                        areas,
                        bonus(it + 1),
                        land,
                    )
                }
            return (mutableTimeline + trailing).also { withTrailing = it }
        }

    /** The effect of each claim, by seq. */
    val effects: Map<Long, ClaimEffect> get() = mutableEffects

    /** The groups of joint claims: root seq to the seqs of its members (root excluded), oldest first. */
    val groups: Map<Long, List<Long>> get() = members

    /** The root of the group of claim [seq]: [seq] itself unless it is a joint member. */
    fun rootOf(seq: Long): Long = rootOfMember[seq] ?: seq

    /** Whether claim [seq] was applied as a member of a group. */
    fun isJoint(seq: Long): Boolean = seq in rootOfMember

    /** The claims of [root]'s group: the root first, then its members. */
    fun group(root: Long): List<Long> = listOf(root) + members[root].orEmpty()

    /** The players of [root]'s group, sorted. */
    fun groupPlayers(root: Long): List<String> = group(root).mapNotNull { refs[it]?.playerId }.distinct().sorted()

    /** The claim [seq] as applied, or null. */
    fun claim(seq: Long): ClaimDto? = refs[seq]

    /**
     * When the joint member [seq] was linked: the claim's acceptance for an automatic match, the latest join for a
     * manual one. Null for a claim that is not a joint member.
     */
    fun linkedAt(seq: Long): Long? = linkTimes[seq]

    /** Whether claim [seq] was deleted by its owner (skipped by replay). */
    fun isRetracted(seq: Long): Boolean = seq in retracted || seq in markedRetracted

    /**
     * Applies the next claim; its seq must be above every earlier one (a later claim wins). Null for a retracted
     * claim, which changes nothing.
     */
    fun apply(c: ClaimDto): ClaimEffect? {
        require(c.seq > lastSeq) { "claim seq ${c.seq} not after $lastSeq" }
        if (skips(c)) {
            lastSeq = c.seq
            return null
        }
        val g = GeoCodec.fromCoords(c.coordinates)
        withTrailing = null
        while (approvalsIn < approvals.size && approvals[approvalsIn].approvedAtMs < c.acceptedAtMs) {
            approvalsIn++
            mutableTimeline +=
                TimelineEntry(
                    approvals[approvalsIn - 1].approvedAtMs,
                    territory.areasM2.toMap(),
                    bonus(approvalsIn),
                    currentLand,
                )
        }
        val target = if (c.seq in overrides) overrides[c.seq] else c.jointWith
        val root = target?.takeIf { it < c.seq && it in refs }?.let(::rootOf)
        val players = root?.let(::groupPlayers)
        var joint: JointTarget? = null
        val landBefore = TreeMap(territory.byOwner)
        evictRecords(c.acceptedAtMs)
        val trace: StealTrace
        val applied =
            if (root == null || players == null || c.playerId in players) {
                trace = StealTrace(null)
                territory.apply(c.seq, c.playerId, g, atMs = c.acceptedAtMs, steal = trace)
            } else {
                val union = unions[root] ?: GeoCodec.fromCoords(refs.getValue(root).coordinates)
                val owners = OwnerSet.of(players + c.playerId)
                joint = JointTarget(owners, union)
                trace = StealTrace(groupTaken(root, owners))
                territory.apply(c.seq, c.playerId, g, joint, root, c.acceptedAtMs, trace).also {
                    untake(root, owners)
                    // The land rule 33 moved into the group's shared land counts as the group's loops for joiners
                    val shared = territory.lastMoved.filter { (to, _) -> to == owners }.map { it.second }
                    unions[root] =
                        if (shared.isEmpty()) Geo.union(union, g) else Geo.unionAll(listOf(union, g) + shared)
                    rootOfMember[c.seq] = root
                    members.getOrPut(root) { ArrayList() } += c.seq
                    val joined = if (overrides[c.seq] != null) joinedAtMs[c.seq] else null
                    linkTimes[c.seq] = joined ?: c.acceptedAtMs
                }
            }
        if (trace.paid.isNotEmpty()) {
            stealRecords[c.seq] =
                StealRecord(
                    mutableTimeline.size,
                    trace.paid
                        .mapValues { (_, parts) ->
                            Geo.unionAll(parts)
                        }.toSortedMap(),
                )
        }
        refs[c.seq] = c
        lastSeq = c.seq
        // Rule 33 may have moved land next to the claim: it is part of it, and landmarks there may change hands too
        val moved = territory.lastMoved
        val whole = withMoved(g, moved)
        val before = landBefore(whole, landBefore, if (joint == null) null else root)
        landRecords[c.seq] = before
        val effect = withLandBefore(applied, before)
        mutableEffects[c.seq] = effect
        if (approvals.isNotEmpty()) updateHolders(territory, c, whole, landBefore, joint?.owners)
        mutableTimeline +=
            TimelineEntry(
                c.acceptedAtMs,
                territory.areasM2.toMap(),
                bonus(approvalsIn),
                landNow(),
                if (effect.stolenM2 > 0.0) mapOf(c.playerId to effect.stolenM2) else emptyMap(),
            )
        keeper?.add(c, g, joint, territory, moved)
        return effect
    }

    /** The land per player now: the last entry's while the last claim left it as it was. */
    private fun landNow(): Map<String, LandEarning> {
        if (territory.earningsChanged) currentLand = territory.earnings.toMap()
        return currentLand
    }

    /**
     * Drops the steal and land records of groups whose newest claim is more than [GROUP_STEAL_WINDOW_MS] before
     * [nowMs]: no claim joins them any more.
     */
    private fun evictRecords(nowMs: Long) {
        val newest = HashMap<Long, Long>()
        val over = { seq: Long ->
            val root = rootOf(seq)
            val last = newest.getOrPut(root) { group(root).maxOf { refs.getValue(it).acceptedAtMs } }
            last < nowMs - GROUP_STEAL_WINDOW_MS
        }
        stealRecords.keys.removeIf(over)
        landRecords.keys.removeIf(over)
    }

    /**
     * The land of [whole], a claim with what rule 33 moved to it, as it was before it, given the land per owner set
     * then ([lands]). For a joint claim, land the earlier claims of [root]'s group cover is taken from their records.
     */
    private fun landBefore(
        whole: MultiPolygon,
        lands: Map<OwnerSet, MultiPolygon>,
        root: Long?,
    ): LandBefore {
        val now = landWithin(whole, lands)
        val group = root?.let(::group).orEmpty().mapNotNull(landRecords::get)
        if (group.isEmpty()) return now
        val covered = Geo.unionAll(group.map { it.free } + group.flatMap { it.held.values })

        /** [then], what the group's records say, within the claim, and [today] outside what they cover. */
        fun merged(
            then: List<MultiPolygon>,
            today: MultiPolygon,
        ) = Geo.union(Geo.intersection(Geo.unionAll(then), whole), Geo.difference(today, covered))
        val out = TreeMap<String, MultiPolygon>()
        for (id in now.held.keys + group.flatMap { it.held.keys }) {
            val land = merged(group.mapNotNull { it.held[id] }, now.held[id] ?: Geo.EMPTY)
            if (!land.isEmpty) out[id] = land
        }
        return LandBefore(merged(group.map { it.free }, now.free), out)
    }

    /** What the claims of [root]'s group were paid for, by player, without the players of [owners]. */
    private fun groupTaken(
        root: Long,
        owners: OwnerSet,
    ): Map<String, MultiPolygon> {
        val parts = TreeMap<String, MutableList<MultiPolygon>>()
        for (seq in group(root)) {
            val record = stealRecords[seq] ?: continue
            for ((id, land) in record.paid) if (id !in owners) parts.getOrPut(id) { ArrayList() } += land
        }
        return parts.mapValues { (_, list) -> list.singleOrNull() ?: Geo.unionAll(list) }
    }

    /**
     * Land the claims of [root]'s group took from players of [owners], who are now partners of each of them, is no
     * longer paid for, wherever it lies (rule 32): their steal bonus for it goes, from the start (their effects and
     * timeline entries change).
     */
    private fun untake(
        root: Long,
        owners: OwnerSet,
    ) {
        for (seq in group(root)) {
            val record = stealRecords[seq] ?: continue
            if (record.paid.keys.none { it in owners }) continue
            val paid = TreeMap(record.paid)
            paid.keys.removeAll { it in owners }
            if (paid.isEmpty()) stealRecords.remove(seq) else stealRecords[seq] = StealRecord(record.entry, paid)
            val stolen = if (paid.isEmpty()) 0.0 else Areas.m2(Geo.unionAll(paid.values.toList()))
            val kept = if (stolen >= TAKEN_EPSILON_M2) stolen else 0.0
            val from = TreeMap<String, Double>()
            if (kept > 0.0) {
                for ((id, land) in paid) Areas.m2(land).takeIf { it >= TAKEN_EPSILON_M2 }?.let { from[id] = it }
            }
            val effect = mutableEffects.getValue(seq)
            mutableEffects[seq] = effect.copy(stolenM2 = kept, stolenFrom = from)
            val entry = mutableTimeline[record.entry]
            mutableTimeline[record.entry] =
                entry.copy(stealM2 = if (kept > 0.0) mapOf(effect.playerId to kept) else emptyMap())
        }
    }

    /** Whether replay skips claim [c] (see [World]); one marked retracted is noted as such. */
    private fun skips(c: ClaimDto): Boolean {
        if (c.retracted) markedRetracted += c.seq
        return c.retracted || c.seq in retracted
    }

    /**
     * Sets the holder of each landmark claim [c] (its land [g], just applied; the land per owner set before it in
     * [landBefore]; [shared] the owners of its shared land when it is joint) may have changed: those whose box meets
     * the claim (land changes hands only there), and those held or tied for by an owner set whose land the claim
     * rewrote (a gain elsewhere turns a tie, and snap rounding may move a border far from the claim by a
     * centimetre). [territory] is this world's, or the one a [LandmarkTrace] goes through.
     */
    private fun updateHolders(
        territory: Territory,
        c: ClaimDto,
        g: MultiPolygon,
        landBefore: Map<OwnerSet, MultiPolygon>,
        shared: OwnerSet?,
    ) {
        val envelope = g.envelopeInternal
        val changed = HashSet<OwnerSet>()
        for ((owners, land) in territory.byOwner) if (landBefore[owners] !== land) changed += owners
        for (owners in landBefore.keys) if (owners !in territory.byOwner) changed += owners
        val claim = lazy { PreparedGeometryFactory.prepare(g) }
        for (k in approvals.indices) {
            val box = landmarkPoints[k].envelope
            val near = box.intersects(envelope) && claim.value.intersects(landmarkBoxes[k])
            val touched = holders[k]?.let { it in changed } == true || tied[k]?.any { it in changed } == true
            if (!near && !touched) continue
            val owners = holderAfter(territory, k, OwnerSet.solo(c.playerId), shared, g.takeIf { near })
            val before = if (owners == null) holders.remove(k) else holders.put(k, owners)
            // The same holder staying keeps it since the first time
            if (before == owners) continue
            if (owners != null) heldFrom[k] = c.acceptedAtMs else heldFrom.remove(k)
            holdingLog?.getOrPut(k) { ArrayList() }?.let { log ->
                val last = log.lastOrNull()
                if (last != null && last.untilSeq == null) {
                    log[log.size - 1] = last.copy(untilSeq = c.seq, untilMs = c.acceptedAtMs)
                }
                if (owners != null) log += Holding(owners, c.seq, c.acceptedAtMs, c.seq)
            }
        }
    }

    /**
     * The holder of landmark [k] after a claim of [runner], keeping [passed] and [tied]: the owners of the claim's land
     * [g] (null: not near) when it takes the landmark, else those who took it while they have land as near, else the
     * owners of the nearest land.
     */
    private fun holderAfter(
        territory: Territory,
        k: Int,
        runner: OwnerSet,
        shared: OwnerSet?,
        g: MultiPolygon?,
    ): OwnerSet? {
        val point = takePoints[k]
        if (g != null && point.distanceMm(g) != null) {
            passed += k
            tied.remove(k)
            return takers(territory, k, runner, shared, g)
        }
        if (k in passed) {
            val holder = holders[k]
            // Land that near only goes to a claim that takes the landmark itself, so this ends by snap rounding alone
            if (holder != null && territory.byOwner[holder]?.let(point::distanceMm) != null) return holder
            passed -= k
        }
        val (owners, ties) = nearestOwners(territory, landmarkPoints[k])
        if (ties.size > 1) tied[k] = ties else tied.remove(k)
        return owners
    }

    /**
     * Who takes landmark [k] with a claim of [runner] whose land is [g]: the runner, or for a joint claim the owners
     * of the part of it nearest to the point, the [shared] land or the runner's own (the shared when equally near).
     * Only the claim's land counts, not what they held there before.
     */
    private fun takers(
        territory: Territory,
        k: Int,
        runner: OwnerSet,
        shared: OwnerSet?,
        g: MultiPolygon,
    ): OwnerSet {
        if (shared == null) return runner
        // Within the landmark's box, so large land costs little
        val part = Geo.intersection(g, landmarkBoxes[k])
        val mm = { owners: OwnerSet ->
            val land = territory.byOwner[owners] ?: Geo.EMPTY
            landmarkPoints[k].distanceMm(Geo.intersection(land, part)) ?: Long.MAX_VALUE
        }
        return if (mm(shared) <= mm(runner)) shared else runner
    }

    /**
     * The holder of each landmark by id, as of the claims applied so far, by the same rule as the bonus (see [World]);
     * a landmark nobody holds is absent. The holder holds it since the later of the claim that made them its holder
     * and its approval. In the order of the approvals, so the order never depends on how the world came to be.
     */
    fun landmarkHolders(): Map<String, LandmarkHolder> {
        val out = LinkedHashMap<String, LandmarkHolder>()
        for (k in approvals.indices) {
            val owners = holders[k] ?: continue
            out[approvals[k].id] = LandmarkHolder(owners, maxOf(heldFrom.getValue(k), approvals[k].approvedAtMs))
        }
        return out
    }

    /** The bonus per player of the first [approved] landmarks by approval, by their holders now. */
    private fun bonus(approved: Int): Map<String, Double> {
        if (approved == 0) return emptyMap()
        val out = TreeMap<String, Double>()
        for (k in 0 until approved) {
            val owners = holders[k] ?: continue
            for (id in owners.ids) out[id] = (out[id] ?: 0.0) + LANDMARK_M2
        }
        return out
    }

    /** The history of the claims applied so far, a copy later claims do not change. Needs a [CheckpointPolicy]. */
    fun history(): WorldHistory {
        val k = checkNotNull(keeper) { "a world without a checkpoint policy keeps no history" }
        val holdings = HashMap<String, List<Holding>>()
        for (i in approvals.indices) holdings[approvals[i].id] = holdingLog?.get(i)?.toList().orEmpty()
        return k.history(HashMap(rootOfMember), holdings)
    }

    /** Whether this world keeps history by [checkpoints]. */
    internal fun hasPolicy(checkpoints: CheckpointPolicy?): Boolean = checkpoints == policy

    /**
     * Whether going on from this world with link events settled to [overrides], [joinedAtMs] and [retracted] and with
     * [landmarks] is the same as replaying with them from the start: the landmarks are the same and the events settle
     * the claims taken so far as they did.
     */
    internal fun agreesWith(
        overrides: Map<Long, Long?>,
        joinedAtMs: Map<Long, Long>,
        retracted: Set<Long>,
        landmarks: List<LandmarkPoint>,
    ): Boolean {
        val taken = { seq: Long -> seq <= lastSeq }
        return overrides.filterKeys(taken) == this.overrides.filterKeys(taken) &&
            joinedAtMs.filterKeys(taken) == this.joinedAtMs.filterKeys(taken) &&
            retracted.filterTo(HashSet(), taken) == this.retracted.filterTo(HashSet(), taken) &&
            approvalOrder(landmarks) == approvals
    }

    /** A copy that claims applied to this world do not change, and the other way round. */
    internal fun copy(): World = copyWith(overrides, joinedAtMs, retracted)

    /** A [copy] that goes on with other link events; only for ones it [agreesWith]. */
    internal fun copyWith(
        overrides: Map<Long, Long?>,
        joinedAtMs: Map<Long, Long>,
        retracted: Set<Long>,
    ): World = World(overrides, joinedAtMs, retracted, policy, approvals, territory.snapshot()).also { it.take(this) }

    /**
     * This world with [landmark] approved too, the same as replaying with it from the start, given its [trace] through
     * (at least) the claims of this world. Null when the approval is not the last thing that happened: then the
     * timeline changes, and only a replay gives it.
     */
    internal fun withApproved(
        landmark: LandmarkPoint,
        trace: LandmarkTrace,
    ): World? {
        val order = approvalOrder(approvals + landmark)
        if (order.last() != landmark || order.count { it.id == landmark.id } > 1) return null
        if (refs.values.any { it.acceptedAtMs > landmark.approvedAtMs }) return null
        val next = World(overrides, joinedAtMs, retracted, policy, order, territory.snapshot())
        next.take(this)
        trace.stateAfter(lastSeq)?.let { next.put(approvals.size, it) }
        return next
    }

    /** What this world keeps of landmark [k]. */
    private fun stateOf(k: Int) =
        LandmarkTrace.State(
            lastSeq,
            holders[k],
            heldFrom[k],
            tied[k],
            k in passed,
            holdingLog?.get(k)?.toList().orEmpty(),
        )

    private fun put(
        k: Int,
        state: LandmarkTrace.State,
    ) {
        state.holder?.let { holders[k] = it }
        state.heldFromMs?.let { heldFrom[k] = it }
        state.tied?.let { tied[k] = it }
        if (state.passed) passed += k
        if (state.holdings.isNotEmpty()) holdingLog?.put(k, ArrayList(state.holdings))
    }

    /** Takes over what replaying built in [from], all but its territory; the geometries are shared, nothing changes them. */
    private fun take(from: World) {
        mutableTimeline += from.mutableTimeline
        mutableEffects += from.mutableEffects
        lastSeq = from.lastSeq
        refs += from.refs
        rootOfMember += from.rootOfMember
        from.members.mapValuesTo(members) { (_, seqs) -> ArrayList(seqs) }
        unions += from.unions
        linkTimes += from.linkTimes
        markedRetracted += from.markedRetracted
        stealRecords += from.stealRecords
        landRecords += from.landRecords
        currentLand = from.currentLand
        holders += from.holders
        heldFrom += from.heldFrom
        tied += from.tied
        passed += from.passed
        from.holdingLog?.mapValuesTo(checkNotNull(holdingLog)) { (_, holdings) -> ArrayList(holdings) }
        approvalsIn = from.approvalsIn
        from.keeper?.let { checkNotNull(keeper).take(it) }
    }

    /** Whether the claims this world took are exactly [claims] (in seq order), the skipped ones among them. */
    internal fun hasTaken(claims: List<ClaimDto>): Boolean {
        var applied = 0
        var marked = 0
        for (c in claims) {
            if (c.retracted) {
                if (c.seq !in markedRetracted) return false
                marked++
            }
            if (c.retracted || c.seq in retracted) continue
            val held = refs[c.seq]
            if (held !== c && held != c) return false
            applied++
        }
        return applied == refs.size && marked == markedRetracted.size && lastSeq == (claims.lastOrNull()?.seq ?: 0L)
    }

    /**
     * Writes what replaying built, for [WorldSnapshot]. Not written is what the arguments and the claims give again
     * without replaying: the settled link events, the landmarks with their points and boxes, the claims by seq, those
     * marked retracted, and the claims the history keeps (see [readState]).
     *
     * Hash maps are written in the order of their keys. They are only ever looked up by key, so their own order (which
     * depends on what was put and removed before) is nothing a world shows.
     */
    internal fun writeState(out: SnapshotWriter) {
        out.long(lastSeq)
        territory.write(out)
        out.count(mutableTimeline.size)
        // Each entry's land as the change from the entry before: whether it changed, then the players without land
        // now and the earnings that changed (most claims change those of a few players, approvals none)
        var before: Map<String, LandEarning> = emptyMap()
        for (e in mutableTimeline) {
            out.long(e.tMs)
            out.doubles(e.areas)
            out.doubles(e.bonusM2)
            val land = checkNotNull(e.land) { "a replayed timeline has its land" }
            val same = land === before || land == before
            out.bool(!same)
            if (!same) {
                val gone = before.keys.filter { it !in land }
                out.count(gone.size)
                gone.forEach(out::string)
                val changed = land.filter { (id, earning) -> before[id].let { it !== earning && it != earning } }
                out.count(changed.size)
                for ((id, earning) in changed) {
                    out.string(id)
                    out.count(earning.size)
                    for (i in 0 until earning.size) {
                        out.long(earning.fromMinutes[i])
                        out.count(earning.coOwners[i])
                        out.double(earning.areasM2[i])
                    }
                }
                before = land
            }
            out.doubles(e.stealM2)
        }
        out.count(mutableEffects.size)
        for (e in mutableEffects.values) {
            out.long(e.seq)
            out.string(e.playerId)
            out.double(e.claimM2)
            out.double(e.gainedM2)
            out.doubles(e.takenFrom)
            out.count(e.owners.size)
            e.owners.forEach(out::string)
            out.double(e.sharedM2)
            out.optionalLong(e.jointWith)
            out.double(e.stolenM2)
            out.doubles(e.stolenFrom)
            out.double(e.newM2)
            out.double(e.ownM2)
        }
        out.sorted(rootOfMember) { seq, root ->
            out.long(seq)
            out.long(root)
        }
        // In its own order, the order of the groups
        out.count(members.size)
        for ((root, seqs) in members) {
            out.long(root)
            out.count(seqs.size)
            seqs.forEach(out::long)
        }
        out.sorted(unions) { root, union ->
            out.long(root)
            out.geometry(union)
        }
        out.sorted(linkTimes) { seq, ms ->
            out.long(seq)
            out.long(ms)
        }
        out.count(stealRecords.size)
        for ((seq, record) in stealRecords) {
            out.long(seq)
            out.count(record.entry)
            writeByPlayer(out, record.paid)
        }
        out.count(landRecords.size)
        for ((seq, record) in landRecords) {
            out.long(seq)
            out.geometry(record.free)
            writeByPlayer(out, record.held)
        }
        out.sorted(holders) { k, owners ->
            out.count(k)
            out.owners(owners)
        }
        out.sorted(heldFrom) { k, ms ->
            out.count(k)
            out.long(ms)
        }
        out.sorted(tied) { k, ties ->
            out.count(k)
            out.count(ties.size)
            ties.forEach(out::owners)
        }
        out.count(passed.size)
        passed.forEach(out::count)
        out.bool(holdingLog != null)
        holdingLog?.let { log ->
            out.sorted(log) { k, holdings ->
                out.count(k)
                out.count(holdings.size)
                for (h in holdings) {
                    out.owners(h.owners)
                    out.long(h.fromSeq)
                    out.long(h.fromMs)
                    out.long(h.lastSeq)
                    out.optionalLong(h.untilSeq)
                    out.optionalLong(h.untilMs)
                }
            }
        }
        out.count(approvalsIn)
        out.bool(keeper != null)
        keeper?.write(out)
    }

    /**
     * Takes what [writeState] wrote for a world made with the same arguments as this one, which took the claims
     * [taken] (in seq order). Only for a world that took no claim yet. What is not written is built from [taken] as
     * [apply] builds it. A state that does not fit the claims or the arguments ends in an exception, and the world is
     * then of no use.
     */
    internal fun readState(
        input: SnapshotReader,
        taken: List<ClaimDto>,
    ) {
        check(lastSeq == 0L && refs.isEmpty() && mutableTimeline.isEmpty()) { "only a new world is read into" }
        val applied = ArrayList<ClaimDto>(taken.size)
        var before = 0L
        for (c in taken) {
            input.expect(c.seq > before) { "claim seq ${c.seq} not after $before" }
            before = c.seq
            if (skips(c)) continue
            refs[c.seq] = c
            applied += c
        }
        lastSeq = input.long()
        input.expect(lastSeq == before) { "a state up to claim $lastSeq for claims up to $before" }
        territory.read(input)
        var land: Map<String, LandEarning> = emptyMap()
        repeat(input.count()) {
            // As apply makes them: a copy of the areas, no map of its own for no bonus or steal, and the land of the
            // entry before while it is the same
            val tMs = input.long()
            val areas = input.doubles().toMap()
            val bonus = input.doubles().ifEmpty { emptyMap() }
            if (input.bool()) {
                val next = TreeMap(land)
                repeat(input.count()) { next.remove(input.string()) }
                repeat(input.count()) {
                    val id = input.string()
                    val n = input.count()
                    val minutes = LongArray(n)
                    val coOwners = IntArray(n)
                    val m2 = DoubleArray(n)
                    for (i in 0 until n) {
                        minutes[i] = input.long()
                        coOwners[i] = input.number()
                        m2[i] = input.double()
                    }
                    next[id] = LandEarning(minutes, coOwners, m2)
                }
                land = next.toMap()
            }
            val steal = input.doubles().ifEmpty { emptyMap() }
            mutableTimeline += TimelineEntry(tMs, areas, bonus, land, steal)
        }
        currentLand = land
        input.expect(input.count() == applied.size) { "effects for other claims" }
        for (c in applied) {
            val effect =
                ClaimEffect(
                    seq = input.long(),
                    playerId = input.string(),
                    claimM2 = input.double(),
                    gainedM2 = input.double(),
                    takenFrom = input.doubles(),
                    owners = List(input.count()) { input.string() },
                    sharedM2 = input.double(),
                    jointWith = input.optionalLong(),
                    stolenM2 = input.double(),
                    stolenFrom = input.doubles(),
                    newM2 = input.double(),
                    ownM2 = input.double(),
                )
            input.expect(effect.seq == c.seq) { "the effect of claim ${effect.seq} for claim ${c.seq}" }
            mutableEffects[effect.seq] = effect
        }
        repeat(input.count()) { rootOfMember[input.long()] = input.long() }
        repeat(input.count()) { members[input.long()] = MutableList(input.count()) { input.long() } }
        repeat(input.count()) { unions[input.long()] = input.geometry() }
        repeat(input.count()) { linkTimes[input.long()] = input.long() }
        repeat(input.count()) {
            val seq = input.long()
            val entry = input.number()
            input.expect(entry < mutableTimeline.size) { "a steal record of entry $entry" }
            stealRecords[seq] = StealRecord(entry, readByPlayer(input))
        }
        repeat(input.count()) { landRecords[input.long()] = LandBefore(input.geometry(), readByPlayer(input)) }
        repeat(input.count()) { holders[landmarkIndex(input)] = input.owners() }
        repeat(input.count()) { heldFrom[landmarkIndex(input)] = input.long() }
        repeat(input.count()) { tied[landmarkIndex(input)] = List(input.count()) { input.owners() } }
        repeat(input.count()) { passed += landmarkIndex(input) }
        input.expect(input.bool() == (holdingLog != null)) { "holdings kept by another policy" }
        if (holdingLog != null) {
            repeat(input.count()) {
                val holdings = holdingLog.getOrPut(landmarkIndex(input)) { ArrayList() }
                repeat(input.count()) {
                    holdings +=
                        Holding(
                            owners = input.owners(),
                            fromSeq = input.long(),
                            fromMs = input.long(),
                            lastSeq = input.long(),
                            untilSeq = input.optionalLong(),
                            untilMs = input.optionalLong(),
                        )
                }
            }
        }
        approvalsIn = input.number()
        input.expect(approvalsIn <= approvals.size) { "$approvalsIn approvals of ${approvals.size} in the timeline" }
        input.expect(mutableTimeline.size == applied.size + approvalsIn) { "a timeline for other claims" }
        input.expect(input.bool() == (keeper != null)) { "a history kept by another policy" }
        keeper?.read(input, applied)
    }

    private fun writeByPlayer(
        out: SnapshotWriter,
        lands: Map<String, MultiPolygon>,
    ) {
        out.count(lands.size)
        for ((id, land) in lands) {
            out.string(id)
            out.geometry(land)
        }
    }

    private fun readByPlayer(input: SnapshotReader): Map<String, MultiPolygon> {
        val out = TreeMap<String, MultiPolygon>()
        repeat(input.count()) { out[input.string()] = input.geometry() }
        return out
    }

    /** The index of a landmark in [approvals], read from [input]. */
    private fun landmarkIndex(input: SnapshotReader): Int =
        input.number().also { input.expect(it < approvals.size) { "landmark $it of ${approvals.size}" } }

    companion object {
        /**
         * Who held the point ([lon], [lat]) after each claim of [history] from number [from] on, going on from
         * [start]: a state wherever it changed, for [LandmarkTrace]. The land is replayed only from the first claim
         * near the point.
         */
        internal fun landmarkStates(
            history: WorldHistory,
            lon: Double,
            lat: Double,
            from: Int,
            start: LandmarkTrace.State?,
        ): List<LandmarkTrace.State> {
            val watcher = World(checkpoints = CheckpointPolicy(), landmarks = listOf(LandmarkPoint("", lon, lat, 0)))
            start?.let { watcher.put(0, it) }
            val box = watcher.landmarkPoints[0].envelope
            val cursor = history.cursor()
            val out = ArrayList<LandmarkTrace.State>()
            var last = start
            for (i in from until history.size) {
                // Nobody holds it: only a claim near it changes that
                val idle = watcher.holders.isEmpty() && watcher.tied.isEmpty() && watcher.passed.isEmpty()
                if (idle && !history.envelopeOf(i).intersects(box)) continue
                cursor.seek(i)
                while (cursor.step()) Unit
                val before = TreeMap(cursor.byOwner)
                val land = cursor.applyNext()
                val c = history.claimOf(i)
                val whole = withMoved(GeoCodec.fromCoords(c.coordinates), land.lastMoved)
                watcher.updateHolders(land, c, whole, before, history.jointOf(i)?.owners)
                watcher.lastSeq = c.seq
                val state = watcher.stateOf(0)
                if (last?.sameAs(state) == true) continue
                out += state
                last = state
            }
            return out
        }

        /**
         * What claim [c], taken as a run alone, would do on top of [territory] (which stays as it is): the effect
         * [apply] would give as the next claim of the world that land is of, for the cost of that one claim.
         */
        fun preview(
            territory: Territory,
            c: ClaimDto,
        ): ClaimEffect {
            val land = territory.snapshot()
            val g = GeoCodec.fromCoords(c.coordinates)
            val effect = land.apply(c.seq, c.playerId, g, atMs = c.acceptedAtMs, steal = StealTrace(null))
            return withLandBefore(effect, landWithin(withMoved(g, land.lastMoved), territory.byOwner))
        }

        /** The land [g] of a claim with what rule 33 [moved] to it. */
        private fun withMoved(
            g: MultiPolygon,
            moved: List<Pair<OwnerSet, MultiPolygon>>,
        ): MultiPolygon = if (moved.isEmpty()) g else Geo.unionAll(listOf(g) + moved.map { it.second })

        /** [applied] with what the claim covers of the land nobody held and of its player's own ([before]). */
        private fun withLandBefore(
            applied: ClaimEffect,
            before: LandBefore,
        ): ClaimEffect =
            applied.copy(
                newM2 = Areas.m2(before.free),
                ownM2 = before.held[applied.playerId]?.let(Areas::m2) ?: 0.0,
            )

        /** The land of [whole] by who holds it in [lands], the land per owner set. */
        private fun landWithin(
            whole: MultiPolygon,
            lands: Map<OwnerSet, MultiPolygon>,
        ): LandBefore {
            val box = whole.envelopeInternal
            val parts = TreeMap<OwnerSet, MultiPolygon>()
            for ((owners, land) in lands) {
                if (!land.envelopeInternal.intersects(box)) continue
                // Only the polygons near the claim, so large land elsewhere costs nothing
                val near =
                    (0 until land.numGeometries).map { land.getGeometryN(it) as Polygon }.filter {
                        it.envelopeInternal.intersects(box)
                    }
                if (near.isEmpty()) continue
                val part = Geo.intersection(Geo.FACTORY.createMultiPolygon(near.toTypedArray()), whole)
                if (!part.isEmpty) parts[owners] = part
            }
            val free = if (parts.isEmpty()) whole else Geo.difference(whole, Geo.unionAll(parts.values.toList()))
            val held = TreeMap<String, MutableList<MultiPolygon>>()
            for ((owners, part) in parts) for (id in owners.ids) held.getOrPut(id) { ArrayList() } += part
            return LandBefore(free, held.mapValuesTo(TreeMap()) { (_, list) -> joined(list) })
        }

        private fun joined(parts: List<MultiPolygon>): MultiPolygon = parts.singleOrNull() ?: Geo.unionAll(parts)

        /** [landmarks] by approval, oldest first (ties by id): the order replay goes through them. */
        internal fun approvalOrder(landmarks: List<LandmarkPoint>): List<LandmarkPoint> =
            landmarks.sortedWith(compareBy<LandmarkPoint>({ it.approvedAtMs }, { it.id }))

        /**
         * Who holds the landmark at [point] in [territory] when no claim took it: the owners of the nearest land
         * within its reach (see [World]), null for nobody, and all owners at that least distance (the holder among
         * them).
         */
        internal fun nearestOwners(
            territory: Territory,
            point: NearPoint,
        ): Pair<OwnerSet?, List<OwnerSet>> {
            var best: OwnerSet? = null
            var bestMm = Long.MAX_VALUE
            var bestGain = Long.MIN_VALUE
            val ties = ArrayList<OwnerSet>()
            // In key order, so the first by key wins a tie of gains too
            for ((owners, land) in territory.byOwner) {
                val mm = point.distanceMm(land) ?: continue
                val gain = territory.lastGainSeq(owners)
                if (mm < bestMm) {
                    ties.clear()
                    best = owners
                    bestMm = mm
                    bestGain = gain
                } else if (mm == bestMm && gain > bestGain) {
                    best = owners
                    bestGain = gain
                } else if (mm > bestMm) {
                    continue
                }
                ties += owners
            }
            return best to ties
        }

        /**
         * Replays [claims] in seq order with the link events [links] (see [LinkEvents]) and the approved [landmarks],
         * keeping history by the [checkpoints] policy when given.
         */
        fun replay(
            claims: List<ClaimDto>,
            links: List<LinkEventDto> = emptyList(),
            checkpoints: CheckpointPolicy? = null,
            landmarks: List<LandmarkPoint> = emptyList(),
        ): World =
            World(
                LinkEvents.overrides(links),
                LinkEvents.joinedAt(links),
                LinkEvents.retracted(links),
                checkpoints,
                landmarks,
            ).also { w ->
                claims.sortedBy { it.seq }.forEach(w::apply)
            }
    }
}
