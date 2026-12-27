package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.sync.VisitMark
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.story.AGING_MIN_M2
import de.gebites.core.story.AgingStep
import de.gebites.core.story.nextAgingStep
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.TimelineEntry

/** The card of what changed looks back at least this far: a look at the map every hour is no visit of its own. */
const val VISIT_GAP_MS = 4 * 60 * 60_000L

/** Without a sync that went through this lately the phone does not know what changed, so the mark stays. */
private const val VISIT_FRESH_MS = 5 * 60_000L

/** The map tells of land that ages within this. */
const val AGING_SOON_MS = 3L * 24 * 60 * 60_000

/** Land from this on (1 ha) is worth telling when it ages soon, or [AGING_SOON_SHARE] of my land when that is less. */
private const val AGING_SOON_M2 = 10_000.0
private const val AGING_SOON_SHARE = 0.25

/**
 * What changed since [mark] as of [nowMs], with the land [taken] from me that waits to be told; null while there is
 * nothing to tell: the mark is younger than [VISIT_GAP_MS], I never claimed land, or neither my rank changed nor
 * anybody took or claimed land. Points alone tell nothing, as they always grow. Rank and points compare within one
 * season only.
 */
fun visitNews(
    claims: ClaimState,
    mark: VisitMark?,
    owners: Owners,
    nowMs: Long,
    taken: MapNews.Taken?,
): MapNews.Visit? {
    val me = owners.meId ?: return null
    if (mark == null || nowMs - mark.atMs < VISIT_GAP_MS || !everClaimed(claims, me)) return null
    val claimed = claimedSince(claims, me, mark.claimSeq, owners)
    val then = standingThen(claims, me, mark)
    val now = standingAt(claims.timeline, me, nowMs)
    val sameSeason = Season.of(mark.atMs) == Season.of(nowMs)
    val rank = now?.rank?.takeIf { sameSeason && it != then?.rank }?.let { RankChange(then?.rank, it) }
    if (taken == null && claimed == null && rank == null) return null
    return MapNews.Visit(
        sinceMs = mark.atMs,
        pointsTenths = if (sameSeason) ((now?.tenths ?: 0) - (then?.tenths ?: 0)).coerceAtLeast(0) else 0,
        rank = rank,
        taken = taken,
        claimed = claimed,
        claimSeq = maxOf(mark.claimSeq, claims.claims.lastOrNull()?.seq ?: 0),
    )
}

/**
 * The mark when the app leaves the screen: moved to [nowMs] when it is old enough for a card and there was none
 * ([news] are the cards), so the next card tells of what came after; also when there is none yet. It stays while a card
 * of what changed or of land taken waits to be put away (a later mark would date that land wrongly), while it is young (looks in short succession add up), without claims, and unless a sync went
 * through lately ([syncedAtMs]).
 */
fun visitMarkLeaving(
    mark: VisitMark?,
    claims: ClaimState,
    news: List<MapNews>,
    syncedAtMs: Long?,
    nowMs: Long,
): VisitMark? {
    val last = claims.claims.lastOrNull()?.seq ?: return mark
    val told = news.any { it is MapNews.Visit || it is MapNews.Taken }
    if (told || syncedAtMs == null || nowMs - syncedAtMs > VISIT_FRESH_MS) return mark
    // Also a mark of the future (the clock was set back)
    if (mark != null && nowMs - mark.atMs in 0 until VISIT_GAP_MS) return mark
    return VisitMark(nowMs, last)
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

/** My row at [mark] as the phone knew it: a claim that only came with a later sync does not count, though it is older. */
private fun standingThen(
    claims: ClaimState,
    meId: String,
    mark: VisitMark,
): RankAndPoints? {
    val firstNewMs = claims.claims.firstOrNull { it.seq > mark.claimSeq }?.acceptedAtMs ?: Long.MAX_VALUE
    return standingAt(claims.timeline.filter { it.tMs < firstNewMs }, meId, mark.atMs)
}

/**
 * The land others claimed after claim [after]: new to them, a run run together once. Without the land taken from me
 * (told apart), what was run with me, and what gained less than a loop's least.
 */
private fun claimedSince(
    claims: ClaimState,
    meId: String,
    after: Long,
    owners: Owners,
): MapNews.Claimed? {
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
    return MapNews.Claimed(
        names = named.map { owners.resolve(it).name ?: UNKNOWN_NAME }.takeIf { UNKNOWN_NAME !in it }.orEmpty(),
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
