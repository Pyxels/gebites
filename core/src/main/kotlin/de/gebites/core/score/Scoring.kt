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
 * to whole points. [breakdown] is where the points come from.
 */
data class Standing(
    val playerId: String,
    val rank: Int,
    val points: Long,
    val exactPoints: Double,
    val areaM2: Double,
    val bonusM2: Double = 0.0,
    val shownTenths: Long = shownTenths(exactPoints),
    val breakdown: PointsBreakdown = PointsBreakdown(land = exactPoints),
)

/**
 * Where a player's points of a season come from, each in exact points: their [land] after aging (rule 30), the
 * [groupBonus] on it (rule 31), the [stealBonus] (rule 32) and the [landmarks] (rule 18). They add up to the
 * season's points ([total]). [agingCost] is what aging took off the land: what it would have earned fresh, less
 * [land].
 */
data class PointsBreakdown(
    val land: Double = 0.0,
    val agingCost: Double = 0.0,
    val groupBonus: Double = 0.0,
    val stealBonus: Double = 0.0,
    val landmarks: Double = 0.0,
) {
    val total: Double get() = land + groupBonus + stealBonus + landmarks

    /**
     * The parts as shown next to a score shown as [shownTenths] (see [shownTenths]), in tenths: in the score's unit
     * (tenths below [DECIMAL_POINTS_BELOW] points, whole points above), each floored, the units the flooring lost
     * given to the parts with the largest remainders (land first on a tie) and units too many taken from those with
     * the smallest, so they add up to the score as shown.
     * [ShownBreakdown.agingCost] is floored on its own.
     */
    fun shown(shownTenths: Long): ShownBreakdown {
        val unit = if (shownTenths < DECIMAL_POINTS_BELOW * 10L) 1L else 10L
        val parts = doubleArrayOf(land, groupBonus, stealBonus, landmarks).map { it * 10 / unit }
        val floors = parts.map { floor(it + POINTS_EPSILON).toLong().coerceAtLeast(0) }.toLongArray()
        val remainders = parts.indices.map { parts[it] - floors[it] }
        var missing = shownTenths / unit - floors.sum()
        // Units the flooring lost go to the largest remainders; units too many (the score floored lower than its
        // parts, by rounding) come off the smallest remainders, of parts that have one to give
        val up = parts.indices.sortedByDescending { remainders[it] }
        var i = 0
        while (missing > 0) {
            floors[up[i % up.size]]++
            missing--
            i++
        }
        while (missing < 0) {
            val k = parts.indices.filter { floors[it] > 0 }.minByOrNull { remainders[it] } ?: break
            floors[k]--
            missing++
        }
        val cost = floor(agingCost * 10 / unit + POINTS_EPSILON).toLong().coerceAtLeast(0) * unit
        return ShownBreakdown(floors[0] * unit, cost, floors[1] * unit, floors[2] * unit, floors[3] * unit)
    }
}

