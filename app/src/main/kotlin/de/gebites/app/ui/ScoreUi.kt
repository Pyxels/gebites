package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.SEASON_ZONE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.Standings
import de.gebites.core.territory.TimelineEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** One leaderboard row as shown; [areaM2] is the land now (current season) or at season end (past season). */
@Immutable
data class StandingUi(
    val rank: Int,
    val owner: OwnerUi,
    /** Points as shown, in tenths (see [formatPoints]). */
    val pointsTenths: Long,
    val areaM2: Double,
)

/**
 * A season's standings as shown: [final] once nothing can change them any more (48 hours after the end),
 * [provisional] after the end until then (disputes, joins and deletions of its runs still count).
 */
@Immutable
data class SeasonUi(
    val season: Season,
    val rows: List<StandingUi>,
    val final: Boolean,
    val provisional: Boolean = false,
)

/** The score as of [nowMs]: the [current] season, its [strip] for the map, and completed seasons newest first. */
@Immutable
data class ScoreUi(
    val nowMs: Long,
    val current: SeasonUi,
    val strip: List<StandingUi>,
    val history: List<SeasonUi>,
) {
    /** Last month while it is provisional (the first 48 hours of this one), else null. */
    val provisional: SeasonUi? get() = history.firstOrNull()?.takeIf { it.provisional }
}

/** The row of [playerId] in this season's standings, null when they have none. */
fun standingOf(
    score: ScoreUi,
    playerId: String,
): StandingUi? = score.current.rows.firstOrNull { it.owner.id == playerId }

private const val STRIP_SIZE = 3

/** The first three rows; when [meId] is not among them, the third slot is my row with my real rank. */
fun stripOf(
    rows: List<StandingUi>,
    meId: String?,
): List<StandingUi> {
    val top = rows.take(STRIP_SIZE)
    if (top.any { it.owner.id == meId }) return top
    val mine = rows.firstOrNull { it.owner.id == meId } ?: return top
    return rows.take(STRIP_SIZE - 1) + mine
}

/**
 * Scores [timeline] as of [nowMs]; every id in [playerIds] and [meId] has a row in the current season, with 0 points
 * if need be.
 */
fun buildScoreUi(
    timeline: List<TimelineEntry>,
    nowMs: Long,
    meId: String?,
    resolve: (String) -> OwnerUi,
    playerIds: Set<String> = emptySet(),
): ScoreUi {
    fun Standings.toUi() =
        SeasonUi(
            season,
            rows.map { StandingUi(it.rank, resolve(it.playerId), it.shownTenths, it.areaM2) },
            final,
            provisional,
        )
    val players = playerIds + listOfNotNull(meId)
    val current = Scoring.standings(timeline, Season.of(nowMs), nowMs, players = players).toUi()
    return ScoreUi(
        nowMs = nowMs,
        current = current,
        strip = stripOf(current.rows, meId),
        history = Scoring.history(timeline, nowMs).map { it.toUi() },
    )
}

/** Calendar days from today (in [SEASON_ZONE]) to the [season]'s last day: 0 on the last day ("Ends today"). */
fun daysLeft(
    season: Season,
    nowMs: Long,
): Int {
    val today = Instant.ofEpochMilli(nowMs).atZone(SEASON_ZONE).toLocalDate()
    val lastDay = LocalDate.of(season.year, season.month, 1).plusMonths(1).minusDays(1)
    return ChronoUnit.DAYS
        .between(today, lastDay)
        .toInt()
        .coerceAtLeast(0)
}

/** Wakes a little after the boundary, so the new minute has begun. */
private const val TICK_SLACK_MS = 20L

internal fun msUntilNextMinute(nowMs: Long): Long = MS_PER_MINUTE - Math.floorMod(nowMs, MS_PER_MINUTE) + TICK_SLACK_MS

/** Emits [clock]'s time now and right after each following minute boundary. */
fun minuteTicks(clock: () -> Long): Flow<Long> =
    flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(msUntilNextMinute(now))
        }
    }

private const val MS_PER_HOUR = 60 * MS_PER_MINUTE

/** Emits [clock]'s time now and right after each following hour boundary. */
fun hourTicks(clock: () -> Long): Flow<Long> =
    flow {
        while (true) {
            val now = clock()
            emit(now)
            delay(MS_PER_HOUR - Math.floorMod(now, MS_PER_HOUR) + TICK_SLACK_MS)
        }
    }
