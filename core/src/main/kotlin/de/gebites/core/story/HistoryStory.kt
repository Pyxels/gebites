package de.gebites.core.story

import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.geo.GeoCodec
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.Standing
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.TimelineEntry

/**
 * A claim as a change on the history slider: claim [seq], the minute it shows from ([ms]), its claimer ([playerId])
 * and whether it took land from the viewer ([takenFromMe]).
 */
data class HistoryMark(
    val seq: Long,
    val ms: Long,
    val playerId: String,
    val takenFromMe: Boolean,
)

/**
 * Whether claim [effect] took land from [meId]: land of mine went to it (at least [min], as for the notifications,
 * so a sliver along a border does not count), and it is not a claim of mine nor one I co-own.
 */
fun takesFromMe(
    effect: ClaimEffect?,
    meId: String?,
    min: Double = MIN_TAKEN_M2,
): Boolean {
    if (effect == null || meId == null) return false
    if (effect.playerId == meId || meId in effect.owners) return false
    return (effect.takenFrom[meId] ?: 0.0) >= min
}

/** Every claim of the history of [state] in order as a [HistoryMark], seen by [meId]. */
fun historyMarksOf(
    state: ClaimState,
    meId: String?,
): List<HistoryMark> {
    val h = state.history
    return List(h.size) { i ->
        val seq = h.seqAt(i)
        val playerId = state.claimsBySeq[seq]?.playerId ?: state.effects[seq]?.playerId ?: ""
        HistoryMark(seq, h.shownFrom(i), playerId, takesFromMe(state.effects[seq], meId))
    }
}

/**
 * The standings of the season of [atMs] as of [atMs] for the history: the players of [playerIds] with land or points
 * then, and always [meId]; players who had neither (not joined yet, say) are left out.
 */
fun historyStandings(
    timeline: List<TimelineEntry>,
    atMs: Long,
    meId: String?,
    playerIds: Set<String> = emptySet(),
): List<Standing> {
    val players = playerIds + listOfNotNull(meId)
    val standings = Scoring.standings(timeline, Season.of(atMs), atMs, players = players)
    return standings.rows.filter { it.playerId == meId || it.exactPoints > 0 || it.areaM2 > 0 }
}

/**
 * A row of history's Recent runs: a run that claimed land, by its first claim [seq] in the history, shown from the
 * minute [ms] (where the slider goes for it). [runners] ran it (its claimer first, then the partners of a run run
 * together, sorted), [claimM2] is the land it claimed (a run run together: the union of its runners' claims),
 * [takenFrom] whom it took land from (most first, its runners left out), [takenFromMe] rings it as the slider's dot,
 * and [closedByHand] marks the claim that closed a run's loop by hand (rule 21), its own row.
 */
data class RecentRun(
    val seq: Long,
    val ms: Long,
    val runners: List<String>,
    val claimM2: Double,
    val takenFrom: List<String>,
    val takenFromMe: Boolean,
    val closedByHand: Boolean = false,
)

/**
 * Every run of the history of [state] that claimed land, newest first, seen by [meId]: the claims of a run run together
 * in one row (at its first claim), a loop closed by hand in a row of its own. Only claims that count are in the
 * history, so deleted runs are left out.
 */
fun recentRunsOf(
    state: ClaimState,
    meId: String?,
): List<RecentRun> {
    val h = state.history
    // Claim indexes by run, in history order: a closing claim on its own, a joint one under its group's root
    val groups = LinkedHashMap<Long, MutableList<Int>>()
    for (i in 0 until h.size) {
        val seq = h.seqAt(i)
        val claim = state.claimsBySeq[seq] ?: continue
        if (!state.counts(claim) || state.effects[seq] == null) continue
        val key = if (claim.closing) seq else state.rootOf(seq)
        groups.getOrPut(key) { ArrayList() } += i
    }
    return groups.values
        .map { indexes -> recentRunOf(state, indexes, meId) }
        .sortedWith(compareByDescending<RecentRun> { it.ms }.thenByDescending { it.seq })
}

/** The row of the claims at [indexes] (in history order) of one run of [state]. */
private fun recentRunOf(
    state: ClaimState,
    indexes: List<Int>,
    meId: String?,
): RecentRun {
    val h = state.history
    val seqs = indexes.map(h::seqAt)
    val claims = seqs.mapNotNull { state.claimsBySeq[it] }
    val effects = seqs.mapNotNull { state.effects[it] }
    val first = claims.first()
    val runners =
        listOf(first.playerId) +
            claims
                .map { it.playerId }
                .filter { it != first.playerId }
                .distinct()
                .sorted()
    val claimM2 =
        if (claims.size == 1) {
            effects.first().claimM2
        } else {
            runCatching { Areas.m2(Geo.unionAll(claims.map { GeoCodec.fromCoords(it.coordinates) })) }
                .getOrElse { effects.maxOf { it.claimM2 } }
        }
    val taken = HashMap<String, Double>()
    effects.forEach { e -> e.takenFrom.forEach { (player, m2) -> taken.merge(player, m2, Double::plus) } }
    return RecentRun(
        seq = first.seq,
        ms = h.shownFrom(indexes.first()),
        runners = runners,
        claimM2 = claimM2,
        takenFrom =
            taken
                .filterKeys { it !in runners }
                .entries
                .sortedByDescending { it.value }
                .map { it.key },
        takenFromMe = effects.any { takesFromMe(it, meId) },
        closedByHand = first.closing,
    )
}
