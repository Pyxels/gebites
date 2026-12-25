package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.AwardDto
import de.gebites.core.api.AwardStandDto
import de.gebites.core.api.BadgeDto
import de.gebites.core.api.CircleLandDto
import de.gebites.core.api.LandDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkHolderDto
import de.gebites.core.api.SketchCircleDto
import de.gebites.core.api.SketchDto
import de.gebites.core.api.SketchShapeDto
import de.gebites.core.geo.LocalProjection
import de.gebites.core.landmark.LandmarkPhotos
import de.gebites.core.story.Award
import de.gebites.core.story.AwardStand
import de.gebites.core.story.Sketch
import de.gebites.core.territory.World
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier
import kotlin.math.roundToLong

/*
 * What the web app gets instead of replaying the log (see `ViewDto.kt` in core): the replayed world turned into
 * plain [lon, lat] lists. Pure; [GameService] calls these under its lock.
 */

/** How far a simplified track may stray from the recorded one, in metres. */
internal const val TRACK_TOLERANCE_M = 2.0

/** Plain metres, no grid: tracks are simplified in a local projection. */
private val METRES = GeometryFactory()

/** Decimal places kept of a coordinate (6: about 0.1 m). */
private const val COORD_SCALE = 1_000_000.0

/** [v] rounded to 6 decimals. */
internal fun round6(v: Double): Double = (v * COORD_SCALE).roundToLong() / COORD_SCALE

/** The land of [world], one entry per piece, aged as of [atMs] (see [landsOf]). */
internal fun landsOf(
    world: World,
    atMs: Long,
): List<LandDto> = landsOf(world.territory, atMs)

/** The badges of [world] ([de.gebites.core.territory.Territory.badgePoints]). */
internal fun badgesOf(world: World): List<BadgeDto> = badgesOf(world.territory)

/** Who holds which approved landmark in [world], in the order of the approvals, with their holding's photo. */
internal fun holdersOf(
    world: World,
    landmarks: Map<String, LandmarkDto> = emptyMap(),
): List<LandmarkHolderDto> =
    world.landmarkHolders().map { (id, h) ->
        val photo = landmarks[id]?.let { LandmarkPhotos.deciding(it.photos, h) }?.takeIf { it.pictureId != null }
        LandmarkHolderDto(id, h.owners.ids, h.sinceMs, photo?.pictureId, photo?.playerId)
    }

/** [land] as polygons of rings (shell first) of [lon, lat], rounded, each ring closed. */
internal fun polygonsOf(land: MultiPolygon): List<List<List<List<Double>>>> =
    (0 until land.numGeometries).map { n ->
        val p = land.getGeometryN(n) as Polygon
        buildList {
            add(ringOf(p.exteriorRing))
            for (h in 0 until p.numInteriorRing) add(ringOf(p.getInteriorRingN(h)))
        }
    }

private fun ringOf(r: LinearRing): List<List<Double>> = r.coordinates.map { listOf(round6(it.x), round6(it.y)) }

/** [award] with its places as the recap of the apps reads it. */
internal fun awardDto(award: Award): AwardDto =
    AwardDto(
        kind = award.kind.key,
        value = award.value,
        winners = award.winners,
        atMs = award.atMs,
        from = award.from,
        reached = award.ranking.reached,
        top = award.ranking.top.map(::awardStandDto),
        mine = award.ranking.mine?.let(::awardStandDto),
        rival = award.ranking.rival?.let(::awardStandDto),
        gap = award.ranking.gap,
        sketch = award.sketch?.let(::sketchDto),
        circles = award.circles?.let { CircleLandDto(it.claimedM2, it.circleM2) },
    )

private fun awardStandDto(s: AwardStand) = AwardStandDto(s.rank, s.who, s.value)

internal fun sketchDto(s: Sketch) =
    SketchDto(
        s.width,
        s.height,
        s.shapes.map { SketchShapeDto(it.playerId, it.rings) },
        s.circle?.let { SketchCircleDto(it.x, it.y, it.r) },
    )

/**
 * The track of [points] as lines of [lon, lat], one per segment (split at [segmentStarts]), each simplified to within
 * [TRACK_TOLERANCE_M] (Douglas-Peucker in metres around the track's first point) and rounded. Segments of fewer than
 * two points are left out.
 */
internal fun trackLines(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
): List<List<List<Double>>> {
    val first = points.firstOrNull() ?: return emptyList()
    val projection = LocalProjection(first.lat, first.lon)
    val bounds = (listOf(0) + segmentStarts.filter { it in 1 until points.size } + points.size).distinct()
    return bounds.zipWithNext().mapNotNull { (from, to) ->
        val segment = points.subList(from, to)
        if (segment.size < 2) return@mapNotNull null
        val coords = segment.map { Coordinate(projection.x(it.lon), projection.y(it.lat)) }.toTypedArray()
        val simplified = DouglasPeuckerSimplifier.simplify(METRES.createLineString(coords), TRACK_TOLERANCE_M)
        simplified.coordinates.map { listOf(round6(projection.lon(it.x)), round6(projection.lat(it.y))) }
    }
}
