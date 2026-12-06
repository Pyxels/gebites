package de.gebites.core.track

import de.gebites.core.TrackPoint
import de.gebites.core.haversineM

/**
 * Streaming GPS clean-up: keeps a point or drops it, judged against the last kept point only. Because the decision
 * depends on nothing but (last kept, point), filtering is idempotent: filtering already filtered points keeps them
 * all. So the recorder can filter before storing and [de.gebites.core.loop.LoopDetector] can filter again (raw old
 * runs, imports, the server's input) without changing stored runs. Rules, in order:
 * - accuracy worse than [MAX_ACCURACY_M] is dropped; an unknown accuracy (imports) passes;
 * - the first point (of a segment, after [reset]) is kept;
 * - closer than [MIN_STEP_M] to the last kept point is dropped (standing still, jitter);
 * - faster than [MAX_SPEED_MPS] within [SPEED_WINDOW_MS] is a spike and dropped. Over a longer gap (a tunnel) or with
 *   a time that does not increase (non-monotonic GNSS time) the speed is not judged, so one outlier cannot block the
 *   rest of a run.
 *
 * [breaksGap] does not drop a point; [RunTrack] starts a new segment there.
 */
class TrackFilter {
    /** The last kept point, null at the start of a segment. */
    var lastKept: TrackPoint? = null
        private set

    /** Whether [p] is kept; a kept point becomes [lastKept]. */
    fun accept(p: TrackPoint): Boolean {
        if (!keeps(lastKept, p)) return false
        lastKept = p
        return true
    }

    /** A new segment starts (resume after a pause): its first good point is kept whatever came before. */
    fun reset() {
        lastKept = null
    }

    companion object {
        /** Fixes less accurate than this (metres) are dropped. Urban fixes often show 20 to 30 m. */
        const val MAX_ACCURACY_M = 30f

        /** Faster than this (m/s, 43 km/h) on foot is a GPS spike. */
        const val MAX_SPEED_MPS = 12.0

        /** The speed is only judged for points at most this far apart in time. */
        const val SPEED_WINDOW_MS = 30_000L

        /** Points closer than this (metres) to the last kept one add nothing but noise. */
        const val MIN_STEP_M = 3.0

        /** A gap longer than [SPEED_WINDOW_MS] faster than this on average (m/s, 25 km/h) was not run. */
        const val GAP_BREAK_SPEED_MPS = 7.0

        /**
         * Whether the gap from the kept point [last] to the kept point [p] needs a new segment: longer than
         * [SPEED_WINDOW_MS] (shorter gaps are judged by the speed filter) and faster than [GAP_BREAK_SPEED_MPS] on
         * average, a vehicle rather than a tunnel. A time that does not increase is not judged.
         */
        fun breaksGap(
            last: TrackPoint,
            p: TrackPoint,
        ): Boolean {
            if (p.tMs <= last.tMs) return false
            val dt = p.tMs - last.tMs
            return dt > SPEED_WINDOW_MS && haversineM(last, p) * 1000.0 / dt > GAP_BREAK_SPEED_MPS
        }

        /** Whether [p] is kept after [last] (null: first point of a segment). */
        fun keeps(
            last: TrackPoint?,
            p: TrackPoint,
        ): Boolean {
            val acc = p.acc
            if (acc != null && !(acc <= MAX_ACCURACY_M)) return false
            if (last == null) return true
            val d = haversineM(last, p)
            if (d < MIN_STEP_M) return false
            // Compared before subtracting, so extreme times cannot wrap into the window
            if (p.tMs > last.tMs) {
                val dt = p.tMs - last.tMs
                if (dt in 1..SPEED_WINDOW_MS && d * 1000.0 / dt > MAX_SPEED_MPS) return false
            }
            return true
        }

        /**
         * [points] filtered, with a reset at every index in [segmentStarts]; returns the kept points and the indices
         * (into them) where segments 2..n start, empty segments left out, gap breaks ([breaksGap]) added.
         */
        fun filter(
            points: List<TrackPoint>,
            segmentStarts: List<Int> = emptyList(),
        ): Filtered {
            val track = RunTrack(tracker = null)
            val kept = ArrayList<TrackPoint>(points.size)
            track.replay(points, segmentStarts) { p, added -> if (added.kept) kept += p }
            return Filtered(kept, track.segmentStarts.toList())
        }
    }
}

/** Filtered points and the indices into them where segments 2..n start. */
data class Filtered(
    val points: List<TrackPoint>,
    val segmentStarts: List<Int>,
)
