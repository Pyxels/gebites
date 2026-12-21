package de.gebites.core.story

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.loop.LoopTracker
import de.gebites.core.track.RunTrack
import org.locationtech.jts.geom.MultiPolygon

/** A run plays back in this long, however long it was (Look > Motion). */
const val PLAYBACK_MS = 2_500L

/** Land of a loop smaller than this is overlay dust and is left out. */
private const val DUST_M2 = 1.0

/**
 * One loop of a run's playback (Look > Motion): the dot closes it at track point [index] (as the run's points are
 * given, not only those the filter kept), at the number of points for the line back of a run closed by hand. Then its
 * [land] (the part of the run's land it adds) stamps in, in the runner's look.
 */
class PlaybackLand(
    val index: Int,
    val land: MultiPolygon,
)

/**
 * What a run's playback stamps in, loop by loop in the order the run closed them: [points] and [segmentStarts] are
 * replayed as the run was detected ([RunTrack]), then closed to its start when [closed] by hand (the line back's loops
 * close at its end). Each loop adds the part of [runLand] (the run's whole land, the land it moved by rule 33
 * included) not added before; what no loop added (rule 33 strips, a detection that differs from the stored claim)
 * goes with the last loop, so the loops' land is disjoint and together is [runLand]. They depend on the run alone.
 * Empty without points or land.
 */
fun playbackLandsOf(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    closed: Boolean,
    runLand: MultiPolygon,
): List<PlaybackLand> {
    if (points.isEmpty() || runLand.isEmpty) return emptyList()
    val closes = loopsClosed(points, segmentStarts, closed)
    // Each loop adds what it holds of the run's land beyond the loops before
    val added = ArrayList<Pair<Int, MultiPolygon>>()
    var sofar = Geo.EMPTY
    for ((index, geometry) in closes) {
        val own = Geo.intersection(geometry, runLand)
        val adds = if (sofar.isEmpty) own else Geo.difference(own, sofar)
        sofar = if (sofar.isEmpty) own else Geo.union(sofar, own)
        if (Areas.m2(adds) >= DUST_M2) added += index to adds
    }
    // What no loop added goes with the last one; without any, all of it at the end
    val rest = if (sofar.isEmpty) runLand else Geo.difference(runLand, sofar)
    if (Areas.m2(rest) >= DUST_M2) {
        val last = added.removeLastOrNull()
        added += if (last == null) points.size to rest else last.first to Geo.union(last.second, rest)
    }
    return added.map { (index, land) -> PlaybackLand(index, land) }
}

/** The loops of the run as it was detected, with the raw index of the point that closed each ([playbackLandsOf]). */
private fun loopsClosed(
    points: List<TrackPoint>,
    segmentStarts: List<Int>,
    closed: Boolean,
): List<Pair<Int, MultiPolygon>> {
    val tracker = LoopTracker()
    val out = ArrayList<Pair<Int, MultiPolygon>>()
    // Geometry JTS cannot handle: the loops found so far, the rest of the land at the end
    runCatching {
        var k = 0
        RunTrack(tracker).replay(points, segmentStarts) { _, added ->
            added.loop?.let { out += k to it.geometry }
            k++
        }
        if (closed) tracker.closeToStart().forEach { out += points.size to it.geometry }
    }
    return out
}
