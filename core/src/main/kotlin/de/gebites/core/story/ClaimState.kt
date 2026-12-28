package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.joint.JoinCandidates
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
 * The server makes one for the stories it tells (see [of]). Those that need no land read the [ClaimFacts] alone, so the
 * phone, which has only these, tells them the same.
 */
class ClaimState(
    claims: List<ClaimDto>,
    val territory: Territory,
    effects: Map<Long, ClaimEffect>,
    val timeline: List<TimelineEntry>,
    val version: Long,
    links: List<LinkEventDto> = emptyList(),
    groups: Map<Long, List<Long>> = emptyMap(),
    linkedAt: Map<Long, Long> = emptyMap(),
    retracted: Set<Long> = emptySet(),
    val history: WorldHistory = WorldHistory.EMPTY,
    val landmarkHolders: Map<String, LandmarkHolder> = emptyMap(),
    val landmarkIds: Set<String> = emptySet(),
) : ClaimFacts(claims, effects, links, groups, linkedAt, retracted) {
    /** [sharedOfRoot] and [areaOfGroup] of every group, worked out once: each player's facts have them all. */
    val groupNumbers: GroupNumbers by lazy {
        val roots = groups.filterValues { it.isNotEmpty() }.keys
        GroupNumbers(
            roots.associateWith(::sharedOfRoot),
            roots.mapNotNull { root -> areaOfGroup(root)?.let { root to it } }.toMap(),
        )
    }

    /** By group root: the land of its claim the others ran around too, and the land its runs claimed together. */
    class GroupNumbers(
        val rootSharedM2: Map<Long, Double>,
        val groupM2: Map<Long, Double>,
    )

    override fun sharedOfRoot(root: Long): Double {
        val own = claimsBySeq[root] ?: return 0.0
        val members =
            groups[root].orEmpty().mapNotNull { claimsBySeq[it] }.map { GeoCodec.fromCoords(it.coordinates) }
        if (members.isEmpty()) return 0.0
        return Areas.m2(Geo.intersection(GeoCodec.fromCoords(own.coordinates), Geo.unionAll(members)))
    }

    override fun areaOfGroup(root: Long): Double? {
        val runs =
            (listOf(root) + groups[root].orEmpty())
                .distinct()
                .mapNotNull { claimsBySeq[it] }
                .filter { counts(it) && !it.closing }
        return runCatching { Areas.m2(Geo.unionAll(runs.map { GeoCodec.fromCoords(it.coordinates) })) }.getOrNull()
    }

    override fun overlapOf(request: JoinRequestDto): Double {
        val a = claimsBySeq[request.fromClaimSeq] ?: return 0.0
        val b = claimsBySeq[request.toClaimSeq] ?: return 0.0
        return try {
            JoinCandidates.overlapM2(a, b)
        } catch (_: IllegalArgumentException) {
            0.0
        }
    }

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
