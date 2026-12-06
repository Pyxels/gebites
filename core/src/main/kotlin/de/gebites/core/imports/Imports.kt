package de.gebites.core.imports

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.pathLengthM
import java.security.MessageDigest
import java.util.UUID

/** What became of an imported track. */
sealed interface ImportOutcome {
    data class Ok(
        val run: RecordedRun,
    ) : ImportOutcome

    /** It ended 24 hours ago or earlier: it may not claim (rule 8). */
    data class Stale(
        val endedAtMs: Long,
    ) : ImportOutcome

    /** Its times lie in the future, beyond the allowed clock skew. */
    data class FromFuture(
        val endedAtMs: Long,
    ) : ImportOutcome

    data object TooFewPoints : ImportOutcome

    /** More than [ApiLimits.MAX_POINTS]. */
    data object TooManyPoints : ImportOutcome

    /** The server would refuse it as `bad_run`: beyond [ApiLimits.MAX_RUN_LAT] or wider than [ApiLimits.MAX_RUN_SPAN_DEG]. */
    data object OutOfRange : ImportOutcome

    /** It lasts longer than [ApiLimits.MAX_RUN_DURATION_MS] (start to end). */
    data object TooLong : ImportOutcome
}

/** Rules for imported runs (rule 8), shared by the app (before saving) and the server (on upload). */
object Imports {
    /** An import must have ended less than this before it is uploaded. */
    const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    /** How far in the future an end time may lie (clocks of watches and phones drift). */
    const val FUTURE_SKEW_MS = 5 * 60 * 1000L

    const val SOURCE_GPX = "gpx"
    const val SOURCE_HEALTH_CONNECT = "health_connect"

    /** Run id kinds for [runId]. */
    const val KIND_GPX = "gpx"
    const val KIND_HEALTH_CONNECT = "hc"

    /**
     * Whether a run ending at [endedAtMs] may still claim at [nowMs]. Exactly 24 hours is stale. No subtraction of
     * [endedAtMs]: a time near [Long.MIN_VALUE] would wrap around.
     */
    fun isFresh(
        endedAtMs: Long,
        nowMs: Long,
    ): Boolean = endedAtMs > nowMs - MAX_AGE_MS && endedAtMs <= nowMs + FUTURE_SKEW_MS

    /**
     * A deterministic run id: importing the same file (or session) again gives the same id, so the run file is
     * overwritten and the server answers idempotently. The player is part of it, so friends importing one shared
     * file get different ids (no `run_conflict`).
     */
    fun runId(
        kind: String,
        playerId: String,
        key: String,
    ): String = UUID.nameUUIDFromBytes("$kind:$playerId:$key".toByteArray(Charsets.UTF_8)).toString()

    /** SHA-256 of [bytes] as lower-case hex: the key of a GPX file. */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * A run from imported [segments] (concatenated in order), checked against the rules: enough points, not too many,
     * within the server's range, and fresh at [nowMs].
     */
    fun buildRun(
        id: String,
        segments: List<List<TrackPoint>>,
        source: String,
        nowMs: Long,
    ): ImportOutcome {
        val points = segments.flatten()
        if (points.size < 2) return ImportOutcome.TooFewPoints
        if (points.size > ApiLimits.MAX_POINTS) return ImportOutcome.TooManyPoints
        val maxLat = ApiLimits.MAX_RUN_LAT
        val span = ApiLimits.MAX_RUN_SPAN_DEG
        if (points.any { it.lat !in -maxLat..maxLat } ||
            points.maxOf { it.lat } - points.minOf { it.lat } > span ||
            points.maxOf { it.lon } - points.minOf { it.lon } > span
        ) {
            return ImportOutcome.OutOfRange
        }
        val startedAtMs = points.minOf { it.tMs }
        val endedAtMs = points.maxOf { it.tMs }
        if (endedAtMs > nowMs + FUTURE_SKEW_MS) return ImportOutcome.FromFuture(endedAtMs)
        if (!isFresh(endedAtMs, nowMs)) return ImportOutcome.Stale(endedAtMs)
        // endedAtMs is fresh here, so this cannot wrap
        if (startedAtMs < endedAtMs - ApiLimits.MAX_RUN_DURATION_MS) return ImportOutcome.TooLong
        return ImportOutcome.Ok(
            RecordedRun(
                id = id,
                startedAtMs = startedAtMs,
                endedAtMs = endedAtMs,
                distanceM = pathLengthM(points),
                points = points,
                imported = true,
                source = source,
            ),
        )
    }
}
