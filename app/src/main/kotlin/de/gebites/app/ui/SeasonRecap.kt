package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.LastGood
import de.gebites.app.sync.RecapSource
import de.gebites.app.ui.map.outlineFeatures
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.orNull
import de.gebites.core.PlayerColor
import de.gebites.core.PlayerPalette
import de.gebites.core.api.AgingStepDto
import de.gebites.core.api.AwardDto
import de.gebites.core.api.AwardPlaceDto
import de.gebites.core.api.RecapDto
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.SketchDto
import de.gebites.core.api.SpecialAwardDto
import de.gebites.core.geo.LandGeometry
import de.gebites.core.notify.isAfterSeen
import de.gebites.core.notify.wrapUpSeason
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Season
import de.gebites.core.score.ShownBreakdown
import de.gebites.core.story.AgingStep
import de.gebites.core.story.AwardKind
import de.gebites.core.story.AwardUnit
import de.gebites.core.story.CircleLand
import de.gebites.core.story.PODIUM_SIZE
import de.gebites.core.story.SeasonOpening
import de.gebites.core.story.Sketch
import de.gebites.core.story.SketchCircle
import de.gebites.core.story.SketchShape
import de.gebites.core.story.boundsOf
import de.gebites.core.story.monthStart
import de.gebites.core.story.shownCentiHa
import de.gebites.core.territory.OwnerSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * An award of a season ([AwardDto]): [kind], its [value] in the kind's unit, and the [winners] (each one
 * player, or the two of the dream team with me first; several on a tie). [atMs] is when the biggest bite was claimed,
 * [from] whom the thief took most from. [ranking] has the places for the story, [sketch] the land of the biggest bite
 * or a run in its circle, [circles] what my runs claimed next to circles as long (Full circle only).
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
    val circles: CircleLand? = null,
)

/** The award given by hand for a season ([SpecialAwardDto]): its [title], what for ([text]), and who got it. */
@Immutable
data class SpecialAwardUi(
    val title: String,
    val text: String,
    val winner: OwnerUi,
    val runnersUp: List<OwnerUi> = emptyList(),
) {
    /** My place, 1 for the winner; null when I am not in it. */
    val myRank: Int? get() = (listOf(winner) + runnersUp).indexOfFirst { it.isMe }.takeIf { it >= 0 }?.plus(1)
}

/**
 * My best place in an award when I won none ([AwardPlaceDto]): [gap] behind the [winners], who have [best]. I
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
    kind: AwardKind,
    place: AwardPlaceDto,
    best: Double,
    owners: Owners,
    me: String,
): AwardPlaceUi {
    val shown = if (kind.unit == AwardUnit.M2) shownCentiHa(best) * M2_PER_CENTI_HA else best
    return AwardPlaceUi(
        kind,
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
 * A final season looked back on, as the server worked it out ([RecapDto]): the [podium] (up to three that scored),
 * [mine] (null when I did not score), my [runsClaimed] in it, its [awards] and my best place when I won none
 * ([myBestAward]), how many [scorers] it had, how its story opens ([opening], null without a claim), the
 * award given by hand ([special]) and the [nextAging] step of my land as of [nowMs].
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
    val special: SpecialAwardUi? = null,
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

/**
 * The recap of [season] as the server gave it ([recap]) for me ([Owners.meId]), with the [nextAging] step of my land
 * as of the last sync, shown at [nowMs]; null without an account. An award this app does not know is left out.
 */
fun seasonRecapUi(
    recap: RecapDto,
    season: Season,
    owners: Owners,
    nextAging: AgingStep?,
    nowMs: Long,
): SeasonRecapUi? {
    val me = owners.meId ?: return null
    return SeasonRecapUi(
        season = season,
        podium = recap.podium.map { standingUi(it, owners::resolve) },
        mine = recap.mine?.let { standingUi(it, owners::resolve) },
        runsClaimed = recap.runsClaimed,
        nextAging = nextAging,
        nowMs = nowMs,
        scorers = recap.scorers,
        awards = recap.awards.mapNotNull { a -> awardKind(a.kind)?.let { awardUi(it, a, owners) } },
        myBestAward =
            recap.myBestAward?.let { place ->
                val kind = awardKind(place.kind) ?: return@let null
                val award = recap.awards.firstOrNull { it.kind == place.kind } ?: return@let null
                awardPlaceUi(kind, place, award.value, owners, me)
            },
        opening =
            recap.opening?.let { o ->
                val sketch = o.sketch.toSketch()
                SeasonOpeningUi(
                    SeasonOpening(o.runs, o.players, o.claimedM2, sketch, o.elsewhere),
                    sketch.shapes
                        .map { it.playerId }
                        .distinct()
                        .associateWith(owners::resolve),
                )
            },
        special =
            recap.special?.let {
                SpecialAwardUi(it.title, it.text, owners.resolve(it.winner), it.runnersUp.map(owners::resolve))
            },
    )
}

