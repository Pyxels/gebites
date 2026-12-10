package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.score.M2_MINUTES_PER_POINT
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.SEASON_ZONE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.Standings
import de.gebites.core.territory.TimelineEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** One leaderboard row as shown; [areaM2] is the land now (current season) or at season end (past season). */
@Immutable
data class StandingUi(
    val rank: Int,
    val owner: OwnerUi,
    /** Points as shown, in tenths (see [formatPoints]). */
    val pointsTenths: Long,
    val areaM2: Double,
)

/**
 * A season's standings as shown: [final] once nothing can change them any more (48 hours after the end),
 * [provisional] after the end until then (disputes, joins and deletions of its runs still count).
 */
@Immutable
data class SeasonUi(
    val season: Season,
    val rows: List<StandingUi>,
    val final: Boolean,
    val provisional: Boolean = false,
)

/**
 * The score as of [nowMs]: the [current] season, its [strip] for the map, completed seasons newest first, and the
 * current season's [graph] of points and [landGraph] of land (null while there is nothing to draw).
 */
@Immutable
data class ScoreUi(
    val nowMs: Long,
    val current: SeasonUi,
    val strip: List<StandingUi>,
    val history: List<SeasonUi>,
    val graph: SeasonGraphUi? = null,
    val landGraph: SeasonGraphUi? = null,
) {
    /** Last month while it is provisional (the first 48 hours of this one), else null. */
    val provisional: SeasonUi? get() = history.firstOrNull()?.takeIf { it.provisional }
}

/** The row of [playerId] in this season's standings, null when they have none. */
fun standingOf(
    score: ScoreUi,
    playerId: String,
): StandingUi? = score.current.rows.firstOrNull { it.owner.id == playerId }

private const val STRIP_SIZE = 3

/** The first three rows; when [meId] is not among them, the third slot is my row with my real rank. */
fun stripOf(
    rows: List<StandingUi>,
    meId: String?,
): List<StandingUi> {
    val top = rows.take(STRIP_SIZE)
    if (top.any { it.owner.id == meId }) return top
    val mine = rows.firstOrNull { it.owner.id == meId } ?: return top
    return rows.take(STRIP_SIZE - 1) + mine
}

/**
 * Scores [timeline] as of [nowMs]; every id in [playerIds] and [meId] has a row in the current season, with 0 points
 * if need be.
 */
fun buildScoreUi(
    timeline: List<TimelineEntry>,
    nowMs: Long,
    meId: String?,
    resolve: (String) -> OwnerUi,
    playerIds: Set<String> = emptySet(),
): ScoreUi {
    fun Standings.toUi() =
        SeasonUi(
            season,
            rows.map { StandingUi(it.rank, resolve(it.playerId), it.shownTenths, it.areaM2) },
            final,
            provisional,
        )
    val players = playerIds + listOfNotNull(meId)
    val current = Scoring.standings(timeline, Season.of(nowMs), nowMs, players = players).toUi()
    return ScoreUi(
        nowMs = nowMs,
        current = current,
        strip = stripOf(current.rows, meId),
        history = Scoring.history(timeline, nowMs).map { it.toUi() },
        graph = seasonGraph(timeline, current.season, nowMs, current.rows.map { it.owner }),
        landGraph = seasonGraph(timeline, current.season, nowMs, current.rows.map { it.owner }, GraphKind.LAND),
    )
}

/** What a [SeasonGraphUi] shows: the season's points, or the land held (with the landmark bonus) in hectares. */
enum class GraphKind { POINTS, LAND }

/** One player's line in a [SeasonGraphUi]: their exact value at each of its [SeasonGraphUi.timesMs]. */
@Immutable
data class GraphLineUi(
    val owner: OwnerUi,
    val values: List<Double>,
)

