package de.gebites.core.notify

import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.territory.TimelineEntry

/*
 * Last month's wrap-up as a notice, once per season: the phone's background sync posts it, the server pushes it to the
 * web app. Pure.
 */

/** The season a wrap-up is about at [nowMs]: last month once it is final (from the third day on), else null. */
fun wrapUpSeason(nowMs: Long): Season? = Season.of(nowMs).previous().takeIf { it.isFinal(nowMs) }

/** Whether [season] comes after the season remembered as [seenKey] (null or unreadable: none seen). */
fun isAfterSeen(
    season: Season,
    seenKey: String?,
): Boolean {
    val seen = seenKey?.let(Season::parse) ?: return true
    return season > seen
}

/** My place in a final season, for the notification: [rank] with [pointsTenths]. */
data class SeasonResult(
    val season: Season,
    val rank: Int,
    val pointsTenths: Long,
)

/** How long after a season is final its notification may still come (later, only its recap on the map says it). */
const val SEASON_NOTIFY_WINDOW_MS = 24 * 60 * 60 * 1000L

/** What the background sync does about last month's wrap-up (see [seasonNotice]). */
sealed interface SeasonNotice {
    /** Nothing, and the season is not marked: a later sync decides again. */
    data object Wait : SeasonNotice

    /** No notification for [season], but it counts as notified (it is not news any more, or cannot be shown). */
    data class MarkOnly(
        val season: Season,
    ) : SeasonNotice

    /** Post "November is final" with [result], and mark the season notified. */
    data class Post(
        val result: SeasonResult,
    ) : SeasonNotice
}

/**
 * The background sync's decision at [nowMs] about last month (see [wrapUpSeason]), once per season:
 * - nothing while it is not final, or it was notified ([notifiedKey]) or its recap opened already ([dismissedKey]; the
 *   recap opening on screen marks it notified too);
 * - wait, unmarked, while the last successful sync ([lastSyncOkMs]) is from before the season became final: the log
 *   may still miss its last disputes, joins or deletions;
 * - mark only when the player did not score in it, when it is more than [SEASON_NOTIFY_WINDOW_MS] past final (a phone
 *   back after days gets the recap, not old news), while the app is on screen ([foreground]: the recap says it), or
 *   without the permission ([allowed]: a later permission brings no stale news);
 * - else post.
 */
fun seasonNotice(
    timeline: List<TimelineEntry>,
    meId: String,
    nowMs: Long,
    lastSyncOkMs: Long?,
    notifiedKey: String?,
    dismissedKey: String?,
    foreground: Boolean,
    allowed: Boolean,
): SeasonNotice =
    seasonNotice(nowMs, lastSyncOkMs, notifiedKey, dismissedKey, foreground, allowed) { season ->
        Scoring
            .standings(timeline, season, nowMs, listOf(meId))
            .rows
            .firstOrNull { it.playerId == meId }
            ?.let { SeasonResult(season, it.rank, it.shownTenths) }
    }

/** [seasonNotice] with my place in the season as [resultOf] knows it (null: I have none), for the phone. */
fun seasonNotice(
    nowMs: Long,
    lastSyncOkMs: Long?,
    notifiedKey: String?,
    dismissedKey: String?,
    foreground: Boolean,
    allowed: Boolean,
    resultOf: (Season) -> SeasonResult?,
): SeasonNotice {
    val season = wrapUpSeason(nowMs) ?: return SeasonNotice.Wait
    if (!isAfterSeen(season, notifiedKey) || !isAfterSeen(season, dismissedKey)) return SeasonNotice.Wait
    if (lastSyncOkMs == null || lastSyncOkMs < season.finalAtMs) return SeasonNotice.Wait
    if (nowMs > season.finalAtMs + SEASON_NOTIFY_WINDOW_MS) return SeasonNotice.MarkOnly(season)
    val mine = resultOf(season)?.takeIf { it.pointsTenths > 0 } ?: return SeasonNotice.MarkOnly(season)
    if (foreground || !allowed) return SeasonNotice.MarkOnly(season)
    return SeasonNotice.Post(mine)
}

/**
 * The key a "seen" memory holds after [key] was seen, when it was [current]: [key] when it is a season after
 * [current], else [current] (it never goes back, and an unreadable [key] changes nothing).
 */
fun advanceSeen(
    current: String?,
    key: String,
): String? {
    val season = Season.parse(key) ?: return current
    return if (isAfterSeen(season, current)) key else current
}
