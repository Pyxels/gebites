package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.loop.LoopDetector
import de.gebites.core.pathLengthM

/**
 * A square of [sideM] around ([lat0], [lon0]) at 1 Hz and 3 m per step, closing 10 m short of the start: one loop, 4 ha
 * for 200 m.
 */
fun squareLoop(
    lat0: Double = 50.1,
    lon0: Double = 8.6,
    sideM: Double = 200.0,
): List<TrackPoint> {
    val p = LocalProjection(lat0, lon0)
    val corners = listOf(0.0 to 0.0, sideM to 0.0, sideM to sideM, 0.0 to sideM, 0.0 to 10.0)
    val out = ArrayList<TrackPoint>()
    for (k in 0 until corners.lastIndex) {
        val (x0, y0) = corners[k]
        val (x1, y1) = corners[k + 1]
        val steps = (kotlin.math.hypot(x1 - x0, y1 - y0) / 3).toInt()
        for (s in 0 until steps) {
            val x = x0 + (x1 - x0) * s / steps
            val y = y0 + (y1 - y0) * s / steps
            out += TrackPoint(p.lat(y), p.lon(x), 1_000L * (out.size + 1))
        }
    }
    return out
}

/** [squareLoop] with a small loop on its first side: once around a 60 m block (0.36 ha) below it. Two loops, one big. */
fun squareWithSmallLoop(): List<TrackPoint> =
    squareWith(listOf(70.0 to 0.0, 70.0 to -60.0, 130.0 to -60.0, 130.0 to 0.0, 70.0 to 0.0))

/** [squareLoop] with a detour of 200 m below its first side, out and back on the same path: slivers beside the square. */
fun squareWithDetour(): List<TrackPoint> =
    squareWith(
        listOf(100.0 to 0.0, 100.0 to -200.0) + (1..7).map { (if (it % 2 == 0) 94.0 else 106.0) to -200.0 + 25 * it } +
            (100.0 to 0.0),
    )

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

/** [squareLoop] with [way] on its first side. */
private fun squareWith(way: List<Pair<Double, Double>>): List<TrackPoint> =
    trackM(listOf(0.0 to 0.0) + way + listOf(200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 10.0))

/** Along [corners] (metres east and north of (50.1, 8.6)) at 1 Hz and 3 m per step. */
private fun trackM(corners: List<Pair<Double, Double>>): List<TrackPoint> {
    val p = LocalProjection(50.1, 8.6)
    val metres =
        corners.zipWithNext().flatMap { (a, b) ->
            val steps = (kotlin.math.hypot(b.first - a.first, b.second - a.second) / 3).toInt()
            List(steps) { s ->
                val f = s.toDouble() / steps
                a.first + (b.first - a.first) * f to a.second + (b.second - a.second) * f
            }
        }
    return metres.mapIndexed { i, (x, y) -> TrackPoint(p.lat(y), p.lon(x), 1_000L * (i + 1)) }
}

/**
 * [squareLoop] paused at its last corner ([corner], the index returned too) and resumed 60 m west of it, beyond the
 * closing distance, walking back to the corner at 3 m per second before the last side: no loop across the pause.
 */
fun squareResumedAway(
    lat0: Double = 50.1,
    lon0: Double = 8.6,
): Pair<List<TrackPoint>, Int> {
    val square = squareLoop(lat0, lon0)
    val corner = square.size * 3 / 4
    val p = LocalProjection(lat0, lon0)
    val back = (0 until 20).map { s -> TrackPoint(p.lat(200.0), p.lon(-60.0 + 3.0 * s), 0L) }
    val after = back + square.drop(corner)
    val t0 = square[corner - 1].tMs + 60_000
    return square.take(corner) + after.mapIndexed { k, it -> it.copy(tMs = t0 + 1_000L * k) } to corner
}

fun runOf(
    id: String,
    points: List<TrackPoint>,
) = RecordedRun(id, 0, 1_000L * points.size, pathLengthM(points), points)

/** A server claim of [points]' loops by [playerId]. */
fun claimOf(
    seq: Long,
    points: List<TrackPoint> = squareLoop(),
    playerId: String = "p1",
    runId: String = "r$seq",
    acceptedAtMs: Long = seq * 1_000,
) = ClaimDto(
    seq,
    playerId,
    runId,
    acceptedAtMs,
    GeoCodec.toCoords(LoopDetector.claimGeometry(LoopDetector.detect(points))),
)

/**
 * A 200 m square around ([lat0], [lon0]) at 1 Hz and 3 m per step whose last side stops [gapM] short of the start (the
 * watch started late): it closes no loop, and closing it by hand (rule 21) adds the whole square, about 4 ha.
 */
fun openSquare(
    gapM: Double = 91.0,
    lat0: Double = 50.1,
    lon0: Double = 8.6,
): List<TrackPoint> {
    val p = LocalProjection(lat0, lon0)
    val corners = listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to gapM)
    val out = ArrayList<TrackPoint>()
    for (k in 0 until corners.lastIndex) {
        val (x0, y0) = corners[k]
        val (x1, y1) = corners[k + 1]
        val steps = (kotlin.math.hypot(x1 - x0, y1 - y0) / 3).toInt()
        for (s in 0..steps) {
            if (s == 0 && k > 0) continue
            val x = x0 + (x1 - x0) * s / steps
            val y = y0 + (y1 - y0) * s / steps
            out += TrackPoint(p.lat(y), p.lon(x), 1_000L * (out.size + 1))
        }
    }
    return out
}

/** A server claim by [playerId] of the rectangle [x0]..[x1] east, [y0]..[y1] north of (50.1, 8.6), in metres. */
fun rectClaim(
    seq: Long,
    x0: Double,
    y0: Double,
    x1: Double,
    y1: Double,
    playerId: String = "p1",
    runId: String = "r$seq",
    acceptedAtMs: Long = seq * 1_000,
    closing: Boolean = false,
): ClaimDto {
    val p = LocalProjection(50.1, 8.6)
    val ring =
        listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1, x0 to y0).map { (x, y) -> listOf(p.lon(x), p.lat(y)) }
    val coords = GeoCodec.toCoords(GeoCodec.fromCoords(listOf(listOf(ring))))
    return ClaimDto(seq, playerId, runId, acceptedAtMs, coords, closing = closing)
}
