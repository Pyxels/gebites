package de.gebites.core.territory

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.Metric
import de.gebites.core.geo.OWN_STRIP_HALF_WIDTH_M
import de.gebites.core.geo.RIVAL_STRIP_HALF_WIDTH_M
import de.gebites.core.geo.STRIP_NEAR_M
import de.gebites.core.geo.STRIP_REACH_M
import de.gebites.core.geo.ThinStrips
import de.gebites.core.score.MS_PER_MINUTE
import org.locationtech.jts.algorithm.InteriorPointArea
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import java.util.TreeMap

/** Taken areas below this are snap-rounding slivers along shared borders, not land taken. */
const val TAKEN_EPSILON_M2 = 1.0

/** Default minimum area of a land component that gets its own badge (the largest always gets one). */
const val BADGE_MIN_M2 = 5_000.0

/**
 * What one claim did: the claim's area, the area new to the claimer (land of others included), and the area taken
 * from each other player (entries of at least [TAKEN_EPSILON_M2] only). The thin strips the claim took beside it
 * (rule 33) are part of it: they count in its area, as new and as taken.
 *
 * A joint claim (see [World]) also has the group's root seq as [jointWith], the players who now own its shared part
 * as [owners] (sorted, the claimer included; just the claimer when solo) and that part's area as [sharedM2].
 */
data class ClaimEffect(
    val seq: Long,
    val playerId: String,
    val claimM2: Double,
    val gainedM2: Double,
    val takenFrom: Map<String, Double>,
    val owners: List<String> = listOf(playerId),
    val sharedM2: Double = 0.0,
    val jointWith: Long? = null,
    /**
     * The land taken from other players, each piece counted once however many of them owned it (at least
     * [TAKEN_EPSILON_M2], else 0): what the steal bonus pays for (rule 32). For a joint claim it includes the land of
     * its shared part that its group's earlier claims took from others (see [StealTrace]): each runner of a group is
     * paid for the land their own loop took.
     */
    val stolenM2: Double = 0.0,
    /** Whom [stolenM2] was taken from, by player (a co-owned piece counts for each owner; at least [TAKEN_EPSILON_M2]). */
    val stolenFrom: Map<String, Double> = emptyMap(),
)

/**
 * What a claim took from others, for the steal bonus (rule 32): in [groupTaken] what its group's earlier claims took
 * from players outside the group, by player (null: the claim is not joint, or nothing is known), and out of the claim
 * the land it is paid for by whom it was taken from ([paid]: taken by itself, or its group's takings it now co-owns;
 * a co-owned piece once per owner), what of that came from its group ([groupFrom]), and its [shared] part.
 */
internal class StealTrace(
    val groupTaken: Map<String, MultiPolygon>?,
) {
    val paid = HashMap<String, MutableList<MultiPolygon>>()
    val groupFrom = TreeMap<String, Double>()
    var shared: MultiPolygon? = null
}

/**
 * The land one claim [seq] holds for [owners] now: what is left of the part of it that went to them (a joint claim
 * has two parts, the shared one and the claimer's own), claimed at [fromMs] (the claim's acceptance). Land ages from
 * that minute (rule 30), and co-owned land earns the group bonus (rule 31).
 */
class LandPiece(
    val seq: Long,
    val owners: OwnerSet,
    val fromMs: Long,
    val land: MultiPolygon,
    val areaM2: Double,
) {
    /** The minute land of this piece ages from. */
    val fromMinute: Long get() = Math.floorDiv(fromMs, MS_PER_MINUTE)

    internal val key: PieceKey get() = PieceKey(seq, owners)
}

/** Orders [LandPiece]s: by claim, then by owners. */
internal data class PieceKey(
    val seq: Long,
    val owners: OwnerSet,
) : Comparable<PieceKey> {
    override fun compareTo(other: PieceKey): Int =
        if (seq != other.seq) seq.compareTo(other.seq) else owners.compareTo(other.owners)
}

/**
 * The land one player earns from, in groups of the same claim minute and co-owner count: [areasM2] of land that ages
 * from [fromMinutes] with [coOwners] owners (1 for solo land), sorted by minute, then by co-owners. Never changed.
 */
