package de.gebites.app.ui.map

import de.gebites.app.world.ServerViews
import de.gebites.app.world.orNull
import de.gebites.core.api.AgedLandDto
import de.gebites.core.api.FreshLandDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.LandGeometry
import de.gebites.core.territory.AgedLand
import de.gebites.core.territory.BadgePoint
import de.gebites.core.territory.FreshLand
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.withTimeoutOrNull
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Envelope

/**
 * What the map moves (Look > Motion): the land that came or changed hands, and the land that aged, since it last
 * showed it. Without an answer in time the land just shows as it is.
 */
interface MotionSource {
    /** The land of the claims after [since] as it survives, the oldest first. */
    suspend fun fresh(since: Long): List<FreshLand>

    /** The land in [bounds] that reached another aging step between [sinceMs] and [atMs]. */
    suspend fun aged(
        sinceMs: Long,
        atMs: Long,
        bounds: Envelope,
    ): List<AgedLand>

    companion object {
        /** Nothing moves. */
        val NONE =
            object : MotionSource {
                override suspend fun fresh(since: Long) = emptyList<FreshLand>()

                override suspend fun aged(
                    sinceMs: Long,
                    atMs: Long,
                    bounds: Envelope,
                ) = emptyList<AgedLand>()
            }
    }
}

/** How long motion waits for the server: less than the map holds the land back for it ([MOTION_WAIT_MS]). */
private const val MOTION_FETCH_MS = 1_200L

/** [MotionSource] from the server: only it knows the land the map showed before. */
class ServerMotion(
    private val views: ServerViews,
    private val timeoutMs: Long = MOTION_FETCH_MS,
) : MotionSource {
    override suspend fun fresh(since: Long): List<FreshLand> =
        withTimeoutOrNull(timeoutMs) { views.fresh(since).orNull() }?.lands.orEmpty().map(::freshOf)

    override suspend fun aged(
        sinceMs: Long,
        atMs: Long,
        bounds: Envelope,
    ): List<AgedLand> {
        val box = listOf(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY)
        return withTimeoutOrNull(timeoutMs) { views.aged(sinceMs, atMs, box).orNull() }
            ?.lands
            .orEmpty()
            .map(::agedOf)
    }
}

private fun freshOf(land: FreshLandDto): FreshLand {
    val shape = LandGeometry.of(land.polygons)
    val from = land.from.takeIf { it.isNotEmpty() }?.let(OwnerSet::of)
    return FreshLand(
        land.seq,
        OwnerSet.of(land.owners),
        shape,
        Areas.m2(shape),
        land.agingPercent,
        from,
        land.fromAgingPercent,
        from?.let { f -> land.fromBadges.map { (lon, lat, m2) -> BadgePoint(f, lon, lat, m2) } }.orEmpty(),
    )
}

private fun agedOf(land: AgedLandDto): AgedLand =
    AgedLand(
        OwnerSet.of(land.owners),
        LandGeometry.of(land.polygons),
        land.fromPercent,
        land.toPercent,
        Geo.FACTORY.createMultiLineString(
            land.edge
                .filter { it.size >= 2 }
                .map { line ->
                    Geo.FACTORY.createLineString(line.map { (lon, lat) -> Coordinate(lon, lat) }.toTypedArray())
                }.toTypedArray(),
        ),
    )
