package de.gebites.app.world

import de.gebites.core.api.BadgeDto
import de.gebites.core.api.LandDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.LandGeometry
import de.gebites.core.territory.BadgePoint
import de.gebites.core.territory.MapLand
import de.gebites.core.territory.OwnerSet
import org.locationtech.jts.geom.MultiPolygon

/**
 * The land as the server drew it for the map, aged as of [atMs]: one entry of [lands] per owner set and aging step
 * (they never overlap), and where the [badges] go. The phone draws and measures it; who holds what is only ever
 * worked out on the server.
 */
class LandMap(
    val lands: List<MapLand>,
    val badges: List<BadgePoint>,
    val atMs: Long,
) {
    val isEmpty: Boolean get() = lands.isEmpty()

    /** The newest claim that still holds land, -1 with none: how far the map has shown the land once it did. */
    val newestSeq: Long = lands.maxOfOrNull { it.lastGainSeq } ?: -1

    /** Who holds land, in order. */
    val owners: Set<OwnerSet> = lands.mapTo(sortedSetOf()) { it.owners }

    /** The land of each owner set as one. */
    val byOwner: Map<OwnerSet, MultiPolygon> by lazy {
        lands.groupBy { it.owners }.mapValues { (_, group) ->
            group.singleOrNull()?.land ?: Geo.unionAll(group.map { it.land })
        }
    }

    /** The land player [id] holds, m² (land held with others counts in full). */
    fun areaM2(id: String): Double = lands.filter { id in it.owners }.sumOf { it.areaM2 }

    /** The part of [land] that player [id] holds, alone or with others, m² (the lands never overlap). */
    fun heldM2(
        land: MultiPolygon,
        id: String,
    ): Double {
        val envelope = land.envelopeInternal
        return lands
            .filter { id in it.owners && it.land.envelopeInternal.intersects(envelope) }
            .sumOf { Areas.m2(Geo.intersection(land, it.land)) }
    }

    companion object {
        val EMPTY = LandMap(emptyList(), emptyList(), 0)

        /** The land as the server sent it. */
        fun of(
            lands: List<LandDto>,
            badges: List<BadgeDto>,
            atMs: Long,
        ): LandMap =
            LandMap(
                lands
                    .map { l ->
                        MapLand(
                            OwnerSet.of(l.owners),
                            LandGeometry.of(l.polygons),
                            l.areaM2,
                            l.lastGainSeq,
                            l.agingPercent,
                        )
                    }.filter { !it.land.isEmpty },
                badges.map { BadgePoint(OwnerSet.of(it.owners), it.lon, it.lat, it.areaM2) },
                atMs,
            )
    }
}
