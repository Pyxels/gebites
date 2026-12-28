package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import de.gebites.app.sync.VisitMark
import de.gebites.core.story.VISIT_GAP_MS
import de.gebites.core.story.visitChange

/** Without a sync that went through this lately the phone does not know what changed, so the mark stays. */
private const val VISIT_FRESH_MS = 5 * 60_000L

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
    if (mark == null) return null
    val change = visitChange(claims, me, mark.atMs, mark.claimSeq, nowMs) ?: return null
    val claimed =
        change.claimed?.let { c ->
            val top = c.top.map(owners::resolve)
            val names = top.map { it.name ?: UNKNOWN_NAME }
            MapNews.Claimed(names.takeIf { UNKNOWN_NAME !in it }.orEmpty(), c.others, c.m2, c.seqs, top)
        }
    val rank = change.rankTo?.let { RankChange(change.rankFrom, it) }
    if (taken == null && claimed == null && rank == null) return null
    return MapNews.Visit(
        sinceMs = mark.atMs,
        pointsTenths = change.pointsTenths,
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
