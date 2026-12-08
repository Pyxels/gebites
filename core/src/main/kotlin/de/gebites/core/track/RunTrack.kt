package de.gebites.core.track

import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.loop.Loop
import de.gebites.core.loop.LoopTracker

/**
 * A run as it is recorded: [TrackFilter] plus [LoopTracker], with pauses. The recorder (live), the restore after
 * process death and [de.gebites.core.loop.LoopDetector] (final, server) all feed points through this one class, so
 * their results are equal by construction. Indices (loops, [segmentStarts]) refer to the kept points.
 *
 * Besides pauses, a gap between two kept points that would need more than running speed
 * ([TrackFilter.breaksGap], a tram ride after the process died) starts a new segment too, so no line and no loop
 * bridges it. It is decided from the two points alone and only while fewer than [ApiLimits.MAX_SEGMENTS] segment
 * starts exist; a replay with the resulting [segmentStarts] (the server's) therefore makes the same breaks.
 */
class RunTrack(
    /** Null: filtering only. */
    tracker: LoopTracker? = LoopTracker(),
    /**
     * Null (the default, final detection): an exception of the tracker goes to the caller. Else the live preview's
     * guard: a tracker that throws (geometry JTS cannot handle) is dropped and this is called once; the point stays
     * kept, and filtering and segments go on as before, so the recording does too, only without loops.
     */
    private val onTrackerFailed: ((RuntimeException) -> Unit)? = null,
) {
    /** The loop detection; null for filtering only, or after it failed (see [onTrackerFailed]). */
    var tracker: LoopTracker? = tracker
        private set
    private val filter = TrackFilter()
    private var pendingBreak = false

    /** A [breakSegment] waits for the next kept point (it adds a segment start then, unless nothing was kept yet). */
    val breakPending: Boolean get() = pendingBreak && size > 0
    private val starts = ArrayList<Int>()

    /** How many points were kept. */
    var size = 0
        private set

    /** Indices of the kept points where segments 2..n start: strictly increasing, within 1 until [size]. */
    val segmentStarts: List<Int> get() = starts

    /** The result of [add]: whether the point was kept, and the loop it closed. */
    data class Added(
        val kept: Boolean,
        val loop: Loop?,
    )

    /** Adds the next raw point. */
    fun add(p: TrackPoint): Added {
        val previous = filter.lastKept
        if (!filter.accept(p)) return DROPPED
        // Over the cap the gap stays bridged: the server refuses more segment starts
        val gap = previous != null && starts.size < ApiLimits.MAX_SEGMENTS && TrackFilter.breaksGap(previous, p)
        var breakTracker = false
        if (pendingBreak || gap) {
            pendingBreak = false
            // A pause before the first point splits nothing
            if (size > 0) {
                starts += size
                breakTracker = true
            }
        }
        // Kept from here on, whatever the tracker does
        size++
        val loop = track(p, breakTracker)
        return if (loop == null) KEPT else Added(true, loop)
    }

    /** Feeds the kept [p] to the tracker (after a segment break when [breakFirst]); see [onTrackerFailed]. */
    private fun track(
        p: TrackPoint,
        breakFirst: Boolean,
    ): Loop? {
        val t = tracker ?: return null
        val failed = onTrackerFailed
        if (failed == null) {
            if (breakFirst) t.breakSegment()
            return t.add(p)
        }
        return try {
            if (breakFirst) t.breakSegment()
            t.add(p)
        } catch (e: RuntimeException) {
            tracker = null
            failed(e)
            null
        }
    }

    /**
     * A pause ended: the next kept point starts a new segment. No loop closes across the pause unless that point lies
     * within [LoopTracker.closeM] of the last one, and the filter starts over (the first good point after it is kept
     * however far away it is).
     */
    fun breakSegment() {
        filter.reset()
        pendingBreak = true
    }

    /** Feeds [points] with a [breakSegment] before every index in [segmentStarts] (ascending; others ignored). */
    fun replay(
        points: List<TrackPoint>,
        segmentStarts: List<Int>,
        each: (TrackPoint, Added) -> Unit = { _, _ -> },
    ) {
        var s = 0
        for ((k, p) in points.withIndex()) {
            while (s < segmentStarts.size && segmentStarts[s] < k) s++
            if (s < segmentStarts.size && segmentStarts[s] == k) breakSegment()
            each(p, add(p))
        }
    }

    private companion object {
        val DROPPED = Added(false, null)
        val KEPT = Added(true, null)
    }
}
