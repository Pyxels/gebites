package de.gebites.server

import de.gebites.core.TrackPoint
import de.gebites.core.api.RunUpload
import de.gebites.core.geo.LocalProjection
import java.util.UUID
import kotlin.math.hypot

private const val LAT0 = 52.5
private const val LON0 = 13.4
private const val STEP_M = 5.0
private const val T0 = 1_765_000_000_000L

/** Points every 5 m, 2 s apart, along the polyline through [corners] (metres east and north of 52.5/13.4). */
fun trackM(corners: List<Pair<Double, Double>>): List<TrackPoint> {
    val p = LocalProjection(LAT0, LON0)
    val out = ArrayList<TrackPoint>()
    for (k in 0 until corners.lastIndex) {
        val (x0, y0) = corners[k]
        val (x1, y1) = corners[k + 1]
        val steps = maxOf(1, (hypot(x1 - x0, y1 - y0) / STEP_M).toInt())
        for (s in 0 until steps) {
            out +=
                TrackPoint(p.lat(y0 + (y1 - y0) * s / steps), p.lon(x0 + (x1 - x0) * s / steps), T0 + out.size * 2_000L)
        }
    }
    val (x, y) = corners.last()
    out += TrackPoint(p.lat(y), p.lon(x), T0 + out.size * 2_000L)
    return out
}

/** A 200 m square (4 ha), its south-west corner [dx] metres east of 52.5/13.4. */
fun square(dx: Double = 0.0): List<TrackPoint> =
    trackM(listOf(dx to 0.0, dx + 200.0 to 0.0, dx + 200.0 to 200.0, dx to 200.0, dx to 0.0))

/**
 * A 300 m square whose recording started 91 m into it, as when the watch started late: it closes no loop and ends
 * 91 m from its start. Its south-west corner [dx] metres east of 52.5/13.4.
 */
fun lateStart(dx: Double = 0.0): List<TrackPoint> =
    trackM(listOf(dx + 91.0 to 0.0, dx + 300.0 to 0.0, dx + 300.0 to 300.0, dx to 300.0, dx to 0.0))

/** 300 m out and the same way back: no loop. */
fun outAndBack(): List<TrackPoint> = trackM(listOf(0.0 to 0.0, 300.0 to 0.0, 0.0 to 0.0))

/**
 * A 300 m square with a detour of 200 m from its right side out and back on the same path, the way back crossing the
 * way out again and again as GPS does: slivers up to 6 m wide beside the square.
 */
fun squareWithDetour(): List<TrackPoint> =
    trackM(listOf(0.0 to 0.0, 300.0 to 0.0) + detour() + listOf(300.0 to 300.0, 0.0 to 300.0, 0.0 to 0.0))

/** The detour of [squareWithDetour], from 300 m, 150 m and back there. */
fun detour(): List<Pair<Double, Double>> =
    listOf(300.0 to 150.0, 500.0 to 150.0) +
        (1..7).map { 500.0 - 25 * it to if (it % 2 == 0) 144.0 else 156.0 } + (300.0 to 150.0)

/** Out on a line and back 12 m beside it, with a look into a side street on the way: one loop, thin everywhere. */
fun thinLoop(): List<TrackPoint> =
    trackM(
        listOf(
            0.0 to 0.0,
            1_000.0 to 0.0,
            1_000.0 to 12.0,
            500.0 to 12.0,
            500.0 to 90.0,
            500.0 to 12.0,
            0.0 to 12.0,
        ),
    )

fun upload(
    points: List<TrackPoint>,
    id: String = UUID.randomUUID().toString(),
) = RunUpload(id, points.first().tMs, points.last().tMs, points)
