package de.gebites.core.territory

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import org.locationtech.jts.algorithm.InteriorPointArea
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
)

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
 */
class Territory internal constructor(
    private val owners: TreeMap<OwnerSet, MultiPolygon> = TreeMap(),
    private val setAreas: TreeMap<OwnerSet, Double> = TreeMap(),
    private val areas: TreeMap<String, Double> = TreeMap(),
    private val gainedAt: TreeMap<OwnerSet, Long> = TreeMap(),
) {
    val byOwner: Map<OwnerSet, MultiPolygon> get() = owners

    /** The seq of the latest claim that gave [owners] land (higher is newer), or -1 for a set holding none. */
    fun lastGainSeq(owners: OwnerSet): Long = gainedAt[owners] ?: -1

    /** The land area per player (co-owned land counts fully for each owner), players without land left out. */
    val areasM2: Map<String, Double> get() = areas

    fun areaM2(playerId: String): Double = areas[playerId] ?: 0.0

    /** A copy that later claims do not change (geometries are shared; they are never mutated). */
    fun snapshot(): Territory = Territory(TreeMap(owners), TreeMap(setAreas), TreeMap(areas), TreeMap(gainedAt))

    internal fun apply(
        seq: Long,
        playerId: String,
        g: MultiPolygon,
        joint: JointTarget? = null,
        jointWith: Long? = null,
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
        for ((target, region) in parts) {
            if (region.isEmpty) continue
            val regionEnvelope = region.envelopeInternal
            for ((other, land) in owners.entries.toList()) {
                if (other == target || !land.envelopeInternal.intersects(regionEnvelope)) continue
                val losers = other.ids.filter { it !in target }
                if (losers.isNotEmpty()) {
                    val piece = Areas.m2(Geo.intersection(land, region))
                    for (id in losers) taken[id] = (taken[id] ?: 0.0) + piece
                }
                set(other, Geo.difference(land, region))
            }
            set(target, Geo.union(owners[target] ?: Geo.EMPTY, region))
            if (target in owners) gainedAt[target] = seq
        }
        val shared = if (joint == null) 0.0 else Areas.m2(parts[0].second)
        val sharedOwners = joint?.owners?.ids ?: solo.ids
        return ClaimEffect(
            seq,
            playerId,
            Areas.m2(g),
            gained,
            taken.filterValues { it >= TAKEN_EPSILON_M2 },
            sharedOwners,
            shared,
            jointWith,
        )
    }

    /** Writes the four maps as they are: the land, and the areas and gains replay worked out for it. */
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
    }

    /** Takes what [write] wrote; only for a territory that is still empty. */
    internal fun read(input: SnapshotReader) {
        check(owners.isEmpty() && setAreas.isEmpty() && areas.isEmpty() && gainedAt.isEmpty()) {
            "only an empty territory is read into"
        }
        repeat(input.count()) { owners[input.owners()] = input.geometry() }
        repeat(input.count()) { setAreas[input.owners()] = input.double() }
        areas.putAll(input.doubles())
        repeat(input.count()) { gainedAt[input.owners()] = input.long() }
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
