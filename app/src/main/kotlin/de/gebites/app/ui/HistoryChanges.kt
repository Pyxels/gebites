package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.story.historyMarksOf
import de.gebites.core.territory.WorldHistory

/**
 * A claim as a change on the history slider: the minute it shows from ([ms]), its claimer ([playerId], drawn in
 * [colorIndex]), whether it took land from me ([takenFromMe]) and whether it is mine ([mine]).
 */
@Immutable
data class ClaimMark(
    val ms: Long,
    val playerId: String,
    val colorIndex: Int,
    val takenFromMe: Boolean,
    val mine: Boolean = false,
)

/**
 * One bar on the slider track, [x] px from the track's start: the [count] claims within a bar's room of each other
 * merged. [colorIndex] is the colour of the player with the most of them (the newest such claim's on a tie);
 * [otherColorIndex] the runner-up's when they are of several players, so the bar shows both; [lost] when one of them
 * took land from me; [mine] when one of them is mine (a full height bar).
 */
@Immutable
data class ChangeBar(
    val x: Float,
    val count: Int,
    val colorIndex: Int,
    val otherColorIndex: Int? = null,
    val lost: Boolean = false,
    val mine: Boolean = false,
)

/**
 * The claim reached in history: number [index] of [history] (see [claimReached]). Only a move makes one, with a new
 * [id], so reaching the same claim again outlines it again, and nothing else (showing it again) does. [picked] in
 * Recent runs, the map goes there too; any other move leaves the camera.
 */
class ReachedClaim(
    val id: Long,
    val history: WorldHistory,
    val index: Int,
    val picked: Boolean = false,
)

/**
 * A [ReachedClaim] as the map outlines it for a moment: the claim's land in its claimer's colour as GeoJSON ([json],
 * see [outlineFeatures]), held [holdMs] before it fades. The same reach ([id]) is the same outline however often it
 * is made again; the map plays each id once. The land of an aging step shows the same way (see [AgingFocus]).
 * One that is [held] stays until the map gets another or none, and shows again after another screen.
 * With [bounds] (west, south, east, north; a run picked in Recent runs) the camera frames them, once per id too.
 */
@Immutable
class HistoryOutline(
    val id: Long,
    val json: String,
    val holdMs: Long = OUTLINE_HOLD_MS,
    val bounds: List<Double>? = null,
    val held: Boolean = false,
) {
    override fun equals(other: Any?): Boolean = other is HistoryOutline && other.id == id

    override fun hashCode(): Int = id.hashCode()
}

/** How long the claim reached in history shows outlined before it fades. */
const val OUTLINE_HOLD_MS = 1_000L

/** Every claim of the history of [state] in order as a [ClaimMark], drawn by [owners]. Off the main thread. */
fun historyChanges(
    state: ClaimState,
    owners: Owners,
): List<ClaimMark> =
    historyMarksOf(state, owners.meId).map {
        val owner = owners.resolve(it.playerId)
        ClaimMark(it.ms, it.playerId, owner.colorIndex, it.takenFromMe, owner.isMe)
    }

/**
 * The bars for [changes] (in time order) on a track [widthPx] wide from [startMs] to [endMs]: a bar sits midway
 * between its first and last claim, and a claim closer than [gapPx] to the bar before (where it is drawn) joins it.
 * So no two bars are closer than [gapPx] (a bar with its loss mark, as wide as they get). Pure.
 */
fun mergeChanges(
    changes: List<ClaimMark>,
    startMs: Long,
    endMs: Long,
    widthPx: Float,
    gapPx: Float,
): List<ChangeBar> {
    if (changes.isEmpty() || widthPx <= 0f) return emptyList()
    val span = (endMs - startMs).coerceAtLeast(1).toDouble()
    val xOf = { ms: Long -> (widthPx * ((ms - startMs) / span)).toFloat().coerceIn(0f, widthPx) }
    val bars = ArrayList<ChangeBar>()
    var first = 0
    while (first < changes.size) {
        val x0 = xOf(changes[first].ms)
        var last = first
        // Joining moves the bar on (never back), so the gap to the bar before only grows
        while (last + 1 < changes.size && xOf(changes[last + 1].ms) - (x0 + xOf(changes[last].ms)) / 2 < gapPx) last++
        val group = changes.subList(first, last + 1)
        val (top, second) = leadingPlayers(group)
        bars +=
            ChangeBar(
                x = (x0 + xOf(group.last().ms)) / 2,
                count = group.size,
                colorIndex = top.colorIndex,
                otherColorIndex = second?.colorIndex,
                lost = group.any { it.takenFromMe },
                mine = group.any { it.mine },
            )
        first = last + 1
    }
    return bars
}

/**
 * The newest claim of the player with the most claims in [group] and of the runner-up (null for one player only);
 * a tie goes to the player who claimed last.
 */
private fun leadingPlayers(group: List<ClaimMark>): Pair<ClaimMark, ClaimMark?> {
    val ranked =
        group
            .withIndex()
            .groupBy { it.value.playerId }
            .values
            .sortedWith(
                compareByDescending<List<IndexedValue<ClaimMark>>> { it.size }.thenByDescending { it.last().index },
            ).map { it.last().value }
    return ranked[0] to ranked.getOrNull(1)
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
