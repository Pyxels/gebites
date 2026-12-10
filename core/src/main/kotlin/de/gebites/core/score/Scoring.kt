package de.gebites.core.score

import de.gebites.core.territory.TimelineEntry
import kotlin.math.floor

/** m² minutes per point: 1 point = 1 ha held for 1 day. */
const val M2_MINUTES_PER_POINT = 10_000.0 * 1_440

/** Guards Double sums like 0.99999999 when flooring to whole points. */
private const val POINTS_EPSILON = 1e-6

/** Below this many points the app shows one decimal, so a fresh claim visibly counts up. */
const val DECIMAL_POINTS_BELOW = 10

/**
 * One player's place in a season: [areaM2] is the land held in the last scored minute (no landmark bonus), [bonusM2]
 * the landmark bonus they held then (see [TimelineEntry.bonusM2]).
 * [shownTenths] is the score as shown, in tenths of a point: floored to 0.1 below [DECIMAL_POINTS_BELOW] points, else
 * to whole points.
 */
data class Standing(
    val playerId: String,
    val rank: Int,
    val points: Long,
    val exactPoints: Double,
    val areaM2: Double,
    val bonusM2: Double = 0.0,
    val shownTenths: Long = shownTenths(exactPoints),
)

/** [exact] points as shown, in tenths: one decimal below [DECIMAL_POINTS_BELOW] points, whole points above. */
fun shownTenths(exact: Double): Long {
    val whole = floor(exact + POINTS_EPSILON).toLong()
    return if (whole < DECIMAL_POINTS_BELOW) floor(exact * 10 + POINTS_EPSILON).toLong() else whole * 10
}

/**
 * A season's standings, best first. [ended] once the season is over (its points no longer grow), [final] once it can
 * no longer change at all ([Season.isFinal], 48 hours later); in between it is [provisional].
 */
data class Standings(
    val season: Season,
    val rows: List<Standing>,
    val final: Boolean,
    val ended: Boolean = final,
) {
    /** Ended but not final: disputes, joins and deletions of its runs may still change it. */
    val provisional: Boolean get() = ended && !final
}

/**
 * Points: the integral of each player's land over whole minutes of a season, the landmark bonus included (see
 * [TimelineEntry.bonusM2]). A claim, or a landmark's approval, counts from the minute it landed in; the minute in
 * progress does not count yet.
 */
object Scoring {
    /** The [season]'s standings as of [nowMs]; every id in [players] gets a row, with 0 if absent. */
    fun standings(
        timeline: List<TimelineEntry>,
        season: Season,
        nowMs: Long,
        players: Collection<String> = emptyList(),
    ): Standings {
        val lo = minuteOf(season.startMs)
        val seasonEnd = minuteOf(season.endMs)
        val now = minuteOf(nowMs)
        val hi = minOf(seasonEnd, now)
        val acc = HashMap<String, Double>()
        var lastArea: Map<String, Double> = emptyMap()
        var lastBonus: Map<String, Double> = emptyMap()
        if (hi > lo) {
            val minutes = effectiveMinutes(timeline)
            for (k in timeline.indices) {
                val mk = minutes[k]
                if (mk >= hi) break
                lastArea = timeline[k].areas
                lastBonus = timeline[k].bonusM2
                val a = maxOf(mk, lo)
                val b = if (k + 1 < timeline.size) minOf(minutes[k + 1], hi) else hi
                if (b <= a) continue
                val span = (b - a).toDouble()
                for ((p, area) in timeline[k].areas) acc[p] = (acc[p] ?: 0.0) + area * span
                for ((p, bonus) in timeline[k].bonusM2) acc[p] = (acc[p] ?: 0.0) + bonus * span
            }
        }
        val ids = LinkedHashSet<String>()
        acc.forEach { (p, v) -> if (v > 0.0) ids += p }
        ids += players
        val unranked =
            ids.map { p ->
                val exact = (acc[p] ?: 0.0) / M2_MINUTES_PER_POINT
                Standing(p, 0, floor(exact + POINTS_EPSILON).toLong(), exact, lastArea[p] ?: 0.0, lastBonus[p] ?: 0.0)
            }
        val sorted =
            unranked.sortedWith(
                compareByDescending<Standing> { it.shownTenths }
                    .thenByDescending { it.exactPoints }
                    .thenBy { it.playerId },
            )
        // Competition ranking on the shown points: 1, 1, 3
        var rank = 0
        val rows =
            sorted.mapIndexed { i, s ->
                if (i == 0 || s.shownTenths != sorted[i - 1].shownTenths) rank = i + 1
                s.copy(rank = rank)
            }
        return Standings(season, rows, season.isFinal(nowMs), now >= seasonEnd)
    }

    /** Every completed season from the first claim's month up to last month, newest first. */
    fun history(
        timeline: List<TimelineEntry>,
        nowMs: Long,
    ): List<Standings> {
        if (timeline.isEmpty()) return emptyList()
        val first = Season.of(timeline.first().tMs)
        val result = ArrayList<Standings>()
        var s = Season.of(nowMs).previous()
        while (s >= first) {
            result += standings(timeline, s, nowMs)
            s = s.previous()
        }
        return result
    }

    private fun minuteOf(ms: Long): Long = Math.floorDiv(ms, MS_PER_MINUTE)

    /** Claim minutes clamped to be monotonic (a clock that went backwards). */
    private fun effectiveMinutes(timeline: List<TimelineEntry>): LongArray {
        val out = LongArray(timeline.size)
        var last = Long.MIN_VALUE
        for (k in timeline.indices) {
            last = maxOf(last, minuteOf(timeline[k].tMs))
            out[k] = last
        }
        return out
    }
}
