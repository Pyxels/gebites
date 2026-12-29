package de.gebites.core.loop

import de.gebites.core.TrackPoint
import org.locationtech.jts.geom.MultiPolygon

/**
 * How many loops a run is said to have closed (concept rule 2). Every accepted loop claims its land, but a detour
 * around a block or a wide turn closes a small one that nobody would call a loop, so only those that added at least
 * [MIN_ADDED_M2] to the run's land count, and a run with any loop has at least one. The same on phone and server.
 */
object LoopCount {
    /** The land a loop must add to the run's earlier loops to count, in m² (1 ha). */
    const val MIN_ADDED_M2 = 10_000.0

    /** The count of a run's [loops], in closing order; 0 only without any. */
    fun of(loops: List<Loop>): Int =
        if (loops.isEmpty()) 0 else loops.count { it.addedM2 >= MIN_ADDED_M2 }.coerceAtLeast(1)

    /**
     * The count of a run's [loops] with its [claim] ([LoopDetector.claimGeometry]): 0 when nothing of them was wide
     * enough to claim ([ClaimTrim]), as such a run closed no loop.
     */
    fun of(
        loops: List<Loop>,
        claim: MultiPolygon,
    ): Int = if (claim.isEmpty) 0 else of(loops)

    /**
     * The count of a run stored with [stored] loops, which may be all it closed (as counted before this rule): its
     * [points] replayed. Never more than [stored], and never 0 for a run that had loops, so what it says about the
     * run's claim stays true even when loops are found differently today. Throws what the detection throws.
     */
    fun recount(
        stored: Int,
        points: List<TrackPoint>,
        segmentStarts: List<Int>,
    ): Int = if (stored <= 1) stored else of(LoopDetector.detect(points, segmentStarts)).coerceIn(1, stored)
}
