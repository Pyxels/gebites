package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.LastGood
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.map.outlineFeatures
import de.gebites.core.PlayerPalette
import de.gebites.core.notify.isAfterSeen
import de.gebites.core.notify.wrapUpSeason
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.story.AgingStep
import de.gebites.core.story.Award
import de.gebites.core.story.AwardKind
import de.gebites.core.story.AwardPlace
import de.gebites.core.story.PODIUM_SIZE
import de.gebites.core.story.Sketch
import de.gebites.core.story.agingLand
import de.gebites.core.story.boundsOf
import de.gebites.core.story.monthStart
import de.gebites.core.story.seasonRecap
import de.gebites.core.story.shownCentiHa
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.TimelineEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * An award of a season (core's [Award]): [kind], its [value] in m² or whole landmark days, and the [winners] (each one
 * player, or the two of the dream team with me first; several on a tie). [atMs] is when the biggest bite was claimed,
 * [from] whom the thief took most from. [ranking] has the places for the story, [sketch] the land of the biggest bite.
 */
@Immutable
data class AwardUi(
    val kind: AwardKind,
    val value: Double,
    val winners: List<List<OwnerUi>>,
    val atMs: Long? = null,
    val from: OwnerUi? = null,
    val ranking: AwardRankingUi = AwardRankingUi(winners.size, emptyList()),
    val sketch: Sketch? = null,
)

/**
 * My best place in an award when I won none (core's [AwardPlace]): [gap] behind the [winners], who have [best]. I
 * ([me]) have [mine]: what [best] as shown leaves after the gap, so the three numbers add up.
 */
@Immutable
data class AwardPlaceUi(
    val kind: AwardKind,
    val rank: Int,
    val gap: Double,
    val winners: List<List<OwnerUi>>,
    val best: Double,
    val mine: Double,
    val me: OwnerUi,
)

/** [place] of the player [me] as shown, in the award its winners won with [best]. */
internal fun awardPlaceUi(
    place: AwardPlace,
    best: Double,
    owners: Owners,
    me: String,
): AwardPlaceUi {
    val shown = if (place.kind == AwardKind.LANDMARKS) best else shownCentiHa(best) * M2_PER_CENTI_HA
    return AwardPlaceUi(
        place.kind,
        place.rank,
        place.gap,
        winnersUi(place.winners, owners),
        best,
        (shown - place.gap).coerceAtLeast(0.0),
        owners.resolve(me),
    )
}

/**
 * With whom I won an award of [winners]: my partners, one from each winning pair of mine, and the others it is tied
 * with.
 */
internal fun awardCompany(winners: List<List<OwnerUi>>): Pair<List<OwnerUi>, List<List<OwnerUi>>> {
    val (mine, others) = winners.partition { w -> w.any { it.isMe } }
    return mine.flatten().filterNot { it.isMe } to others
}

/**
 * A final season looked back on (core's [seasonRecap]): the [podium] (up to three that scored), [mine] (null when I
 * did not score), my [runsClaimed] in it, its [awards] and my best place when I won none ([myBestAward]), how many
 * [scorers] it had, how its story opens ([opening], null without a claim) and the [nextAging] step of my land as of
 * [nowMs].
 */
@Immutable
data class SeasonRecapUi(
    val season: Season,
    val podium: List<StandingUi>,
    val mine: StandingUi?,
    val runsClaimed: Int,
    val nextAging: AgingStep?,
    val nowMs: Long,
    val scorers: Int = podium.size,
    val awards: List<AwardUi> = emptyList(),
    val myBestAward: AwardPlaceUi? = null,
    val opening: SeasonOpeningUi? = null,
)

/** What the recap says first about my result (see [recapHeadline]). */
sealed interface RecapHeadline {
    /** First alone: [marginTenths] ahead of [second] (both null when nobody else scored). */
    data class Won(
        val second: OwnerUi?,
        val marginTenths: Long?,
    ) : RecapHeadline

    /** First together with [others]. */
    data class TiedFirst(
        val others: List<OwnerUi>,
    ) : RecapHeadline

    /** Second or third: [gapTenths] behind [first] (the first row). */
    data class Placed(
        val rank: Int,
        val first: OwnerUi,
        val gapTenths: Long,
    ) : RecapHeadline

    /**
     * Fourth or lower of [scorers] (0: not known): [gapTenths] behind [third], the third row of the podium, on
     * [thirdRank].
     */
    data class Below(
        val rank: Int,
        val scorers: Int,
        val third: OwnerUi,
        val thirdRank: Int,
        val gapTenths: Long,
    ) : RecapHeadline
}

