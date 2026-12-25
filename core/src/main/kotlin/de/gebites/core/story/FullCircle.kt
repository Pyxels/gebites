package de.gebites.core.story

import de.gebites.core.api.ClaimDto
import kotlin.math.min
import kotlin.math.roundToLong

/*
 * The award Full circle (rules 42 to 44): how round a player's runs of a season were. A run's roundness is the land it
 * claimed as a share of the most a loop of its distance can hold, a circle. Pure.
 */

/** The least distance a player runs in a season to be ranked. */
const val CIRCLE_MIN_M = 10_000.0

/**
 * A run of [playerId] uploaded in the season and not deleted, whether it claimed land or not: its [distanceM] without
 * the jumps between its parts, the line back included when it was closed by hand (rule 21).
 */
data class RunLength(
    val runId: String,
    val playerId: String,
    val distanceM: Double,
)

/** What a player's runs of a season claimed in all ([claimedM2]), and what circles of their distances hold ([circleM2]). */
data class CircleLand(
    val claimedM2: Double,
    val circleM2: Double,
)

/** The area of the circle whose line is [distanceM] long. */
internal fun circleM2(distanceM: Double): Double = distanceM * distanceM / (4 * Math.PI)

/** One run with the [claims] of it that count (its own and its closing one) and their land, which a circle caps. */
internal class RoundRun(
    val run: RunLength,
    val claims: List<ClaimDto>,
    claimedM2: Double,
) {
    val circleM2 = circleM2(run.distanceM)
    val landM2 = min(claimedM2, circleM2)

    /** What it adds to its runner's average: its share of the circle, once per metre. */
    val weight = landM2 / circleM2 * run.distanceM
}

/** The runs of a season's players, for the award. */
internal class RoundRuns(
    state: ClaimState,
    runs: List<RunLength>,
) {
    private val byPlayer: Map<String, List<RoundRun>>

    init {
        val claims = state.claims.filter(state::counts).groupBy { it.runId }
        byPlayer =
            runs
                .filter { it.distanceM > 0 }
                .map { run ->
                    val own = claims[run.runId].orEmpty().filter { it.playerId == run.playerId }
                    RoundRun(run, own, own.sumOf { state.effects[it.seq]?.claimM2 ?: 0.0 })
                }.groupBy { it.run.playerId }
    }

    /**
     * The average roundness of each player who ran [CIRCLE_MIN_M], weighted by distance, in percent to one decimal, as
     * it shows.
     */
    fun averages(): Map<String, Double> =
        byPlayer
            .mapValues { (_, runs) -> runs.sumOf { it.weight } to runs.sumOf { it.run.distanceM } }
            .filterValues { (_, distanceM) -> distanceM >= CIRCLE_MIN_M }
            .mapValues { (_, sums) -> (sums.first / sums.second * PERMILLE).roundToLong() / 10.0 }

    /** The land of [playerId]'s runs next to that of circles; null without a run. */
    fun landOf(playerId: String): CircleLand? =
        byPlayer[playerId]?.let { runs -> CircleLand(runs.sumOf { it.landM2 }, runs.sumOf { it.circleM2 }) }

    /** The run that counts most for [playerId], in its circle; null when none claimed land. */
    fun sketchOf(playerId: String): Sketch? =
        byPlayer[playerId]
            ?.filter { it.landM2 > 0 }
            ?.maxByOrNull { it.weight }
            ?.let { circleSketch(it.claims, it.run.distanceM) }

    private companion object {
        const val PERMILLE = 1_000
    }
}
