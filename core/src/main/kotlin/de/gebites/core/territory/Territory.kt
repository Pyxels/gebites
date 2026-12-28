package de.gebites.core.territory

import de.gebites.core.EARTH_RADIUS_M
import de.gebites.core.geo.Areas
import de.gebites.core.geo.CRUMB_GAP_M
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
import org.locationtech.jts.geom.Point
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.TopologyException
import org.locationtech.jts.geom.prep.PreparedGeometryFactory
import org.locationtech.jts.operation.relateng.RelateNG
import org.locationtech.jts.operation.relateng.RelatePredicate
import java.util.TreeMap

/** Taken areas below this are snap-rounding slivers along shared borders, not land taken. */
const val TAKEN_EPSILON_M2 = 1.0

/**
 * How much of a bay grown by [ThinStrips.SLACK_M] may lie outside the land around it grown by [ENCLOSED_HAIR_M] (in m²,
 * on the 1 cm grid) for it still to count as enclosed: none but specks, far less than any opening.
 */
private const val ENCLOSED_SLACK_M2 = 0.001

/** How much the land around a bay is grown to tell its edges from an opening: more than rounding, less than a gap. */
private const val ENCLOSED_HAIR_M = 0.05

/** Metres in a degree of latitude, more than in a degree of longitude anywhere. */
private const val METRES_PER_DEGREE_LAT = EARTH_RADIUS_M * Math.PI / 180

/** Default minimum area of a land component that gets its own badge (the largest always gets one). */
const val BADGE_MIN_M2 = 5_000.0

/**
 * What one claim did: the claim's area, the area new to the claimer (land of others included), and the area taken
 * from each other player (entries of at least [TAKEN_EPSILON_M2] only). The thin strips the claim took beside it
 * (rule 33) are part of it: they count in its area, as new and as taken. So do the gaps nobody held it filled, in its
 * area and as new only.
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
     * [TAKEN_EPSILON_M2], else 0): what the steal bonus pays for (rule 32). A joint claim is not paid for land of its
     * partners (the players of its group), in its shared part or in its runner's own part; it is paid for the land of
     * its shared part that its group's earlier claims took from others (see [StealTrace]): each runner of a group is
     * paid for the land their own loop took.
     */
    val stolenM2: Double = 0.0,
    /** Whom [stolenM2] was taken from, by player (a co-owned piece counts for each owner; at least [TAKEN_EPSILON_M2]). */
    val stolenFrom: Map<String, Double> = emptyMap(),
    /**
     * For the season awards (rule 43): the part of the claim nobody held, and the part its player held already (solo or
     * co-owned). For a joint claim land its group's earlier claims cover counts as it was before them, so it does not
     * matter who of a group synced first.
     */
    val newM2: Double = 0.0,
    val ownM2: Double = 0.0,
)

/**
 * The land a claim covers as it was before the claim, or before the first claim of its group that covers it (rule 43):
 * the [free] land nobody held, and the land [held] by each player (co-owned land under each of its owners).
 */
internal class LandBefore(
    val free: MultiPolygon,
    val held: Map<String, MultiPolygon>,
)

/**
 * What a claim took from others, for the steal bonus (rule 32): in [groupTaken] what its group's earlier claims took
 * from players outside the group, by player (null: the claim is not joint, or nothing is known), and out of the claim
 * the land it is paid for by whom it was taken from ([paid]: taken by itself from players other than its partners, or
 * its group's takings it now co-owns; a co-owned piece once per owner), and what of that came from its group
 * ([groupFrom]).
 */
