package de.gebites.core.garmin

import de.gebites.core.GebitesJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Base64

/** An activity of the list a check takes up: a run, walk or hike with its type, start and end. */
data class GarminListed(
    val activity: GarminActivity,
    val typeKey: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * The rules of the Garmin import shared by the app (the key on the phone) and the server (the key on the server):
 * which activities are taken up, how a key is read, how long a token is used, and how long to wait after errors.
 */
object GarminRules {
    /** Activities ending this long ago are still listed ("Too old" after 24 hours). */
    const val LIST_WINDOW_MS = 48 * 60 * 60_000L

    /** Seen activities are remembered this long. */
    const val KEEP_MS = 7 * 24 * 60 * 60_000L

    const val PAGE = 20
    const val MAX_PAGES = 3

    /** A 429 without Retry-After waits this long, doubling up to [MAX_WAIT_MS]. */
    const val RATE_LIMIT_WAIT_MS = 30 * 60_000L

    /** After [FAILURES_BEFORE_WAIT] failures in a row the checks wait this long, doubling up to [MAX_WAIT_MS]. */
    const val FAILURE_WAIT_MS = 60 * 60_000L
    const val FAILURES_BEFORE_WAIT = 3
    const val MAX_WAIT_MS = 6 * 60 * 60_000L

    /** A token is used until an hour before it expires; without a readable expiry, 23 hours. */
    const val TOKEN_MARGIN_MS = 60 * 60_000L
    const val TOKEN_FALLBACK_MS = 23 * 60 * 60_000L

    /** The longest key taken. */
    const val MAX_KEY_CHARS = 4096

    /** A file Garmin fails to serve (5xx) is given up after this many checks. */
    const val FIT_TRIES = 3

    /** Garmin activity types imported: running, walking and hiking. */
    val TYPES =
        setOf(
            "running",
            "trail_running",
            "street_running",
            "track_running",
            "ultra_run",
            "walking",
            "casual_walking",
            "speed_walking",
            "hiking",
            "mountaineering",
        )

    /** Year 9999 in seconds: a larger exp is nonsense. */
    private const val MAX_EXP_S = 253_402_300_799L

    /** The key typed or pasted as [raw], whitespace removed; null when empty, too long or not printable ASCII. */
    fun key(raw: String): GarminKey? {
        val text = raw.filterNot { it.isWhitespace() }
        if (text.isEmpty() || text.length > MAX_KEY_CHARS || text.any { it.code !in 0x21..0x7E }) return null
        return GarminKey(text)
    }

    /**
     * [activity] with its type, start and end when a check takes it up at [nowMs]: a run, walk or hike, not entered by
     * hand, with known times, ending in the last [LIST_WINDOW_MS]. Null when it is ignored.
     */
    fun listed(
        activity: GarminActivity,
        nowMs: Long,
    ): GarminListed? {
        val type = activity.typeKey ?: return null
        if (type !in TYPES || activity.isManualActivity == true) return null
        val start = activity.startMs ?: return null
        val end = activity.endMs ?: return null
        if (end < nowMs - LIST_WINDOW_MS) return null
        return GarminListed(activity, type, start, end)
    }

    /**
     * The activities ending in the last [LIST_WINDOW_MS] at [nowMs], newest first: pages of [PAGE] from [page] (the
     * list is newest first), a further one only while a whole page is recent.
     */
    fun recentActivities(
        nowMs: Long,
        page: (start: Int, limit: Int) -> List<GarminActivity>,
    ): List<GarminActivity> {
        val out = ArrayList<GarminActivity>()
        for (n in 0 until MAX_PAGES) {
            val list = page(n * PAGE, PAGE)
            val recent = list.filter { a -> a.endMs.let { it == null || it >= nowMs - LIST_WINDOW_MS } }
            out += recent
            if (list.size < PAGE || recent.size < list.size) break
        }
        return out
    }

    /** [base] doubled [times] times, at most [MAX_WAIT_MS]. */
    fun backoff(
        base: Long,
        times: Int,
    ): Long = if (times >= 10) MAX_WAIT_MS else (base shl times.coerceAtLeast(0)).coerceAtMost(MAX_WAIT_MS)

    /**
     * How long to wait after a rate limit, the [rateLimits]-th in a row (0 for the first): Garmin's [retryAfterMs] when
     * it said, else [RATE_LIMIT_WAIT_MS] doubled per earlier one; at most [MAX_WAIT_MS].
     */
    fun rateLimitWaitMs(
        retryAfterMs: Long?,
        rateLimits: Int,
    ): Long = (retryAfterMs ?: backoff(RATE_LIMIT_WAIT_MS, rateLimits)).coerceIn(0, MAX_WAIT_MS)

    /** How long to wait after [failures] failures in a row (this one counted): null before [FAILURES_BEFORE_WAIT]. */
    fun failureWaitMs(failures: Int): Long? =
        if (failures >= FAILURES_BEFORE_WAIT) backoff(FAILURE_WAIT_MS, failures - FAILURES_BEFORE_WAIT) else null

    /** Until when [token] (a JWT) is used, issued at [nowMs]: its `exp` less an hour, else 23 hours. */
    fun validUntil(
        token: String,
        nowMs: Long,
    ): Long {
        val exp = jwtExpiryMs(token) ?: return nowMs + TOKEN_FALLBACK_MS
        return exp - TOKEN_MARGIN_MS
    }

    /** The `exp` claim of a JWT in ms (read without checking the signature: only a hint), null when unreadable. */
    fun jwtExpiryMs(token: String): Long? =
        try {
            val payload = token.split('.').getOrNull(1) ?: return null
            val json = Base64.getUrlDecoder().decode(payload.trimEnd('=')).decodeToString()
            val exp = (GebitesJson.parseToJsonElement(json) as? JsonObject)?.get("exp")?.jsonPrimitive?.longOrNull
            exp?.takeIf { it in 1..MAX_EXP_S }?.times(1000)
        } catch (_: IllegalArgumentException) {
            // Bad base64 or JSON (SerializationException included), or exp not a primitive
            null
        }
}
