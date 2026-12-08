package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.LinkEvents
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.landmark.LandmarkPoint
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Point
import org.locationtech.jts.geom.prep.PreparedGeometryFactory
import java.util.TreeMap

/**
 * The land areas per player from [tMs] on: right after a claim accepted then, or at a landmark's approval. [bonusM2]
 * is the landmark bonus per player, in m² of land it scores like: [LANDMARK_M2] for each approved landmark the player
 * holds (each co-owner of co-owned land gets it in full). [areas] is land only.
 */
data class TimelineEntry(
    val tMs: Long,
    val areas: Map<String, Double>,
    val bonusM2: Map<String, Double> = emptyMap(),
)

/**
 * Who holds a landmark: [owners] (one player, or the co-owners of co-owned land) since [sinceMs], the later of the
 * claim that gave them its point and its approval.
 */
data class LandmarkHolder(
    val owners: OwnerSet,
    val sinceMs: Long,
) {
    companion object {
        /**
         * The holder of a landmark approved at [approvedAtMs] from the [holdings] of its point (see
         * [WorldHistory.pointHistory]): the last holding, the same holder [World] sets; null when nobody holds it.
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
         * none), from the [holdings] of its point over a whole history (see [WorldHistory.pointHistory]): the last
         * holding begun by then, found by binary search, so one history serves every time. The same as [of] on the
         * holdings up to that claim.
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
 * joint target, and a territory snapshot every few claims. Without one (the server) it keeps none of it.
 *
 * Approved [landmarks] earn their holder a bonus from their approval on (see [TimelineEntry.bonusM2]). The holder of a
 * landmark is who holds its point, as the land story tells it: the latest claim covering the point sets it, the
 * claimer or, for a joint claim, its owners when the point lies in the group's land. Each approval is an entry of the
 * timeline of its own, placed before the first claim accepted after it; approvals after the last claim end the
 * timeline. So replaying the same claims and landmarks gives the same timeline, at once or claim by claim.
 */
class World(
    private val overrides: Map<Long, Long?> = emptyMap(),
    private val joinedAtMs: Map<Long, Long> = emptyMap(),
    private val retracted: Set<Long> = emptySet(),
    checkpoints: CheckpointPolicy? = null,
    landmarks: List<LandmarkPoint> = emptyList(),
) {
    val territory = Territory()
    private val mutableTimeline = ArrayList<TimelineEntry>()
    private val mutableEffects = LinkedHashMap<Long, ClaimEffect>()
    private var lastSeq = 0L
    private val refs = HashMap<Long, ClaimDto>()
    private val rootOfMember = HashMap<Long, Long>()
    private val members = LinkedHashMap<Long, MutableList<Long>>()
    private val unions = HashMap<Long, MultiPolygon>()
    private val linkTimes = HashMap<Long, Long>()
    private val markedRetracted = HashSet<Long>()
    private val keeper = checkpoints?.let(::CheckpointKeeper)

    /** The landmarks by approval, oldest first (ties by id), and their points. */
    private val approvals = landmarks.sortedWith(compareBy<LandmarkPoint>({ it.approvedAtMs }, { it.id }))
    private val landmarkPoints: List<Point> = approvals.map { Geo.FACTORY.createPoint(Coordinate(it.lon, it.lat)) }

    /** Each landmark's holder (by index in [approvals]), from the start; absent while nobody holds its point. */
    private val holders = HashMap<Int, OwnerSet>()

    /** When each landmark's holder (by index in [approvals]) got its point: the claim that gave it to them. */
    private val heldFrom = HashMap<Int, Long>()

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
            val trailing =
                (approvalsIn until approvals.size).map {
                    TimelineEntry(
                        approvals[it].approvedAtMs,
                        areas,
                        bonus(it + 1),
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
        if (c.seq in retracted || c.retracted) {
            if (c.retracted) markedRetracted += c.seq
            lastSeq = c.seq
            return null
        }
        val g = GeoCodec.fromCoords(c.coordinates)
        withTrailing = null
        while (approvalsIn < approvals.size && approvals[approvalsIn].approvedAtMs < c.acceptedAtMs) {
            approvalsIn++
            mutableTimeline +=
                TimelineEntry(approvals[approvalsIn - 1].approvedAtMs, territory.areasM2.toMap(), bonus(approvalsIn))
        }
        val target = if (c.seq in overrides) overrides[c.seq] else c.jointWith
        val root = target?.takeIf { it < c.seq && it in refs }?.let(::rootOf)
        val players = root?.let(::groupPlayers)
        var joint: JointTarget? = null
        val effect =
            if (root == null || players == null || c.playerId in players) {
                territory.apply(c.seq, c.playerId, g)
            } else {
                val union = unions[root] ?: GeoCodec.fromCoords(refs.getValue(root).coordinates)
                val owners = OwnerSet.of(players + c.playerId)
                joint = JointTarget(owners, union)
                territory.apply(c.seq, c.playerId, g, joint, root).also {
                    unions[root] = Geo.union(union, g)
                    rootOfMember[c.seq] = root
                    members.getOrPut(root) { ArrayList() } += c.seq
                    val joined = if (overrides[c.seq] != null) joinedAtMs[c.seq] else null
                    linkTimes[c.seq] = joined ?: c.acceptedAtMs
                }
            }
        refs[c.seq] = c
        lastSeq = c.seq
        mutableEffects[c.seq] = effect
        updateHolders(c, g, joint)
        mutableTimeline += TimelineEntry(c.acceptedAtMs, territory.areasM2.toMap(), bonus(approvalsIn))
        keeper?.add(c, g, joint, territory)
        return effect
    }

    /** Sets the holder of each landmark whose point claim [c] (parsed as [g], joint by [joint]) covers. */
    private fun updateHolders(
        c: ClaimDto,
        g: MultiPolygon,
        joint: JointTarget?,
    ) {
        if (approvals.isEmpty()) return
        val envelope = g.envelopeInternal
        val candidates = approvals.indices.filter { envelope.covers(approvals[it].lon, approvals[it].lat) }
        if (candidates.isEmpty()) return
        // Prepared once per claim (and per group land), so each point test is an indexed lookup
        val claim = PreparedGeometryFactory.prepare(g)
        val union = lazy { joint?.let { PreparedGeometryFactory.prepare(it.union) } }
        for (k in candidates) {
            val pt = landmarkPoints[k]
            if (!claim.covers(pt)) continue
            val shared =
                joint?.takeIf { j -> j.union.envelopeInternal.covers(pt.x, pt.y) && union.value?.covers(pt) == true }
            val owners = shared?.owners ?: OwnerSet.solo(c.playerId)
            // The same holder claiming it again keeps it since the first time
            if (holders.put(k, owners) != owners) heldFrom[k] = c.acceptedAtMs
        }
    }

    /**
     * The holder of each landmark by id, as of the claims applied so far, by the same rule as the bonus (see [World]);
     * a landmark nobody holds is absent. The holder holds it since the later of the claim that gave them its point and
     * its approval.
     */
    fun landmarkHolders(): Map<String, LandmarkHolder> =
        holders.entries.associate { (k, owners) ->
            approvals[k].id to LandmarkHolder(owners, maxOf(heldFrom.getValue(k), approvals[k].approvedAtMs))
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
        return k.history(HashMap(rootOfMember))
    }

    companion object {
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
