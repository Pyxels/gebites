package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

const val LAT0 = 50.1
const val LON0 = 8.6

/**
 * 1 Hz points along a polyline given in metres around ([LAT0], [LON0]), at [speed] m/s, each moved by up to
 * [jitterM] metres per axis (seeded). Vertices of the polyline are always included, so corners stay sharp.
 */
fun track(
    vararg corners: Pair<Double, Double>,
    speed: Double = 3.0,
    jitterM: Double = 0.0,
    seed: Int = 1,
): List<TrackPoint> = trackM(corners.toList(), speed, jitterM, seed)

fun trackM(
    corners: List<Pair<Double, Double>>,
    speed: Double = 3.0,
    jitterM: Double = 0.0,
    seed: Int = 1,
): List<TrackPoint> = points(polyline(corners, speed), jitterM, seed)

/** Positions [speed] metres apart along the polyline through [corners], corners included. */
fun polyline(
    corners: List<Pair<Double, Double>>,
    speed: Double = 3.0,
): List<Pair<Double, Double>> {
    val metres = ArrayList<Pair<Double, Double>>()
    for (k in corners.indices) {
        val (x0, y0) = corners[k]
        if (k == corners.lastIndex) {
            metres += x0 to y0
            break
        }
        val (x1, y1) = corners[k + 1]
        val len = hypot(x1 - x0, y1 - y0)
        val steps = maxOf(1, (len / speed).toInt())
        for (s in 0 until steps) metres += (x0 + (x1 - x0) * s / steps) to (y0 + (y1 - y0) * s / steps)
    }
    return metres
}

/** Points at the given metre positions, 1 s apart. */
fun points(
    metres: List<Pair<Double, Double>>,
    jitterM: Double = 0.0,
    seed: Int = 1,
): List<TrackPoint> {
    val p = LocalProjection(LAT0, LON0)
    val random = Random(seed)
    return metres.mapIndexed { k, (x, y) ->
        val jx = if (jitterM > 0) random.nextDouble(-jitterM, jitterM) else 0.0
        val jy = if (jitterM > 0) random.nextDouble(-jitterM, jitterM) else 0.0
        TrackPoint(p.lat(y + jy), p.lon(x + jx), 1_700_000_000_000L + k * 1_000L)
    }
}

/** A persistent random walk in a [boxM] square (heading wanders, walls reflect): plenty of crossings and loops. */
fun randomWalk(
    seed: Int,
    n: Int,
    boxM: Double = 400.0,
): List<TrackPoint> {
    val random = Random(seed)
    var x = 0.0
    var y = 0.0
    var heading = random.nextDouble(0.0, 2 * Math.PI)
    val metres = ArrayList<Pair<Double, Double>>(n)
    repeat(n) {
        metres += x to y
        heading += random.nextDouble(-0.3, 0.3)
        var nx = x + 3 * cos(heading)
        var ny = y + 3 * sin(heading)
        if (nx !in -boxM / 2..boxM / 2) {
            heading = Math.PI - heading
            nx = x
        }
        if (ny !in -boxM / 2..boxM / 2) {
            heading = -heading
            ny = y
        }
        x = nx
        y = ny
    }
    return points(metres, jitterM = 2.0, seed = seed)
}

/** A random walk on a 100 m street grid within +-800 m: [steps] blocks, turning left, right or not at each corner. */
fun cityGrid(
    seed: Int,
    steps: Int,
): List<Pair<Double, Double>> {
    val random = Random(seed)
    var x = 0
    var y = 0
    var dir = 0
    val corners = arrayListOf(0.0 to 0.0)
    repeat(steps) {
        dir = (dir + listOf(0, 1, 3).random(random)) % 4
        when (dir) {
            0 -> x++
            1 -> y++
            2 -> x--
            else -> y--
        }
        x = x.coerceIn(-8, 8)
        y = y.coerceIn(-8, 8)
        corners += x * 100.0 to y * 100.0
    }
    return corners
}