private fun awardKind(key: String): AwardKind? = AwardKind.entries.firstOrNull { it.key == key }

private fun awardUi(
    kind: AwardKind,
    award: AwardDto,
    owners: Owners,
) = AwardUi(
    kind,
    award.value,
    winnersUi(award.winners, owners),
    award.atMs,
    award.from?.let(owners::resolve),
    awardRankingUi(award, owners),
    award.sketch?.toSketch(),
    award.circles?.let { CircleLand(it.claimedM2, it.circleM2) },
)

private fun SketchDto.toSketch() =
    Sketch(
        width,
        height,
        shapes.map { SketchShape(it.playerId, it.rings) },
        circle?.let { SketchCircle(it.x, it.y, it.r) },
    )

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

/** An aging step as the server told it; the land it is comes along ([AgingStepDto.polygons]). */
fun agingStepOf(step: AgingStepDto?): AgingStep? =
    step?.let { AgingStep(it.m2, it.percent, it.atMs, setOfNotNull(it.fromMs?.div(MS_PER_MINUTE))) }

/** The next aging step of my land the server told that is still to come at [nowMs]; null when none is known. */
internal fun nextAgingOf(
    scores: ScoresDto?,
    nowMs: Long,
): AgingStep? =
    scores
        ?.let { listOfNotNull(it.nextAging) + it.agingSoon }
        ?.firstOrNull { it.atMs > nowMs }
        ?.let(::agingStepOf)

