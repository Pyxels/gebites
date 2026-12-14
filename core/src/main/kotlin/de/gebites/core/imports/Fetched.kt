package de.gebites.core.imports

/**
 * The rules of runs fetched from a watch maker's service (Garmin on the phone and on the server, Polar on the server):
 * how far back a check looks, how long seen activities are remembered, how often a file is tried, and how long to wait
 * after errors.
 */
object FetchRules {
    /** Activities ending this long ago are still listed ("Too old" after [Imports.MAX_AGE_MS], 7 days). */
    const val LIST_WINDOW_MS = 8 * 24 * 60 * 60_000L

    /** Seen activities are remembered this long, longer than [LIST_WINDOW_MS] so none is taken up twice. */
    const val KEEP_MS = 9 * 24 * 60 * 60_000L

    /** A 429 without a wait of its own waits this long, doubling up to [MAX_WAIT_MS]. */
    const val RATE_LIMIT_WAIT_MS = 30 * 60_000L

    /** After [FAILURES_BEFORE_WAIT] failures in a row the checks wait this long, doubling up to [MAX_WAIT_MS]. */
    const val FAILURE_WAIT_MS = 60 * 60_000L
    const val FAILURES_BEFORE_WAIT = 3
    const val MAX_WAIT_MS = 6 * 60 * 60_000L

    /** A file the service fails to serve is given up after this many checks. */
    const val FILE_TRIES = 3

    /** [base] doubled [times] times, at most [MAX_WAIT_MS]. */
    fun backoff(
        base: Long,
        times: Int,
    ): Long = if (times >= 10) MAX_WAIT_MS else (base shl times.coerceAtLeast(0)).coerceAtMost(MAX_WAIT_MS)

    /**
     * How long to wait after a rate limit, the [rateLimits]-th in a row (0 for the first): the service's
     * [retryAfterMs] when it said, else [RATE_LIMIT_WAIT_MS] doubled per earlier one; at most [MAX_WAIT_MS].
     */
    fun rateLimitWaitMs(
        retryAfterMs: Long?,
        rateLimits: Int,
    ): Long = (retryAfterMs ?: backoff(RATE_LIMIT_WAIT_MS, rateLimits)).coerceIn(0, MAX_WAIT_MS)

    /** How long to wait after [failures] failures in a row (this one counted): null before [FAILURES_BEFORE_WAIT]. */
    fun failureWaitMs(failures: Int): Long? =
        if (failures >= FAILURES_BEFORE_WAIT) backoff(FAILURE_WAIT_MS, failures - FAILURES_BEFORE_WAIT) else null
}

/** What became of a fetched activity (lower case, as on the wire). */
object FetchOutcomes {
    const val IMPORTED = "imported"

    /** Faster than running: listed with Import anyway. */
    const val SKIPPED_FAST = "skipped_fast"

    /** One of the player's runs covers at least half of it: listed with Import anyway. */
    const val SKIPPED_DUPLICATE = "skipped_duplicate"
    const val NO_GPS = "no_gps"
    const val STALE = "stale"
    const val UNREADABLE = "unreadable"
    const val NOT_IMPORTABLE = "not_importable"

    /** The player deleted its run: only imported again by hand (Import again). */
    const val DELETED = "deleted"

    /** The outcomes listed with Import anyway. */
    val SKIPPED = setOf(SKIPPED_FAST, SKIPPED_DUPLICATE)
}

/** How the last check of a fetching service went (lower case, as on the wire). */
object FetchStatus {
    const val NOT_CHECKED = "not_checked"
    const val OK = "ok"
    const val RATE_LIMITED = "rate_limited"

    /** The service could not be reached or answered with an error. */
    const val FAILING = "failing"
}