/**
 * A season over time, from its start to the last scored minute: points or land by [kind]. [timesMs] are the season
 * start, each claim or landmark approval minute after it and the last scored minute. Points lines are straight in
 * between (their slope the land held then, with the landmark bonus), so they are exact at every minute; land lines are
 * [stepped]: each value holds from its time to the next. [lines] follow the standings; [dayStartsMs] are the starts of
 * the days so far in [SEASON_ZONE] (day 1 first), [yTicks] the gridlines from 0, the last one the top of the axis.
 */
@Immutable
data class SeasonGraphUi(
    val timesMs: List<Long>,
    val lines: List<GraphLineUi>,
    val dayStartsMs: List<Long>,
    val yTicks: List<Double>,
    val kind: GraphKind = GraphKind.POINTS,
) {
    val stepped: Boolean get() = kind == GraphKind.LAND

    /** Each player's value at [atMs] (clamped to the graph), most first; ties keep the standings order. */
    fun valuesAt(atMs: Long): List<Pair<OwnerUi, Double>> {
        val t = atMs.coerceIn(timesMs.first(), timesMs.last())
        // The last time at or before t
        val at = timesMs.binarySearch(t).let { if (it >= 0) it else -it - 2 }
        if (stepped) {
            val i = at.coerceIn(0, timesMs.lastIndex)
            return lines.map { it.owner to it.values[i] }.sortedByDescending { it.second }
        }
        // The segment [i, i + 1] holding t
        val i = at.coerceIn(0, timesMs.size - 2)
        val f = (t - timesMs[i]).toDouble() / (timesMs[i + 1] - timesMs[i])
        return lines
            .map { it.owner to it.values[i] + (it.values[i + 1] - it.values[i]) * f }
            .sortedByDescending { it.second }
    }
}

/** A season shorter than this (in minutes) has no graph yet: its lines would be a dot. */
private const val GRAPH_MIN_MINUTES = 5L

/**
 * The graph of [season] as of [nowMs] by [kind], one line per player of [owners] (in standings order) with points (or,
 * for land, with land at some time), and mine always; null while it is under [GRAPH_MIN_MINUTES] old or nobody has
 * any. The points are summed as [Scoring.standings] sums them, the landmark bonus included: a claim (or an approval)
 * counts from the minute it landed in, the minute in progress not yet. The land is the area held plus
 * [de.gebites.core.landmark.LANDMARK_HA] per landmark held, in hectares, from the same minutes; its last value is the
 * land after every claim so far, the minute in progress included (unlike the standings rows, which show the area
 * alone as of the last whole minute).
 */