internal class StealTrace(
    val groupTaken: Map<String, MultiPolygon>?,
) {
    val paid = HashMap<String, MutableList<MultiPolygon>>()
    val groupFrom = TreeMap<String, Double>()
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
 * before, and the polygons it cut that are left narrower than 30 m everywhere, mostly within 30 m of it, whole, also
 * when they were that narrow before; of each other owner set's land it cut, judged on that set's whole land, the
 * parts now narrower than 20 m that were not before. A joint claim shares the parts of its own extra land under 30 m
 * wide within 30 m of its shared land too, and the polygons of it narrower than 30 m everywhere, mostly within 30 m of
 * it, but only what touches the shared land. Own and group strips of a joint claim go to its shared land, other
 * players' strips to the part of the claim they border most (the runner's own on a tie); never to an empty part.
 * Moved land joins the claim's piece, so it ages from the claim, and counts as taken like the claim's own land. Last,
 * crumbs under [TAKEN_EPSILON_M2] of other players' land beside the claim (within [CRUMB_GAP_M]) go to it; they count
 * as taken but pay no steal bonus. Before the crumbs, land nobody holds left narrower than 30 m between the claim and
 * older land of its runner or group goes to it (see [gaps]): to its shared part for a joint claim (its runner's own
 * part only when it has none), as new land, taken from nobody. A solo claim over land its runner co-owns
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
     * The land the last [apply] moved by rule 33, by the owners it went to: the strips of older land it left, the gaps
     * nobody held it filled, and for a joint claim the thin parts of its own extra land it shared. Empty when it moved
     * none.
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
        val group = joint?.owners ?: solo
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
                var thin = ownThin(own, shared, metric)
                if (!thin.isEmpty) {
                    shared = Geo.union(shared, thin)
                    // With the crumbs under TAKEN_EPSILON_M2 the cut would leave of the runner's own part
                    val (crumbs, kept) = crumbs(Geo.difference(own, thin), thin)
                    own = kept
                    if (!crumbs.isEmpty) {
                        shared = Geo.union(shared, crumbs)
                        thin = Geo.union(thin, crumbs)
                    }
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
        // What of it the steal bonus pays for, by whom it was taken from
        val paidFrom = TreeMap<String, Double>()
        var stolen = 0.0
        val touched = HashSet<String>()
        // The crumbs of other owner sets' land the claim's parts took along
        var crumbM2 = 0.0
        // What the group took from others before (not from its own runners), all of them at once
        val groupTaken = steal?.groupTaken?.takeIf { joint != null && it.isNotEmpty() }
        val groupTakenAll = groupTaken?.let { lazy { Geo.unionAll(it.values.toList()) } }
        // The land of the owner sets and pieces the claim changed by a square metre or more, as it was before (rule 33)
        val setsBefore = TreeMap<OwnerSet, MultiPolygon>()
        val piecesBefore = TreeMap<PieceKey, MultiPolygon>()

        // The claim's land, to tell crumbs beside it from land within it (of the claim's other part)
        val claimArea = lazy { PreparedGeometryFactory.prepare(g) }

        /**
         * Gives [region] to [target]: takes it from every other owner set and piece, into the claim's piece. A strip
         * (rule 33) comes [from] one owner set only, which alone gives land, along with the crumbs under
         * [TAKEN_EPSILON_M2] it would leave of it. Land of other players the claim takes leaves no crumbs beside the
         * claim either. Crumbs count as taken but never pay the steal bonus, and nothing does without [pays]. The
         * land given.
         */
        fun give(
            target: OwnerSet,
            given: MultiPolygon,
            from: OwnerSet? = null,
            pays: Boolean = true,
        ): MultiPolygon {
            var region = given
            val paying = if (pays) given else Geo.EMPTY
            var fromRest: MultiPolygon? = null
            if (from != null && from != target) {
                val land = owners[from] ?: return Geo.EMPTY
                val (crumbs, kept) = crumbs(near(land, region.envelopeInternal) { Geo.difference(it, region) }, region)
                if (!crumbs.isEmpty) region = Geo.union(region, crumbs)
                fromRest = kept
            }
            val shared = joint != null && target == joint.owners
            val leftCrumbs = ArrayList<MultiPolygon>()
            val box = region.envelopeInternal
            for ((other, land) in owners.entries.toList()) {
                if (other == target || (from != null && other != from)) continue
                if (!land.envelopeInternal.intersects(box)) continue
                val rest: MultiPolygon
                // What the claim takes of it, and what of that may pay the steal bonus
                val part: Lazy<MultiPolygon>
                val paid: Lazy<MultiPolygon>
                var crumbM2Here = 0.0
                if (from != null) {
                    // A strip lies within the land it comes from
                    rest = checkNotNull(fromRest)
                    part = lazyOf(region)
                    paid = lazyOf(paying)
                } else {
                    part = lazy { Geo.intersection(land, region) }
                    paid = part
                    val cut = Geo.difference(land, region)
                    if (other.ids.all { it in group }) {
                        rest = cut
                    } else {
                        // Crumbs of other players' land beside the claim, not within its other part
                        val (crumbs, kept) = crumbs(cut, region) { !claimArea.value.containsProperly(it) }
                        rest = kept
                        if (!crumbs.isEmpty) {
                            leftCrumbs += crumbs
                            crumbM2Here = Areas.m2(crumbs)
                            if (playerId !in other) gained += crumbM2Here
                            crumbM2 += crumbM2Here
                        }
                    }
                }
                val losers = other.ids.filter { it !in target }
                if (losers.isNotEmpty()) {
                    val piece = Areas.m2(part.value) + crumbM2Here
                    for (id in losers) taken[id] = (taken[id] ?: 0.0) + piece
                    // A run together pays nothing for its partners' land, in its own part too (rule 32)
                    val payers = if (joint == null) losers else losers.filter { it !in joint.owners }
                    val pay = if (payers.isEmpty() || paid.value.isEmpty) 0.0 else Areas.m2(paid.value)
                    if (pay > 0.0) {
                        for (id in payers) paidFrom[id] = (paidFrom[id] ?: 0.0) + pay
                        // Owner sets do not overlap: land of several owners counts once
                        stolen += pay
                        if (steal != null) {
                            for (id in payers) steal.paid.getOrPut(id) { ArrayList() } += paid.value
                        }
                    }
                } else if (shared && steal != null && groupTaken != null && groupTakenAll != null) {
                    // The group's land the claim now co-owns: what the group took from others counts for it too
                    if (!paid.value.isEmpty) {
                        val all = Areas.m2(Geo.intersection(paid.value, groupTakenAll.value))
                        if (all > 0.0) {
                            stolen += all
                            for ((id, took) in groupTaken) {
                                val got = Geo.intersection(paid.value, took)
                                if (got.isEmpty) continue
                                steal.paid.getOrPut(id) { ArrayList() } += got
                                steal.groupFrom[id] = (steal.groupFrom[id] ?: 0.0) + Areas.m2(got)
                            }
                        }
                    }
                }
                val areaBefore = setAreas[other] ?: 0.0
                set(other, rest)
                if (areaBefore - (setAreas[other] ?: 0.0) >= TAKEN_EPSILON_M2) setsBefore.putIfAbsent(other, land)
            }
            if (leftCrumbs.isNotEmpty()) {
                val crumbs = leftCrumbs.singleOrNull() ?: Geo.unionAll(leftCrumbs)
                region = Geo.union(region, crumbs)
                moved += target to crumbs
            }
            val regionEnvelope = region.envelopeInternal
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

        var movedOutM2 = 0.0

        /** Gives the land of [byTarget] (by target, then by the owner set it comes from) to the claim, in key order. */
        fun moveAll(
            byTarget: Map<OwnerSet, Map<OwnerSet, List<MultiPolygon>>>,
            pays: Boolean = true,
        ) {
            for ((target, _) in parts) {
                val bySource = byTarget[target] ?: continue
                val gave = ArrayList<MultiPolygon>()
                for ((from, list) in bySource) {
                    val region = list.singleOrNull() ?: Geo.unionAll(list)
                    if (region.isEmpty) continue
                    val given = give(target, region, from, pays)
                    if (given.isEmpty) continue
                    val m2 = Areas.m2(given)
                    if (playerId !in from) gained += m2
                    movedOutM2 += m2
                    gave += given
                }
                if (gave.isNotEmpty()) moved += target to (gave.singleOrNull() ?: Geo.unionAll(gave))
            }
        }

        for ((target, region) in parts) if (!region.isEmpty) give(target, region)
        // Rule 33: strips of older land the claim left go to it
        val strips = strips(seq, g, group, setsBefore, piecesBefore, metric)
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
            moveAll(byTarget)
        }
        // Rule 33: land nobody holds left narrower than 30 m between the claim and older land of its runner or group
        // goes to it: to the shared land for a joint run, else to the runner's own part. It is nobody's, so it only
        // joins the claim's land and piece; crumbs of other players' land beside it go in the next step.
        run {
            val filled = parts.filter { !it.second.isEmpty }
            val target =
                when {
                    filled.any { it.first == group } -> group
                    filled.any { it.first == solo } -> solo
                    else -> return@run
                }
            val key = PieceKey(seq, target)
            val claimLand = pieceMap[key]?.land ?: return@run
            val gap = gaps(seq, target, claimLand, metric)
            if (gap.isEmpty) return@run
            val box = gap.envelopeInternal
            set(target, near(owners[target] ?: Geo.EMPTY, box) { Geo.union(it, gap) })
            gainedAt[target] = seq
            val land = near(claimLand, box) { Geo.union(it, gap) }
            setPiece(LandPiece(seq, target, atMs, land, Areas.m2(land)))
            touched += target.ids
            val m2 = Areas.m2(gap)
            gained += m2
            movedOutM2 += m2
            moved += target to gap
        }
        // Crumbs under TAKEN_EPSILON_M2 of other players' land left beside the claim and its strips, within CRUMB_GAP_M
        // of a part of it on the metric grid, go to the first such part: one it touches, else one within the gap. They
        // pay no steal bonus.
        val mine = parts.mapNotNull { (target, _) -> pieceMap[PieceKey(seq, target)]?.let { target to it.land } }
        if (mine.isNotEmpty()) {
            val byTarget = TreeMap<OwnerSet, TreeMap<OwnerSet, MutableList<MultiPolygon>>>()
            val box = Envelope().apply { mine.forEach { expandToInclude(it.second.envelopeInternal) } }
            // Far more than the gap, in degrees (a metre or less up to 80° of latitude), only to pick what to look at
            box.expandBy(1e-5)
            for ((set, land) in owners.entries.toList()) {
                if (set.ids.all { it in group } || !land.envelopeInternal.intersects(box)) continue
                for (n in 0 until land.numGeometries) {
                    val p = land.getGeometryN(n) as Polygon
                    if (!p.envelopeInternal.intersects(box) || Areas.m2(p) >= TAKEN_EPSILON_M2) continue
                    val target =
                        mine.firstOrNull { touches(it.second, p) }?.first
                            ?: mine.firstOrNull { crumbWithinGap(p, it.second, metric.value) }?.first
                            ?: continue
                    byTarget.getOrPut(target) { TreeMap() }.getOrPut(set) { ArrayList() } +=
                        Geo.FACTORY.createMultiPolygon(arrayOf(p))
                }
            }
            if (byTarget.isNotEmpty()) moveAll(byTarget, pays = false)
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
            for ((id, m2) in paidFrom) stolenFrom[id] = m2
            steal?.groupFrom?.forEach { (id, m2) -> stolenFrom[id] = (stolenFrom[id] ?: 0.0) + m2 }
        }
        return ClaimEffect(
            seq,
            playerId,
            Areas.m2(g) + crumbM2 + movedOutM2,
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
     * part, on the grid (pieces under 1 m² stay): a thin far appendix is no GPS strip. With them go, whole, the
     * polygons of [own] narrower than 30 m everywhere and mostly within [STRIP_NEAR_M] of [shared], as they are and once
     * those parts are gone (see [narrowPieces]). Of all that, only what touches [shared] (directly or through the rest
     * of it) is shared: a piece across a road stays the runner's own. Empty without shared land, and when the opening
     * fails (the same everywhere).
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
            val near = ThinStrips.grow(m.toMetres(shared), STRIP_NEAR_M)
            val beside = ThinStrips.intersection(thin, near)
            if (beside.isEmpty) return Geo.EMPTY
            // Grown a little, so that cut from the land in degrees it takes the land up to its edge
            val strips = withoutSlivers(Geo.intersection(own, m.toDegrees(ThinStrips.grow(beside, ThinStrips.SLACK_M))))
            val taken = union(strips, narrowPieces(own, near, m))
            val rest = if (taken.isEmpty) own else Geo.difference(own, taken)
            val all = union(taken, narrowPieces(rest, near, m))
            // Only what touches the shared land, at once or through other parts of it
            val sharedLand = PreparedGeometryFactory.prepare(shared)
            val touching =
                (0 until all.numGeometries).map { all.getGeometryN(it) as Polygon }.filter(sharedLand::intersects)
            if (touching.size == all.numGeometries) all else Geo.FACTORY.createMultiPolygon(touching.toTypedArray())
        } catch (e: RuntimeException) {
            Geo.EMPTY
        }
    }

    /** [a] and [b] together, without an overlay when one is empty. */
    private fun union(
        a: MultiPolygon,
        b: MultiPolygon,
    ): MultiPolygon =
        when {
            b.isEmpty -> a
            a.isEmpty -> b
            else -> Geo.union(a, b)
        }

    /**
     * The polygons of [land] (in degrees) narrower than 30 m everywhere ([ThinStrips.narrow]) that pass [keep] and lie
     * within [near] (in metres, [m]) at least by half, whole: what is left of a runner's own land as a strip of its own
     * beside a claim, also what an opening leaves of it (it may leave a part a little wider than 30 m that is narrower
     * once the thin parts beside it are gone), crumbs included. A long thin arm that only starts beside it stays, as an
     * opening leaves it. One whose buffer fails stays.
     */
    private inline fun narrowPieces(
        land: MultiPolygon,
        near: MultiPolygon,
        m: Metric,
        keep: (Polygon) -> Boolean = { true },
    ): MultiPolygon {
        if (land.isEmpty) return Geo.EMPTY
        val box = m.toDegrees(near.envelopeInternal)
        val kept = ArrayList<Polygon>()
        for (n in 0 until land.numGeometries) {
            val p = land.getGeometryN(n) as Polygon
            if (!p.envelopeInternal.intersects(box)) continue
            // Land within r of its edge everywhere has no more area than r times the edge's length (here a length in
            // degrees times more metres than a degree has anywhere, with room for the projection)
            if (Areas.m2(p) > 1.1 * OWN_STRIP_HALF_WIDTH_M * p.length * METRES_PER_DEGREE_LAT) continue
            if (!keep(p)) continue
            val pm = m.toMetres(Geo.FACTORY.createMultiPolygon(arrayOf(p)))
            if (pm.area > OWN_STRIP_HALF_WIDTH_M * pm.length) continue
            if (!pm.envelopeInternal.intersects(near.envelopeInternal) || !pm.intersects(near)) continue
            if (ThinStrips.narrow(pm, OWN_STRIP_HALF_WIDTH_M) != true) continue
            if (2 * ThinStrips.intersection(pm, near).area >= pm.area) kept += p
        }
        return Geo.FACTORY.createMultiPolygon(kept.toTypedArray())
    }

    /**
     * The strips of older land claim [seq] (its land [g], owned by [group]) made (rule 33), by the owner set they are
     * taken from, in key order: of each piece of the group's own land it changed ([piecesBefore]), the parts now
     * narrower than 30 m that were not before, and the polygons of it the claim cut that are left narrower than 30 m
     * everywhere, whole, also when they were that narrow before (see [narrowPieces]); of the land of each other owner
     * set it changed ([setsBefore]), judged on that set's whole land, those narrower than 20 m. Only within
     * [STRIP_NEAR_M] of the claim, opened strips under [TAKEN_EPSILON_M2] left out.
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
        val nearClaim = lazy { ThinStrips.grow(gM.value, STRIP_NEAR_M) }
        // What an opening looks at to tell what is thin near the claim, in metres and in degrees
        val reach = lazy { Envelope(gM.value.envelopeInternal).apply { expandBy(STRIP_REACH_M) } }
        val reachDegrees = lazy { m.value.toDegrees(reach.value) }
        val out = ArrayList<Pair<OwnerSet, MultiPolygon>>()

        // Should a buffer or overlay ever fail, no strip moves: the same input fails the same on every device
        fun strip(
            before: MultiPolygon,
            after: MultiPolygon,
            halfWidthM: Double,
        ): MultiPolygon =
            try {
                val made =
                    ThinStrips.created(
                        { m.value.toMetres(before, reachDegrees.value) },
                        m.value.toMetres(after, reachDegrees.value),
                        halfWidthM,
                        nearClaim.value,
                        reach.value,
                    )
                if (made.isEmpty) Geo.EMPTY else withoutSlivers(Geo.intersection(after, m.value.toDegrees(made)))
            } catch (e: RuntimeException) {
                Geo.EMPTY
            }
        for ((key, before) in piecesBefore) {
            if (key.seq == seq || !key.owners.ids.all { it in group }) continue
            val after = pieceMap[key]?.land ?: continue
            val strip = strip(before, after, OWN_STRIP_HALF_WIDTH_M)
            // Polygons the claim cut that are narrow as they are, and those narrow once the strip is gone
            val all =
                try {
                    val whole = narrowPieces(after, nearClaim.value, m.value) { p -> wasCut(p, before) }
                    val taken = union(strip, whole)
                    val box = reachDegrees.value
                    val rest = if (taken.isEmpty) after else near(after, box) { Geo.difference(it, taken) }
                    union(taken, narrowPieces(rest, nearClaim.value, m.value) { p -> wasCut(p, before) })
                } catch (e: RuntimeException) {
                    strip
                }
            if (!all.isEmpty) out += key.owners to all
        }
        for ((set, before) in setsBefore) {
            if (set.ids.all { it in group }) continue
            val after = owners[set] ?: continue
            val strip = strip(before, after, RIVAL_STRIP_HALF_WIDTH_M)
            if (!strip.isEmpty) out += set to strip
        }
        return out
    }

    /**
     * The land nobody holds that claim [seq] (its land in the part of [target], [claimLand]) leaves narrower than 30 m
     * between its edge and older land of [target] (rule 33; for a joint claim, between its shared land and the land of
     * any owner set within the group). What closing the claim and that land together by [OWN_STRIP_HALF_WIDTH_M]
     * ([ThinStrips.closed]) adds that nobody holds, within [STRIP_NEAR_M] of both, less what closing either alone fills
     * without touching the other; of that, each polygon that borders both the claim and the older land, however small
     * (a pinhole left is a hole all the same). A bay of the claim's own or an old notch of the older land goes too only
     * when such a gap closes it off (it borders nothing else then) and it lies within the gap grown by [STRIP_REACH_M]
     * ([ThinStrips.grow], so further at a sharp corner); so does a pocket beside the claim that the runner's land
     * encloses on its own (strips this claim took can leave one); else it stays. Only the land within [STRIP_REACH_M]
     * and twice the half width (and a metre) of the land nobody holds near both is looked at: a closing of such a bay
     * looks no further, and a bay reaching beyond is cut there, borders the cut and stays. Last, on the grid the land
     * lands on, holes of the runner's land touching the claim or the gap, narrower than 30 m and within [STRIP_NEAR_M]
     * of the older land, are filled where nobody holds them ([holesBeside]): mouths the rounding sealed, pockets the
     * strips left. Empty when a buffer or overlay fails: the same input fails the same on every device.
     */
    private fun gaps(
        seq: Long,
        target: OwnerSet,
        claimLand: MultiPolygon,
        metric: Lazy<Metric>,
    ): MultiPolygon {
        val group = target.ids
        // The older pieces of the group's land, in key order
        val own = TreeMap<PieceKey, LandPiece>()
        for (id in group) {
            for (piece in playerPieces[id]?.values ?: continue) {
                if (piece.seq != seq && piece.owners.ids.all { it in group }) own[piece.key] = piece
            }
        }
        if (own.isEmpty()) return Geo.EMPTY
        return try {
            val m = metric.value
            val claimAll = m.toMetres(claimLand)
            // A gap lies within STRIP_NEAR_M of the claim, a bay it closes off within STRIP_REACH_M of the gap, and
            // what a closing of that bay depends on within twice the half width (and a metre) of it
            val bayReach = STRIP_REACH_M + 2 * OWN_STRIP_HALF_WIDTH_M + 1.0
            val reach = Envelope(claimAll.envelopeInternal).apply { expandBy(STRIP_NEAR_M + bayReach) }
            val reachDegrees = m.toDegrees(reach)
            val older = own.values.filter { it.land.envelopeInternal.intersects(reachDegrees) }
            if (older.isEmpty()) return Geo.EMPTY
            val olderAll =
                ThinStrips.unionAll(older.map { ThinStrips.clip(m.toMetres(it.land, reachDegrees), reach) })
            if (olderAll.isEmpty) return Geo.EMPTY
            // Only the claim near the older land counts: a big claim beside a small piece costs as much as the piece
            val olderReach = Envelope(olderAll.envelopeInternal).apply { expandBy(STRIP_NEAR_M + bayReach) }
            val claimNear = ThinStrips.clip(claimAll, olderReach)
            if (claimNear.isEmpty) return Geo.EMPTY
            val around =
                ThinStrips.intersection(
                    ThinStrips.grow(claimNear, STRIP_NEAR_M),
                    ThinStrips.grow(olderAll, STRIP_NEAR_M),
                )
            if (around.isEmpty) return Geo.EMPTY
            val aroundDegrees = m.toDegrees(Envelope(around.envelopeInternal).apply { expandBy(bayReach) })
            val heldNear =
                owners.values
                    .filter { it.envelopeInternal.intersects(aroundDegrees) }
                    .map { m.toMetres(it, aroundDegrees) }
            // The land nobody holds there: only around it is there anything to close
            val free = ThinStrips.difference(around, ThinStrips.unionAll(heldNear))
            if (free.isEmpty) return Geo.EMPTY
            // What a closing within free depends on lies within this box; the clipped edges lie further off
            val box = Envelope(free.envelopeInternal).apply { expandBy(bayReach) }
            val claimM = ThinStrips.clip(claimNear, box)
            val olderM = ThinStrips.clip(olderAll, box)
            val held = ThinStrips.unionAll(heldNear.map { ThinStrips.clip(it, box) })
            val r = OWN_STRIP_HALF_WIDTH_M
            val both = ThinStrips.closed(ThinStrips.unionAll(listOf(claimM, olderM)), r) ?: return Geo.EMPTY
            val candidates = ThinStrips.intersection(ThinStrips.difference(both, held), free)
            if (candidates.isEmpty) return Geo.EMPTY
            // What closing either alone fills away from the other: a bay of the claim's own, an old notch
            val alone = ArrayList<Polygon>()
            for ((land, other) in listOf(claimM to olderM, olderM to claimM)) {
                val filled = ThinStrips.difference(ThinStrips.closed(land, r) ?: return Geo.EMPTY, land)
                for (n in 0 until filled.numGeometries) {
                    val p = filled.getGeometryN(n) as Polygon
                    val grown = ThinStrips.grow(ThinStrips.FACTORY.createMultiPolygon(arrayOf(p)), ThinStrips.SLACK_M)
                    if (!ThinStrips.meets(grown, other)) alone += p
                }
            }
            // The fills of both sides may overlap: one geometry of them, valid
            val aloneM = ThinStrips.unionAll(alone.map { ThinStrips.FACTORY.createMultiPolygon(arrayOf(it)) })
            val gaps = if (alone.isEmpty()) candidates else ThinStrips.difference(candidates, aloneM)
            val kept = ArrayList<Polygon>()
            for (n in 0 until gaps.numGeometries) {
                val p = ThinStrips.FACTORY.createMultiPolygon(arrayOf(gaps.getGeometryN(n) as Polygon))
                val grown = ThinStrips.grow(p, ThinStrips.SLACK_M)
                if (ThinStrips.meets(grown, claimM) && ThinStrips.meets(grown, olderM)) {
                    kept += p.getGeometryN(0) as Polygon
                }
            }
            // A bay or notch that opens onto a gap filled goes too when the gap closes it off: it then borders only the
            // claim, the older land and the gap (a bay a clip cut short borders the cut, and stays), and it lies within
            // STRIP_REACH_M of the gap (a deep one stays). So does a pocket next to the claim that the runner's land
            // alone encloses, as strips moved into the claim leave between it and the older land
            if (alone.isNotEmpty()) {
                // Gap polygons may touch: one valid geometry of them
                val gapsM = ThinStrips.unionAll(kept.map { ThinStrips.FACTORY.createMultiPolygon(arrayOf(it)) })
                val enclosing = lazy { ThinStrips.unionAll(listOf(claimM, olderM, gapsM)) }
                val opening = ThinStrips.difference(aloneM, held)
                for (n in 0 until opening.numGeometries) {
                    val p = opening.getGeometryN(n) as Polygon
                    val one = ThinStrips.FACTORY.createMultiPolygon(arrayOf(p))
                    val grown = ThinStrips.grow(one, ThinStrips.SLACK_M)
                    val onGap = ThinStrips.meets(grown, gapsM)
                    if (onGap) {
                        if (!ThinStrips.within(p, gapsM, STRIP_REACH_M)) continue
                    } else if (!ThinStrips.meets(grown, claimM) || !ThinStrips.within(p, olderM, STRIP_NEAR_M)) {
                        continue
                    }
                    // By its outer edge: an island of other players' land within it leaves it enclosed all the same
                    val shell =
                        ThinStrips.FACTORY.createMultiPolygon(arrayOf(ThinStrips.FACTORY.createPolygon(p.exteriorRing)))
                    val around = ThinStrips.grow(shell, ThinStrips.SLACK_M)
                    // Less the land around it grown by a hair: rounding along its edges leaves no sliver outside
                    val box = Envelope(around.envelopeInternal).apply { expandBy(1.0) }
                    val land = ThinStrips.grow(ThinStrips.clip(enclosing.value, box), ENCLOSED_HAIR_M)
                    val outside = ThinStrips.difference(ThinStrips.difference(around, shell), land)
                    if (outside.area < ENCLOSED_SLACK_M2) kept += p
                }
            }
            // Back in degrees, grown a little (not past the closing) and cut by the land held: the gap reaches the very
            // edge of the land, and no further at its open ends
            val gap =
                if (kept.isEmpty()) {
                    Geo.EMPTY
                } else {
                    val region =
                        m.toDegrees(
                            ThinStrips.intersection(
                                ThinStrips.grow(
                                    ThinStrips.unionAll(
                                        kept.map { ThinStrips.FACTORY.createMultiPolygon(arrayOf(it)) },
                                    ),
                                    ThinStrips.SLACK_M,
                                ),
                                both,
                            ),
                        )
                    val held = heldPolygons(region.envelopeInternal)
                    if (held.isEmpty()) Geo.union(region, Geo.EMPTY) else Geo.difference(region, Geo.unionAll(held))
                }
            // Last, on the grid the land lands on: a hole left in the runner's land beside the claim (a mouth the
            // rounding sealed, a pocket the strips left), narrower than 30 m and within STRIP_NEAR_M of the older land,
            // is filled where nobody holds it
            // On its own: should it fail, the gap stays as it is
            val holes =
                try {
                    holesBeside(target, claimLand, gap, m.toDegrees(box), m, olderM, claimM)
                } catch (e: RuntimeException) {
                    Geo.EMPTY
                }
            when {
                holes.isEmpty -> gap
                gap.isEmpty -> holes
                else -> Geo.union(gap, holes)
            }
        } catch (e: RuntimeException) {
            Geo.EMPTY
        }
    }

    /** The polygons of all land held whose box meets [box]. */
    private fun heldPolygons(box: Envelope): List<Polygon> =
        owners.values
            .filter { it.envelopeInternal.intersects(box) }
            .flatMap { set ->
                (0 until set.numGeometries)
                    .map { set.getGeometryN(it) as Polygon }
                    .filter { it.envelopeInternal.intersects(box) }
            }

    /**
     * The land nobody holds in the holes of [target]'s land with [gap] added, within [box] (in degrees) and touching
     * the claim's land [claimLand] or the gap: those narrower than twice [OWN_STRIP_HALF_WIDTH_M] everywhere, within
     * [STRIP_NEAR_M] of the older land [olderM] and within [STRIP_REACH_M] of the claim [claimM] (both in metres of
     * [m]): a deep slot or an old courtyard lined by older land stays, as a deep bay does.
     */
    private fun holesBeside(
        target: OwnerSet,
        claimLand: MultiPolygon,
        gap: MultiPolygon,
        box: Envelope,
        m: Metric,
        olderM: MultiPolygon,
        claimM: MultiPolygon,
    ): MultiPolygon {
        val land = owners[target] ?: return Geo.EMPTY
        // Without a gap only polygons with holes have any; with one, adding it can close new ones
        val near =
            (0 until land.numGeometries).map { land.getGeometryN(it) as Polygon }.filter {
                (!gap.isEmpty || it.numInteriorRing > 0) && it.envelopeInternal.intersects(box)
            }
        if (near.isEmpty() && gap.isEmpty) return Geo.EMPTY
        val own =
            if (gap.isEmpty) {
                Geo.FACTORY.createMultiPolygon(near.toTypedArray())
            } else {
                Geo.union(Geo.FACTORY.createMultiPolygon(near.toTypedArray()), gap)
            }
        val found = ArrayList<MultiPolygon>()
        for (n in 0 until own.numGeometries) {
            val q = own.getGeometryN(n) as Polygon
            for (h in 0 until q.numInteriorRing) {
                val hole = Geo.FACTORY.createPolygon(q.getInteriorRingN(h))
                val e = hole.envelopeInternal
                if (!box.covers(e)) continue
                val touches =
                    (e.intersects(claimLand.envelopeInternal) && hole.intersects(claimLand)) ||
                        (!gap.isEmpty && e.intersects(gap.envelopeInternal) && hole.intersects(gap))
                if (!touches) continue
                val holeM = m.toMetres(Geo.FACTORY.createMultiPolygon(arrayOf(hole)))
                if (ThinStrips.narrow(holeM, OWN_STRIP_HALF_WIDTH_M) != true) continue
                val holeP = holeM.getGeometryN(0) as Polygon
                if (!ThinStrips.within(holeP, olderM, STRIP_NEAR_M)) continue
                if (!ThinStrips.within(holeP, claimM, STRIP_REACH_M)) continue
                val held = heldPolygons(e)
                val free =
                    if (held.isEmpty()) {
                        Geo.union(hole, Geo.EMPTY)
                    } else {
                        Geo.difference(hole, Geo.unionAll(held))
                    }
                if (!free.isEmpty) found += free
            }
        }
        return if (found.isEmpty()) Geo.EMPTY else Geo.unionAll(found)
    }

    /** Whether the claim cut polygon [p] of a piece's land out of a larger one of its land [before]. */
    private fun wasCut(
        p: Polygon,
        before: MultiPolygon,
    ): Boolean {
        val at = InteriorPointArea.getInteriorPoint(p) ?: return false
        val pt = Geo.FACTORY.createPoint(at)
        for (n in 0 until before.numGeometries) {
            val b = before.getGeometryN(n) as Polygon
            if (!b.envelopeInternal.covers(at) || !b.covers(pt)) continue
            return Areas.m2(b) - Areas.m2(p) >= TAKEN_EPSILON_M2
        }
        return false
    }

    /**
     * The polygons of [rest] under [TAKEN_EPSILON_M2] that touch [region] and pass [beside] at an interior point
     * (crumbs a cut by it leaves, from snap rounding), and the others.
     */
    private inline fun crumbs(
        rest: MultiPolygon,
        region: MultiPolygon,
        beside: (Point) -> Boolean = { true },
    ): Pair<MultiPolygon, MultiPolygon> {
        val box = region.envelopeInternal
        val crumbs = ArrayList<Polygon>()
        val kept = ArrayList<Polygon>()
        for (n in 0 until rest.numGeometries) {
            val p = rest.getGeometryN(n) as Polygon
            val crumb =
                p.envelopeInternal.intersects(box) && Areas.m2(p) < TAKEN_EPSILON_M2 && p.intersects(region) &&
                    InteriorPointArea.getInteriorPoint(p).let { it == null || beside(Geo.FACTORY.createPoint(it)) }
            if (crumb) crumbs += p else kept += p
        }
        if (crumbs.isEmpty()) return Geo.EMPTY to rest
        return Geo.FACTORY.createMultiPolygon(crumbs.toTypedArray()) to
            Geo.FACTORY.createMultiPolygon(kept.toTypedArray())
    }

    /**
     * Whether crumb [p] lies within [CRUMB_GAP_M] of [land] (both in degrees): [p] grown by it on the metric grid of
     * [m] meets [land] there. No distance in degrees and no square root of a distance decides it.
     */
    private fun crumbWithinGap(
        p: Polygon,
        land: MultiPolygon,
        m: Metric,
    ): Boolean =
        try {
            val grown = ThinStrips.grow(m.toMetres(Geo.FACTORY.createMultiPolygon(arrayOf(p))), CRUMB_GAP_M)
            val around = m.toDegrees(grown.envelopeInternal)
            ThinStrips.meets(grown, ThinStrips.clip(m.toMetres(land, around), grown.envelopeInternal))
        } catch (e: RuntimeException) {
            false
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

    /** Only an empty territory takes [lands] this way; see [ofLands]. */
    private fun take(lands: List<MapLand>) {
        for ((key, group) in lands.groupBy { it.owners }) {
            set(key, group.singleOrNull()?.land ?: Geo.unionAll(group.map { it.land }))
            gainedAt[key] = group.maxOf { it.lastGainSeq }
        }
        for (l in lands) setPiece(LandPiece(l.lastGainSeq, l.owners, 0, l.land, l.areaM2))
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
     * point is an interior point, so it lies inside even for polygons with holes. With [only], just those owner sets'.
     */
    fun badgePoints(
        minM2: Double = BADGE_MIN_M2,
        only: Set<OwnerSet>? = null,
    ): List<BadgePoint> =
        (if (only == null) owners else owners.filterKeys { it in only }).flatMap { (owner, land) ->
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

    companion object {
        /**
         * The territory of [lands] as drawn, for a client that got them from the server and replayed nothing: who holds
         * what, for a preview of a claim on top ([World.preview]). When the land was claimed is not known here, so
         * [earnings] say nothing.
         */
        fun ofLands(lands: List<MapLand>): Territory = Territory().apply { take(lands.filter { !it.land.isEmpty }) }
    }
}

/**
 * Whether [land] and [p] share a point. The overlays may leave a ring that touches itself, which the plain predicate
 * refuses on rare occasions; JTS's newer one takes such rings, and a claim must never fail on them.
 */
internal fun touches(
    land: MultiPolygon,
    p: Polygon,
): Boolean =
    try {
        land.intersects(p)
    } catch (_: TopologyException) {
        RelateNG.relate(land, p, RelatePredicate.intersects())
    }
