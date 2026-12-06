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
 */
data class ClaimEffect(
    val seq: Long,
    val playerId: String,
    val claimM2: Double,
    val gainedM2: Double,
    val takenFrom: Map<String, Double>,
)

/** Where to draw an owner's badge: inside one of its land components. */
data class BadgePoint(
    val ownerId: String,
    val lon: Double,
    val lat: Double,
    val areaM2: Double,
)

/** Who owns which land. Owners are kept sorted by id, so every device applies claims in the same order. */
class Territory internal constructor(
    private val owners: TreeMap<String, MultiPolygon> = TreeMap(),
    private val areas: TreeMap<String, Double> = TreeMap(),
) {
    val byOwner: Map<String, MultiPolygon> get() = owners

    /** The land area per owner, owners without land left out. */
    val areasM2: Map<String, Double> get() = areas

    fun areaM2(playerId: String): Double = areas[playerId] ?: 0.0

    /** A copy that later claims do not change (geometries are shared; they are never mutated). */
    fun snapshot(): Territory = Territory(TreeMap(owners), TreeMap(areas))

    internal fun apply(
        seq: Long,
        playerId: String,
        g: MultiPolygon,
    ): ClaimEffect {
        val takenFrom = TreeMap<String, Double>()
        val envelope = g.envelopeInternal
        for ((other, land) in owners.entries.toList()) {
            if (other == playerId || !land.envelopeInternal.intersects(envelope)) continue
            val taken = Areas.m2(Geo.intersection(land, g))
            set(other, Geo.difference(land, g))
            if (taken >= TAKEN_EPSILON_M2) takenFrom[other] = taken
        }
        val before = owners[playerId] ?: Geo.EMPTY
        val gained = Areas.m2(Geo.difference(g, before))
        set(playerId, Geo.union(before, g))
        return ClaimEffect(seq, playerId, Areas.m2(g), gained, takenFrom)
    }

    private fun set(
        playerId: String,
        land: MultiPolygon,
    ) {
        if (land.isEmpty) {
            owners.remove(playerId)
            areas.remove(playerId)
        } else {
            owners[playerId] = land
            areas[playerId] = Areas.m2(land)
        }
    }

    /**
     * One badge per land component of at least [minM2], and always one in each owner's largest component. The point
     * is an interior point, so it lies inside even for polygons with holes.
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