class LandEarning(
    val fromMinutes: LongArray,
    val coOwners: IntArray,
    val areasM2: DoubleArray,
) {
    val size: Int get() = areasM2.size

    override fun equals(other: Any?): Boolean =
        other is LandEarning && fromMinutes.contentEquals(other.fromMinutes) &&
            coOwners.contentEquals(other.coOwners) && areasM2.contentEquals(other.areasM2)

    override fun hashCode(): Int =
        (fromMinutes.contentHashCode() * 31 + coOwners.contentHashCode()) * 31 + areasM2.contentHashCode()

    override fun toString(): String =
        (0 until size).joinToString(prefix = "LandEarning(", postfix = ")") {
            "${areasM2[it]} m² from ${fromMinutes[it]} x${coOwners[it]}"
        }

    companion object {
        /** The earning of [player] from [pieces] (in key order, so every device sums the same); null for none. */
        internal fun of(
            player: String,
            pieces: Collection<LandPiece>,
        ): LandEarning? {
            val sums = TreeMap<Pair<Long, Int>, Double>(compareBy<Pair<Long, Int>>({ it.first }, { it.second }))
            for (p in pieces) {
                if (player !in p.owners) continue
                val k = p.fromMinute to p.owners.ids.size
                sums[k] = (sums[k] ?: 0.0) + p.areaM2
            }
            if (sums.isEmpty()) return null
            return LandEarning(
                sums.keys.map { it.first }.toLongArray(),
                sums.keys.map { it.second }.toIntArray(),
                sums.values.toDoubleArray(),
            )
        }
    }
}

/** Where to draw a badge: inside one of the land components of [owners]. */
data class BadgePoint(
    val owners: OwnerSet,
    val lon: Double,
    val lat: Double,
    val areaM2: Double,
)

/** Where a joint claim goes: the shared part (the claim within [union]) to [owners]. */
internal class JointTarget(
    val owners: OwnerSet,
    val union: MultiPolygon,
)

/**
 * Who owns which land: a partition keyed by [OwnerSet] (solo land and co-owned land). Owner sets are kept sorted by
 * key, so every device applies claims in the same order. A player's area is the sum over every set holding them.
 *
 * The same land is also kept as [pieces], one per claim and owner set: each claim's land as it survives, with its
 * time, so it ages from its own claim (rule 30) and draws as its own piece. A player's [earnings] group them by claim
 * minute and co-owners, for scoring.
 *
 * After each claim, thin strips it leaves next to older land go to it (rule 33, see [ThinStrips]): of each piece of
 * the claimer's (or for a joint claim, the group's) own land it cut, the parts now narrower than 30 m that were not
 * before; of each other owner set's land it cut, judged on that set's whole land, the parts now narrower than 20 m
 * that were not before. A joint claim shares the parts of its own extra land under 30 m wide within 30 m of its
 * shared land too. Own and group strips of a joint claim go to its shared land, other players' strips to the part of
 * the claim they border most (the runner's own on a tie); never to an empty part. Moved land joins the claim's piece,
 * so it ages from the claim, and counts as taken like the claim's own land. A solo claim over land its runner co-owns
 * with others judges that land as other players' land (rules 12 and 32).
 */
