package de.gebites.core.joint

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Season

/**
 * Which claims of others can be joined with one of mine by consent ("we ran together"), the same answer on the phone
 * (the list to pick from) and the server (validating a proposal and again on accept). A pair qualifies when the claims
 * belong to different players, were accepted within [WINDOW_MS] of each other, the later one no longer than
 * [WINDOW_MS] ago (so a request closes within about 48 hours of the later sync), they overlap by at least
 * [MIN_OVERLAP_M2], and they are not in the same group. The later claim must be its own group root (a member of a
 * joint run would be pulled out of its group; a claim solo after a dispute qualifies), and no player of its group may
 * be in the earlier claim's group yet (else replay would keep it solo, and two joins of one later claim cannot both
 * apply). Claims deleted by their owner ([retracted], see [LinkEvents.retracted], or marked
 * [ClaimDto.retracted]) are never candidates and never qualify. Closing claims (rule 21, [ClaimDto.closing]) are never
 * candidates either. Pure.
 */
object JoinCandidates {
    const val WINDOW_MS = 24 * 60 * 60 * 1000L

    /** Below this the overlap is a sliver along a border (as for land taken notices). */
    const val MIN_OVERLAP_M2 = 100.0

    /** A claim of another player that could be joined with mine; [overlapM2] of land in common. */
    data class Candidate(
        val seq: Long,
        val playerId: String,
        val acceptedAtMs: Long,
        val overlapM2: Double,
    )

    /**
     * The candidates for my claim [mySeq] among [claims] (the replayed log; [rootOf] gives a claim's group root as
     * the world applied it), the largest overlap first. Empty when [mySeq] is unknown or retracted.
     */
    fun of(
        claims: List<ClaimDto>,
        rootOf: (Long) -> Long,
        mySeq: Long,
        nowMs: Long,
        retracted: Set<Long> = emptySet(),
    ): List<Candidate> {
        val live = claims.filter { it.seq !in retracted && !it.retracted && !it.closing }
        val groups = Groups(live, rootOf)
        val mine = groups.claim(mySeq) ?: return emptyList()
        val g = GeoCodec.fromCoords(mine.coordinates)
        return live
            .filter {
                it.playerId != mine.playerId && within(it, mine) && fresh(it, mine, nowMs) && groups.joinable(it, mine)
            }.mapNotNull { c ->
                val m2 = overlap(g, c) ?: return@mapNotNull null
                Candidate(c.seq, c.playerId, c.acceptedAtMs, m2)
            }.sortedWith(compareByDescending<Candidate> { it.overlapM2 }.thenBy { it.seq })
    }

    /** Whether claims [aSeq] and [bSeq] qualify as a pair (see [JoinCandidates]). */
    fun isCandidate(
        claims: List<ClaimDto>,
        rootOf: (Long) -> Long,
        aSeq: Long,
        bSeq: Long,
        nowMs: Long,
        retracted: Set<Long> = emptySet(),
    ): Boolean {
        if (aSeq in retracted || bSeq in retracted) return false
        val groups = Groups(claims.filter { it.seq !in retracted && !it.retracted && !it.closing }, rootOf)
        val a = groups.claim(aSeq) ?: return false
        val b = groups.claim(bSeq) ?: return false
        if (a.playerId == b.playerId || !within(a, b) || !fresh(a, b, nowMs) || !groups.joinable(a, b)) return false
        return overlap(GeoCodec.fromCoords(a.coordinates), b) != null
    }

    /** The land claims [a] and [b] have in common, m²; 0 when either is retracted (its land is gone). */
    fun overlapM2(
        a: ClaimDto,
        b: ClaimDto,
    ): Double = if (a.retracted || b.retracted) 0.0 else overlap(GeoCodec.fromCoords(a.coordinates), b, 0.0) ?: 0.0

    /**
     * The later of [a] and [b] (the claim a join changes) was accepted no longer than [WINDOW_MS] before [nowMs], and
     * its season is not final ([Season.isOpenFor]; within the window it never is, the check keeps the rule explicit).
     */
    private fun fresh(
        a: ClaimDto,
        b: ClaimDto,
        nowMs: Long,
    ): Boolean {
        val later = if (a.seq > b.seq) a else b
        return nowMs - later.acceptedAtMs <= WINDOW_MS && Season.isOpenFor(later.acceptedAtMs, nowMs)
    }

    private fun within(
        a: ClaimDto,
        b: ClaimDto,
    ) = kotlin.math.abs(a.acceptedAtMs - b.acceptedAtMs) <= WINDOW_MS

    /** The overlap of [g] and [c] when at least [MIN_OVERLAP_M2], else null. */
    private fun overlap(
        g: org.locationtech.jts.geom.MultiPolygon,
        c: ClaimDto,
        min: Double = MIN_OVERLAP_M2,
    ): Double? {
        val h = GeoCodec.fromCoords(c.coordinates)
        if (!g.envelopeInternal.intersects(h.envelopeInternal)) return null
        val m2 = Areas.m2(Geo.intersection(g, h))
        return m2.takeIf { it >= min }
    }

    private class Groups(
        claims: List<ClaimDto>,
        private val rootOf: (Long) -> Long,
    ) {
        private val bySeq = claims.associateBy { it.seq }
        private val players: Map<Long, Set<String>> =
            claims.groupBy { rootOf(it.seq) }.mapValues { (_, cs) -> cs.mapTo(HashSet()) { it.playerId } }

        fun claim(seq: Long) = bySeq[seq]

        /**
         * Not in one group, the later claim its own root, and the players of its group none of the earlier claim's
         * group.
         */
        fun joinable(
            a: ClaimDto,
            b: ClaimDto,
        ): Boolean {
            if (rootOf(a.seq) == rootOf(b.seq)) return false
            val (earlier, later) = if (a.seq < b.seq) a to b else b to a
            if (rootOf(later.seq) != later.seq) return false
            val laterPlayers = players[later.seq].orEmpty() + later.playerId
            return laterPlayers.none { it in players[rootOf(earlier.seq)].orEmpty() }
        }
    }
}
