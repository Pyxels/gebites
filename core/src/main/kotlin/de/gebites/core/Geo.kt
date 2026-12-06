package de.gebites.core

/** Mean earth radius (IUGG), in metres. */
const val EARTH_RADIUS_M = 6371008.8

/** Great circle distance between two points in metres (haversine, with StrictMath for identical results everywhere). */
fun haversineM(
    a: TrackPoint,
    b: TrackPoint,
): Double {
    val lat1 = StrictMath.toRadians(a.lat)
    val lat2 = StrictMath.toRadians(b.lat)
    val dLat = lat2 - lat1
    val dLon = StrictMath.toRadians(b.lon - a.lon)
    val sinLat = StrictMath.sin(dLat / 2)
    val sinLon = StrictMath.sin(dLon / 2)
    val h = sinLat * sinLat + StrictMath.cos(lat1) * StrictMath.cos(lat2) * sinLon * sinLon
    return 2 * EARTH_RADIUS_M * StrictMath.asin(StrictMath.sqrt(h.coerceIn(0.0, 1.0)))
}

/**
 * Length of the path through [points] in metres; 0 for fewer than 2 points. The jump into a segment start (an index in
 * [segmentStarts], where the run resumed after a pause) is not counted.
 */
fun pathLengthM(
    points: List<TrackPoint>,
    segmentStarts: List<Int> = emptyList(),
): Double {
    val starts = segmentStarts.toHashSet()
    var sum = 0.0
    for (i in 1 until points.size) if (i !in starts) sum += haversineM(points[i - 1], points[i])
    return sum
}
