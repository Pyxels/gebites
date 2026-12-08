package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.notify.TakenNotices
import de.gebites.app.run.ClaimState
import de.gebites.core.territory.ClaimEffect
import de.gebites.core.territory.WorldHistory

/**
 * A claim as a change on the history slider: the minute it shows from ([ms]), its claimer ([playerId], drawn in
 * [colorIndex]) and whether it took land from me ([takenFromMe]).
 */
@Immutable
data class ClaimMark(
    val ms: Long,
    val playerId: String,
    val colorIndex: Int,
    val takenFromMe: Boolean,
)

/**
 * One dot on the slider track, [x] px from the track's start: the [count] claims within a dot width of each other
 * merged. [colorIndex] is the newest claim's colour, null (drawn in ink) when they are of different players; [ring]
 * when one of them took land from me.
 */
@Immutable
data class ChangeDot(
    val x: Float,
    val count: Int,
    val colorIndex: Int?,
    val ring: Boolean,
)

/**
 * The claim reached in history: number [index] of [history] (see [claimReached]). Only a move makes one, with a new
 * [id], so reaching the same claim again outlines it again, and nothing else (showing it again) does.
 */
class ReachedClaim(
    val id: Long,
    val history: WorldHistory,
    val index: Int,
)

/**
 * A [ReachedClaim] as the map outlines it for a moment: the claim's land in its claimer's colour as GeoJSON ([json],
 * see [outlineFeatures]). The same reach ([id]) is the same outline however often it is made again; the map plays
 * each id once.
 */
@Immutable
class HistoryOutline(
    val id: Long,
    val json: String,
) {
    override fun equals(other: Any?): Boolean = other is HistoryOutline && other.id == id

    override fun hashCode(): Int = id.hashCode()
}

/**
 * Whether claim [effect] took land from [meId]: land of mine went to it (at least [min], as for the notifications,
 * so a sliver along a border does not count), and it is not a claim of mine nor one I co-own (see [TakenNotices]).
 */
fun takesFromMe(
    effect: ClaimEffect?,
    meId: String?,
    min: Double = TakenNotices.MIN_M2,
): Boolean {
    if (effect == null || meId == null) return false
    if (effect.playerId == meId || meId in effect.owners) return false
    return (effect.takenFrom[meId] ?: 0.0) >= min
}

/** Every claim of the history of [state] in order as a [ClaimMark], drawn by [owners]. Off the main thread. */
fun historyChanges(
    state: ClaimState,
    owners: Owners,
): List<ClaimMark> {
    val h = state.history
    return List(h.size) { i ->
        val seq = h.seqAt(i)
        val playerId = state.claimsBySeq[seq]?.playerId ?: state.effects[seq]?.playerId ?: ""
        ClaimMark(
            h.shownFrom(i),
            playerId,
            owners.resolve(playerId).colorIndex,
            takesFromMe(state.effects[seq], owners.meId),
        )
    }
}

/**
 * The dots for [changes] (in time order) on a track [widthPx] wide from [startMs] to [endMs]: a dot sits midway
 * between its first and last claim, and a claim closer than [gapPx] to the dot before (where it is drawn) joins it.
 * So no two dots are closer than [gapPx] (a dot with its halo and ring, as wide as they get). Pure.
 */
fun mergeChanges(
    changes: List<ClaimMark>,
    startMs: Long,
    endMs: Long,
    widthPx: Float,
    gapPx: Float,
): List<ChangeDot> {
    if (changes.isEmpty() || widthPx <= 0f) return emptyList()
    val span = (endMs - startMs).coerceAtLeast(1).toDouble()
    val xOf = { ms: Long -> (widthPx * ((ms - startMs) / span)).toFloat().coerceIn(0f, widthPx) }
    val dots = ArrayList<ChangeDot>()
    var first = 0
    while (first < changes.size) {
        val x0 = xOf(changes[first].ms)
        var last = first
        // Joining moves the dot on (never back), so the gap to the dot before only grows
        while (last + 1 < changes.size && xOf(changes[last + 1].ms) - (x0 + xOf(changes[last].ms)) / 2 < gapPx) last++
        val group = changes.subList(first, last + 1)
        val newest = group.last()
        dots +=
            ChangeDot(
                x = (x0 + xOf(newest.ms)) / 2,
                count = group.size,
                colorIndex = newest.colorIndex.takeIf { group.all { it.playerId == newest.playerId } },
                ring = group.any { it.takenFromMe },
            )
        first = last + 1
    }
    return dots
}

/**
 * Previous change: the latest minute before the minute of [atMs] a claim shows from (claims in order, [indexAt]
 * counting those at or before a time, [timeAt] their minute); null when none is before.
 */
fun changeBefore(
    atMs: Long,
    indexAt: (Long) -> Int,
    timeAt: (Int) -> Long,
): Long? {
    val i = indexAt(floorMinute(atMs) - 1)
    return if (i == 0) null else timeAt(i - 1)
}

/** Next change: the first minute after the minute of [atMs] a claim (of [size]) shows from; null when none is after. */
fun changeAfter(
    atMs: Long,
    size: Int,
    indexAt: (Long) -> Int,
    timeAt: (Int) -> Long,
): Long? {
    val i = indexAt(atMs)
    return if (i >= size) null else timeAt(i)
}

/**
 * The claim reached moving the time shown from [fromMs] to [toMs] (claims as in [changeBefore]): forward the newest
 * claim that came in; else the claim landed on (shown from the minute of [toMs]); else, going back past claims, the
 * one taken back last (nearest to [toMs]). Null when no claim was passed or landed on.
 */
fun claimReached(
    fromMs: Long,
    toMs: Long,
    indexAt: (Long) -> Int,
    timeAt: (Int) -> Long,
): Int? {
    val a = indexAt(fromMs)
    val b = indexAt(toMs)
    return when {
        b > a -> b - 1
        floorMinute(fromMs) == floorMinute(toMs) -> null
        b > 0 && timeAt(b - 1) == floorMinute(toMs) -> b - 1
        b < a -> b
        else -> null
    }
}
