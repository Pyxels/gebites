package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import de.gebites.core.landmark.LANDMARK_M2
import de.gebites.core.score.Season
import de.gebites.core.score.Standing
import java.util.TreeMap
import kotlin.math.floor
import kotlin.math.roundToLong

/*
 * The season awards (rules 42 to 44), as the phone works them out from its replay and the server for the web app. Pure.
 */

private const val M2_PER_HA = 10_000.0

/** The points a landmark earns its holder in a day (rule 18): 1 per hectare it scores like. */
private const val POINTS_PER_LANDMARK_DAY = LANDMARK_M2 / M2_PER_HA

/** Guards Double sums like 0.99999999 when flooring to whole days. */
private const val DAYS_EPSILON = 1e-6

/** Hundredths of a hectare in one hectare: the unit [shownCentiHa] counts in. */
private const val CENTI = 100L

/** How many places of an award the recap's story shows. */
const val AWARD_TOP = 3

/** The awards in the order they show, each with its [key] on the wire. */
enum class AwardKind(
    val key: String,
) {
    /** The largest single claim. */
    BITE("bite"),

    /** The most land taken from others, as the steal bonus counts it. */
    THIEF("thief"),

    /** The most land claimed that nobody held. */
    EXPLORER("explorer"),

    /** The most own land claimed again. */
    GARDENER("gardener"),

    /** The most landmark days; the only award counted in days, the others are in m². */
    LANDMARKS("landmarks"),

    /** The two players with the most land run together. */
    TEAM("team"),
}

/** A place in an award: [who] (one player, or the two of a [AwardKind.TEAM]) on [rank] with [value]; ties share a rank. */
data class AwardStand(
    val rank: Int,
    val who: List<String>,
    val value: Double,
)

/**
 * Where everyone came in an award: how many [reached] its least (players, or pairs for a [AwardKind.TEAM]), the first
 * [AWARD_TOP] places ([top]) and my best place ([mine], null when I did not reach it). [rival] is whom I am [gap] (in the
 * unit of [Award.value], as shown) behind: the place next above mine; when I won, the best place without me (another pair
 * of mine is no rival), which I am ahead of. Both are null when I share the first place with it or there is none.
 */
data class AwardRanking(
    val reached: Int,
    val top: List<AwardStand>,
    val mine: AwardStand? = null,
    val rival: AwardStand? = null,
    val gap: Double? = null,
)

/**
 * Who won [kind]: the [winners] (each one player, or the two of a [AwardKind.TEAM]; several on a tie) with [value], in
 * m² or whole landmark days. [atMs] is when the biggest bite was claimed and [from] whom the thief took most from,
 * both null on a tie and for the other awards. [ranking] has the places behind them, and [sketch] the land of the
 * biggest bite (of the first winner on a tie), null for the other awards.
 */
data class Award(
    val kind: AwardKind,
    val value: Double,
    val winners: List<List<String>>,
    val atMs: Long? = null,
    val from: String? = null,
    val ranking: AwardRanking = AwardRanking(winners.size, emptyList()),
    val sketch: Sketch? = null,
)

/** A player's place [rank] (2 or lower) in [kind], [gap] behind the [winners] (in the unit of [Award.value]). */
data class AwardPlace(
    val kind: AwardKind,
    val rank: Int,
    val gap: Double,
    val winners: List<List<String>>,
)

/** A season's [awards], those nobody reached left out, and the best place of a player who won none ([myBest]). */
data class SeasonAwards(
    val awards: List<Award> = emptyList(),
    val myBest: AwardPlace? = null,
)

/**
 * [m2] as the apps show it, in hundredths of a hectare: two decimals below 10 ha, one below 100 ha, else whole
 * hectares. Awards compare this, so players whose values read the same share one.
 */
fun shownCentiHa(m2: Double): Long {
    val ha = m2 / M2_PER_HA
    return when {
        ha < 10 -> (ha * CENTI).roundToLong()
        ha < 100 -> (ha * 10).roundToLong() * 10
        else -> ha.roundToLong() * CENTI
    }
}

