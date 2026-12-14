package de.gebites.core.score

/** Minutes per day. */
private const val MINUTES_PER_DAY = 1_440L

/** m² per hectare. */
private const val M2_PER_HECTARE = 10_000.0

/**
 * Aging (rule 30): land earns [STEP_PERCENTS] of its points for [STEP_DAYS] days each from its claim's minute, then
 * [FLOOR_PERCENT] from then on. A step changes to the minute, like the points themselves.
 */
object Aging {
    /** Days per aging step. */
    const val STEP_DAYS = 30L

    /** Minutes per aging step. */
    const val STEP_MINUTES = STEP_DAYS * MINUTES_PER_DAY

    /** What land earns in each step, in percent: fresh land first. */
    val STEP_PERCENTS: List<Int> = listOf(100, 75, 50, 25)

    /** What land earns once it is past every step of [STEP_PERCENTS], never less. */
    const val FLOOR_PERCENT = 10

    /** The step (0 for fresh land, [STEP_PERCENTS] size for the floor) of land [ageMinutes] old. */
    fun step(ageMinutes: Long): Int =
        if (ageMinutes < 0) 0 else minOf(ageMinutes / STEP_MINUTES, STEP_PERCENTS.size.toLong()).toInt()

    /** What land earns in [step], in percent. */
    fun percentOfStep(step: Int): Int = STEP_PERCENTS.getOrNull(step) ?: FLOOR_PERCENT

    /** What land [ageMinutes] old earns, in percent. */
    fun percent(ageMinutes: Long): Int = percentOfStep(step(ageMinutes))

    /** The age of land claimed at [fromMs] as of [atMs] (see [AgingState]). */
    fun stateOf(
        fromMs: Long,
        atMs: Long,
    ): AgingState {
        val claimMinute = Math.floorDiv(fromMs, MS_PER_MINUTE)
        val step = step(Math.floorDiv(atMs, MS_PER_MINUTE) - claimMinute)
        val since = (claimMinute + step * STEP_MINUTES) * MS_PER_MINUTE
        val last = step >= STEP_PERCENTS.size
        return AgingState(
            percent = percentOfStep(step),
            sinceMs = since,
            nextPercent = if (last) null else percentOfStep(step + 1),
            nextAtMs = if (last) null else since + STEP_MINUTES * MS_PER_MINUTE,
        )
    }

    /**
     * The minutes from [fromMinute] to [toMinute] (exclusive) weighted by what land claimed in minute [claimMinute]
     * earns in each, in percent minutes: 100 for each fresh minute, [FLOOR_PERCENT] for each minute past the last step.
     * Exact (whole numbers), so every device sums the same.
     */
    fun percentMinutes(
        claimMinute: Long,
        fromMinute: Long,
        toMinute: Long,
    ): Long {
        if (toMinute <= fromMinute) return 0
        var sum = 0L
        var start = fromMinute
        while (start < toMinute) {
            val step = step(start - claimMinute)
            val stepEnd =
                if (step >= STEP_PERCENTS.size) Long.MAX_VALUE else claimMinute + (step + 1) * STEP_MINUTES
            val end = minOf(toMinute, stepEnd)
            sum += (end - start) * percentOfStep(step)
            start = end
        }
        return sum
    }
}

/**
 * The group bonus (rule 31): co-owned land earns each co-owner [PERCENT_PER_CO_OWNER] more per co-owner beyond the
 * first, at most [MAX_PERCENT]. It applies to the aged points, not to a landmark's bonus.
 */
object GroupBonus {
    const val PERCENT_PER_CO_OWNER = 5
    const val MAX_PERCENT = 20

    /** The bonus in percent for land with [coOwners] owners: 0 for solo land. */
    fun percent(coOwners: Int): Int = ((coOwners - 1) * PERCENT_PER_CO_OWNER).coerceIn(0, MAX_PERCENT)
}

/**
 * The steal bonus (rule 32): taking land from other players pays [POINTS_PER_HECTARE] points per hectare taken, once,
 * at the claim's minute in its season.
 */
object StealBonus {
    const val POINTS_PER_HECTARE = 0.5

    /** The points taking [m2] pays. */
    fun points(m2: Double): Double = m2 / M2_PER_HECTARE * POINTS_PER_HECTARE
}

/**
 * Land's age at some time (rule 30): it earns [percent] of its points since [sinceMs] (the minute that step began),
 * and [nextPercent] from [nextAtMs]; both null once it is at [Aging.FLOOR_PERCENT].
 */
data class AgingState(
    val percent: Int,
    val sinceMs: Long,
    val nextPercent: Int?,
    val nextAtMs: Long?,
)
