package de.gebites.core.loop

import de.gebites.core.TrackPoint
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.track.RunTrack
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/**
 * A run replayed for closing by hand (rule 21): its own [loops], the [line] back to its start (null: it ends at its
 * start) and the [closingLoops] that line closes. Indices of [closingLoops] count the virtual points of the line
 * after the real ones, so they can lie beyond the run's points.
 */
class RunClosing(
    val loops: List<Loop>,
    val line: ClosingLine?,
    val closingLoops: List<Loop>,
)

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
     * [RunClosing.closingLoops] minus [claim], parts under [LoopTracker.MIN_AREA_M2] dropped (slivers where the two
     * boundaries meet), so it is [Geo.EMPTY] or at least that large.
     */
    fun addedLand(
        closing: RunClosing,
        claim: MultiPolygon,
    ): MultiPolygon {
        if (closing.closingLoops.isEmpty()) return Geo.EMPTY
        val union = Geo.unionAll(closing.closingLoops.map { it.geometry })
        val rest = if (claim.isEmpty) union else Geo.difference(union, claim)
        val parts =
            (0 until rest.numGeometries)
                .map { rest.getGeometryN(it) as Polygon }
                .filter { Areas.m2(it) >= LoopTracker.MIN_AREA_M2 }
        if (parts.isEmpty()) return Geo.EMPTY
        return Geo.FACTORY.createMultiPolygon(parts.toTypedArray())
    }
}