/** My result in [recap] in one line, null when I did not score (the recap invites instead, see [recapInvite]). */
fun recapHeadline(recap: SeasonRecapUi): RecapHeadline? {
    val mine = recap.mine ?: return null
    val first = recap.podium.firstOrNull() ?: return null
    return when {
        mine.rank == 1 -> {
            val tied = recap.podium.filter { it.rank == 1 && it.owner.id != mine.owner.id }
            if (tied.isNotEmpty()) {
                RecapHeadline.TiedFirst(tied.map { it.owner })
            } else {
                val second = recap.podium.firstOrNull { it.owner.id != mine.owner.id }
                RecapHeadline.Won(second?.owner, second?.let { mine.pointsTenths - it.pointsTenths })
            }
        }

        mine.rank <= PODIUM_SIZE || recap.podium.size < PODIUM_SIZE -> {
            RecapHeadline.Placed(mine.rank, first.owner, first.pointsTenths - mine.pointsTenths)
        }

        else -> {
            val third = recap.podium.last()
            RecapHeadline.Below(
                mine.rank,
                recap.scorers,
                third.owner,
                third.rank,
                third.pointsTenths - mine.pointsTenths,
            )
        }
    }
}

/** What the recap tells a player who did not score about the month now (see [recapInvite]). */
sealed interface RecapInvite {
    /** The first week: the month is wide open. */
    data object Open : RecapInvite

    /** From the 8th on: [days] of it left after today. */
    data class DaysLeft(
        val days: Int,
    ) : RecapInvite

    /** Its last day. */
    data object LastDay : RecapInvite
}

/** Whole days a month counts as just begun: from the 8th on the invite counts the days left instead. */
private const val OPEN_DAYS = 7

/** The invite of the recap at [nowMs] for a player who did not score (in German time, as the seasons). */
fun recapInvite(nowMs: Long): RecapInvite {
    if (monthAgeDays(nowMs) < OPEN_DAYS) return RecapInvite.Open
    val left = daysLeft(Season.of(nowMs), nowMs)
    return if (left > 0) RecapInvite.DaysLeft(left) else RecapInvite.LastDay
}

/**
 * The podium's three columns, left to right: the second row, the first (in the middle) and the third; a column
 * stays empty (null) when fewer scored, so the first stays in the middle.
 */
fun podiumColumns(rows: List<StandingUi>): List<StandingUi?> =
    listOf(rows.getOrNull(1), rows.getOrNull(0), rows.getOrNull(2))

/** How high a podium step is for [rank] (in dp): by the rank, so players tied stand equally high. */
fun podiumStep(rank: Int): Int = STEP_HEIGHTS[(rank - 1).coerceIn(0, STEP_HEIGHTS.lastIndex)]

/** The podium's steps: first, second, third and lower. */
private val STEP_HEIGHTS = listOf(96, 64, 40)

/**
 * The widths of the bar's [parts] (their shares) in [width], [gap] apart: by share, but none under [min] (the
 * others give way in proportion), so a small bonus still shows. Parts of 0 get 0.
 */
fun barWidths(
    parts: List<Long>,
    width: Float,
    min: Float,
    gap: Float,
): List<Float> {
    val shown = parts.count { it > 0 }
    if (shown == 0) return parts.map { 0f }
    val room = (width - gap * (shown - 1)).coerceAtLeast(0f)
    val total = parts.filter { it > 0 }.sum().toFloat()
    val raw = parts.map { if (it > 0) room * it / total else 0f }
    val small =
        raw
            .withIndex()
            .filter { (i, w) -> parts[i] > 0 && w < min }
            .map { it.index }
            .toSet()
    if (small.isEmpty() || min * shown > room) return raw
    val big = raw.withIndex().filter { (i, _) -> parts[i] > 0 && i !in small }
    val bigTotal = big.sumOf { it.value.toDouble() }.toFloat()
    val left = room - min * small.size
    return raw.mapIndexed { i, w ->
        when {
            parts[i] <= 0 -> 0f
            i in small -> min
            else -> w / bigTotal * left
        }
    }
}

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
) {
    /**
     * Neither land now nor points last month: last month is nothing of mine, so the card says how to start instead
     * and takes the first card's place.
     */
    val welcome: Boolean get() = !holdsLand && mine == null
}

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

