package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec
import de.gebites.core.geo.LocalProjection
import de.gebites.core.loop.LoopDetector
import de.gebites.core.pathLengthM

/** A 200 m square around ([lat0], [lon0]) at 1 Hz and 3 m per step, closing 10 m short of the start: one 4 ha loop. */
fun squareLoop(
    lat0: Double = 50.1,
    lon0: Double = 8.6,
): List<TrackPoint> {
    val p = LocalProjection(lat0, lon0)
    val corners = listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 10.0)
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
