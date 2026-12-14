package de.gebites.core.story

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
