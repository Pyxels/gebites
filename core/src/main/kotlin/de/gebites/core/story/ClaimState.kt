package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.Territory
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import de.gebites.core.territory.WorldHistory

/**
 * The claim log as replayed: the claims, a [territory] snapshot that later claims do not change, the effect of each
 * claim by seq, the area [timeline] (a copy, one entry per claim and per landmark approval, the landmark bonus
 * included) for scoring, and a [version] that grows with each change. Joint runs: the [links] events held, the
 * [groups] (root seq to member seqs) and when each member was [linkedAt]. Deleted runs: their [retracted] claims.
 * The [history] rebuilds any past state and a point's owners. [landmarkHolders] holds who holds each approved landmark
 * (by id) now, as scoring counts it, of the approved landmarks the log was replayed with ([landmarkIds]).
 *
 * The phone publishes one after each change of its copy of the log; the server makes one for the web app's stories
 * (see [of]). The stories in this package read it, so phone and server tell the same ones.
 */
class ClaimState(
    val claims: List<ClaimDto>,
    val territory: Territory,
    val effects: Map<Long, ClaimEffect>,
    val timeline: List<TimelineEntry>,
    val version: Long,
    val links: List<LinkEventDto> = emptyList(),
    val groups: Map<Long, List<Long>> = emptyMap(),
    val linkedAt: Map<Long, Long> = emptyMap(),
    /** The claims of runs their owner deleted: still in [claims], but replay skips them. */
    val retracted: Set<Long> = emptySet(),
    val history: WorldHistory = WorldHistory.EMPTY,
    val landmarkHolders: Map<String, LandmarkHolder> = emptyMap(),
    val landmarkIds: Set<String> = emptySet(),
) {
    /** The claims by seq. */
    val claimsBySeq: Map<Long, ClaimDto> by lazy { claims.associateBy { it.seq } }

    /**
     * The closing claims ([ClaimDto.closing], rule 21) by run id, retracted ones included: callers check the player
     * and [retracted].
     */
    val closingByRun: Map<String, ClaimDto> by lazy { claims.filter { it.closing }.associateBy { it.runId } }

    private val roots: Map<Long, Long> by lazy {
        groups.entries.flatMap { (root, members) -> members.map { it to root } }.toMap()
    }

    /** The group root of claim [seq] as replayed: [seq] itself unless it is a joint member. */
    fun rootOf(seq: Long): Long = roots[seq] ?: seq

    /** Whether claim [seq] counts: neither deleted by a `retract` event nor marked [ClaimDto.retracted]. */
    fun counts(claim: ClaimDto): Boolean = !claim.retracted && claim.seq !in retracted

    companion object {
        /**
         * The state of [world], replayed from [claims] (in seq order) and [links] with the approved landmarks
         * [landmarkIds], as [version]. The world must keep a history ([World.history] needs a checkpoint policy).
         * Copies what later claims would change, so the state stays as it is.
         */
        fun of(
            world: World,
            claims: List<ClaimDto>,
            links: List<LinkEventDto>,
            landmarkIds: Set<String>,
            version: Long,
        ): ClaimState =
            ClaimState(
                claims,
                world.territory.snapshot(),
                world.effects.toMap(),
                world.timeline.toList(),
                version,
                links,
                world.groups.mapValues { it.value.toList() },
                world.groups.values
                    .flatten()
                    .mapNotNull { seq -> world.linkedAt(seq)?.let { seq to it } }
                    .toMap(),
                LinkEvents.retracted(links) + claims.filter { it.retracted }.map { it.seq },
                world.history(),
                world.landmarkHolders(),
                landmarkIds,
            )
    }
}