/** The awards of [season] from [state] and its standings' [rows], with the best place of [meId]. */
fun seasonAwards(
    state: ClaimState,
    season: Season,
    rows: List<Standing>,
    meId: String,
): SeasonAwards {
    val bites = TreeMap<String, Pair<Double, ClaimDto>>()
    val sums = AwardKind.entries.associateWith { HashMap<List<String>, Double>() }
    val stolenFrom = HashMap<String, TreeMap<String, Double>>()

    fun add(
        kind: AwardKind,
        who: List<String>,
        value: Double,
    ) {
        if (value > 0.0) sums.getValue(kind).merge(who, value, Double::plus)
    }
    for (e in state.effectsIn(season)) {
        val (claim, effect) = e
        val id = claim.playerId
        val best = bites[id]
        if (best == null || effect.claimM2 > best.first) bites[id] = effect.claimM2 to claim
        add(AwardKind.THIEF, listOf(id), effect.stolenM2)
        for ((other, m2) in effect.stolenFrom) {
            stolenFrom.getOrPut(id) { TreeMap() }.merge(other, m2, Double::plus)
        }
        add(AwardKind.EXPLORER, listOf(id), effect.newM2)
        add(AwardKind.GARDENER, listOf(id), effect.ownM2)
        if (effect.jointWith != null) {
            for (other in effect.owners) {
                if (other !=
                    id
                ) {
                    add(AwardKind.TEAM, listOf(id, other).sorted(), effect.sharedM2)
                }
            }
        }
    }
    for ((id, bite) in bites) add(AwardKind.BITE, listOf(id), bite.first)
    for (row in rows) {
        val days = floor(row.breakdown.landmarks / POINTS_PER_LANDMARK_DAY + DAYS_EPSILON)
        add(AwardKind.LANDMARKS, listOf(row.playerId), days)
    }

    val awards = ArrayList<Award>()
    var myBest: AwardPlace? = null
    for (kind in AwardKind.entries) {
        val places = places(kind, sums.getValue(kind))
        val won = places.takeWhile { it.shown == places.first().shown }
        if (won.isEmpty()) continue
        val winners = won.map { it.who }
        val alone = winners.singleOrNull()?.first()
        awards +=
            Award(
                kind,
                won.first().value,
                winners,
                atMs = alone?.takeIf { kind == AwardKind.BITE }?.let { bites.getValue(it).second.acceptedAtMs },
                from =
                    alone
                        ?.takeIf { kind == AwardKind.THIEF }
                        ?.let { stolenFrom[it] }
                        ?.maxByOrNull { it.value }
                        ?.key,
                ranking = ranking(kind, places, meId),
                sketch =
                    winners.first().first().takeIf { kind == AwardKind.BITE }?.let {
                        claimSketch(bites.getValue(it).second)
                    },
            )
        val mine = places.firstOrNull { meId in it.who } ?: continue
        val rank = places.count { it.shown > mine.shown } + 1
        if (rank < (myBest?.rank ?: Int.MAX_VALUE)) {
            myBest = AwardPlace(kind, rank, gapOf(kind, won.first(), mine), winners)
        }
    }
    return SeasonAwards(awards, myBest?.takeIf { it.rank > 1 })
}

/** A player's or pair's [value] in one award, compared as [shown]. */
private class Place(
    val who: List<String>,
    val value: Double,
    val shown: Long,
)

/** How far [behind] is behind [ahead] in an award of [kind] as shown, in the unit of [Award.value]. */
private fun gapOf(
    kind: AwardKind,
    ahead: Place,
    behind: Place,
): Double {
    val gap = (ahead.shown - behind.shown).toDouble()
    return if (kind == AwardKind.LANDMARKS) gap else gap * M2_PER_HA / CENTI
}

/** The [AwardRanking] of [places] (best first, not empty) for [meId]. */
private fun ranking(
    kind: AwardKind,
    places: List<Place>,
    meId: String,
): AwardRanking {
    fun stand(p: Place) = AwardStand(places.count { it.shown > p.shown } + 1, p.who, p.value)
    val top = places.take(AWARD_TOP).map(::stand)
    val mine = places.firstOrNull { meId in it.who } ?: return AwardRanking(places.size, top)
    val above = places.filter { it.shown > mine.shown }
    val rival =
        if (above.isNotEmpty()) {
            above.first { it.shown == above.last().shown }
        } else {
            places.firstOrNull { meId !in it.who }?.takeIf { it.shown < mine.shown }
        }
    val gap = rival?.let { if (above.isEmpty()) gapOf(kind, mine, it) else gapOf(kind, it, mine) }
    return AwardRanking(places.size, top, stand(mine), rival?.let(::stand), gap)
}

/** The [values] that reach the award's least (1 ha as shown, or one landmark day), best first, equal ones by id. */
private fun places(
    kind: AwardKind,
    values: Map<List<String>, Double>,
): List<Place> {
    val days = kind == AwardKind.LANDMARKS
    val least = if (days) 1L else CENTI
    return values
        .map { (who, v) -> Place(who, v, if (days) v.toLong() else shownCentiHa(v)) }
        .filter { it.shown >= least }
        .sortedWith(compareByDescending<Place> { it.shown }.thenBy { it.who.joinToString("+") })
}
