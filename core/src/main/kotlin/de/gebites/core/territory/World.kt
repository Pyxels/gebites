package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.LinkEvents
import org.locationtech.jts.geom.MultiPolygon

/** The land areas per player right after a claim accepted at [tMs]. */
data class TimelineEntry(
    val tMs: Long,
    val areas: Map<String, Double>,
)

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
 */
class World(
    private val overrides: Map<Long, Long?> = emptyMap(),
    private val joinedAtMs: Map<Long, Long> = emptyMap(),
    private val retracted: Set<Long> = emptySet(),
    checkpoints: CheckpointPolicy? = null,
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

    /** One entry per claim, in seq order. */
    val timeline: List<TimelineEntry> get() = mutableTimeline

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
        mutableTimeline += TimelineEntry(c.acceptedAtMs, territory.areasM2.toMap())
        keeper?.add(c, g, joint, territory)
        return effect
    }

    /** The history of the claims applied so far, a copy later claims do not change. Needs a [CheckpointPolicy]. */
    fun history(): WorldHistory {
        val k = checkNotNull(keeper) { "a world without a checkpoint policy keeps no history" }
        return k.history(HashMap(rootOfMember))
    }

    companion object {
        /**
         * Replays [claims] in seq order with the link events [links] (see [LinkEvents]), keeping history by the
         * [checkpoints] policy when given.
         */
        fun replay(
            claims: List<ClaimDto>,
            links: List<LinkEventDto> = emptyList(),
            checkpoints: CheckpointPolicy? = null,
        ): World =
            World(
                LinkEvents.overrides(links),
                LinkEvents.joinedAt(links),
                LinkEvents.retracted(links),
                checkpoints,
            ).also { w ->
                claims.sortedBy { it.seq }.forEach(w::apply)
            }
    }
}
