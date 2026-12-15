package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.LastGood
import de.gebites.app.run.ClaimState
import de.gebites.core.notify.isAfterSeen
import de.gebites.core.notify.wrapUpSeason
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.story.AgingStep
import de.gebites.core.story.monthStart
import de.gebites.core.story.seasonRecap
import de.gebites.core.territory.TimelineEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Locale

/** The biggest single claim of a season: [owner] ran it, [m2] of land, at [atMs]. */
@Immutable
data class BiggestClaimUi(
    val owner: OwnerUi,
    val m2: Double,
    val atMs: Long,
)

/**
 * A final season looked back on (core's [seasonRecap]): the [podium] (up to three that scored), [mine] (null when I
 * did not score), my [runsClaimed] in it, its [biggest] claim and the [nextAging] step of my land as of [nowMs].
 */
@Immutable
data class SeasonRecapUi(
    val season: Season,
    val podium: List<StandingUi>,
    val mine: StandingUi?,
    val runsClaimed: Int,
    val biggest: BiggestClaimUi?,
    val nextAging: AgingStep?,
    val nowMs: Long,
)

/**
 * The new month's card while last month ([season]) is provisional (core's [monthStart]): it is final at [finalAtMs],
 * [mine] is my row so far (null when I did not score), [nextAging] the next aging step of my land now; [holdsLand]
 * whether I hold land now.
 */
@Immutable
data class MonthStartUi(
    val season: Season,
    val finalAtMs: Long,
    val mine: StandingUi?,
    val nextAging: AgingStep?,
    val holdsLand: Boolean = false,
)

/** The kinds of the parts of my points in the recap, in the order they show. */
enum class RecapPartKind { LAND, LANDMARKS, GROUP, STEAL }

/** A part of "Where your points came from": its share of the bar ([tenths]) and its chip's [text]. */
@Immutable
data class RecapPart(
    val kind: RecapPartKind,
    val tenths: Long,
    val text: String,
)

/** The patterns of the recap's chips (`%1$s` the part as shown). */
@Immutable
class RecapStrings(
    val land: String,
    val landmarks: String,
    val group: String,
    val steal: String,
    val aged: String,
)

/** My points split as the recap shows them: its [parts], and what aging cost ("−34 aged") or null. */
@Immutable
data class RecapSplit(
    val parts: List<RecapPart>,
    val aging: String?,
)

/**
 * The parts of a score of [rowTenths] (its [breakdown] as shown, adding up to it): land always ("Land 21,976"), then
 * the landmarks, the group and the steal bonus when they show more than 0 ("+476 landmarks"); what aging cost when
 * it cost anything shown.
 */
fun recapParts(
    s: RecapStrings,
    breakdown: ShownBreakdown,
    rowTenths: Long,
): RecapSplit {
    fun part(tenths: Long) = formatPart(tenths, rowTenths)

    fun shows(tenths: Long) = part(tenths) != part(0)

    fun String.fill(tenths: Long) = String.format(Locale.ROOT, this, part(tenths))
    val parts =
        buildList {
            add(RecapPart(RecapPartKind.LAND, breakdown.land, s.land.fill(breakdown.land)))
            if (shows(breakdown.landmarks)) {
                add(RecapPart(RecapPartKind.LANDMARKS, breakdown.landmarks, s.landmarks.fill(breakdown.landmarks)))
            }
            if (shows(breakdown.groupBonus)) {
                add(RecapPart(RecapPartKind.GROUP, breakdown.groupBonus, s.group.fill(breakdown.groupBonus)))
            }
            if (shows(breakdown.stealBonus)) {
                add(RecapPart(RecapPartKind.STEAL, breakdown.stealBonus, s.steal.fill(breakdown.stealBonus)))
            }
        }
    return RecapSplit(parts, if (shows(breakdown.agingCost)) s.aged.fill(breakdown.agingCost) else null)
}

/** Whole days since the month of [nowMs] began (in German time, as the seasons). */
fun monthAgeDays(nowMs: Long): Int = Math.floorDiv(nowMs - Season.of(nowMs).startMs, DAY_MS).toInt()

private const val DAY_MS = 24 * 60 * 60 * 1000L

/** The recap of [season] for me ([Owners.meId]) as of [nowMs]; null while it is not final or without an account. */
fun seasonRecapUi(
    state: ClaimState,
    season: Season,
    owners: Owners,
    nowMs: Long,
): SeasonRecapUi? {
    val me = owners.meId ?: return null
    val recap = seasonRecap(state, season, me, nowMs) ?: return null
    return SeasonRecapUi(
        season = season,
        podium = recap.podium.map { standingUi(it, owners::resolve) },
        mine = recap.mine?.let { standingUi(it, owners::resolve) },
        runsClaimed = recap.runsClaimed,
        biggest = recap.biggest?.let { BiggestClaimUi(owners.resolve(it.playerId), it.m2, it.acceptedAtMs) },
        nextAging = recap.nextAging,
        nowMs = nowMs,
    )
}

