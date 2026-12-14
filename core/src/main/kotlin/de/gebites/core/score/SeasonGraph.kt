package de.gebites.core.score

import de.gebites.core.territory.TimelineEntry
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** m² per hectare. */
private const val M2_PER_HA = 10_000.0

/** What a [SeasonGraph] shows: the season's points, or the land held (with the landmark bonus) in hectares. */
enum class GraphKind { POINTS, LAND }

/** One player's line in a [SeasonGraph]: their exact value at each of its [SeasonGraph.timesMs]. */
data class GraphLine(
    val playerId: String,
    val values: List<Double>,
)

/**
 * A season over time, from its start to the last scored minute: points or land by [kind]. [timesMs] are the season
 * start, each claim or landmark approval minute after it and the last scored minute. Points lines are straight in
 * between (their slope the land held then, with the landmark bonus), so they are exact at every minute; land lines are
 * stepped: each value holds from its time to the next. [lines] follow the order of the players asked for;
 * [dayStartsMs] are the starts of the days so far in [SEASON_ZONE] (day 1 first), [yTicks] the gridlines from 0, the
 * last one the top of the axis.
 */
data class SeasonGraph(
    val timesMs: List<Long>,
    val lines: List<GraphLine>,
    val dayStartsMs: List<Long>,
    val yTicks: List<Double>,
    val kind: GraphKind = GraphKind.POINTS,
)

/** A season shorter than this (in minutes) has no graph yet: its lines would be a dot. */
private const val GRAPH_MIN_MINUTES = 5L

/**
 * The graph of [season] as of [nowMs] by [kind], one line per player of [playerIds] (in standings order) with points
 * (or, for land, with land at some time), and [meId]'s always; null while it is under [GRAPH_MIN_MINUTES] old or
 * nobody has any. The points are summed as [Scoring.standings] sums them, the landmark bonus included: a claim (or an
 * approval) counts from the minute it landed in, the minute in progress not yet. The land is the area held plus
 * [de.gebites.core.landmark.LANDMARK_HA] per landmark held, in hectares, from the same minutes; it ends at the land of
 * the last scored minute, as the standings rows show it.
 */
fun seasonGraph(
    timeline: List<TimelineEntry>,
    season: Season,
    nowMs: Long,
    playerIds: List<String>,
    meId: String?,
    kind: GraphKind = GraphKind.POINTS,
): SeasonGraph? {
    val lo = Math.floorDiv(season.startMs, MS_PER_MINUTE)
    val hi = minOf(Math.floorDiv(season.endMs, MS_PER_MINUTE), Math.floorDiv(nowMs, MS_PER_MINUTE))
    if (hi - lo < GRAPH_MIN_MINUTES) return null
    // Claim minutes clamped to be monotonic, as Scoring does (a clock that went backwards)
    var latest = Long.MIN_VALUE
    val claimMinutes = timeline.map { e -> maxOf(latest, Math.floorDiv(e.tMs, MS_PER_MINUTE)).also { latest = it } }
    val minutes = arrayListOf(lo)
    for (m in claimMinutes) if (m > minutes.last() && m < hi) minutes += m
    minutes += hi
    val held = DoubleArray(playerIds.size)
    val points = Array(playerIds.size) { DoubleArray(minutes.size) }
    val land = Array(playerIds.size) { DoubleArray(minutes.size) }
    var next = 0
    var areas: Map<String, Double> = emptyMap()
    var bonus: Map<String, Double> = emptyMap()
    for (i in 0 until minutes.lastIndex) {
        while (next < timeline.size && claimMinutes[next] <= minutes[i]) {
            areas = timeline[next].areas
            bonus = timeline[next++].bonusM2
        }
        val span = (minutes[i + 1] - minutes[i]).toDouble()
        playerIds.forEachIndexed { j, id ->
            val m2 = (areas[id] ?: 0.0) + (bonus[id] ?: 0.0)
            land[j][i] = m2 / M2_PER_HA
            held[j] += m2 * span
            points[j][i + 1] = held[j] / M2_MINUTES_PER_POINT
        }
    }
    // The land of the last scored minute holds to the end, as the standings rows show it
    for (row in land) row[minutes.lastIndex] = row[minutes.lastIndex - 1]
    val values = if (kind == GraphKind.LAND) land else points
    val top = values.maxOfOrNull { it.max() } ?: 0.0
    if ((points.maxOfOrNull { it.last() } ?: 0.0) <= 0.0 || top <= 0.0) return null
    val lines =
        playerIds.indices
            .filter { values[it].any { v -> v > 0.0 } || playerIds[it] == meId }
            .map { GraphLine(playerIds[it], values[it].toList()) }
    val endMs = hi * MS_PER_MINUTE
    val dayStarts =
        generateSequence(LocalDate.of(season.year, season.month, 1)) { it.plusDays(1) }
            .map { it.atStartOfDay(SEASON_ZONE).toInstant().toEpochMilli() }
            .takeWhile { it <= endMs }
            .toList()
    return SeasonGraph(minutes.map { it * MS_PER_MINUTE }, lines, dayStarts, graphTicks(top), kind)
}

/** The smallest step of the y axis: one decimal, as points show below 10. */
private const val MIN_TICK_STEP = 0.1

/** Guards a [top] that is a step multiple from rounding up one more step. */
private const val TICK_EPSILON = 1e-9

/**
 * Gridlines from 0 for values up to [top]: about [count] steps of 1, 2 or 5 times a power of ten (at least 0.1), the
 * last tick at or above [top].
 */
fun graphTicks(
    top: Double,
    count: Int = 3,
): List<Double> {
    val raw = (top / count).coerceAtLeast(MIN_TICK_STEP)
    val magnitude = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * magnitude >= raw - TICK_EPSILON } * magnitude
    val steps = ceil(top / step - TICK_EPSILON).toInt().coerceAtLeast(1)
    return (0..steps).map { it * step }
}
