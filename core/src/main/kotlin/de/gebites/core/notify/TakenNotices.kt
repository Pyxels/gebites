package de.gebites.core.notify

import de.gebites.core.story.MIN_TAKEN_M2
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.OwnerSet

/** Which land other players took from this one, for the notifications. Pure. */
object TakenNotices {
    /** Below this a total is noise (a sliver along a shared border) and would show as "0.00 ha". */
    const val MIN_M2 = MIN_TAKEN_M2

    /**
     * The land taken from [meId] per taker (m²) by the [effects] after [lastNotifiedSeq]: claims [meId] co-owns do not
     * count, and totals under [min] are dropped. A taker is a key: the player id, or for a joint run the
     * [OwnerSet.key] of its owners ("id1+id2").
     */
    fun collect(
        effects: Collection<ClaimEffect>,
        meId: String,
        lastNotifiedSeq: Long,
        min: Double = MIN_M2,
    ): Map<String, Double> {
        val totals = LinkedHashMap<String, Double>()
        for (e in effects.sortedBy { it.seq }) {
            if (e.seq <= lastNotifiedSeq || e.playerId == meId || meId in e.owners) continue
            val m2 = e.takenFrom[meId] ?: continue
            val taker = OwnerSet.of(e.owners).key
            totals[taker] = (totals[taker] ?: 0.0) + m2
        }
        return totals.filterValues { it >= min }
    }

    /** [a] plus [b], summed per taker. */
    fun merge(
        a: Map<String, Double>,
        b: Map<String, Double>,
    ): Map<String, Double> = (a.keys + b.keys).associateWith { (a[it] ?: 0.0) + (b[it] ?: 0.0) }
}
