package de.gebites.app.notify

import de.gebites.core.territory.ClaimEffect

/** Which land other players took from this one, for the notifications. Pure. */
object TakenNotices {
    /** Below this a total is noise (a sliver along a shared border) and would show as "0.00 ha". */
    const val MIN_M2 = 100.0

    /**
     * The land taken from [meId] per taker id (m²) by the [effects] after [lastNotifiedSeq]: own claims do not count,
     * and totals under [min] are dropped.
     */
    fun collect(
        effects: Collection<ClaimEffect>,
        meId: String,
        lastNotifiedSeq: Long,
        min: Double = MIN_M2,
    ): Map<String, Double> {
        val totals = LinkedHashMap<String, Double>()
        for (e in effects.sortedBy { it.seq }) {
            if (e.seq <= lastNotifiedSeq || e.playerId == meId) continue
            val m2 = e.takenFrom[meId] ?: continue
            totals[e.playerId] = (totals[e.playerId] ?: 0.0) + m2
        }
        return totals.filterValues { it >= min }
    }

    /** [a] plus [b], summed per taker. */
    fun merge(
        a: Map<String, Double>,
        b: Map<String, Double>,
    ): Map<String, Double> = (a.keys + b.keys).associateWith { (a[it] ?: 0.0) + (b[it] ?: 0.0) }
}
