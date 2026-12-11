package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.geo.LocalProjection
import kotlin.math.hypot

/**
 * A run's line as the map draws it among all the others: far fewer points than the run recorded, none of them more
 * than [TOLERANCE_M] off the way run. One list per stretch between pauses ([segments], each of 2 points or more), so
 * the way between a pause and the resume stays a gap. The run itself keeps every point (its detail, its land).
 */
class DisplayLine(
    val runId: String,
    val segments: List<List<TrackPoint>>,
) {
    /**
     * The line as the run index keeps it: one short string per stretch (see [encodeLine]), so the map draws a run
     * without its file being read. Positions are kept to a millionth of a degree, about a hand's width.
     */
    fun encoded(): List<String> = segments.map(::encodeLine)

    companion object {
        /**
         * How far the simplified line may leave the recorded one, in metres: about the line's own width at street
         * zoom and less than a phone's GPS is off by. Zoomed in all the way, a corner may show cut by that much.
         */
        const val TOLERANCE_M = 2.0

        /** The line of [run]. Costly for many runs (it looks at every point), so off the main thread. */
        fun of(run: RecordedRun): DisplayLine = of(run.id, run.points, run.segmentStarts)

        /**
         * The line of [points], cut at [segmentStarts] (where the run resumed after a pause) and each stretch
         * simplified on its own, so no line is ever drawn across a pause. A stretch of a single point draws nothing
         * and is left out.
         */
        fun of(
            runId: String,
            points: List<TrackPoint>,
            segmentStarts: List<Int> = emptyList(),
            toleranceM: Double = TOLERANCE_M,
        ): DisplayLine {
            val cuts = segmentStarts.filter { it in 1 until points.size }.distinct().sorted()
            val bounds = listOf(0) + cuts + points.size
            val segments =
                bounds
                    .zipWithNext()
                    .map { (from, to) -> simplify(points.subList(from, to), toleranceM) }
                    .filter { it.size >= 2 }
            return DisplayLine(runId, segments)
        }

        /**
         * The line of [meta], from the run index: the one [of] made of the run when its file was read, without its
         * points. Its fixes carry no time (a line has none).
         */
        fun of(meta: RunMeta): DisplayLine = ofEncoded(meta.id, meta.line)

        /** The line of run [runId] from its [encoded] form; a stretch that does not decode to a line is left out. */
        fun ofEncoded(
            runId: String,
            encoded: List<String>,
        ): DisplayLine = DisplayLine(runId, encoded.map(::decodeLine).filter { it.size >= 2 })

        /**
         * Whether [a] and [b] draw the same line: the same run with the same line in the index (so the same points
         * and pauses, as far as the map shows them). What else a run carries (its distance, where it came from) does
         * not show in its line.
         */
        fun same(
            a: RunMeta,
            b: RunMeta,
        ): Boolean = a.id == b.id && a.line == b.line
    }
}

/** Positions in an encoded line are whole steps of a millionth of a degree. */
private const val LINE_PRECISION = 1e6

private const val CHUNK_BITS = 5
private const val CHUNK_MASK = 0x1f
private const val MORE_CHUNKS = 0x20
private const val FIRST_CHAR = 63

/** More bits than any position on earth needs: text that goes on beyond them is no line. */
private const val MAX_SHIFT = 40

/**
 * [points] as one string in the encoded polyline format: latitude then longitude, each as the difference to the point
 * before in millionths of a degree, a few characters each. About a fifth of the same line as JSON numbers.
 */
internal fun encodeLine(points: List<TrackPoint>): String {
    val out = StringBuilder(points.size * 8)
    var lastLat = 0L
    var lastLon = 0L
    for (p in points) {
        val lat = Math.round(p.lat * LINE_PRECISION)
        val lon = Math.round(p.lon * LINE_PRECISION)
        appendSigned(out, lat - lastLat)
        appendSigned(out, lon - lastLon)
        lastLat = lat
        lastLon = lon
    }
    return out.toString()
}

