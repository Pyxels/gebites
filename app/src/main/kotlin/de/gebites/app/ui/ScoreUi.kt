package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.SeasonGraphDto
import de.gebites.core.api.StandingDto
import de.gebites.core.api.StandingsGraphDto
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.SEASON_ZONE
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

/**
 * One leaderboard row as shown; [areaM2] is the land now (current season) or at season end (past season), [bonusM2]
 * the landmark bonus held then, and [breakdown] where its points come from, adding up to them (null when not known).
 */
@Immutable
data class StandingUi(
    val rank: Int,
    val owner: OwnerUi,
    /** Points as shown, in tenths (see [formatPoints]). */
    val pointsTenths: Long,
    val areaM2: Double,
    val bonusM2: Double = 0.0,
    val breakdown: ShownBreakdown? = null,
) {
    /** It has points to rank by; without any it shows "0" and no rank (concept rule 5). */
    val ranked: Boolean get() = pointsTenths > 0
}

/**
 * A season's standings as shown: [final] once nothing can change them any more (48 hours after the end),
 * [provisional] after the end until then (disputes, joins and deletions of its runs still count). For a past season
 * [notScored] are the players who were in it (joined before it ended) without points in it, me first.
 */
@Immutable
data class SeasonUi(
    val season: Season,
    val rows: List<StandingUi>,
    val final: Boolean,
    val provisional: Boolean = false,
    val notScored: List<OwnerUi> = emptyList(),
)

/**
 * The players of [playerIds] who were in [season] (joined before it ended by [joinedAt]; not known counts as in)
 * without points in its [rows], resolved by [resolve]: me first, then by name.
 */
fun notScoredIn(
    season: Season,
    rows: List<StandingUi>,
    playerIds: Set<String>,
    joinedAt: (String) -> Long?,
    resolve: (String) -> OwnerUi,
): List<OwnerUi> {
    val scored = rows.filter { it.ranked }.mapTo(HashSet()) { it.owner.id }
    return playerIds
        .filter { it !in scored && (joinedAt(it)?.let { at -> at < season.endMs } ?: true) }
        .map(resolve)
        .sortedWith(compareBy<OwnerUi>({ !it.isMe }, { it.name?.lowercase(Locale.ROOT) }, { it.id }))
}

/**
 * The score as of [nowMs]: the [current] season, completed seasons newest first, and the
 * current season's [graph] of points and [landGraph] of land (null while there is nothing to draw, and until the server
 * sent them). [fromClaims]: the server told the standings (the zeros before the first sync say nothing).
 */
@Immutable
data class ScoreUi(
    val nowMs: Long,
    val current: SeasonUi,
    val history: List<SeasonUi>,
    val graph: SeasonGraphUi? = null,
    val landGraph: SeasonGraphUi? = null,
    val fromClaims: Boolean = false,
) {
    /** Last month while it is provisional (the first 48 hours of this one), else null. */
    val provisional: SeasonUi? get() = history.firstOrNull()?.takeIf { it.provisional }
}

/**
 * A standings row's land column: [hectares] as shown ("1,003"; null without land, shown as "–") and the landmarks
 * held as their bonus in hectares ([landmarkHa], "+20"; null without one).
 */
data class LandColumnUi(
    val hectares: String?,
    val landmarkHa: Long?,
)

/** The land column of a row with [areaM2] of land and [bonusM2] from landmarks. */
fun landColumn(
    areaM2: Double,
    bonusM2: Double,
): LandColumnUi =
    LandColumnUi(
        formatHa(areaM2).takeUnless { it == formatHa(0.0) },
        (bonusM2 / M2_PER_HA).roundToLong().takeIf { it > 0 },
    )

/** The row of [playerId] in this season's standings, null when they have none. */
fun standingOf(
    score: ScoreUi,
    playerId: String,
): StandingUi? = score.current.rows.firstOrNull { it.owner.id == playerId }

/** [row] of the server as shown, its owner resolved by [resolve]. */
fun standingUi(
    row: StandingDto,
    resolve: (String) -> OwnerUi,
): StandingUi =
    StandingUi(
        row.rank,
        resolve(row.playerId),
        row.shownTenths ?: (row.points * 10),
        row.areaM2,
        row.bonusM2,
        row.breakdown?.let {
            ShownBreakdown(
                it.landTenths,
                it.agingCostTenths,
                it.groupBonusTenths,
                it.stealBonusTenths,
                it.landmarksTenths,
            )
        },
    )

/**
 * The standings the server told ([scores], null before the first sync) as shown at [nowMs]: every id in [playerIds]
 * and [meId] has a row in the current season, with 0 points if need be. The points are those of the last sync. When a
 * month began since then, the season told as current is over and the new one starts at 0 points with the land held.
 */
fun buildScoreUi(
    scores: ScoresDto?,
    nowMs: Long,
    meId: String?,
    resolve: (String) -> OwnerUi,
    playerIds: Set<String> = emptySet(),
    joinedAt: (String) -> Long? = { null },
    graphs: StandingsGraphDto? = null,
): ScoreUi {
    val players = playerIds + listOfNotNull(meId)
    val now = Season.of(nowMs)
    val told = scores?.current?.let { Season.parse(it.season) }
    // A phone's clock behind the server's: the season the server is in
    val season = if (told != null && told > now) told else now
    val rolled = told != null && told < season
    val rows = scores?.current?.rows.orEmpty()
    val current =
        if (rolled) {
            rows.map { it.copy(rank = 1, points = 0, shownTenths = 0, breakdown = null) }
        } else {
            rows
        }.map { standingUi(it, resolve) }
    val missing = players - current.mapTo(HashSet()) { it.owner.id }
    val everyone =
        current + missing.sorted().map { StandingUi(current.count { r -> r.ranked } + 1, resolve(it), 0, 0.0) }
    val past = listOfNotNull(scores?.current?.takeIf { rolled }) + scores?.past.orEmpty()
    return ScoreUi(
        nowMs = nowMs,
        current = SeasonUi(season, everyone, season.isFinal(nowMs), season.isProvisional(nowMs)),
        history =
            past.mapNotNull { s ->
                val of = Season.parse(s.season) ?: return@mapNotNull null
                // A past season lists who scored; the others are named in one line
                val final = s.final || (of.isFinal(nowMs) && (scores?.atMs ?: 0) >= of.finalAtMs)
                val scored = s.rows.map { standingUi(it, resolve) }.filter { it.ranked }
                SeasonUi(
                    of,
                    scored,
                    final,
                    // Final by now, but as told before that: those points may still have moved
                    !final && nowMs >= of.endMs,
                    notScoredIn(of, scored, players, joinedAt, resolve),
                )
            },
        graph = graphs?.takeIf { it.season == season.key }?.points?.let { graphUi(it, GraphKind.POINTS, resolve) },
        landGraph = graphs?.takeIf { it.season == season.key }?.land?.let { graphUi(it, GraphKind.LAND, resolve) },
        fromClaims = scores != null,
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

/** The server's [graph] by [kind], a line per player in standings order. */
private fun graphUi(
    graph: SeasonGraphDto,
    kind: GraphKind,
    resolve: (String) -> OwnerUi,
): SeasonGraphUi =
    SeasonGraphUi(
        graph.timesMs,
        graph.lines.map { GraphLineUi(resolve(it.playerId), it.values) },
        graph.dayStartsMs,
        graph.yTicks,
        kind,
    )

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
