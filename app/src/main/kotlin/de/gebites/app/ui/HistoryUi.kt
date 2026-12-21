package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Season
import de.gebites.core.story.historyStandings
import de.gebites.core.territory.TimelineEntry

/** Play moves this much history time per frame ([PLAY_FRAME_MS]): one day per second. */
const val PLAY_STEP_MS = 144 * MS_PER_MINUTE
const val PLAY_FRAME_MS = 100L

/** The start of a season on the history slider. */
@Immutable
data class SeasonMark(
    val season: Season,
    val startMs: Long,
)

/**
 * The map in history: the time [atMs] shown on the slider from [startMs] (the first claim's season start) to [nowMs],
 * with the season [marks] and every claim as a change ([changes], in order); Play running ([playing]); the land and
 * badges at that time ([render], null until the first one is made), the landmarks approved by then with their holders
 * then ([landmarks], from the same frame, null with [render]) and the standings strip then ([strip], in the season of [atMs]); the claim
 * last reached ([outline]), outlined on the map for a moment; every run that claimed land, newest first, for
 * Recent runs ([runs]); and the card of a landmark tapped ([landmark]).
 */
@Immutable
data class HistoryUi(
    val atMs: Long,
    val startMs: Long,
    val nowMs: Long,
    val marks: List<SeasonMark>,
    val playing: Boolean,
    val render: TerritoryRender?,
    val strip: List<StandingUi>,
    val changes: List<ClaimMark> = emptyList(),
    val outline: HistoryOutline? = null,
    val landmarks: LandmarkRender? = null,
    val runs: List<RecentRunUi> = emptyList(),
    /** The landmark tapped, as it was at [atMs]: its holder then and the photo of that holding (rule 39). */
    val landmark: LandmarkUi? = null,
) {
    val season: Season get() = Season.of(atMs)

    /** A claim shows from before the minute shown: Previous change has somewhere to go. */
    val hasPrevious: Boolean get() = changes.isNotEmpty() && changes.first().ms < floorMinute(atMs)

    /** A claim shows from after the minute shown: Next change has somewhere to go. */
    val hasNext: Boolean get() = changes.isNotEmpty() && changes.last().ms > floorMinute(atMs)
}

/** [ms] rounded down to its minute. */
fun floorMinute(ms: Long): Long = Math.floorDiv(ms, MS_PER_MINUTE) * MS_PER_MINUTE

/** A time picked on the slider: within [startMs] and [nowMs], on a whole minute. */
fun clampToRange(
    ms: Long,
    startMs: Long,
    nowMs: Long,
): Long = floorMinute(ms.coerceIn(startMs, maxOf(startMs, nowMs)))

/** Every season start from the one holding [startMs] through the one holding [nowMs] (season zone, so Berlin time). */
fun historyMarks(
    startMs: Long,
    nowMs: Long,
): List<SeasonMark> {
    val marks = ArrayList<SeasonMark>()
    var s = Season.of(startMs)
    val last = Season.of(maxOf(startMs, nowMs))
    while (s <= last) {
        marks += SeasonMark(s, s.startMs)
        s = s.next()
    }
    return marks
}

/** The next time while playing from [atMs]: one step on, but never past [nowMs]. */
fun playStep(
    atMs: Long,
    nowMs: Long,
): Long = minOf(atMs + PLAY_STEP_MS, floorMinute(nowMs))

/**
 * Snapping on release: the minute of the claim nearest to [ms] (of [size] claims, at [timeAt], in order, with
 * [indexAt] counting those at or before a time) when it is within [toleranceMs], else null.
 */
fun nearestClaimTime(
    ms: Long,
    toleranceMs: Long,
    size: Int,
    indexAt: (Long) -> Int,
    timeAt: (Int) -> Long,
): Long? {
    val i = indexAt(ms)
    return listOfNotNull(
        (i - 1).takeIf { it in 0 until size },
        i.takeIf { it in 0 until size },
    ).map { floorMinute(timeAt(it)) }
        .filter { kotlin.math.abs(it - ms) <= toleranceMs }
        .minByOrNull { kotlin.math.abs(it - ms) }
}

/**
 * The standings strip as of [atMs] in its season: the players of [playerIds] with land or points then, and always
 * [meId]; players who had neither (not joined yet, say) are left out.
 */
fun historyStrip(
    timeline: List<TimelineEntry>,
    atMs: Long,
    meId: String?,
    resolve: (String) -> OwnerUi,
    playerIds: Set<String> = emptySet(),
): List<StandingUi> {
    val rows = historyStandings(timeline, atMs, meId, playerIds)
    val standings =
        rows.map {
            StandingUi(
                it.rank,
                resolve(it.playerId),
                it.shownTenths,
                it.areaM2,
                it.bonusM2,
                it.breakdown.shown(it.shownTenths),
            )
        }
    return stripOf(standings, meId)
}
