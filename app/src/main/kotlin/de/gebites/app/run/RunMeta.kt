package de.gebites.app.run

import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import kotlinx.serialization.Serializable

/** The box around a run's points, in degrees. */
@Serializable
data class RunBounds(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
)

/**
 * A saved run without its points: what the lists, the statuses and the home map need of every run, small enough to
 * keep for all of them (see [RunIndex]). Besides the run's own facts ([RunInfo]) it has what was worked out from the
 * points when its file was read: how many there are ([pointCount]) in how many stretches between pauses
 * ([segmentCount]), the box around them ([bounds], null without points), where the run ended ([endLon] and [endLat],
 * null without points), and its [line] as the home map draws it ([DisplayLine.encoded]). The points themselves stay
 * in the run file and are read when something needs them ([RunStore.load]).
 */
@Serializable
data class RunMeta(
    override val id: String,
    override val startedAtMs: Long,
    override val endedAtMs: Long,
    override val distanceM: Double,
    override val pausedMs: Long = 0,
    override val imported: Boolean = false,
    override val source: String? = null,
    override val sourceKey: String? = null,
    val pointCount: Int = 0,
    val segmentCount: Int = 0,
    val bounds: RunBounds? = null,
    val endLon: Double? = null,
    val endLat: Double? = null,
    val line: List<String> = emptyList(),
) : RunInfo {
    companion object {
        /**
         * The meta of [run] as it was read ([RunStore] reads an import with its pauses, see
         * [RecordedRun.withImportPauses], so the numbers here are the ones the full run shows). It looks at every
         * point and simplifies the line: about as costly as reading the run, so only when its file is new or changed.
         */
        fun of(run: RecordedRun): RunMeta {
            val points = run.points
            val last = points.lastOrNull()
            val resumes =
                run.segmentStarts
                    .filter { it in 1 until points.size }
                    .distinct()
                    .size
            return RunMeta(
                id = run.id,
                startedAtMs = run.startedAtMs,
                endedAtMs = run.endedAtMs,
                distanceM = run.distanceM,
                pausedMs = run.pausedMs,
                imported = run.imported,
                source = run.source,
                sourceKey = run.sourceKey,
                pointCount = points.size,
                segmentCount = if (points.isEmpty()) 0 else resumes + 1,
                bounds =
                    last?.let {
                        RunBounds(
                            west = points.minOf { it.lon },
                            south = points.minOf { it.lat },
                            east = points.maxOf { it.lon },
                            north = points.maxOf { it.lat },
                        )
                    },
                endLon = last?.lon,
                endLat = last?.lat,
                line = DisplayLine.of(run).encoded(),
            )
        }
    }
}
