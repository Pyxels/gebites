package de.gebites.core.joint

import de.gebites.core.api.LinkEventDto

/**
 * The link events of the log folded into what [de.gebites.core.territory.World] needs. Events apply in seq order and
 * the last one per claim wins: [VOID] makes the claim solo, [JOIN] links it to its `withSeq`. [RETRACT] is final: its
 * owner deleted the run, and replay skips the claim as if it never existed. Unknown kinds (from a newer server) are
 * ignored.
 */
object LinkEvents {
    const val VOID = "void"
    const val JOIN = "join"
    const val RETRACT = "retract"

    /** Claim seq to its link target: null for a voided link. */
    fun overrides(events: List<LinkEventDto>): Map<Long, Long?> {
        val out = HashMap<Long, Long?>()
        for (e in events.sortedBy { it.seq }) {
            when (e.kind) {
                VOID -> out[e.claimSeq] = null
                JOIN -> e.withSeq?.let { out[e.claimSeq] = it }
            }
        }
        return out
    }

    /** Claim seq to the time of its latest join, for claims whose last event is a join. */
    fun joinedAt(events: List<LinkEventDto>): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        for (e in events.sortedBy { it.seq }) {
            when (e.kind) {
                VOID -> out.remove(e.claimSeq)
                JOIN -> if (e.withSeq != null) out[e.claimSeq] = e.atMs
            }
        }
        return out
    }

    /**
     * A "we didn't run together": player [by] voided the link of claim [claimSeq] at [atMs], which pointed at
     * [targetSeq] then (its last join, else its own [de.gebites.core.api.ClaimDto.jointWith]; null when it had none).
     */
    data class Void(
        val seq: Long,
        val by: String,
        val claimSeq: Long,
        val targetSeq: Long?,
        val atMs: Long,
    )

    /** The [VOID] events in seq order, each with the link target it voided; [jointWith] is a claim's own target. */
    fun voids(
        events: List<LinkEventDto>,
        jointWith: (Long) -> Long?,
    ): List<Void> {
        val target = HashMap<Long, Long?>()
        val out = ArrayList<Void>()
        for (e in events.sortedBy { it.seq }) {
            when (e.kind) {
                VOID -> {
                    val before = if (e.claimSeq in target) target[e.claimSeq] else jointWith(e.claimSeq)
                    out += Void(e.seq, e.playerId, e.claimSeq, before, e.atMs)
                    target[e.claimSeq] = null
                }

                JOIN -> {
                    e.withSeq?.let { target[e.claimSeq] = it }
                }
            }
        }
        return out
    }

    /** The claims deleted by their owner: replay skips them. */
    fun retracted(events: List<LinkEventDto>): Set<Long> =
        events.filter { it.kind == RETRACT }.mapTo(HashSet()) { it.claimSeq }
}
