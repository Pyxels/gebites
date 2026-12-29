package de.gebites.core.imports

import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.haversineM
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The pure checks before an import is taken, shared by the app (before it saves the run) and the server (the GPX
 * preview of the web app): whether it looks like a ride, whether one of the player's runs covers the same time, and
 * whether one is the same activity, imported another way.
 */
object RunChecks {
    /** Above this median moving speed an import looks like a ride (decision: about 20 km/h). */
    const val FAST_KMH = 20.0

    /** Slower steps are standing or GPS drift, not moving: they do not count. */
    const val MOVING_MPS = 1.0

    /** A step longer than this is a gap or a pause, not moving: it does not count. */
    const val MAX_STEP_MS = 60_000L

    /**
     * The part of a time window two runs have to share to count as the same run: of the shorter of the two for the
     * question asked by hand ([overlappingRun]), of the import's own for the automatic import ([coveringRun]).
     */
    const val MIN_OVERLAP = 0.5

    /** Two imports whose starts and ends each lie at most this far apart are the same activity ([sameImport]). */
    const val SAME_IMPORT_MS = 5_000L

    private const val MPS_TO_KMH = 3.6
    private const val MS_PER_S = 1_000.0

    /** The median moving speed of [run] in km/h, rounded, when it is above [FAST_KMH]; else null. */
    fun fastKmh(run: RecordedRun): Int? {
        val mps = medianMovingSpeedMps(run) ?: return null
        val kmh = mps * MPS_TO_KMH
        return if (kmh > FAST_KMH) kmh.roundToInt() else null
    }

    /**
     * The median speed of [run] while moving, weighted by time (so a dense stretch of fixes counts as long as it
     * lasted, not by its number of points), or null without a moving step. Robust against pauses: steps across a segment
     * break, steps longer than [MAX_STEP_MS] and steps slower than [MOVING_MPS] are left out; a few wild fixes move a
     * median little.
     */
    fun medianMovingSpeedMps(run: RecordedRun): Double? {
        val starts = run.segmentStarts.toHashSet()
        val steps = ArrayList<Pair<Double, Long>>()
        for (i in 1 until run.points.size) {
            if (i in starts) continue
            val a = run.points[i - 1]
            val b = run.points[i]
            val dt = b.tMs - a.tMs
            if (dt <= 0 || dt > MAX_STEP_MS) continue
            val speed = haversineM(a, b) / (dt / MS_PER_S)
            if (speed >= MOVING_MPS) steps += speed to dt
        }
        if (steps.isEmpty()) return null
        steps.sortBy { it.first }
        val half = steps.sumOf { it.second } / 2.0
        var sum = 0L
        for ((speed, dt) in steps) {
            sum += dt
            if (sum >= half) return speed
        }
        return steps.last().first
    }

    /**
     * The rule of the question asked by hand: the run of [mine] (another id) whose time window overlaps [run]'s by at
     * least [MIN_OVERLAP] of the shorter of the two, the one with the most overlap; null when none does. A short run
     * inside a long one counts, whichever of the two is the import.
     */
    fun <T : RunInfo> overlappingRun(
        run: RunInfo,
        mine: List<T>,
    ): T? =
        mine
            .filter { it.id != run.id }
            .mapNotNull { other ->
                val overlap = overlapMs(run, other)
                val shorter = minOf(run.endedAtMs - run.startedAtMs, other.endedAtMs - other.startedAtMs)
                if (overlap > 0 && shorter > 0 && overlap >= MIN_OVERLAP * shorter) other to overlap else null
            }.maxByOrNull { it.second }
            ?.first

    /**
     * The rule of the automatic import: the run of [mine] (another id) whose time window covers at least [MIN_OVERLAP]
     * of [run]'s own, so the phone really recorded that run; the one covering the most, null when none does. Unlike
     * [overlappingRun], a short run on the phone inside a long import does not count (a recording started and stopped
     * again, or one that died early, to rely on the watch); a run on the phone much longer than the import inside it
     * does.
     */
    fun <T : RunInfo> coveringRun(
        run: RunInfo,
        mine: List<T>,
    ): T? {
        val own = run.endedAtMs - run.startedAtMs
        if (own <= 0) return null
        return mine
            .filter { it.id != run.id }
            .mapNotNull { other ->
                val overlap = overlapMs(run, other)
                if (overlap > 0 && overlap >= MIN_OVERLAP * own) other to overlap else null
            }.maxByOrNull { it.second }
            ?.first
    }

    /**
     * The run of [mine] (another id) that is the same activity as [run], imported another way (Garmin and a GPX file,
     * say): both [RunInfo.imported], their starts and their ends each within [SAME_IMPORT_MS]; the closest one, null
     * when there is none. A run recorded by the phone never counts, since the watch's track of it may be wanted, and
     * neither does a run without a duration.
     */
    fun <T : RunInfo> sameImport(
        run: RunInfo,
        mine: List<T>,
    ): T? {
        if (!run.imported || run.durationMs <= 0) return null
        return mine
            .filter { it.id != run.id && it.imported && it.durationMs > 0 }
            .mapNotNull { other ->
                val start = abs(run.startedAtMs - other.startedAtMs)
                val end = abs(run.endedAtMs - other.endedAtMs)
                if (start <= SAME_IMPORT_MS && end <= SAME_IMPORT_MS) other to start + end else null
            }.minByOrNull { it.second }
            ?.first
    }

    /** How long the time windows of [a] and [b] overlap, in ms; zero or less when they do not. */
    private fun overlapMs(
        a: RunInfo,
        b: RunInfo,
    ): Long = minOf(a.endedAtMs, b.endedAtMs) - maxOf(a.startedAtMs, b.startedAtMs)
}
