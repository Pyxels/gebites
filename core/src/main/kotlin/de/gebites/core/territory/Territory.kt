package de.gebites.core.territory

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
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
 * from each other player (entries of at least [TAKEN_EPSILON_M2] only).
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
        val parts =
            if (joint == null) {
                listOf(solo to g)
            } else {
                listOf(joint.owners to Geo.intersection(g, joint.union), solo to Geo.difference(g, joint.union))
            }
        val held =
            owners.entries
                .filter { (k, land) -> playerId in k && land.envelopeInternal.intersects(envelope) }
                .map { it.value }
        val heldBefore = held.singleOrNull() ?: Geo.unionAll(held)
        val gained = Areas.m2(Geo.difference(g, heldBefore))
        val taken = TreeMap<String, Double>()
        var stolen = 0.0
        val touched = HashSet<String>()
        // What the group took from others before (not from its own runners), all of them at once
        val groupTaken = steal?.groupTaken?.takeIf { joint != null && it.isNotEmpty() }
        val groupTakenAll = groupTaken?.let { lazy { Geo.unionAll(it.values.toList()) } }
        for ((target, region) in parts) {
            if (region.isEmpty) continue
            val regionEnvelope = region.envelopeInternal
            val shared = joint != null && target == joint.owners
            if (shared) steal?.shared = region
            for ((other, land) in owners.entries.toList()) {
                if (other == target || !land.envelopeInternal.intersects(regionEnvelope)) continue
                val losers = other.ids.filter { it !in target }
                if (losers.isNotEmpty()) {
                    val part = Geo.intersection(land, region)
                    val piece = Areas.m2(part)
                    for (id in losers) taken[id] = (taken[id] ?: 0.0) + piece
                    // Owner sets do not overlap: land of several owners counts once
                    stolen += piece
                    if (steal != null && piece > 0.0) for (id in losers) steal.paid.getOrPut(id) { ArrayList() } += part
                } else if (shared && steal != null && groupTaken != null && groupTakenAll != null) {
                    // The group's land the claim now co-owns: what the group took from others counts for it too
                    val part = Geo.intersection(land, region)
                    if (!part.isEmpty) {
                        val all = Areas.m2(Geo.intersection(part, groupTakenAll.value))
                        if (all > 0.0) {
                            stolen += all
                            for ((id, from) in groupTaken) {
                                val got = Geo.intersection(part, from)
                                if (got.isEmpty) continue
                                steal.paid.getOrPut(id) { ArrayList() } += got
                                steal.groupFrom[id] = (steal.groupFrom[id] ?: 0.0) + Areas.m2(got)
                            }
                        }
                    }
                }
                set(other, Geo.difference(land, region))
            }
            set(target, Geo.union(owners[target] ?: Geo.EMPTY, region))
            if (target in owners) gainedAt[target] = seq
            cutPieces(region, regionEnvelope, touched)
            setPiece(LandPiece(seq, target, atMs, region, Areas.m2(region)))
            touched += target.ids
        }
        earningsChanged = false
        for (id in touched) {
            val earning = playerPieces[id]?.let { LandEarning.of(id, it.values) }
            val before = earningMap[id]
            if (earning == before) continue
            earningsChanged = true
            if (earning == null) earningMap.remove(id) else earningMap[id] = earning
        }
        val shared = if (joint == null) 0.0 else Areas.m2(parts[0].second)
        val sharedOwners = joint?.owners?.ids ?: solo.ids
        val stolenFrom = TreeMap<String, Double>()
        if (stolen >= TAKEN_EPSILON_M2) {
            for ((id, m2) in taken) stolenFrom[id] = m2
            steal?.groupFrom?.forEach { (id, m2) -> stolenFrom[id] = (stolenFrom[id] ?: 0.0) + m2 }
        }
        return ClaimEffect(
            seq,
            playerId,
            Areas.m2(g),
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
     * Takes [region] out of every piece (the new claim's piece goes in next); a rest under [TAKEN_EPSILON_M2] (a sliver
     * along the border) goes too. Notes the owners of the pieces it changed.
     */
    private fun cutPieces(
        region: MultiPolygon,
        regionEnvelope: Envelope,
        touched: MutableSet<String>,
    ) {
        for (p in pieceMap.values.toList()) {
            if (!p.land.envelopeInternal.intersects(regionEnvelope)) continue
            val rest = Geo.difference(p.land, region)
            val area = if (rest.isEmpty) 0.0 else Areas.m2(rest)
            if (area < TAKEN_EPSILON_M2) {
                removePiece(p)
            } else {
                // Unchanged (it only touches the region): kept as it is
                if (area == p.areaM2) continue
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
