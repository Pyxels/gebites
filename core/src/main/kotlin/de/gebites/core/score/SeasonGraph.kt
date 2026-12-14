package de.gebites.core.score

import de.gebites.core.territory.TimelineEntry
import java.time.LocalDate
import java.util.TreeSet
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
 * start, each claim or landmark approval minute after it and the last scored minute, and for points also each minute
 * a steal bonus is added in (the minute after its claim's) and each minute land steps down in age. Points lines are
 * straight in between (their slope what the land held then earns, with the landmark bonus), so they are exact at every
 * minute; land lines are stepped: each value holds from its time to the next. [lines] follow the order of the players asked for;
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
 * nobody has any. The points are summed as [Scoring.standings] sums them, aging and the bonuses included: a claim (or
 * an approval) counts from the minute it landed in, the minute in progress not yet. The land is the area held plus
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
    val claimMinutes = Scoring.effectiveMinutes(timeline)
    val samples = TreeSet<Long>()
    for (k in timeline.indices) {
        val m = claimMinutes[k]
        if (m >= hi) break
        if (m > lo) samples += m
        if (kind == GraphKind.POINTS) {
            // A steal bonus counts from the minute after its claim's: the line jumps there
            if (timeline[k].stealM2.isNotEmpty() && m >= lo && m + 1 < hi) samples += m + 1
            val until = if (k + 1 < timeline.size) minOf(claimMinutes[k + 1], hi) else hi
            agingSteps(timeline[k], maxOf(m, lo), until, playerIds, samples)
        }
    }
    // Aged land earns less from when aging counts: the lines bend there
    if (kind == GraphKind.POINTS &&
        AGING_AND_BONUSES_FROM_MINUTE in (lo + 1) until hi
    ) {
        samples += AGING_AND_BONUSES_FROM_MINUTE
    }
    val minutes = arrayListOf(lo)
    minutes.addAll(samples)
    minutes += hi
    val points = Array(playerIds.size) { DoubleArray(minutes.size) }
    val land = Array(playerIds.size) { DoubleArray(minutes.size) }
    val acc = Accrual()
    var next = 0
    var entry: TimelineEntry? = null
    for (i in 0 until minutes.lastIndex) {
        while (next < timeline.size && claimMinutes[next] <= minutes[i]) {
            entry = timeline[next]
            if (claimMinutes[next] >= lo) acc.steal(timeline[next], claimMinutes[next])
            next++
        }
        val e = entry
        if (e != null) acc.hold(e, minutes[i], minutes[i + 1])
        playerIds.forEachIndexed { j, id ->
            val m2 = if (e == null) 0.0 else (e.areas[id] ?: 0.0) + (e.bonusM2[id] ?: 0.0)
            land[j][i] = m2 / M2_PER_HA
            points[j][i + 1] = acc.total(id)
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

/**
 * Adds to [into] the minutes from [from] to [until] (both exclusive) at which land of [entry] held by [playerIds] steps
 * down in age (rule 30): the points lines bend there.
 */
private fun agingSteps(
    entry: TimelineEntry,
    from: Long,
    until: Long,
    playerIds: List<String>,
    into: MutableSet<Long>,
) {
    val land = entry.land ?: return
    for (id in playerIds) {
        val earning = land[id] ?: continue
        for (start in earning.fromMinutes) {
            for (step in 1..Aging.STEP_PERCENTS.size) {
                val m = start + step * Aging.STEP_MINUTES
                if (m >= until) break
                if (m > from) into += m
            }
        }
    }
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
