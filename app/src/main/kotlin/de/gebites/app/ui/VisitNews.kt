package de.gebites.app.ui

import de.gebites.app.sync.MyStanding
import de.gebites.app.sync.VisitMark
import de.gebites.core.api.ScoresDto
import de.gebites.core.score.Season
import de.gebites.core.story.ClaimFacts
import de.gebites.core.story.VISIT_GAP_MS
import de.gebites.core.story.claimedSince

/** Without a sync that went through this lately the phone does not know what changed, so the mark stays. */
private const val VISIT_FRESH_MS = 5 * 60_000L

/**
 * What changed since [mark] as of [nowMs], with the land [taken] from me that waits to be told; null while there is
 * nothing to tell: the mark is younger than [VISIT_GAP_MS], I never claimed land, or neither my rank changed nor
 * anybody took or claimed land. Points alone tell nothing, as they always grow. Rank and points compare within one
 * season only: mine at the mark is what the phone showed then ([VisitMark.standing]), mine now that of [scores].
 */
fun visitNews(
    claims: ClaimFacts,
    scores: ScoresDto?,
    mark: VisitMark?,
    owners: Owners,
    nowMs: Long,
    taken: MapNews.Taken?,
): MapNews.Visit? {
    val me = owners.meId ?: return null
    if (mark == null || nowMs - mark.atMs < VISIT_GAP_MS || !everClaimed(claims, me)) return null
    val claimed =
        claimedSince(claims, me, mark.claimSeq)?.let { c ->
            val top = c.top.map(owners::resolve)
            val names = top.map { it.name ?: UNKNOWN_NAME }
            MapNews.Claimed(names.takeIf { UNKNOWN_NAME !in it }.orEmpty(), c.others, c.m2, c.seqs, top)
        }
    val then = mark.standing
    val now = standingOf(scores, me)
    // The standings are of the last sync, which can be from last month
    val sameSeason = then != null && then.season == now?.season && then.season == Season.of(nowMs).key
    val rank = now?.rank?.takeIf { sameSeason && it != then?.rank }?.let { RankChange(then?.rank, it) }
    if (taken == null && claimed == null && rank == null) return null
    return MapNews.Visit(
        sinceMs = mark.atMs,
        pointsTenths = if (sameSeason) ((now?.tenths ?: 0) - (then?.tenths ?: 0)).coerceAtLeast(0) else 0,
        rank = rank,
        taken = taken,
        claimed = claimed,
        claimSeq = maxOf(mark.claimSeq, claims.claims.lastOrNull()?.seq ?: 0),
        standing = now,
    )
}

/**
 * The mark when the app leaves the screen: moved to [nowMs] when it is old enough for a card and there was none
 * ([news] are the cards), so the next card tells of what came after; also when there is none yet. It stays while a card
 * of what changed or of land taken waits to be put away (a later mark would date that land wrongly), while it is young (looks in short succession add up), without claims, and unless a sync went
 * through lately ([syncedAtMs]). It keeps my row of the [scores] of that sync.
 */
fun visitMarkLeaving(
    mark: VisitMark?,
    claims: ClaimFacts,
    news: List<MapNews>,
    syncedAtMs: Long?,
    nowMs: Long,
    scores: ScoresDto? = null,
    meId: String? = null,
): VisitMark? {
    val last = claims.claims.lastOrNull()?.seq ?: return mark
    val told = news.any { it is MapNews.Visit || it is MapNews.Taken }
    if (told || syncedAtMs == null || nowMs - syncedAtMs > VISIT_FRESH_MS) return mark
    // Also a mark of the future (the clock was set back)
    if (mark != null && nowMs - mark.atMs in 0 until VISIT_GAP_MS) return mark
    return VisitMark(nowMs, last, meId?.let { standingOf(scores, it) })
}

/** The row of [meId] in the season's standings of [scores], without rank or points when there is none. */
private fun standingOf(
    scores: ScoresDto?,
    meId: String,
): MyStanding? {
    val current = scores?.current ?: return null
    val row = current.rows.firstOrNull { it.playerId == meId && (it.shownTenths ?: 0) > 0 }
    return MyStanding(current.season, row?.rank, row?.shownTenths ?: 0)
}
