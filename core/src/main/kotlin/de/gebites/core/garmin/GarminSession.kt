package de.gebites.core.garmin

/**
 * The token for one check (or one import by hand) with [key] at [nowMs]: the [cached] one while valid, else a new
 * exchange, handed to [keep] (null: drop the cached one). A data call refused with 401 or 403 gets one new exchange
 * and one retry, at most once per session; refused with a token Garmin has just issued, the call fails as
 * [GarminError.Server] (only the token endpoint says whether the key is good). [fit] wraps errors of the download
 * itself in [FileError], so a token error is never taken for a bad file, and only the first download refused with a
 * fresh token counts as a refused file: a second one fails the check. Blocking, like [api].
 */
class GarminSession(
    private val api: GarminApi,
    private val key: GarminKey,
    private val nowMs: Long,
    private val cached: () -> GarminToken? = { null },
    private val keep: (GarminToken?) -> Unit = {},
) {
    /** An error of the download itself (not of the token for it): it concerns this file. */
    class FileError(
        val error: GarminError,
    ) : RuntimeException(error.message)

    private var token: GarminToken? = null

    /** A token was exchanged in this session: a refusal now is not about an old token. */
    private var issued = false

    /** A download was refused with a fresh token already. */
    private var refusedFile = false

    /** The last call refused with a fresh token (not an error of the token endpoint). */
    private var refusal: GarminError.Server? = null

    private fun refused(status: Int): GarminError.Server = GarminError.Server(status).also { refusal = it }

    private fun current(): GarminToken {
        token?.let { return it }
        val cached = cached()?.takeIf { nowMs < it.validUntilMs }
        return cached ?: exchange()
    }

    private fun exchange(): GarminToken {
        val raw = api.token(key)
        val fresh = GarminToken(raw.value, GarminRules.validUntil(raw.value, nowMs))
        keep(fresh)
        token = fresh
        issued = true
        return fresh
    }

    /** [block] with the token, exchanged anew once when a cached one is refused. */
    fun <T> call(block: (GarminToken) -> T): T {
        val first = current()
        token = first
        return try {
            block(first)
        } catch (e: GarminError.Unauthorized) {
            // The token endpoint just took the key: this call is refused, not the key
            if (issued) throw refused(e.status)
            keep(null)
            token = null
            val second = exchange()
            try {
                block(second)
            } catch (again: GarminError.Unauthorized) {
                throw refused(again.status)
            }
        }
    }

    /** The activities ending in the last [GarminRules.LIST_WINDOW_MS], newest first. */
    fun recentActivities(): List<GarminActivity> =
        GarminRules.recentActivities(nowMs) { start, limit -> call { api.activities(it, start, limit) } }

    /** The FIT file of [id]; errors of the download itself come as [FileError], token errors as they are. */
    fun fit(id: Long): ByteArray {
        try {
            return call { t ->
                try {
                    api.fit(t, id)
                } catch (e: GarminError.Unauthorized) {
                    throw e
                } catch (e: GarminError.Server) {
                    throw FileError(e)
                } catch (e: GarminError.Malformed) {
                    throw FileError(e)
                }
            }
        } catch (e: GarminError.Server) {
            // Refused with a fresh token: this file once, then the service, so a check cannot spend an exchange and
            // two downloads on every activity
            if (e !== refusal || refusedFile) throw e
            refusedFile = true
            throw FileError(e)
        }
    }
}