private const val M2_PER_CENTI_HA = 100.0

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
        nextAging = recap.nextAging,
        nowMs = nowMs,
        scorers = recap.scorers,
        awards =
            recap.awards.awards.map {
                AwardUi(
                    it.kind,
                    it.value,
                    winnersUi(it.winners, owners),
                    it.atMs,
                    it.from?.let(owners::resolve),
                    awardRankingUi(it.ranking, owners),
                    it.sketch,
                )
            },
        myBestAward =
            recap.awards.myBest?.let { place ->
                val award = recap.awards.awards.first { it.kind == place.kind }
                awardPlaceUi(place, award.value, owners, me)
            },
        opening =
            recap.opening?.let { o ->
                SeasonOpeningUi(
                    o,
                    o.sketch.shapes
                        .map { it.playerId }
                        .distinct()
                        .associateWith(owners::resolve),
                )
            },
    )
}

/** The [winners] of an award as shown: me first, then by name, within a pair and among those who share it. */
private fun winnersUi(
    winners: List<List<String>>,
    owners: Owners,
): List<List<OwnerUi>> =
    winners
        .map { ids -> owners.resolveGroup(OwnerSet.of(ids)).members }
        .sortedWith(
            compareBy({ w -> w.none { it.isMe } }, { it.first().name?.lowercase(Locale.ROOT) }, { it.first().id }),
        )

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
    private val scope: CoroutineScope,
    score: StateFlow<ScoreUi>,
    private val claims: StateFlow<ClaimState>,
    private val owners: StateFlow<Owners>,
    opened: Flow<String?>,
    seen: Flow<String?>,
    monthStartSeen: Flow<String?>,
    private val markSeen: (String) -> Unit,
    private val markNotified: (String) -> Unit,
    private val dismissMonthStart: (String) -> Unit,
    private val openRecap: (String) -> Unit,
    private val openStandings: (String) -> Unit,
    /** Says on the map what an aging step's land is while it shows ([UiMessage.AgingShown]). */
    private val showMessage: (UiMessage, Long) -> Unit = { _, _ -> },
) {
    private val mutableAgingFocus = MutableStateFlow<AgingFocus?>(null)

    /** The land of an aging step shown on the map ([showAging]), for a few seconds; null when none is. */
    val agingFocus: StateFlow<AgingFocus?> = mutableAgingFocus.asStateFlow()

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

    /** "November standings" on the new month's card: that month in the leaderboard; the card stays until Got it. */
    fun openMonthStartStandings(season: Season) = openStandings(season.key)

    /** The aging step on the new month's card tapped: the card is done, and the map shows that land. */
    fun showMonthStartAging(start: MonthStartUi) {
        val step = start.nextAging ?: return
        dismissMonthStart(start.season.key)
        showAging(step)
    }

    /**
     * Shows the land of [step] (mine, as it is now) on the map: framed and outlined in my colour for a few seconds
     * ([agingFocus]), with the step as a notice ("115 ha → 75 % on Jan 7"). Nothing when none of it is left.
     */
    fun showAging(step: AgingStep) {
        val o = owners.value
        val me = o.meId ?: return
        val state = claims.value
        scope.launch {
            val land = withContext(Dispatchers.Default) { agingLand(state.territory, me, step) }
            val bounds = boundsOf(listOf(land)) ?: return@launch
            val color = PlayerPalette[o.resolve(me).colorIndex.mod(PlayerPalette.size)]
            val id = ++shown
            val json = withContext(Dispatchers.Default) { outlineFeatures(land, color).toJson() }
            // Below the ids of history (which count up from 1), and new after a restart too: the map plays each id once
            val outlineId = -System.currentTimeMillis() - id
            mutableAgingFocus.value = AgingFocus(id, HistoryOutline(outlineId, json, AGING_OUTLINE_MS), bounds)
            showMessage(UiMessage.AgingShown(step), AGING_FOCUS_MS)
            delay(AGING_FOCUS_MS)
            if (mutableAgingFocus.value?.id == id) mutableAgingFocus.value = null
        }
    }

    private var shown = 0L

    /** A value or none, so [LastGood] can keep "none" too. */
    private class Holder<T>(
        val value: T?,
    )
}

/**
 * The land of an aging step on the map (see [RecapController.showAging]): its [outline], held a few seconds, and the
 * [bounds] (west, south, east, north) the camera frames once per [id].
 */
@Immutable
class AgingFocus(
    val id: Long,
    val outline: HistoryOutline,
    val bounds: List<Double>,
) {
    /** What the map frames: anew for each [id]. */
    val frame: MapFrame get() = MapFrame("aging-$id", bounds)
}

/** How long the land of an aging step shows outlined before it fades. */
private const val AGING_OUTLINE_MS = 3_000L

/** How long it counts as shown: past the outline's fade, then the camera is the player's again. */
private const val AGING_FOCUS_MS = 4_500L
