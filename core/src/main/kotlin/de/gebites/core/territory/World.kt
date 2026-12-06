package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.GeoCodec

/** The land areas per player right after a claim accepted at [tMs]. */
data class TimelineEntry(
    val tMs: Long,
    val areas: Map<String, Double>,
)

/** The state after replaying the claim log: territory, the area timeline, and the effect of each claim. */
class World {
    val territory = Territory()
    private val mutableTimeline = ArrayList<TimelineEntry>()
    private val mutableEffects = LinkedHashMap<Long, ClaimEffect>()
    private var lastSeq = 0L

    /** One entry per claim, in seq order. */
    val timeline: List<TimelineEntry> get() = mutableTimeline

    /** The effect of each claim, by seq. */
    val effects: Map<Long, ClaimEffect> get() = mutableEffects

    /** Applies the next claim; its seq must be above every earlier one (a later claim wins). */
    fun apply(c: ClaimDto): ClaimEffect {
        require(c.seq > lastSeq) { "claim seq ${c.seq} not after $lastSeq" }
        val effect = territory.apply(c.seq, c.playerId, GeoCodec.fromCoords(c.coordinates))
        lastSeq = c.seq
        mutableEffects[c.seq] = effect
        mutableTimeline += TimelineEntry(c.acceptedAtMs, territory.areasM2.toMap())
        return effect
    }

    companion object {
        fun replay(claims: List<ClaimDto>): World = World().also { w -> claims.sortedBy { it.seq }.forEach(w::apply) }
    }
}
