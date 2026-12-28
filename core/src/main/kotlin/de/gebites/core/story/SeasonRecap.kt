package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.geo.Geo
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.Standing
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.Territory
import de.gebites.core.territory.TimelineEntry
import org.locationtech.jts.geom.MultiPolygon

/*
 * The season recap (a final season looked back on), as the server works it out for the phone and the web app, and the
 * new month's card (the first 48 hours of a month, while last month is provisional), as the phone works it out from
 * its replay and the server for the web app. Pure.
 */

/** How far ahead [nextAgingStep] looks: about a month. */
const val AGING_AHEAD_MS = 30L * 24 * 60 * 60 * 1000

/** Land under this (0.1 ha, a loop's least) is too little to tell about when it ages. */
const val AGING_MIN_M2 = 1_000.0

/** How many players the recap's podium shows. */
const val PODIUM_SIZE = 3

/**
 * Land that steps down soon (rule 30): [m2] of it earns [percent] from [atMs] on. It is the land of the claims of
 * [fromMinutes] (the minutes it ages from), so it can be found on the map ([agingLand]).
 */
data class AgingStep(
    val m2: Double,
    val percent: Int,
    val atMs: Long,
    val fromMinutes: Set<Long> = emptySet(),
)

/**
 * The next aging step of [playerId]'s land as of [nowMs] (the land held after the last entry of [timeline]): the land
 * of the claims that step down first, within [withinMs], what it earns then and when ([agingSteps]). Null when none of
 * it ages within [withinMs].
 */
fun nextAgingStep(
    timeline: List<TimelineEntry>,
    playerId: String,
    nowMs: Long,
    withinMs: Long = AGING_AHEAD_MS,
    minM2: Double = AGING_MIN_M2,
): AgingStep? = agingSteps(timeline, playerId, nowMs, withinMs, minM2).firstOrNull()

/**
 * Every aging step of [playerId]'s land as of [nowMs] within [withinMs], the soonest first. Land of claims of the same
 * minute steps down together; less than [minM2] is not told.
 */
fun agingSteps(
    timeline: List<TimelineEntry>,
    playerId: String,
    nowMs: Long,
    withinMs: Long,
    minM2: Double,
): List<AgingStep> {
    val land = timeline.lastOrNull()?.land?.get(playerId) ?: return emptyList()
    val steps = HashMap<Pair<Long, Int>, Double>()
    val minutes = HashMap<Pair<Long, Int>, MutableSet<Long>>()
    for (i in 0 until land.size) {
        val state = Aging.stateOf(land.fromMinutes[i] * MS_PER_MINUTE, nowMs)
        val at = state.nextAtMs ?: continue
        val percent = state.nextPercent ?: continue
        if (at > nowMs + withinMs) continue
        steps.merge(at to percent, land.areasM2[i], Double::plus)
        minutes.getOrPut(at to percent) { sortedSetOf() } += land.fromMinutes[i]
    }
    return steps.entries
        .filter { it.value >= minM2 }
        .sortedWith(compareBy({ it.key.first }, { it.key.second }))
        .map { (key, m2) -> AgingStep(m2, key.second, key.first, minutes.getValue(key)) }
}

/**
 * The land of [step] on the map: [playerId]'s land in [territory] (co-owned land included) that ages from one of its
 * [AgingStep.fromMinutes], as one shape. Empty when none is left (or the step does not say its minutes).
 */
fun agingLand(
    territory: Territory,
    playerId: String,
    step: AgingStep,
): MultiPolygon {
    if (step.fromMinutes.isEmpty()) return Geo.EMPTY
    val parts = territory.pieces.filter { playerId in it.owners && it.fromMinute in step.fromMinutes }.map { it.land }
    return runCatching { Geo.unionAll(parts) }.getOrDefault(Geo.EMPTY)
}

/** The claims accepted within [season] that count (deleted runs left out), each with its effect, in seq order. */
internal fun ClaimState.effectsIn(season: Season): List<Pair<ClaimDto, ClaimEffect>> =
    claims
        .filter { it.acceptedAtMs >= season.startMs && it.acceptedAtMs < season.endMs && counts(it) }
        .mapNotNull { c -> effects[c.seq]?.let { c to it } }

/**
 * A final season looked back on: the [podium] (the first [PODIUM_SIZE] rows that scored, in standings order, ties as
 * the standings rank them), [mine] (my row, null when I did not score), the [runsClaimed] of mine (my runs not deleted
 * with a claim that counts accepted in it), its [awards], how many players scored in it ([scorers]), its
 * [opening] (null without a claim), and, worked out at view time, the [nextAging] step of my land now.
 */
data class SeasonRecap(
    val season: Season,
    val podium: List<Standing>,
    val mine: Standing?,
    val runsClaimed: Int,
    val awards: SeasonAwards,
    val nextAging: AgingStep?,
    val scorers: Int = podium.size,
    val opening: SeasonOpening? = null,
)

/**
 * The recap of [season] for [meId] as of [nowMs] from [state] and the [lengths] of its runs (without them no
 * [AwardKind.CIRCLE]); null while [season] is not final.
 */
fun seasonRecap(
    state: ClaimState,
    season: Season,
    meId: String,
    nowMs: Long,
    lengths: List<RunLength> = emptyList(),
): SeasonRecap? {
    if (!season.isFinal(nowMs)) return null
    val rows = Scoring.standings(state.timeline, season, nowMs).rows.filter { it.shownTenths > 0 }
    val runs = state.effectsIn(season).filter { (c, _) -> c.playerId == meId }.mapTo(HashSet()) { (c, _) -> c.runId }
    return SeasonRecap(
        season = season,
        podium = rows.take(PODIUM_SIZE),
        mine = rows.firstOrNull { it.playerId == meId },
        runsClaimed = runs.size,
        awards = seasonAwards(state, season, rows, meId, lengths),
        nextAging = nextAgingStep(state.timeline, meId, nowMs),
        scorers = rows.size,
        opening = seasonOpening(state, season),
    )
}

/**
 * The new month's card, while last month ([season]) is provisional: it is final at [finalAtMs]; [mine] is my row in
 * its standings so far (null when I did not score), [nextAging] the next aging step of my land now; [holdsLand]
 * whether I hold any land now (the card tells only then that my land stays mine).
 */
data class MonthStart(
    val season: Season,
    val finalAtMs: Long,
    val mine: Standing?,
    val nextAging: AgingStep?,
    val holdsLand: Boolean = false,
)

/** The new month's card for [meId] at [nowMs] from [timeline]; null unless last month is provisional. */
fun monthStart(
    timeline: List<TimelineEntry>,
    meId: String,
    nowMs: Long,
): MonthStart? {
    val last = Season.of(nowMs).previous()
    if (!last.isProvisional(nowMs)) return null
    val mine =
        Scoring
            .standings(timeline, last, nowMs)
            .rows
            .firstOrNull { it.playerId == meId && it.shownTenths > 0 }
    val land = timeline.lastOrNull()?.land?.get(meId)
    val holdsLand = land != null && land.areasM2.any { it > 0 }
    return MonthStart(last, last.finalAtMs, mine, nextAgingStep(timeline, meId, nowMs), holdsLand)
}