/** The new month's card at [nowMs], unless [dismissedKey] covers last month; null outside its 48 hours. */
fun monthStartUi(
    timeline: List<TimelineEntry>,
    owners: Owners,
    nowMs: Long,
    dismissedKey: String?,
): MonthStartUi? {
    val me = owners.meId ?: return null
    val start = monthStart(timeline, me, nowMs)?.takeIf { isAfterSeen(it.season, dismissedKey) } ?: return null
    return MonthStartUi(
        start.season,
        start.finalAtMs,
        start.mine?.let { standingUi(it, owners::resolve) },
        start.nextAging,
        start.holdsLand,
    )
}

/**
 * Whether a player who just joined on this phone at [nowMs] joined after last month ended, so its recap and new
 * month's card are none of theirs. [createdAtMs] is when they joined the game (another phone of a player: earlier); an
 * older server does not say, then a registration counts as new ([registered]) and a pairing as not.
 */
fun joinedAfterLastMonth(
    createdAtMs: Long?,
    registered: Boolean,
    nowMs: Long,
): Boolean = createdAtMs?.let { it >= Season.of(nowMs).previous().endMs } ?: registered

/** The season whose recap opens by itself at [nowMs]: last month once final, unless [seenKey] covers it. */
fun autoRecapSeason(
    nowMs: Long,
    seenKey: String?,
): Season? = wrapUpSeason(nowMs)?.takeIf { isAfterSeen(it, seenKey) }

/**
 * The season recap and the new month's card. The recap of the season [opened] (the key [NavState.recap] holds) is
 * worked out while it is open ([ui]), its aging line as of the score's minute. Last month's opens by itself once it is
 * final ([auto], see [autoOpen]): that remembers it ([markSeen]) and counts it as notified ([markNotified]), so no
 * notification repeats it. A player who joined after a season ended has it remembered from joining
 * ([joinedAfterLastMonth]), so theirs never opens by itself. The new month's card ([monthStart]) shows until put away ([dismissMonthStart]).
 */
class RecapController(
    scope: CoroutineScope,
    score: StateFlow<ScoreUi>,
    claims: StateFlow<ClaimState>,
    owners: StateFlow<Owners>,
    opened: Flow<String?>,
    seen: Flow<String?>,
    monthStartSeen: Flow<String?>,
    private val markSeen: (String) -> Unit,
    private val markNotified: (String) -> Unit,
    private val dismissMonthStart: (String) -> Unit,
    private val openRecap: (String) -> Unit,
    private val openStandings: (String) -> Unit,
) {
    private val lastRecap = LastGood<Holder<SeasonRecapUi>>()
    private val lastStart = LastGood<Holder<MonthStartUi>>()
    private val minute = score.map { it.nowMs }.distinctUntilChanged()

    /** The open recap, null when none is (or its season is not final). */
    val ui: StateFlow<SeasonRecapUi?> =
        combine(opened, claims, owners, minute) { key, c, o, now ->
            val season = key?.let(Season::parse) ?: return@combine null
            lastRecap.of("Season recap", { Holder(null) }) { Holder(seasonRecapUi(c, season, o, now)) }.value
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The season whose recap opens by itself on the map, null when none. */
    val auto: StateFlow<Season?> =
        combine(minute, seen) { now, s -> autoRecapSeason(now, s) }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The new month's card, null when it does not show. */
    val monthStart: StateFlow<MonthStartUi?> =
        combine(claims, owners, minute, monthStartSeen) { c, o, now, d ->
            lastStart.of("New month", { Holder(null) }) { Holder(monthStartUi(c.timeline, o, now, d)) }.value
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The recap of [season] opens by itself (the map is on screen): once. */
    fun autoOpen(season: Season) {
        markSeen(season.key)
        markNotified(season.key)
        openRecap(season.key)
    }

    /** The recap of [seasonKey] was opened from its notification: it does not open by itself again. */
    fun openedFromNotice(seasonKey: String) {
        if (Season.parse(seasonKey) == null) return
        markSeen(seasonKey)
    }

    /** Got it on the new month's card: it does not come back. */
    fun closeMonthStart(season: Season) = dismissMonthStart(season.key)

    /** "November standings" on the new month's card: that month in the leaderboard, and the card is done. */
    fun openMonthStartStandings(season: Season) {
        dismissMonthStart(season.key)
        openStandings(season.key)
    }

    /** A value or none, so [LastGood] can keep "none" too. */
    private class Holder<T>(
        val value: T?,
    )
}