private fun appendSigned(
    out: StringBuilder,
    value: Long,
) {
    // The sign goes to the lowest bit, so small differences either way stay short
    var rest = if (value < 0) (value shl 1).inv() else value shl 1
    while (rest >= MORE_CHUNKS) {
        out.append((((rest and CHUNK_MASK.toLong()).toInt() or MORE_CHUNKS) + FIRST_CHAR).toChar())
        rest = rest shr CHUNK_BITS
    }
    out.append((rest.toInt() + FIRST_CHAR).toChar())
}

/**
 * The points of an [encoded] line (see [encodeLine]), without times. Text that is no such line gives the points up to
 * where it stops making sense, never an error: the index is a cache, and a line drawn short beats no map.
 */
internal fun decodeLine(encoded: String): List<TrackPoint> {
    val out = ArrayList<TrackPoint>(encoded.length / 4)
    var at = 0
    var lat = 0L
    var lon = 0L
    while (at < encoded.length) {
        val (dLat, afterLat) = readSigned(encoded, at) ?: break
        val (dLon, afterLon) = readSigned(encoded, afterLat) ?: break
        lat += dLat
        lon += dLon
        at = afterLon
        out += TrackPoint(lat / LINE_PRECISION, lon / LINE_PRECISION, 0)
    }
    return out
}

/** The number that starts at [from] in [encoded] and the index after it; null when the text ends or is no number. */
private fun readSigned(
    encoded: String,
    from: Int,
): Pair<Long, Int>? {
    var at = from
    var shift = 0
    var bits = 0L
    while (at < encoded.length && shift <= MAX_SHIFT) {
        val chunk = encoded[at++].code - FIRST_CHAR
        if (chunk < 0 || chunk >= 2 * MORE_CHUNKS) return null
        bits = bits or ((chunk and CHUNK_MASK).toLong() shl shift)
        shift += CHUNK_BITS
        if (chunk < MORE_CHUNKS) return (if (bits and 1L == 1L) (bits shr 1).inv() else bits shr 1) to at
    }
    return null
}

/**
 * [points] without those the line can do without (Douglas-Peucker): the first and the last stay, and of the ones
 * between only those more than [toleranceM] off the line through the points kept around them. Distances are taken in
 * metres on a flat map around the first point, which is exact enough at running scale.
 *
 * It works through the stretches still open from a stack of its own instead of calling itself: a run has thousands
 * of points, and a line that splits unevenly would nest as deep as it is long.
 */
internal fun simplify(
    points: List<TrackPoint>,
    toleranceM: Double,
): List<TrackPoint> {
    val n = points.size
    if (n <= 2) return points.toList()
    val projection = LocalProjection(points[0].lat, points[0].lon)
    val x = DoubleArray(n) { projection.x(points[it].lon) }
    val y = DoubleArray(n) { projection.y(points[it].lat) }
    val keep = BooleanArray(n)
    keep[0] = true
    keep[n - 1] = true
    // The open stretches as (first, last) index pairs. They never overlap and each has a point between its ends, so
    // there are fewer of them than points
    val stack = IntArray(2 * n)
    var top = 0
    stack[top++] = 0
    stack[top++] = n - 1
    while (top > 0) {
        val last = stack[--top]
        val first = stack[--top]
        var farthest = -1
        var farthestM = toleranceM
        for (i in first + 1 until last) {
            val d = distanceToSegment(x[i], y[i], x[first], y[first], x[last], y[last])
            if (d > farthestM) {
                farthest = i
                farthestM = d
            }
        }
        if (farthest < 0) continue
        keep[farthest] = true
        if (farthest - first >= 2) {
            stack[top++] = first
            stack[top++] = farthest
        }
        if (last - farthest >= 2) {
            stack[top++] = farthest
            stack[top++] = last
        }
    }
    return points.filterIndexed { i, _ -> keep[i] }
}

/**
 * How far ([px], [py]) is from the stretch between ([ax], [ay]) and ([bx], [by]), not from the endless line through
 * them: a run that turns back on itself keeps its turning point, and a loop that ends where it began keeps its shape.
 */
private fun distanceToSegment(
    px: Double,
    py: Double,
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
): Double {
    val dx = bx - ax
    val dy = by - ay
    val lengthSq = dx * dx + dy * dy
    if (lengthSq == 0.0) return hypot(px - ax, py - ay)
    val t = (((px - ax) * dx + (py - ay) * dy) / lengthSq).coerceIn(0.0, 1.0)
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}
