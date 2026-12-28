package de.gebites.core.story

import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.TimelineEntry

/*
 * What the map tells a player who comes back ("Since Dec 24, 21:47") and of land that ages soon, as the phone works it
 * out from its replay and the server for the web app. Pure.
 */

/** The card of what changed looks back at least this far: a look at the map every hour is no visit of its own. */
const val VISIT_GAP_MS = 4 * 60 * 60_000L

/** The map tells of land that ages within this. */
const val AGING_SOON_MS = 3L * 24 * 60 * 60_000

/** Land from this on (1 ha) is worth telling when it ages soon, or [AGING_SOON_SHARE] of my land when that is less. */
private const val AGING_SOON_M2 = 10_000.0
private const val AGING_SOON_SHARE = 0.25

/**
 * What changed for a player since a look at the map: their points of this season grew by [pointsTenths], their rank went
 * from [rankFrom] (null: none then) to [rankTo] (null: it did not change), and others [claimed] land.
 */
data class VisitChange(
    val pointsTenths: Long,
    val rankFrom: Int?,
    val rankTo: Int?,
    val claimed: ClaimedSince?,
)

/**
 * Land others claimed, not from the player: [m2] in all, by [top] (player ids, who claimed the most) and [others] more
 * players, with the claims [seqs] (oldest first).
 */
data class ClaimedSince(
    val top: List<String>,
    val others: Int,
    val m2: Double,
    val seqs: List<Long>,
)

/**
 * What changed for [playerId] since they looked at the map at [atMs] knowing the claims up to [claimSeq], as of [nowMs];
 * null when that is less than [VISIT_GAP_MS] ago or they never claimed land. Rank and points compare within one season
 * only.
 */
fun visitChange(
    claims: ClaimState,
    playerId: String,
    atMs: Long,
    claimSeq: Long,
    nowMs: Long,
): VisitChange? {
    if (nowMs - atMs < VISIT_GAP_MS) return null
    if (claims.claims.none { it.playerId == playerId && it.seq !in claims.retracted }) return null
    val then = standingThen(claims, playerId, atMs, claimSeq)
    val now = standingAt(claims.timeline, playerId, nowMs)
    val sameSeason = Season.of(atMs) == Season.of(nowMs)
    return VisitChange(
        pointsTenths = if (sameSeason) ((now?.tenths ?: 0) - (then?.tenths ?: 0)).coerceAtLeast(0) else 0,
        rankFrom = then?.rank,
        rankTo = now?.rank?.takeIf { sameSeason && it != then?.rank },
        claimed = claimedSince(claims, playerId, claimSeq),
    )
}

/**
 * The next aging step of my land the map tells of: within [AGING_SOON_MS], of at least 1 ha or a quarter of my land.
 * Null when there is none.
 */
fun agingSoon(
    timeline: List<TimelineEntry>,
    meId: String?,
    nowMs: Long,
): AgingStep? {
    val mine = timeline.lastOrNull()?.areas?.get(meId ?: return null) ?: return null
    val min = minOf(AGING_SOON_M2, mine * AGING_SOON_SHARE).coerceAtLeast(AGING_MIN_M2)
    return nextAgingStep(timeline, meId, nowMs, AGING_SOON_MS, min)
}

private class RankAndPoints(
    val rank: Int,
    val tenths: Long,
)

/** My row of the season at [atMs]; null without points. */
private fun standingAt(
    timeline: List<TimelineEntry>,
    meId: String,
    atMs: Long,
): RankAndPoints? =
    Scoring
        .standings(timeline, Season.of(atMs), atMs)
        .rows
        .firstOrNull { it.playerId == meId && it.shownTenths > 0 }
        ?.let { RankAndPoints(it.rank, it.shownTenths) }

/** My row at [atMs] as it was known with the claims up to [claimSeq]: a claim that only came with a later sync does not count, though it is older. */
private fun standingThen(
    claims: ClaimState,
    meId: String,
    atMs: Long,
    claimSeq: Long,
): RankAndPoints? {
    val firstNewMs = claims.claims.firstOrNull { it.seq > claimSeq }?.acceptedAtMs ?: Long.MAX_VALUE
    return standingAt(claims.timeline.filter { it.tMs < firstNewMs }, meId, atMs)
}

/**
 * The land others claimed after claim [after]: new to them, a run run together once. Without the land taken from me
 * (told apart), what was run with me, and what gained less than a loop's least.
 */
private fun claimedSince(
    claims: ClaimState,
    meId: String,
    after: Long,
): ClaimedSince? {
    val runs =
        claims.claims
            .filter { it.seq > after && claims.counts(it) }
            .mapNotNull { claims.effects[it.seq] }
            .groupBy { claims.rootOf(it.seq) }
            .mapNotNull { (root, effects) ->
                val group = claims.groups[root].orEmpty() + root
                val mine = group.any { claims.claimsBySeq[it]?.playerId == meId } || effects.any { meId in it.owners }
                val gained = effects.maxOf { gainedElsewhere(it, meId) }
                if (mine || gained < AGING_MIN_M2) return@mapNotNull null
                ClaimedRun(OwnerSet.of(effects.flatMap { it.owners }.distinct()), gained, effects.map { it.seq })
            }
    if (runs.isEmpty()) return null
    val top = runs.groupBy { it.runners.key }.maxBy { (_, of) -> of.sumOf { it.m2 } }.value
    val named = top.first().runners.ids
    return ClaimedSince(
        top = named,
        others = (runs.flatMap { it.runners.ids }.toSet() - named.toSet()).size,
        m2 = runs.sumOf { it.m2 },
        seqs = runs.flatMap { it.seqs }.sorted(),
    )
}

/**
 * What the claim [e] gained but from [meId]: the larger of two counts, as each leaves out land the other has. What is
 * new to its player without the land taken from me falls short where they held that land with me already. The land
 * nobody held and the land taken (as before its group's claims) lacks a partner's land, which pays no steal bonus. So
 * land two players took from me together counts in neither.
 */
private fun gainedElsewhere(
    e: ClaimEffect,
    meId: String,
): Double {
    val fromMe = e.stolenFrom[meId] ?: 0.0
    return maxOf(e.gainedM2 - fromMe, minOf(e.gainedM2, e.newM2 + e.stolenM2 - fromMe))
}

private class ClaimedRun(
    val runners: OwnerSet,
    val m2: Double,
    val seqs: List<Long>,
)