class Territory internal constructor(
    private val owners: TreeMap<OwnerSet, MultiPolygon> = TreeMap(),
    private val setAreas: TreeMap<OwnerSet, Double> = TreeMap(),
    private val areas: TreeMap<String, Double> = TreeMap(),
    private val gainedAt: TreeMap<OwnerSet, Long> = TreeMap(),
    private val pieceMap: TreeMap<PieceKey, LandPiece> = TreeMap(),
    private val earningMap: TreeMap<String, LandEarning> = TreeMap(),
    private val playerPieces: TreeMap<String, TreeMap<PieceKey, LandPiece>> = TreeMap(),
) {
    /** Whether the last [apply] changed any player's [earnings]. */
    internal var earningsChanged: Boolean = false
        private set

    val byOwner: Map<OwnerSet, MultiPolygon> get() = owners

    /** Each claim's land as it survives, by claim, then by owners (see [LandPiece]). */
    val pieces: Collection<LandPiece> get() = pieceMap.values

    /** What each player earns from (see [LandEarning]), players without land left out. */
    val earnings: Map<String, LandEarning> get() = earningMap

    /**
     * The piece of [owners] (any owners when null) that covers the point ([lon], [lat]), the newest claim's on a shared
     * border; null for none.
     */
    fun pieceAt(
        lon: Double,
        lat: Double,
        owners: OwnerSet? = null,
    ): LandPiece? {
        val pt = Geo.FACTORY.createPoint(Coordinate(lon, lat))
        return pieceMap.values.lastOrNull {
            (owners == null || it.owners == owners) && it.land.envelopeInternal.covers(lon, lat) && it.land.covers(pt)
        }
    }

    /** The seq of the latest claim that gave [owners] land (higher is newer), or -1 for a set holding none. */
    fun lastGainSeq(owners: OwnerSet): Long = gainedAt[owners] ?: -1

    /** The land area per player (co-owned land counts fully for each owner), players without land left out. */
    val areasM2: Map<String, Double> get() = areas

    fun areaM2(playerId: String): Double = areas[playerId] ?: 0.0

    /** A copy that later claims do not change (geometries are shared; they are never mutated). */
    fun snapshot(): Territory =
        Territory(
            TreeMap(owners),
            TreeMap(setAreas),
            TreeMap(areas),
            TreeMap(gainedAt),
            TreeMap(pieceMap),
            TreeMap(earningMap),
            TreeMap<String, TreeMap<PieceKey, LandPiece>>().also { copy ->
                for ((id, pieces) in playerPieces) copy[id] = TreeMap(pieces)
            },
        )

    /**
     * The land the last [apply] moved by rule 33, by the owners it went to: the strips of older land it left, and for
     * a joint claim the thin parts of its own extra land it shared. Empty when it moved none.
     */
    internal var lastMoved: List<Pair<OwnerSet, MultiPolygon>> = emptyList()
        private set

    internal fun apply(
        seq: Long,
        playerId: String,
        g: MultiPolygon,
        joint: JointTarget? = null,
        jointWith: Long? = null,
        atMs: Long = 0,
        steal: StealTrace? = null,
    ): ClaimEffect {
        val solo = OwnerSet.solo(playerId)
        val envelope = g.envelopeInternal
        val metric = lazy { Metric(envelope) }
        val moved = ArrayList<Pair<OwnerSet, MultiPolygon>>()
        val parts =
            if (joint == null) {
                listOf(solo to g)
            } else {
                var shared = Geo.intersection(g, joint.union)
                var own = Geo.difference(g, joint.union)
                // Rule 33: the runner's own extra land under 30 m wide is shared too, next to the shared land
                val thin = ownThin(own, shared, metric)
                if (!thin.isEmpty) {
                    shared = Geo.union(shared, thin)
                    own = Geo.difference(own, thin)
                    moved += joint.owners to thin
                }
                listOf(joint.owners to shared, solo to own)
            }
        val held =
            owners.entries
                .filter { (k, land) -> playerId in k && land.envelopeInternal.intersects(envelope) }
                .map { it.value }
        val heldBefore = held.singleOrNull() ?: Geo.unionAll(held)
        var gained = Areas.m2(Geo.difference(g, heldBefore))
        val taken = TreeMap<String, Double>()
        var stolen = 0.0
        val touched = HashSet<String>()
        // What the group took from others before (not from its own runners), all of them at once
        val groupTaken = steal?.groupTaken?.takeIf { joint != null && it.isNotEmpty() }
        val groupTakenAll = groupTaken?.let { lazy { Geo.unionAll(it.values.toList()) } }
        // The land of the owner sets and pieces the claim changed by a square metre or more, as it was before (rule 33)
        val setsBefore = TreeMap<OwnerSet, MultiPolygon>()
        val piecesBefore = TreeMap<PieceKey, MultiPolygon>()

        /**
         * Gives [region] to [target]: takes it from every other owner set and piece, into the claim's piece. A strip
         * (rule 33) comes [from] one owner set only, which alone gives land, along with the crumbs under
         * [TAKEN_EPSILON_M2] it would leave of it. The land given.
         */
        fun give(
            target: OwnerSet,
            given: MultiPolygon,
            from: OwnerSet? = null,
        ): MultiPolygon {
            var region = given
            var fromRest: MultiPolygon? = null
            if (from != null && from != target) {
                val land = owners[from] ?: return Geo.EMPTY
                val rest = near(land, region.envelopeInternal) { Geo.difference(it, region) }
                val (crumbs, kept) =
                    (0 until rest.numGeometries)
                        .map { rest.getGeometryN(it) as Polygon }
                        .partition { Areas.m2(it) < TAKEN_EPSILON_M2 && it.intersects(region) }
                if (crumbs.isNotEmpty()) {
                    region = Geo.union(region, Geo.FACTORY.createMultiPolygon(crumbs.toTypedArray()))
                    fromRest = Geo.FACTORY.createMultiPolygon(kept.toTypedArray())
                } else {
                    fromRest = rest
                }
            }
            val regionEnvelope = region.envelopeInternal
            val shared = joint != null && target == joint.owners
            if (shared && steal != null) steal.shared = steal.shared?.let { Geo.union(it, region) } ?: region
            for ((other, land) in owners.entries.toList()) {
                if (other == target || (from != null && other != from)) continue
                if (!land.envelopeInternal.intersects(regionEnvelope)) continue
                // A strip lies within the land it comes from
                val part = lazy { if (from != null) region else Geo.intersection(land, region) }
                val losers = other.ids.filter { it !in target }
                if (losers.isNotEmpty()) {
                    val piece = Areas.m2(part.value)
                    for (id in losers) taken[id] = (taken[id] ?: 0.0) + piece
                    // Owner sets do not overlap: land of several owners counts once
                    stolen += piece
                    if (steal != null && piece > 0.0) {
                        for (id in losers) steal.paid.getOrPut(id) { ArrayList() } += part.value
                    }
                } else if (shared && steal != null && groupTaken != null && groupTakenAll != null) {
                    // The group's land the claim now co-owns: what the group took from others counts for it too
                    if (!part.value.isEmpty) {
                        val all = Areas.m2(Geo.intersection(part.value, groupTakenAll.value))
                        if (all > 0.0) {
                            stolen += all
                            for ((id, took) in groupTaken) {
                                val got = Geo.intersection(part.value, took)
                                if (got.isEmpty) continue
                                steal.paid.getOrPut(id) { ArrayList() } += got
                                steal.groupFrom[id] = (steal.groupFrom[id] ?: 0.0) + Areas.m2(got)
                            }
                        }
                    }
                }
                val areaBefore = setAreas[other] ?: 0.0
                set(other, fromRest ?: Geo.difference(land, region))
                if (areaBefore - (setAreas[other] ?: 0.0) >= TAKEN_EPSILON_M2) setsBefore.putIfAbsent(other, land)
            }
            val targetLand = owners[target] ?: Geo.EMPTY
            set(
                target,
                if (from ==
                    null
                ) {
                    Geo.union(targetLand, region)
                } else {
                    near(targetLand, regionEnvelope) { Geo.union(it, region) }
                },
            )
            if (target in owners) gainedAt[target] = seq
            cutPieces(region, regionEnvelope, touched, piecesBefore, from)
            val key = PieceKey(seq, target)
            val land = pieceMap[key]?.let { Geo.union(it.land, region) } ?: region
            setPiece(LandPiece(seq, target, atMs, land, Areas.m2(land)))
            touched += target.ids
            return region
        }

        for ((target, region) in parts) if (!region.isEmpty) give(target, region)
        // Rule 33: strips of older land the claim left go to it
        val group = joint?.owners ?: solo
        val strips = strips(seq, g, group, setsBefore, piecesBefore, metric)
        var movedOutM2 = 0.0
        if (strips.isNotEmpty()) {
            // By target, then by the owner set they come from; never into a part of the claim that is empty
            val byTarget = TreeMap<OwnerSet, TreeMap<OwnerSet, MutableList<MultiPolygon>>>()
            val filled = parts.filter { !it.second.isEmpty }
            val filledM = lazy { filled.map { (target, region) -> target to metric.value.toMetres(region) } }
            for ((from, strip) in strips) {
                if (from.ids.all { it in group }) {
                    // The own land of a runner or group goes to the claim's shared land for a joint run; without
                    // any, only the runner's own land moves, to their own part
                    val target =
                        when {
                            filled.any { it.first == group } -> group
                            from == solo && filled.any { it.first == solo } -> solo
                            else -> continue
                        }
                    byTarget.getOrPut(target) { TreeMap() }.getOrPut(from) { ArrayList() } += strip
                    continue
                }
                // Other players' land: each strip to the part of the claim it borders most, the runner's own part on
                // a tie; one bordering neither stays
                for (n in 0 until strip.numGeometries) {
                    val p = Geo.FACTORY.createMultiPolygon(arrayOf(strip.getGeometryN(n) as Polygon))
                    val best =
                        if (filled.size == 1) {
                            filled[0].first
                        } else {
                            val pm = metric.value.toMetres(p)
                            var best: OwnerSet? = null
                            var bestM2 = 0.0
                            for ((target, regionM) in filledM.value) {
                                val m2 =
                                    try {
                                        ThinStrips.borderM2(pm, regionM)
                                    } catch (e: RuntimeException) {
                                        0.0
                                    }
                                if (m2 > 0.0 && m2 >= bestM2) {
                                    best = target
                                    bestM2 = m2
                                }
                            }
                            best ?: continue
                        }
                    byTarget.getOrPut(best) { TreeMap() }.getOrPut(from) { ArrayList() } += p
                }
            }
            for ((target, _) in parts) {
                val bySource = byTarget[target] ?: continue
                val gave = ArrayList<MultiPolygon>()
                for ((from, list) in bySource) {
                    val region = list.singleOrNull() ?: Geo.unionAll(list)
                    if (region.isEmpty) continue
                    val given = give(target, region, from)
                    if (given.isEmpty) continue
                    val m2 = Areas.m2(given)
                    if (playerId !in from) gained += m2
                    movedOutM2 += m2
                    gave += given
                }
                if (gave.isNotEmpty()) moved += target to (gave.singleOrNull() ?: Geo.unionAll(gave))
            }
        }
        lastMoved = moved
        earningsChanged = false
        for (id in touched) {
            val earning = playerPieces[id]?.let { LandEarning.of(id, it.values) }
            val before = earningMap[id]
            if (earning == before) continue
            earningsChanged = true
            if (earning == null) earningMap.remove(id) else earningMap[id] = earning
        }
        val shared = if (joint == null) 0.0 else pieceMap[PieceKey(seq, joint.owners)]?.areaM2 ?: 0.0
        val sharedOwners = joint?.owners?.ids ?: solo.ids
        val stolenFrom = TreeMap<String, Double>()
        if (stolen >= TAKEN_EPSILON_M2) {
            for ((id, m2) in taken) stolenFrom[id] = m2
            steal?.groupFrom?.forEach { (id, m2) -> stolenFrom[id] = (stolenFrom[id] ?: 0.0) + m2 }
        }
        return ClaimEffect(
            seq,
            playerId,
            Areas.m2(g) + movedOutM2,
            gained,
            taken.filterValues { it >= TAKEN_EPSILON_M2 },
            sharedOwners,
            shared,
            jointWith,
            if (stolen >= TAKEN_EPSILON_M2) stolen else 0.0,
            stolenFrom.filterValues { it >= TAKEN_EPSILON_M2 },
        )
    }

    /**
     * [op] done on the polygons of [land] whose box meets [box] only, the others kept as they are: for a small region
     * (a strip) taken from or added to large land, which then costs as much as the land near it.
     */
    private inline fun near(
        land: MultiPolygon,
        box: Envelope,
        op: (MultiPolygon) -> MultiPolygon,
    ): MultiPolygon {
        val near = ArrayList<Polygon>()
        val far = ArrayList<Polygon>()
        for (n in 0 until land.numGeometries) {
            val p = land.getGeometryN(n) as Polygon
            if (p.envelopeInternal.intersects(box)) near += p else far += p
        }
        if (far.isEmpty()) return op(land)
        val done = op(Geo.FACTORY.createMultiPolygon(near.toTypedArray()))
        for (n in 0 until done.numGeometries) far += done.getGeometryN(n) as Polygon
        return Geo.FACTORY.createMultiPolygon(far.toTypedArray())
    }

    /**
     * The parts of [own] (a joint claim's own extra land) narrower than 30 m and within [STRIP_NEAR_M] of its [shared]
     * part, on the grid (pieces under 1 m² stay): a thin far appendix is no GPS strip. Empty without shared land, and
     * when the opening fails (the same everywhere).
     */
    private fun ownThin(
        own: MultiPolygon,
        shared: MultiPolygon,
        metric: Lazy<Metric>,
    ): MultiPolygon {
        if (own.isEmpty || shared.isEmpty) return Geo.EMPTY
        return try {
            val m = metric.value
            val thin = ThinStrips.thin(m.toMetres(own), OWN_STRIP_HALF_WIDTH_M) ?: return Geo.EMPTY
            if (thin.isEmpty) return Geo.EMPTY
            val beside = ThinStrips.intersection(thin, ThinStrips.grow(m.toMetres(shared), STRIP_NEAR_M))
            if (beside.isEmpty) return Geo.EMPTY
            // Grown a little, so that cut from the land in degrees it takes the land up to its edge
            withoutSlivers(Geo.intersection(own, m.toDegrees(ThinStrips.grow(beside, ThinStrips.SLACK_M))))
        } catch (e: RuntimeException) {
            Geo.EMPTY
        }
    }

    /**
     * The strips of older land claim [seq] (its land [g], owned by [group]) made (rule 33), by the owner set they are
     * taken from, in key order: of each piece of the group's own land it changed ([piecesBefore]), the parts now
     * narrower than 30 m that were not before; of the land of each other owner set it changed ([setsBefore]), judged
     * on that set's whole land, those narrower than 20 m. Only within [STRIP_NEAR_M] of the claim, pieces under
     * [TAKEN_EPSILON_M2] left out.
     */
    private fun strips(
        seq: Long,
        g: MultiPolygon,
        group: OwnerSet,
        setsBefore: Map<OwnerSet, MultiPolygon>,
        piecesBefore: Map<PieceKey, MultiPolygon>,
        metric: Lazy<Metric>,
    ): List<Pair<OwnerSet, MultiPolygon>> {
        if (setsBefore.isEmpty() && piecesBefore.isEmpty()) return emptyList()
        val m = lazy { metric.value }
        val gM = lazy { m.value.toMetres(g) }
        val near = lazy { ThinStrips.grow(gM.value, STRIP_NEAR_M) }
        // What an opening looks at to tell what is thin near the claim, in metres and in degrees
        val reach = lazy { Envelope(gM.value.envelopeInternal).apply { expandBy(STRIP_REACH_M) } }
        val reachDegrees = lazy { m.value.toDegrees(reach.value) }
        val out = ArrayList<Pair<OwnerSet, MultiPolygon>>()

        fun strip(
            owners: OwnerSet,
            before: MultiPolygon,
            after: MultiPolygon,
            halfWidthM: Double,
        ) {
            // Should a buffer or overlay ever fail, no strip moves: the same input fails the same on every device
            val strip =
                try {
                    val made =
                        ThinStrips.created(
                            { m.value.toMetres(before, reachDegrees.value) },
                            m.value.toMetres(after, reachDegrees.value),
                            halfWidthM,
                            near.value,
                            reach.value,
                        )
                    if (made.isEmpty) return
                    withoutSlivers(Geo.intersection(after, m.value.toDegrees(made)))
                } catch (e: RuntimeException) {
                    return
                }
            if (!strip.isEmpty) out += owners to strip
        }
        for ((key, before) in piecesBefore) {
            if (key.seq == seq || !key.owners.ids.all { it in group }) continue
            val after = pieceMap[key]?.land ?: continue
            strip(key.owners, before, after, OWN_STRIP_HALF_WIDTH_M)
        }
        for ((set, before) in setsBefore) {
            if (set.ids.all { it in group }) continue
            val after = owners[set] ?: continue
            strip(set, before, after, RIVAL_STRIP_HALF_WIDTH_M)
        }
        return out
    }

    private fun withoutSlivers(g: MultiPolygon): MultiPolygon {
        if (g.isEmpty) return g
        val kept =
            (0 until g.numGeometries)
                .map { g.getGeometryN(it) as Polygon }
                .filter { Areas.m2(it) >= TAKEN_EPSILON_M2 }
        return if (kept.size == g.numGeometries) g else Geo.FACTORY.createMultiPolygon(kept.toTypedArray())
    }

    /**
     * Takes [region] out of every piece (the new claim's piece goes in next); a rest under [TAKEN_EPSILON_M2] (a sliver
     * along the border) goes too. Notes the owners of the pieces it changed, and in [before] the land of a piece it
     * cut as it was (the first time only). Only the pieces of [from] when given.
     */
    private fun cutPieces(
        region: MultiPolygon,
        regionEnvelope: Envelope,
        touched: MutableSet<String>,
        before: MutableMap<PieceKey, MultiPolygon>,
        from: OwnerSet? = null,
    ) {
        for (p in pieceMap.values.toList()) {
            if (from != null && p.owners != from) continue
            if (!p.land.envelopeInternal.intersects(regionEnvelope)) continue
            val rest = Geo.difference(p.land, region)
            val area = if (rest.isEmpty) 0.0 else Areas.m2(rest)
            if (area < TAKEN_EPSILON_M2) {
                removePiece(p)
            } else {
                // Unchanged (it only touches the region): kept as it is
                if (area == p.areaM2) continue
                if (p.areaM2 - area >= TAKEN_EPSILON_M2) before.putIfAbsent(p.key, p.land)
                setPiece(LandPiece(p.seq, p.owners, p.fromMs, rest, area))
            }
            touched += p.owners.ids
        }
    }

    private fun setPiece(piece: LandPiece) {
        pieceMap[piece.key] = piece
        for (id in piece.owners.ids) playerPieces.getOrPut(id) { TreeMap() }[piece.key] = piece
    }

    private fun removePiece(piece: LandPiece) {
        pieceMap.remove(piece.key)
        for (id in piece.owners.ids) {
            val mine = playerPieces[id] ?: continue
            mine.remove(piece.key)
            if (mine.isEmpty()) playerPieces.remove(id)
        }
    }

    /**
     * Writes the maps as they are: the land, the areas and gains replay worked out for it, and the pieces (their
     * earnings follow from them).
     */
    internal fun write(out: SnapshotWriter) {
        out.count(owners.size)
        for ((key, land) in owners) {
            out.owners(key)
            out.geometry(land)
        }
        out.count(setAreas.size)
        for ((key, area) in setAreas) {
            out.owners(key)
            out.double(area)
        }
        out.doubles(areas)
        out.count(gainedAt.size)
        for ((key, seq) in gainedAt) {
            out.owners(key)
            out.long(seq)
        }
        out.count(pieceMap.size)
        for (p in pieceMap.values) {
            out.long(p.seq)
            out.owners(p.owners)
            out.long(p.fromMs)
            out.geometry(p.land)
            out.double(p.areaM2)
        }
    }

    /** Takes what [write] wrote; only for a territory that is still empty. */
    internal fun read(input: SnapshotReader) {
        check(owners.isEmpty() && setAreas.isEmpty() && areas.isEmpty() && gainedAt.isEmpty() && pieceMap.isEmpty()) {
            "only an empty territory is read into"
        }
        repeat(input.count()) { owners[input.owners()] = input.geometry() }
        repeat(input.count()) { setAreas[input.owners()] = input.double() }
        areas.putAll(input.doubles())
        repeat(input.count()) { gainedAt[input.owners()] = input.long() }
        repeat(input.count()) {
            setPiece(LandPiece(input.long(), input.owners(), input.long(), input.geometry(), input.double()))
        }
        for ((id, mine) in playerPieces) LandEarning.of(id, mine.values)?.let { earningMap[id] = it }
    }

    private fun set(
        key: OwnerSet,
        land: MultiPolygon,
    ) {
        if (land.isEmpty) {
            if (owners.remove(key) == null) return
            setAreas.remove(key)
            gainedAt.remove(key)
        } else {
            owners[key] = land
            setAreas[key] = Areas.m2(land)
        }
        // Sums in key order, so every device gets the same doubles
        for (id in key.ids) {
            var sum = 0.0
            var any = false
            for ((k, a) in setAreas) {
                if (id in k) {
                    sum += a
                    any = true
                }
            }
            if (any) areas[id] = sum else areas.remove(id)
        }
    }

    /**
     * One badge per land component of at least [minM2], and always one in each owner set's largest component. The
     * point is an interior point, so it lies inside even for polygons with holes.
     */
    fun badgePoints(minM2: Double = BADGE_MIN_M2): List<BadgePoint> =
        owners.flatMap { (owner, land) ->
            val parts = (0 until land.numGeometries).map { land.getGeometryN(it) as Polygon }
            val withArea = parts.map { it to Areas.m2(it) }
            val largest = withArea.maxByOrNull { it.second }?.first
            withArea
                .filter { (p, a) -> a >= minM2 || p === largest }
                .map { (p, a) ->
                    val c = InteriorPointArea.getInteriorPoint(p)
                    BadgePoint(owner, c.x, c.y, a)
                }
        }
}