/** The new month's card at [nowMs] from the standings told, unless [dismissedKey] covers last month; null outside its 48 hours. */
fun monthStartUi(
    scores: ScoresDto?,
    owners: Owners,
    nowMs: Long,
    dismissedKey: String?,
): MonthStartUi? {
    val me = owners.meId ?: return null
    val last = Season.of(nowMs).previous()
    if (scores == null || !last.isProvisional(nowMs) || !isAfterSeen(last, dismissedKey)) return null
    val mine = scores.current.rows.firstOrNull { it.playerId == me }
    return MonthStartUi(
        last,
        last.finalAtMs,
        // Right after midnight the last sync may still tell last month as the current one
        (scores.past + scores.current)
            .firstOrNull { it.season == last.key }
            ?.rows
            ?.firstOrNull { it.playerId == me }
            ?.let { standingUi(it, owners::resolve) }
            ?.takeIf { it.ranked },
        nextAgingOf(scores, nowMs),
        mine != null && mine.areaM2 > 0,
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
 * The season recap and the new month's card. The recap of the season [opened] (the key [NavState.recap] holds) comes
 * from [recaps] and shows once it is there ([ui]), its aging line as of the score's minute; when it cannot be had it
 * closes ([dropRecap]) with a message. Last month's opens by itself once it is final and there ([auto], see
 * [autoOpen]): that remembers it ([markSeen]) and counts it as notified ([markNotified]), so no notification repeats
 * it. A player who joined after a season ended has it remembered from joining ([joinedAfterLastMonth]), so theirs
 * never opens by itself. The new month's card ([monthStart]) shows until put away ([dismissMonthStart]).
 */
class RecapController(
    private val scope: CoroutineScope,
    score: StateFlow<ScoreUi>,
    /** The standings and the next aging step of my land as last told. */
    private val scores: StateFlow<ScoresDto?>,
    private val views: ServerViews,
    private val owners: StateFlow<Owners>,
    private val recaps: RecapSource,
    opened: Flow<String?>,
    seen: Flow<String?>,
    monthStartSeen: Flow<String?>,
    private val markSeen: (String) -> Unit,
    private val markNotified: (String) -> Unit,
    private val dismissMonthStart: (String) -> Unit,
    private val openRecap: (String) -> Unit,
    private val openStandings: (String) -> Unit,
    /** Closes the recap of a season that cannot be had now. */
    private val dropRecap: (String) -> Unit = {},
    /** Says on the map what an aging step's land is while it shows ([UiMessage.AgingShown]). */
    private val showMessage: (UiMessage, Long) -> Unit = { _, _ -> },
    /** True while something else is about to open over the map: the recap waits, or it would be seen and gone. */
    hold: Flow<Boolean> = flowOf(false),
) {
    private val mutableAgingFocus = MutableStateFlow<AgingFocus?>(null)

    /**
     * The land shown on the map: of an aging step ([showAging]) for a few seconds, or of a news card ([showNews]) until
     * [clearNews]; null when none is.
     */
    val agingFocus: StateFlow<AgingFocus?> = mutableAgingFocus.asStateFlow()

    /** The land of a news card, which comes back once an aging step shown over it is done; null when none shows. */
    private var newsFocus: AgingFocus? = null
    private var newsJob: Job? = null

    /** The claims whose land [showNews] outlines; null when none. */
    private val newsShown = MutableStateFlow<Set<Long>?>(null)

    /** The season whose notification was tapped last. */
    private val noticed = MutableStateFlow<String?>(null)

    private val lastRecap = LastGood<Holder<SeasonRecapUi>>()
    private val lastStart = LastGood<Holder<MonthStartUi>>()
    private val minute = score.map { it.nowMs }.distinctUntilChanged()

    /** The open recap, null when none is or it is not there yet. */
    val ui: StateFlow<SeasonRecapUi?> =
        combine(opened, recaps.recaps, scores, owners, minute) { key, held, told, o, now ->
            val season = key?.let(Season::parse) ?: return@combine null
            val recap = held[key] ?: return@combine null
            lastRecap
                .of("Season recap", { Holder(null) }) {
                    Holder(seasonRecapUi(recap, season, o, nextAgingOf(told, now), now))
                }.value
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The season whose recap opens by itself on the map, null when none (or it is not there yet: a sync brings it). */
    val auto: StateFlow<Season?> =
        combine(minute, seen, recaps.recaps, hold) { now, s, held, wait ->
            autoRecapSeason(now, s)?.takeIf { it.key in held && !wait }
        }.distinctUntilChanged()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The new month's card, null when it does not show. */
    val monthStart: StateFlow<MonthStartUi?> =
        combine(scores, owners, minute, monthStartSeen) { told, o, now, d ->
            lastStart.of("New month", { Holder(null) }) { Holder(monthStartUi(told, o, now, d)) }.value
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // Opened: from this phone, else from the server
        scope.launch {
            opened.collectLatest { key ->
                val season = key?.let(Season::parse) ?: return@collectLatest
                if (!recaps.ensure(season)) {
                    dropRecap(key)
                    showMessage(UiMessage.RecapFailed, RECAP_FAILED_MS)
                }
            }
        }
        // It counts as seen only once it showed: one that could not be had still opens by itself when a sync brings it
        scope.launch {
            combine(opened, noticed, recaps.recaps) { key, n, held -> n?.takeIf { it == key && it in held } }
                .filterNotNull()
                .collect(markSeen)
        }
        // Last month's from an earlier start: known without waiting for a sync
        scope.launch {
            minute.map(::wrapUpSeason).distinctUntilChanged().collect { season -> season?.let { recaps.ensure(it) } }
        }
    }

    /** The recap of [season] opens by itself (the map is on screen): once. */
    fun autoOpen(season: Season) {
        markSeen(season.key)
        markNotified(season.key)
        openRecap(season.key)
    }

    /**
     * The recap of [seasonKey] is opened from its notification: once it shows it does not open by itself again. One
     * that cannot be had now, or is closed before it came, still does.
     */
    fun openedFromNotice(seasonKey: String) {
        if (Season.parse(seasonKey) != null) noticed.value = seasonKey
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
        val told = scores.value?.let { listOfNotNull(it.nextAging) + it.agingSoon }.orEmpty()
        val shown = told.firstOrNull { agingStepOf(it) == step } ?: return
        showLand(UiMessage.AgingShown(step), held = false) { me -> listOf(shown.polygons to colorOf(me)) }
    }

    /**
     * Show on a news card: the land the claims [taken] took from me in my colour, and what is left of that of the
     * claims [claimed] in their claimers' (the newest of them whole when nothing is), framed once and outlined until
     * [clearNews]. Only the server knows it: without an answer a message says there is no connection.
     */
    fun showNews(
        taken: List<Long>,
        claimed: List<Pair<Long, String>> = emptyList(),
    ) {
        clearNews()
        newsShown.value = (taken + claimed.map { it.first }).toSet()
        newsJob =
            showLand(null, held = true) { me ->
                val lost = taken.minOrNull()?.let { views.taken(it - 1) }
                val fresh = claimed.minOfOrNull { it.first }?.let { views.fresh(it - 1) }
                if (lost == Fetched.Failed || fresh == Fetched.Failed) {
                    showMessage(UiMessage.Offline, RECAP_FAILED_MS)
                }
                val claimers = claimed.toMap()
                val mine = listOfNotNull(lost?.orNull()?.let { it.polygons to colorOf(me) })
                val others =
                    fresh?.orNull()?.lands.orEmpty().mapNotNull { land ->
                        claimers[land.seq]?.let { land.polygons to colorOf(it) }
                    }
                // Nothing left of what they claimed: where the newest of it was
                val gone = fresh is Fetched.Ok && others.isEmpty() && mine.all { it.first.isEmpty() }
                val (seq, claimer) = claimed.maxByOrNull { it.first }?.takeIf { gone } ?: return@showLand others + mine
                listOfNotNull(views.claim(seq).orNull()?.let { it.coordinates to colorOf(claimer) })
            }
    }

    /** The news card went, or a run starts: the land it showed is no longer outlined. */
    fun clearNews() {
        newsShown.value = null
        newsJob?.cancel()
        newsJob = null
        val id = newsFocus?.id
        newsFocus = null
        if (id != null && mutableAgingFocus.value?.id == id) mutableAgingFocus.value = null
    }

    /**
     * Clears the land shown ([clearNews]) once I am [running], or the cards ([news]) no longer tell of all of it: put
     * away, or a run deleted or disputed.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun watchNews(
        news: Flow<List<MapNews>>,
        running: Flow<Boolean>,
    ) {
        scope.launch {
            newsShown
                .flatMapLatest { shown ->
                    if (shown == null) {
                        flowOf(false)
                    } else {
                        combine(news, running) { cards, runs ->
                            runs || !cards.flatMap { it.landSeqs }.containsAll(shown)
                        }
                    }
                }.collect { over -> if (over) clearNews() }
        }
    }

    /** The map's camera went to [frame]: not again, back from another screen or after a rotation. */
    fun framed(frame: MapFrame) {
        mutableAgingFocus.update { if (it != null && it.framing && it.frame == frame) it.framed() else it }
    }

    private fun colorOf(playerId: String): PlayerColor =
        PlayerPalette[
            owners.value
                .resolve(playerId)
                .colorIndex
                .mod(PlayerPalette.size),
        ]

    /**
     * Frames and outlines the lands [landsOf] gives, each in its colour, with [message] when there is any; [held]
     * until [clearNews], else for a few seconds.
     */
    private fun showLand(
        message: UiMessage?,
        held: Boolean,
        landsOf: suspend (meId: String) -> List<Pair<List<List<List<List<Double>>>>, PlayerColor>>,
    ): Job? {
        val me = owners.value.meId ?: return null
        val tap = ++taps
        return scope.launch {
            val told = landsOf(me)
            val lands =
                withContext(Dispatchers.Default) {
                    told.map { (land, color) ->
                        LandGeometry.of(land) to color
                    }
                }
            val bounds = boundsOf(lands.map { it.first }) ?: return@launch
            val id = ++shown
            val json = withContext(Dispatchers.Default) { outlineFeatures(lands).toJson() }
            // Below the ids of history (which count up from 1), and new after a restart too: the map plays each id once
            val outlineId = -System.currentTimeMillis() - id
            val focus = AgingFocus(id, HistoryOutline(outlineId, json, AGING_OUTLINE_MS, held = held), bounds)
            // Framed once: back from another screen the outline shows again, but the camera is the player's
            if (held) newsFocus = focus.framed()
            if (tap != taps) {
                // Other land was tapped since: that has the map, and this shows after it without moving the camera
                if (held && mutableAgingFocus.value == null) mutableAgingFocus.value = newsFocus
                return@launch
            }
            mutableAgingFocus.value = focus
            message?.let { showMessage(it, AGING_FOCUS_MS) }
            delay(AGING_FOCUS_MS)
            if (mutableAgingFocus.value?.id == id) mutableAgingFocus.value = newsFocus
        }
    }

    private var shown = 0L

    /** Counts the land asked to show, to tell whether an answer is still what was tapped last. */
    private var taps = 0L

    /** A value or none, so [LastGood] can keep "none" too. */
    private class Holder<T>(
        val value: T?,
    )
}

/**
 * The land of an aging step, or of a news card, on the map (see [RecapController.agingFocus]): its [outline] and the
 * [bounds] (west, south, east, north) the camera frames once per [id], while [framing].
 */
@Immutable
class AgingFocus(
    val id: Long,
    val outline: HistoryOutline,
    val bounds: List<Double>,
    val framing: Boolean = true,
) {
    /** What the map frames: anew for each [id]. */
    val frame: MapFrame get() = MapFrame("aging-$id", bounds)

    /** The same land once the camera went there. */
    fun framed() = AgingFocus(id, outline, bounds, framing = false)
}

/** How long the message shows that a recap (or land taken) could not be fetched. */
private const val RECAP_FAILED_MS = 4_000L

/** How long the land of an aging step shows outlined before it fades. */
private const val AGING_OUTLINE_MS = 3_000L

/** How long it counts as shown: past the outline's fade, then the camera is the player's again. */
private const val AGING_FOCUS_MS = 4_500L
