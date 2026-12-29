package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Geo
import de.gebites.core.track.RunTrack
import org.locationtech.jts.geom.MultiPolygon

/**
 * A run replayed for closing by hand (rule 21): its own [loops], the [line] back to its start (null: it ends at its
 * start) and the [closingLoops] that line closes. Indices of [closingLoops] count the virtual points of the line
 * after the real ones, so they can lie beyond the run's points.
 */
class RunClosing(
    val loops: List<Loop>,
    val line: ClosingLine?,
    val closingLoops: List<Loop>,
) {
    /**
     * How many loops the line adds to the run's count ([LoopCount]): 0 when it only closes small ones beside others.
     * A run whose own loops were too thin to claim counted none, so its line back brings the first and theirs still
     * do not count.
     */
    val closingLoopCount: Int by lazy {
        when {
            closingLoops.isEmpty() -> 0
            LoopDetector.claimGeometry(loops).isEmpty -> LoopCount.of(closingLoops)
            else -> LoopCount.of(loops + closingLoops) - LoopCount.of(loops)
        }
    }
}

/** Closing a run's loop by hand (rule 21), the same answer on the phone (the offer) and the server (the claim). */
object LoopClosing {
    /**
     * Replays [points] through a [RunTrack] with a [LoopTracker] as [LoopDetector] does, then closes it to its start
     * ([LoopTracker.closeToStart]). One replay gives both the run's own loops and the closing ones.
     */
    fun of(
        points: List<TrackPoint>,
        segmentStarts: List<Int> = emptyList(),
    ): RunClosing {
        val tracker = LoopTracker()
        RunTrack(tracker).replay(points, segmentStarts)
        val loops = tracker.loops.toList()
        val line = tracker.closingLine()
        val closingLoops = tracker.closeToStart()
        return RunClosing(loops, line, closingLoops)
    }

    /**
     * The land closing adds beyond [claim] (the run's stored claim, [Geo.EMPTY] without one): the union of
     * [RunClosing.closingLoops] minus [claim], without its thin parts and the pieces under
     * [LoopTracker.MIN_AREA_M2] ([ClaimTrim]), so it is [Geo.EMPTY] or at least that large. The line's loops run along
     * the track, so they have thin parts as the run's own do (a detour out and back, slivers where the two boundaries
     * meet): those are no more claimed here than there.
     */
    fun addedLand(
        closing: RunClosing,
        claim: MultiPolygon,
    ): MultiPolygon {
        if (closing.closingLoops.isEmpty()) return Geo.EMPTY
        val union = Geo.unionAll(closing.closingLoops.map { it.geometry })
        return ClaimTrim.of(if (claim.isEmpty) union else Geo.difference(union, claim))
    }

    /**
     * Whether a run's closing [line] goes to its start: its end point lies in the run's first part (a pause resumed in
     * place keeps the start; one resumed away starts a new part, rule 2). [points] and [segmentStarts] are the run's,
     * as [of] replayed them (the tracker keeps the run's own points, the filter only drops some).
     */
    fun toRunStart(
        points: List<TrackPoint>,
        segmentStarts: List<Int>,
        line: ClosingLine,
    ): Boolean {
        val firstBreak = segmentStarts.firstOrNull() ?: return true
        val at = points.indexOfFirst { it === line.to }.takeIf { it >= 0 } ?: points.indexOf(line.to)
        return at in 0 until firstBreak
    }
}
