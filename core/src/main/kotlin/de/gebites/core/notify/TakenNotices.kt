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
        for ((e, m2) in taking(effects, meId, lastNotifiedSeq)) {
            val taker = OwnerSet.of(e.owners).key
            totals[taker] = (totals[taker] ?: 0.0) + m2
        }
        return totals.filterValues { it >= min }
    }

    /** The claims behind [collect]'s totals: those after [lastNotifiedSeq] that took land from [meId] for a taker kept. */
    fun claimSeqs(
        effects: Collection<ClaimEffect>,
        meId: String,
        lastNotifiedSeq: Long,
        min: Double = MIN_M2,
    ): List<Long> {
        val takers = collect(effects, meId, lastNotifiedSeq, min).keys
        return taking(effects, meId, lastNotifiedSeq)
            .filter { (e, _) -> OwnerSet.of(e.owners).key in takers }
            .map { (e, _) -> e.seq }
    }

    /** Each claim after [after] that took land from [meId] with what it took (m²), oldest first; not [meId]'s own. */
    private fun taking(
        effects: Collection<ClaimEffect>,
        meId: String,
        after: Long,
    ): List<Pair<ClaimEffect, Double>> =
        effects.sortedBy { it.seq }.mapNotNull { e ->
            if (e.seq <= after || e.playerId == meId || meId in e.owners) return@mapNotNull null
            e.takenFrom[meId]?.let { e to it }
        }

    /** [a] plus [b], summed per taker. */
    fun merge(
        a: Map<String, Double>,
        b: Map<String, Double>,
    ): Map<String, Double> = (a.keys + b.keys).associateWith { (a[it] ?: 0.0) + (b[it] ?: 0.0) }
}
