package de.gebites.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** The first line of the in-progress run log. */
@Serializable
data class RunLogHeader(
    val id: String,
    val startedAtMs: Long,
)

/** A completed pause of a run, by the phone's wall clock, or a stop by the times of its track ([stopsOf]). */
data class Pause(
    val fromMs: Long,
    val toMs: Long,
    /** How many points the run had when it began: its place in the track, whatever the clocks say. */
    val afterPoints: Int,
) {
    val lengthMs: Long get() = (toMs - fromMs).coerceAtLeast(0)

    /** The part of the pause before [endMs]. */
    fun lengthBeforeMs(endMs: Long): Long = (minOf(toMs, endMs) - fromMs).coerceAtLeast(0)
}

/** A pause or resume line of the run log: exactly one of the two times is set. */
@Serializable
data class RunLogEvent(
    val pausedAtMs: Long? = null,
    val resumedAtMs: Long? = null,
)

/**
 * Codec of the crash-safe in-progress run log: a [RunLogHeader] line, then one [TrackPoint] JSON object per line, with
 * [RunLogEvent] lines where the run was paused and resumed. The file is appended and flushed line by line, so after
 * process death it holds every fix up to a possibly truncated last line. Logs without events (M1 to M6) are one
 * segment.
 */
object RunLog {
    /** What a log holds after a restart. */
    data class Recovered(
        val header: RunLogHeader,
        val points: List<TrackPoint>,
        /** Indices into [points] where the run resumed (strictly increasing, within 1 until the point count). */
        val segmentStarts: List<Int> = emptyList(),
        /** Paused time of the completed pauses. */
        val pausedMs: Long = 0,
        /** The completed pauses, in order. */
        val pauses: List<Pause> = emptyList(),
        /** When the last event is a pause: the run is restored paused, since then. */
        val pausedAtMs: Long? = null,
        /** How many of the [points] came before that pause ([Pause.afterPoints]). */
        val pausedAfterPoints: Int = 0,
        /** Resumed after the last point: the next point starts a segment. */
        val breakPending: Boolean = false,
    )

    fun header(h: RunLogHeader): String = GebitesJson.encodeToString(RunLogHeader.serializer(), h)

    fun point(p: TrackPoint): String = GebitesJson.encodeToString(TrackPoint.serializer(), p)

    fun paused(atMs: Long): String =
        GebitesJson.encodeToString(RunLogEvent.serializer(), RunLogEvent(pausedAtMs = atMs))

    fun resumed(atMs: Long): String =
        GebitesJson.encodeToString(RunLogEvent.serializer(), RunLogEvent(resumedAtMs = atMs))

    /** Null when the header line is missing or broken; lines that do not decode are skipped. */
    fun parse(lines: Sequence<String>): Recovered? {
        val iterator = lines.iterator()
        if (!iterator.hasNext()) return null
        val header = decode(iterator.next(), RunLogHeader.serializer()) ?: return null
        val points = ArrayList<TrackPoint>()
        val starts = ArrayList<Int>()
        val pauses = ArrayList<Pause>()
        var pausedAt: Long? = null
        var pausedAfter = 0
        // Resumed, and no point since: the next point starts a segment (as RunTrack does live)
        var resumed = false
        while (iterator.hasNext()) {
            val line = iterator.next()
            if (line.isBlank()) continue
            // An event needs one of its fields: a point line never counts as an event (unknown keys are ignored)
            val event =
                decode(
                    line,
                    RunLogEvent.serializer(),
                )?.takeIf { it.pausedAtMs != null || it.resumedAtMs != null }
            if (event == null) {
                val p = decode(line, TrackPoint.serializer()) ?: continue
                // A pause before the first point splits nothing; several pauses without a point between are one
                if (resumed && points.isNotEmpty()) starts += points.size
                resumed = false
                points += p
                continue
            }
            val pause = event.pausedAtMs
            val resume = event.resumedAtMs
            if (pause != null) {
                if (pausedAt == null) {
                    pausedAt = pause
                    pausedAfter = points.size
                }
            } else if (resume != null && pausedAt != null) {
                pauses += Pause(pausedAt, resume, pausedAfter)
                pausedAt = null
                resumed = true
            }
        }
        return Recovered(
            header,
            points,
            starts,
            pauses.sumOf { it.lengthMs },
            pauses,
            pausedAt,
            pausedAfter,
            breakPending = resumed && points.isNotEmpty(),
        )
    }

    private fun <T> decode(
        line: String,
        serializer: KSerializer<T>,
    ): T? =
        try {
            GebitesJson.decodeFromString(serializer, line)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
}
