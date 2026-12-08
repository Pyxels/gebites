package de.gebites.app.imports

import de.gebites.core.RecordedRun
import de.gebites.core.haversineM
import kotlin.math.roundToInt

/** Something an import asks about before it saves the run; the player may import anyway. */
sealed interface ImportWarning {
    /** Faster than running: maybe a ride. [kmh] is the median moving speed, rounded. */
    data class Fast(
        val kmh: Int,
    ) : ImportWarning

    /** A run of mine on this phone, started at [startedAtMs], covers the same time: maybe the same run twice. */
    data class Duplicate(
        val startedAtMs: Long,
    ) : ImportWarning

    /** The player deleted the run of this file, session or activity: imported again, it is a new run. */
    data object DeletedBefore : ImportWarning
}

/** The checks before an import is saved (all pure). */
object ImportChecks {
    /** Above this median moving speed an import looks like a ride (decision: about 20 km/h). */
    const val FAST_KMH = 20.0

    /** Slower steps are standing or GPS drift, not moving: they do not count. */
    const val MOVING_MPS = 1.0

    /** A step longer than this is a gap or a pause, not moving: it does not count. */
    const val MAX_STEP_MS = 60_000L

    /** Runs overlap when their time windows share at least this part of the shorter one. */
    const val MIN_OVERLAP = 0.5

    private const val MPS_TO_KMH = 3.6

    /** The warnings for [run] before it is saved, given the runs on this phone ([mine]): fast first, then duplicate. */
    fun warnings(
        run: RecordedRun,
        mine: List<RecordedRun>,
    ): List<ImportWarning> =
        listOfNotNull(
            fastKmh(run)?.let { ImportWarning.Fast(it) },
            overlappingRun(run, mine)?.let { ImportWarning.Duplicate(it.startedAtMs) },
        )

    /** The median moving speed of [run] in km/h, rounded, when it is above [FAST_KMH]; else null. */
    fun fastKmh(run: RecordedRun): Int? {
        val mps = medianMovingSpeedMps(run) ?: return null
        val kmh = mps * MPS_TO_KMH
        return if (kmh > FAST_KMH) kmh.roundToInt() else null
    }

    /**
     * The median speed of [run] while moving, weighted by time (so a dense stretch of fixes counts as long as it lasted,
     * not by its number of points), or null without a moving step. Robust against pauses: steps across a segment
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
     * The run of [mine] (another id) whose time window overlaps [run]'s by at least [MIN_OVERLAP] of the shorter of the
     * two, the one with the most overlap; null when none does.
     */
    fun overlappingRun(
        run: RecordedRun,
        mine: List<RecordedRun>,
    ): RecordedRun? =
        mine
            .filter { it.id != run.id }
            .mapNotNull { other ->
                val overlap = minOf(run.endedAtMs, other.endedAtMs) - maxOf(run.startedAtMs, other.startedAtMs)
                val shorter = minOf(run.endedAtMs - run.startedAtMs, other.endedAtMs - other.startedAtMs)
                if (overlap > 0 && shorter > 0 && overlap >= MIN_OVERLAP * shorter) other to overlap else null
            }.maxByOrNull { it.second }
            ?.first

    private const val MS_PER_S = 1_000.0
}
