package de.gebites.core.imports

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import de.gebites.core.api.ApiLimits
import de.gebites.core.pathLengthM
import de.gebites.core.track.TrackFilter
import de.gebites.core.trackPausedMs
import java.security.MessageDigest
import java.util.UUID

/** What became of an imported track. */
sealed interface ImportOutcome {
    data class Ok(
        val run: RecordedRun,
    ) : ImportOutcome

    /** It ended 7 days ago or earlier: it may not claim (rule 8). */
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

    /** More than [ApiLimits.MAX_SEGMENTS] segment starts. */
    data object TooManySegments : ImportOutcome

    /** The server would refuse it as `bad_run`: beyond [ApiLimits.MAX_RUN_LAT] or wider than [ApiLimits.MAX_RUN_SPAN_DEG]. */
    data object OutOfRange : ImportOutcome

    /** It lasts longer than [ApiLimits.MAX_RUN_DURATION_MS] (start to end). */
    data object TooLong : ImportOutcome
}

/** Rules for imported runs (rule 8), shared by the app (before saving) and the server (on upload). */
object Imports {
    /** An import must have ended less than this before it is uploaded. */
    const val MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L

    /** How far in the future an end time may lie (clocks of watches and phones drift). */
    const val FUTURE_SKEW_MS = 5 * 60 * 1000L

    const val SOURCE_GPX = "gpx"
    const val SOURCE_HEALTH_CONNECT = "health_connect"

    /** Fetched from Garmin Connect with the player's own Personal API key. */
    const val SOURCE_GARMIN = "garmin"

    /** Fetched by the server from Polar AccessLink for a player who connected their account. */
    const val SOURCE_POLAR = "polar"

    /** Run id kinds for [runId]. */
    const val KIND_GPX = "gpx"
    const val KIND_HEALTH_CONNECT = "hc"
    const val KIND_GARMIN = "garmin"
    const val KIND_POLAR = "polar"

    /**
     * Whether a run ending at [endedAtMs] may still claim at [nowMs]. Exactly [MAX_AGE_MS] (7 days) is stale. No subtraction of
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

    /**
     * The source key of an import (see [RecordedRun.sourceKey]): [kind] and the file hash, session id or Garmin
     * activity id [key].
     */
    fun sourceKey(
        kind: String,
        key: String,
    ): String = "$kind:$key"

    /** SHA-256 of [bytes] as lower-case hex: the key of a GPX file. */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Health Connect routes have no segments: a gap longer than this between two points is taken as a pause. */
    const val HEALTH_GAP_MS = 120_000L

    /**
     * [points] split where consecutive points lie more than [gapMs] apart in time: for imports without segments
     * (Health Connect). Recorded runs never break on a gap, since a tunnel is no pause.
     */
    fun splitAtGaps(
        points: List<TrackPoint>,
        gapMs: Long = HEALTH_GAP_MS,
    ): List<List<TrackPoint>> {
        val segments = ArrayList<List<TrackPoint>>()
        var current = ArrayList<TrackPoint>()
        for (p in points) {
            val last = current.lastOrNull()
            // Compared before subtracting, so extreme times cannot wrap
            if (last != null && p.tMs > last.tMs && p.tMs - last.tMs > gapMs) {
                segments += current
                current = ArrayList()
            }
            current += p
        }
        if (current.isNotEmpty()) segments += current
        return segments
    }

    /**
     * A run from imported [segments] (in order, each a segment of its own), cleaned by the
     * [de.gebites.core.track.TrackFilter] and checked against the rules: enough points, not too many, within the
     * server's range, and fresh at [nowMs]. Start and end are the earliest and latest time of the raw points; its
     * paused time is the gaps between its segments and the stops inside them ([trackPausedMs], the pauses other
     * players see in its track too).
     * The run keeps [sourceKey] (see [RecordedRun.sourceKey]).
     */
    fun buildRun(
        id: String,
        segments: List<List<TrackPoint>>,
        source: String,
        nowMs: Long,
        sourceKey: String? = null,
    ): ImportOutcome {
        val raw = segments.flatten()
        val starts = ArrayList<Int>()
        for (segment in segments.dropLast(1)) starts += (starts.lastOrNull() ?: 0) + segment.size
        val filtered = TrackFilter.filter(raw, starts)
        val points = filtered.points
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
        if (filtered.segmentStarts.size > ApiLimits.MAX_SEGMENTS) return ImportOutcome.TooManySegments
        val startedAtMs = raw.minOf { it.tMs }
        val endedAtMs = raw.maxOf { it.tMs }
        if (endedAtMs > nowMs + FUTURE_SKEW_MS) return ImportOutcome.FromFuture(endedAtMs)
        if (!isFresh(endedAtMs, nowMs)) return ImportOutcome.Stale(endedAtMs)
        // endedAtMs is fresh here, so this cannot wrap
        if (startedAtMs < endedAtMs - ApiLimits.MAX_RUN_DURATION_MS) return ImportOutcome.TooLong
        return ImportOutcome.Ok(
            RecordedRun(
                id = id,
                startedAtMs = startedAtMs,
                endedAtMs = endedAtMs,
                distanceM = pathLengthM(points, filtered.segmentStarts),
                points = points,
                segmentStarts = filtered.segmentStarts,
                pausedMs = trackPausedMs(points, filtered.segmentStarts, startedAtMs, endedAtMs),
                version = RecordedRun.VERSION,
                imported = true,
                source = source,
                sourceKey = sourceKey,
            ),
        )
    }
}
