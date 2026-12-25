package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.MultiPolygonCoords
import de.gebites.core.score.Season
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Land drawn as shapes without a map, for the recap's story: the month's claims where most of them are, the biggest
 * bite, and a run in the circle of its distance. Pure; worked out by the server, drawn alike by the phone and the web app.
 */

/** The longer side of a [Sketch] in its units. */
const val SKETCH_SIZE = 1_000

/** The most claims a sketch draws: the newest, which lie on top. */
const val SKETCH_CLAIMS = 150

/** How many typical claims (the median, by its longer side) fit side by side into the opening's frame. */
private const val CLAIMS_ACROSS = 6

/** The opening's frame is at least and at most this wide, however small or large the claims are. */
private const val FRAME_MIN_M = 1_500.0
private const val FRAME_MAX_M = 40_000.0

/** How far a claim that reaches out of the frame widens it, as a share of the frame from its middle to each side. */
private const val FRAME_REACH = 0.75

/** Room around the land, as a share of the longer side. */
private const val PADDING = 0.05

/** Points closer than this (in sketch units) to the last one kept are left out: under a pixel on a phone. */
private const val MIN_STEP = 3.0

private const val METRES_PER_DEGREE = 111_320.0

/** Land of [playerId] in a [Sketch]: closed [rings] (x, y, x, y, …; y down) to fill even-odd, so holes stay open. */
data class SketchShape(
    val playerId: String,
    val rings: List<List<Int>>,
)

/** A circle in a [Sketch]: its middle and its radius [r], in the sketch's units. */
data class SketchCircle(
    val x: Int,
    val y: Int,
    val r: Int,
)

/**
 * Shapes to draw in order in a box of [width] x [height] (the longer is [SKETCH_SIZE]); some may reach out of it. The
 * [circle] around a run's land is as long as the run ([circleSketch]).
 */
data class Sketch(
    val width: Int,
    val height: Int,
    val shapes: List<SketchShape>,
    val circle: SketchCircle? = null,
)

/**
 * The month in one picture and three numbers: the [runs] that claimed land, their [players] and the land claimed in
 * all ([claimedM2], land run twice counted twice). The [sketch] shows its claims, oldest first, where most of them are,
 * so one run far away does not shrink the rest; [elsewhere] counts the runs outside it.
 */
data class SeasonOpening(
    val runs: Int,
    val players: Int,
    val claimedM2: Double,
    val sketch: Sketch,
    val elsewhere: Int,
)

/** A box in degrees. */
private class Box(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
) {
    val lon get() = (west + east) / 2
    val lat get() = (south + north) / 2
    val widthM get() = (east - west) * metresPerLon(lat)
    val heightM get() = (north - south) * METRES_PER_DEGREE

    fun meets(o: Box) = west <= o.east && o.west <= east && south <= o.north && o.south <= north
}

private fun metresPerLon(lat: Double) = METRES_PER_DEGREE * cos(Math.toRadians(lat)).coerceAtLeast(0.01)

private fun boxOf(c: MultiPolygonCoords): Box? {
    val points = c.flatMap { it.firstOrNull().orEmpty() }
    if (points.isEmpty()) return null
    return Box(points.minOf { it[0] }, points.minOf { it[1] }, points.maxOf { it[0] }, points.maxOf { it[1] })
}

/** The opening of [season]'s recap, null when no claim counts in it. */
fun seasonOpening(
    state: ClaimState,
    season: Season,
): SeasonOpening? {
    val effects = state.effectsIn(season)
    val claims = effects.mapNotNull { (c, _) -> boxOf(c.coordinates)?.let { c to it } }
    if (claims.isEmpty()) return null
    val frame = frameOf(claims.map { it.second })
    val (inside, outside) = claims.partition { (_, box) -> box.meets(frame) }
    val shown = inside.mapTo(HashSet()) { (c, _) -> c.runId }
    return SeasonOpening(
        runs = effects.distinctBy { (c, _) -> c.runId }.size,
        players = effects.distinctBy { (c, _) -> c.playerId }.size,
        claimedM2 = effects.sumOf { (_, e) -> e.claimM2 },
        sketch = sketchOf(inside.takeLast(SKETCH_CLAIMS).map { it.first }, frame),
        elsewhere =
            outside
                .map { (c, _) -> c.runId }
                .filterNot { it in shown }
                .distinct()
                .size,
    )
}

/** [claim] alone, filling the sketch; null without land. */
fun claimSketch(claim: ClaimDto): Sketch? = boxOf(claim.coordinates)?.let { sketchOf(listOf(claim), it) }

