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

/**
 * Codec of the crash-safe in-progress run log: a [RunLogHeader] line, then one [TrackPoint] JSON object per line.
 * The file is appended and flushed fix by fix, so after process death it holds every fix up to a possibly
 * truncated last line.
 */
object RunLog {
    /** What a log holds after a restart. */
    data class Recovered(
        val header: RunLogHeader,
        val points: List<TrackPoint>,
    )

    fun header(h: RunLogHeader): String = GebitesJson.encodeToString(RunLogHeader.serializer(), h)

    fun point(p: TrackPoint): String = GebitesJson.encodeToString(TrackPoint.serializer(), p)

    /** Null when the header line is missing or broken; point lines that do not decode are skipped. */
    fun parse(lines: Sequence<String>): Recovered? {
        val iterator = lines.iterator()
        if (!iterator.hasNext()) return null
        val header = decode(iterator.next(), RunLogHeader.serializer()) ?: return null
        val points = ArrayList<TrackPoint>()
        while (iterator.hasNext()) {
            val line = iterator.next()
            if (line.isBlank()) continue
            decode(line, TrackPoint.serializer())?.let(points::add)
        }
        return Recovered(header, points)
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
