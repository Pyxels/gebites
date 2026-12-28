package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.core.story.historyMarksOf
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

/** A run as the slider draws it: from when ([ms]) it claimed [m2] of land, who ran it and whether it took land from me. */
@Immutable
data class SkylineRun(
    val ms: Long,
    val m2: Double,
    val runners: List<String>,
    val takesFromMe: Boolean = false,
)

/**
 * One bar on the slider track, [x] px from the track's start: [count] runs merged, together [m2] of land, in the
 * colours of [players] from the most land to the least (a tie: the later first; runners of one run share its land);
 * [lost] when one of them took land from me.
 */
@Immutable
data class SkylineBar(
    val x: Float,
    val count: Int,
    val m2: Double,
    val players: List<String>,
    val lost: Boolean = false,
)

/** The most colours a bar is split into. */
private const val MAX_BAR_PLAYERS = 3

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
        ClaimMark(it.ms, it.playerId, owner.colorIndex, it.takenFromMe)
    }

/**
 * The bars for [runs] (in time order) on a track [widthPx] wide from [startMs] to [endMs]: a bar sits midway between
 * its first and last run, and a run closer than [gapPx] to the bar before (where it is drawn) joins it. So no two bars
 * are closer than [gapPx]. Pure.
 */
fun skyline(
    runs: List<SkylineRun>,
    startMs: Long,
    endMs: Long,
    widthPx: Float,
    gapPx: Float,
): List<SkylineBar> {
    if (runs.isEmpty() || widthPx <= 0f) return emptyList()
    val span = (endMs - startMs).coerceAtLeast(1).toDouble()
    val xOf = { ms: Long -> (widthPx * ((ms - startMs) / span)).toFloat().coerceIn(0f, widthPx) }
    val bars = ArrayList<SkylineBar>()
    var first = 0
    while (first < runs.size) {
        val x0 = xOf(runs[first].ms)
        var last = first
        // Joining moves the bar on (never back), so the gap to the bar before only grows
        while (last + 1 < runs.size && xOf(runs[last + 1].ms) - (x0 + xOf(runs[last].ms)) / 2 < gapPx) last++
        val group = runs.subList(first, last + 1)
        bars +=
            SkylineBar(
                x = (x0 + xOf(group.last().ms)) / 2,
                count = group.size,
                m2 = group.sumOf { it.m2 },
                players = leadingPlayers(group),
                lost = group.any { it.takesFromMe },
            )
        first = last + 1
    }
    return bars
}

/** The players of [group] with the most land in it, at most [MAX_BAR_PLAYERS], a tie to the one who ran last. */
private fun leadingPlayers(group: List<SkylineRun>): List<String> {
    // In the order they come, so a full tie is stable too
    val land = LinkedHashMap<String, Double>()
    val lastRun = HashMap<String, Int>()
    group.forEachIndexed { i, run ->
        for (id in run.runners) {
            land.merge(id, run.m2 / run.runners.size, Double::plus)
            lastRun[id] = i
        }
    }
    return land.keys
        .sortedWith(compareByDescending<String> { land.getValue(it) }.thenByDescending { lastRun.getValue(it) })
        .take(MAX_BAR_PLAYERS)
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