/** The land of a run's [claims] with the circle of its [distanceM] around their middle; null without land. */
internal fun circleSketch(
    claims: List<ClaimDto>,
    distanceM: Double,
): Sketch? {
    val boxes = claims.mapNotNull { boxOf(it.coordinates) }
    if (boxes.isEmpty()) return null
    val land = Box(boxes.minOf { it.west }, boxes.minOf { it.south }, boxes.maxOf { it.east }, boxes.maxOf { it.north })
    val r = distanceM / (2 * Math.PI)
    val lon = r / metresPerLon(land.lat)
    val lat = r / METRES_PER_DEGREE
    val frame =
        Box(
            min(land.west, land.lon - lon),
            min(land.south, land.lat - lat),
            max(land.east, land.lon + lon),
            max(land.north, land.lat + lat),
        )
    val sketch = sketchOf(claims, frame)
    val circle = SketchCircle(sketch.width / 2, sketch.height / 2, (r * scaleOf(frame)).roundToInt())
    return sketch.copy(circle = circle)
}

/**
 * Where most of the claims with these [boxes] are, in a frame in which a typical one still reads: of the squares
 * [CLAIMS_ACROSS] median claims wide around each claim, the one with the most claims' middles in it (the first of equal
 * ones), cut to the land of those claims.
 */
private fun frameOf(boxes: List<Box>): Box {
    val sizes = boxes.map { max(it.widthM, it.heightM) }.sorted()
    val side = (sizes[sizes.size / 2] * CLAIMS_ACROSS).coerceIn(FRAME_MIN_M, FRAME_MAX_M)

    fun near(middle: Box) =
        boxes.filter {
            val dx = (it.lon - middle.lon) * metresPerLon(middle.lat)
            val dy = (it.lat - middle.lat) * METRES_PER_DEGREE
            dx in -side / 2..side / 2 && dy in -side / 2..side / 2
        }
    val (middle, members) = boxes.map { it to near(it) }.maxBy { it.second.size }
    val reachLon = side * FRAME_REACH / metresPerLon(middle.lat)
    val reachLat = side * FRAME_REACH / METRES_PER_DEGREE
    return Box(
        members.minOf { it.west }.coerceAtLeast(middle.lon - reachLon),
        members.minOf { it.south }.coerceAtLeast(middle.lat - reachLat),
        members.maxOf { it.east }.coerceAtMost(middle.lon + reachLon),
        members.maxOf { it.north }.coerceAtMost(middle.lat + reachLat),
    )
}

/** Sketch units per metre for land in [frame], with room around it. */
private fun scaleOf(frame: Box): Double =
    SKETCH_SIZE * (1 - 2 * PADDING) / max(frame.widthM, frame.heightM).coerceAtLeast(1.0)

/** [claims] drawn in [frame] with room around it. */
private fun sketchOf(
    claims: List<ClaimDto>,
    frame: Box,
): Sketch {
    val scale = scaleOf(frame)
    val pad = SKETCH_SIZE * PADDING
    val perLon = metresPerLon(frame.lat) * scale
    val perLat = METRES_PER_DEGREE * scale
    val shapes =
        claims.mapNotNull { c ->
            val rings =
                c.coordinates.flatten().mapNotNull { ring ->
                    thinned(ring.map { (it[0] - frame.west) * perLon + pad to (frame.north - it[1]) * perLat + pad })
                }
            rings.takeIf { it.isNotEmpty() }?.let { SketchShape(c.playerId, it) }
        }
    return Sketch(
        (frame.widthM * scale + 2 * pad).roundToInt(),
        (frame.heightM * scale + 2 * pad).roundToInt(),
        shapes,
    )
}

/** [ring] in whole units without points hardly apart (nor the one that closes it); null when nothing to see is left. */
private fun thinned(ring: List<Pair<Double, Double>>): List<Int>? {
    val kept = ArrayList<Pair<Double, Double>>()
    for (p in ring) {
        val last = kept.lastOrNull()
        if (last == null || hypot(p.first - last.first, p.second - last.second) >= MIN_STEP) kept += p
    }
    val first = kept.firstOrNull() ?: return null
    while (kept.size > 1 && hypot(kept.last().first - first.first, kept.last().second - first.second) < MIN_STEP) {
        kept.removeAt(kept.lastIndex)
    }
    if (kept.size < 3) return null
    return kept.flatMap { (x, y) -> listOf(x.roundToInt(), y.roundToInt()) }
}
