package de.gebites.core.story

import de.gebites.core.api.AskJoinDto
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.EffectDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.RunNewsDto
import de.gebites.core.joint.LinkEvents
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.territory.ClaimEffect

/**
 * What the claims did, without any land: the [claims] themselves, the effect of each that counts by seq, the [links]
 * events, and the joint runs ([groups], root seq to member seqs, and when each member was [linkedAt]). Deleted runs:
 * their [retracted] claims.
 *
 * The phone gets these from the server ([de.gebites.core.api.ClaimFactsDto]) and works out its lists and notices from
 * them, so it replays nothing; [ClaimState] is the same with the land, where the log was replayed. The numbers only
 * the land tells come along: [rootSharedM2] and [groupM2] by group root, and the [overlaps] of join requests by their id.
 */
open class ClaimFacts(
    val claims: List<ClaimDto>,
    val effects: Map<Long, ClaimEffect>,
    val links: List<LinkEventDto> = emptyList(),
    val groups: Map<Long, List<Long>> = emptyMap(),
    val linkedAt: Map<Long, Long> = emptyMap(),
    /** The claims of runs their owner deleted: still in [claims], but they count as never made. */
    val retracted: Set<Long> = emptySet(),
    private val rootSharedM2: Map<Long, Double> = emptyMap(),
    private val groupM2: Map<Long, Double> = emptyMap(),
    private val overlaps: Map<String, Double> = emptyMap(),
    /** "Ran with someone?" for my claims it is offered for, by claim seq; only as the server told the phone. */
    val askJoin: Map<Long, AskJoinDto> = emptyMap(),
    /** What my newest claims changed, by claim seq; only as the server told the phone. */
    val news: Map<Long, RunNewsDto> = emptyMap(),
) {
    /** The same facts as [facts]; for a class that adds to them. */
    protected constructor(facts: ClaimFacts) : this(
        facts.claims,
        facts.effects,
        facts.links,
        facts.groups,
        facts.linkedAt,
        facts.retracted,
        facts.rootSharedM2,
        facts.groupM2,
        facts.overlaps,
        facts.askJoin,
        facts.news,
    )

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

    /** The land of the root claim [root] that the members of its group ran around too, m². */
    open fun sharedOfRoot(root: Long): Double = rootSharedM2[root] ?: 0.0

    /** The land the runs of the group of the root claim [root] claimed together, m²; null when it is not known. */
    open fun areaOfGroup(root: Long): Double? = groupM2[root]

    /**
     * The claims that count in the order they were applied, each with the minute it shows from in history: that of its
     * time, never before the claim ahead of it (as scoring counts them).
     */
    val historyIndex: HistoryIndex by lazy {
        val applied = claims.filter { counts(it) && it.seq in effects }
        var minute = Long.MIN_VALUE
        HistoryIndex(
            applied.map { it.seq },
            applied.map { c ->
                minute = maxOf(minute, Math.floorDiv(c.acceptedAtMs, MS_PER_MINUTE))
                minute * MS_PER_MINUTE
            },
        )
    }

    /** The land the two claims of [request] have in common, m²; 0 when it is not known. */
    open fun overlapOf(request: JoinRequestDto): Double = overlaps[request.id] ?: 0.0

    companion object {
        val EMPTY = ClaimFacts(emptyList(), emptyMap())

        /** The facts as the server sent them. */
        fun of(dto: ClaimFactsDto): ClaimFacts {
            val players = dto.claims.associate { it.seq to it.playerId }
            return ClaimFacts(
                claims = dto.claims,
                effects =
                    dto.effects
                        .mapNotNull { e -> players[e.seq]?.let { e.seq to e.toEffect(it) } }
                        .toMap(LinkedHashMap()),
                links = dto.links,
                groups = dto.groups,
                linkedAt = dto.linkedAt,
                retracted = LinkEvents.retracted(dto.links) + dto.claims.filter { it.retracted }.map { it.seq },
                rootSharedM2 = dto.rootSharedM2,
                groupM2 = dto.groupM2,
                overlaps = dto.overlapsM2,
                askJoin = dto.askJoin.associateBy { it.claimSeq },
                news = dto.news,
            )
        }

        private fun EffectDto.toEffect(playerId: String) =
            ClaimEffect(
                seq = seq,
                playerId = playerId,
                claimM2 = claimM2,
                gainedM2 = gainedM2,
                takenFrom = takenFrom,
                owners = owners ?: listOf(playerId),
                sharedM2 = sharedM2,
                jointWith = jointWith,
                stolenM2 = stolenM2,
                stolenFrom = stolenFrom ?: takenFrom,
                newM2 = newM2,
            )
    }
}

/** This effect as the server sends it to the phone. */
fun ClaimEffect.toDto() =
    EffectDto(
        seq = seq,
        claimM2 = claimM2,
        gainedM2 = gainedM2,
        takenFrom = takenFrom,
        owners = owners.takeIf { it != listOf(playerId) },
        sharedM2 = sharedM2,
        jointWith = jointWith,
        stolenM2 = stolenM2,
        stolenFrom = stolenFrom.takeIf { it != takenFrom },
        newM2 = newM2,
    )