/** A [PointsBreakdown] as shown, in tenths of a point (see [PointsBreakdown.shown]). */
data class ShownBreakdown(
    val land: Long,
    val agingCost: Long,
    val groupBonus: Long,
    val stealBonus: Long,
    val landmarks: Long,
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
 * Points: the integral of each player's land over whole minutes of a season, aged by its claim's minute (rule 30) and
 * with the group bonus on co-owned land (rule 31), the landmark bonus included (see [TimelineEntry.bonusM2]), and the
 * steal bonus of each claim in the season (rule 32). A claim, or a landmark's approval, counts from the minute it
 * landed in; the minute in progress does not count yet, and neither does a steal bonus of that minute.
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
        val acc = Accrual()
        var lastArea: Map<String, Double> = emptyMap()
        var lastBonus: Map<String, Double> = emptyMap()
        if (hi > lo) {
            val minutes = effectiveMinutes(timeline)
            for (k in timeline.indices) {
                val mk = minutes[k]
                if (mk >= hi) break
                val e = timeline[k]
                lastArea = e.areas
                lastBonus = e.bonusM2
                if (mk >= lo) acc.steal(e, mk)
                val a = maxOf(mk, lo)
                val b = if (k + 1 < timeline.size) minOf(minutes[k + 1], hi) else hi
                if (b <= a) continue
                acc.hold(e, a, b)
            }
        }
        val ids = LinkedHashSet<String>()
        acc.players.keys.forEach { p -> if (acc.earned(p)) ids += p }
        ids += players
        val unranked =
            ids.map { p ->
                val parts = acc.breakdown(p)
                val exact = parts.total
                Standing(
                    p,
                    0,
                    floor(exact + POINTS_EPSILON).toLong(),
                    exact,
                    lastArea[p] ?: 0.0,
                    lastBonus[p] ?: 0.0,
                    breakdown = parts,
                )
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
    internal fun effectiveMinutes(timeline: List<TimelineEntry>): LongArray {
        val out = LongArray(timeline.size)
        var last = Long.MIN_VALUE
        for (k in timeline.indices) {
            last = maxOf(last, minuteOf(timeline[k].tMs))
            out[k] = last
        }
        return out
    }
}

/** cm² per m²: [Accrual] sums land in whole cm². */
private const val CM2_PER_M2 = 10_000.0

/** The buckets of [Accrual]: one per group bonus step (0, 5, ... [GroupBonus.MAX_PERCENT] percent). */
private const val GROUP_BUCKETS = GroupBonus.MAX_PERCENT / GroupBonus.PERCENT_PER_CO_OWNER + 1

/**
 * Sums what players earn, per player, in whole numbers, so that summing a stretch of minutes at once or in parts
 * gives the same to the bit (the standings and the season graph sum it in different parts): land in cm², time in
 * minutes, aging in percent. Per player: the land fresh ([FRESH], cm² minutes), the land aged by group bonus step
 * ([AGED] on, cm² percent minutes), the landmark bonus ([LANDMARK], cm² minutes) and the land stolen ([STEAL], cm²).
 * Minutes before [AGING_AND_BONUSES_FROM_MINUTE] earn in full, without a group bonus, and claims before it steal
 * nothing.
 */
internal class Accrual {
    val players = HashMap<String, LongArray>()

    private fun of(p: String) = players.getOrPut(p) { LongArray(PARTS) }

    private fun cm2(m2: Double): Long = Math.round(m2 * CM2_PER_M2)

    /** Adds what [e] earns over the minutes [a] to [b] (exclusive), [e] in force all of them. */
    fun hold(
        e: TimelineEntry,
        a: Long,
        b: Long,
    ) {
        if (b <= a) return
        val span = b - a
        val land = e.land
        if (land == null) {
            for ((p, area) in e.areas) {
                val v = of(p)
                val c = cm2(area)
                v[FRESH] += c * span
                v[AGED] += c * span * FULL_PERCENT
            }
        } else {
            val ruled = maxOf(a, AGING_AND_BONUSES_FROM_MINUTE)
            val full = minOf(b, AGING_AND_BONUSES_FROM_MINUTE) - a
            for ((p, earning) in land) {
                val v = of(p)
                for (i in 0 until earning.size) {
                    val c = cm2(earning.areasM2[i])
                    v[FRESH] += c * span
                    if (full > 0) v[AGED] += c * full * FULL_PERCENT
                    if (ruled < b) {
                        val bucket = GroupBonus.percent(earning.coOwners[i]) / GroupBonus.PERCENT_PER_CO_OWNER
                        v[AGED + bucket] += c * Aging.percentMinutes(earning.fromMinutes[i], ruled, b)
                    }
                }
            }
        }
        for ((p, bonus) in e.bonusM2) of(p)[LANDMARK] += cm2(bonus) * span
    }

    /** Adds the steal bonus of [e]'s claim, counted in [minute]. */
    fun steal(
        e: TimelineEntry,
        minute: Long,
    ) {
        if (minute < AGING_AND_BONUSES_FROM_MINUTE) return
        for ((p, m2) in e.stealM2) of(p)[STEAL] += cm2(m2)
    }

    /** Whether [p] earned anything. */
    fun earned(p: String): Boolean = players[p]?.any { it > 0 } == true

    /** The points of [p] so far, all parts together. */
    fun total(p: String): Double = breakdown(p).total

    fun breakdown(p: String): PointsBreakdown {
        val v = players[p] ?: return PointsBreakdown()
        var aged = 0L
        var bonus = 0L
        for (k in 0 until GROUP_BUCKETS) {
            aged += v[AGED + k]
            bonus += v[AGED + k] * k
        }
        // cm² percent minutes to points
        val perPoint = M2_MINUTES_PER_POINT * CM2_PER_M2 * FULL_PERCENT
        return PointsBreakdown(
            land = aged / perPoint,
            agingCost = (v[FRESH] * FULL_PERCENT - aged) / perPoint,
            groupBonus = bonus * GroupBonus.PERCENT_PER_CO_OWNER / FULL_PERCENT.toDouble() / perPoint,
            stealBonus = StealBonus.points(v[STEAL] / CM2_PER_M2),
            landmarks = v[LANDMARK] / (M2_MINUTES_PER_POINT * CM2_PER_M2),
        )
    }

    private companion object {
        const val FULL_PERCENT = 100L
        const val FRESH = 0
        const val LANDMARK = 1
        const val STEAL = 2
        const val AGED = 3
        const val PARTS = AGED + GROUP_BUCKETS
    }
}