fun seasonGraph(
    timeline: List<TimelineEntry>,
    season: Season,
    nowMs: Long,
    owners: List<OwnerUi>,
    kind: GraphKind = GraphKind.POINTS,
): SeasonGraphUi? {
    val lo = Math.floorDiv(season.startMs, MS_PER_MINUTE)
    val hi = minOf(Math.floorDiv(season.endMs, MS_PER_MINUTE), Math.floorDiv(nowMs, MS_PER_MINUTE))
    if (hi - lo < GRAPH_MIN_MINUTES) return null
    // Claim minutes clamped to be monotonic, as Scoring does (a clock that went backwards)
    var latest = Long.MIN_VALUE
    val claimMinutes = timeline.map { e -> maxOf(latest, Math.floorDiv(e.tMs, MS_PER_MINUTE)).also { latest = it } }
    val minutes = arrayListOf(lo)
    for (m in claimMinutes) if (m > minutes.last() && m < hi) minutes += m
    minutes += hi
    val held = DoubleArray(owners.size)
    val points = Array(owners.size) { DoubleArray(minutes.size) }
    val land = Array(owners.size) { DoubleArray(minutes.size) }
    var next = 0
    var areas: Map<String, Double> = emptyMap()
    var bonus: Map<String, Double> = emptyMap()
    for (i in 0 until minutes.lastIndex) {
        while (next < timeline.size && claimMinutes[next] <= minutes[i]) {
            areas = timeline[next].areas
            bonus = timeline[next++].bonusM2
        }
        val span = (minutes[i + 1] - minutes[i]).toDouble()
        owners.forEachIndexed { j, owner ->
            val m2 = (areas[owner.id] ?: 0.0) + (bonus[owner.id] ?: 0.0)
            land[j][i] = m2 / M2_PER_HA
            held[j] += m2 * span
            points[j][i + 1] = held[j] / M2_MINUTES_PER_POINT
        }
    }
    // The land now: after every claim so far, the minute in progress too
    val last = timeline.lastOrNull()
    owners.forEachIndexed { j, owner ->
        land[j][minutes.lastIndex] =
            if (last == null) 0.0 else ((last.areas[owner.id] ?: 0.0) + (last.bonusM2[owner.id] ?: 0.0)) / M2_PER_HA
    }
    val values = if (kind == GraphKind.LAND) land else points
    val top = values.maxOfOrNull { it.max() } ?: 0.0
    if ((points.maxOfOrNull { it.last() } ?: 0.0) <= 0.0 || top <= 0.0) return null
    val lines =
        owners.indices
            .filter { values[it].any { v -> v > 0.0 } || owners[it].isMe }
            .map { GraphLineUi(owners[it], values[it].toList()) }
    val endMs = hi * MS_PER_MINUTE
    val dayStarts =
        generateSequence(LocalDate.of(season.year, season.month, 1)) { it.plusDays(1) }
            .map { it.atStartOfDay(SEASON_ZONE).toInstant().toEpochMilli() }
            .takeWhile { it <= endMs }
            .toList()
    return SeasonGraphUi(minutes.map { it * MS_PER_MINUTE }, lines, dayStarts, graphTicks(top), kind)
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

/**
 * Vertical positions for labels wanted at [ys] (their centres), at least [gap] apart and within [min]..[max], each as
 * close to its own as that allows; in the order of [ys]. When they do not all fit, the top ones go above [min].
 */
fun spreadLabels(
    ys: List<Float>,
    gap: Float,
    min: Float,
    max: Float,
): List<Float> {
    val order = ys.indices.sortedBy { ys[it] }
    val out = FloatArray(ys.size)
    var above = Float.NEGATIVE_INFINITY
    for (i in order) {
        out[i] = maxOf(ys[i], above + gap, min)
        above = out[i]
    }
    var below = Float.POSITIVE_INFINITY
    for (i in order.asReversed()) {
        out[i] = minOf(out[i], below - gap, max)
        below = out[i]
    }
    return out.toList()
}

/** Calendar days from today (in [SEASON_ZONE]) to the [season]'s last day: 0 on the last day ("Ends today"). */
fun daysLeft(
    season: Season,
    nowMs: Long,
): Int {
    val today = Instant.ofEpochMilli(nowMs).atZone(SEASON_ZONE).toLocalDate()
    val lastDay = LocalDate.of(season.year, season.month, 1).plusMonths(1).minusDays(1)
    return ChronoUnit.DAYS
        .between(today, lastDay)
        .toInt()
        .coerceAtLeast(0)
}

/** Wakes a little after the boundary, so the new minute has begun. */
private const val TICK_SLACK_MS = 20L

internal fun msUntilNextMinute(nowMs: Long): Long = MS_PER_MINUTE - Math.floorMod(nowMs, MS_PER_MINUTE) + TICK_SLACK_MS

/** Emits [clock]'s time now and right after each following minute boundary. */
fun minuteTicks(clock: () -> Long): Flow<Long> =
    flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(msUntilNextMinute(now))
        }
    }

private const val MS_PER_HOUR = 60 * MS_PER_MINUTE

/** Emits [clock]'s time now and right after each following hour boundary. */
fun hourTicks(clock: () -> Long): Flow<Long> =
    flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(MS_PER_HOUR - Math.floorMod(now, MS_PER_HOUR) + TICK_SLACK_MS)
        }
    }
