package de.gebites.core.garmin

import de.gebites.core.GebitesJson
import de.gebites.core.fit.Fit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** A Garmin Personal API key. Its [toString] never shows it: logs and crash reports stay free of it. */
class GarminKey(
    val value: String,
) {
    override fun toString(): String = "GarminKey(redacted)"

    override fun equals(other: Any?): Boolean = other is GarminKey && other.value == value

    override fun hashCode(): Int = value.hashCode()
}

/** A bearer token from the key exchange, valid until [validUntilMs] ([GarminRules.validUntil]); [toString] hides it. */
class GarminToken(
    val value: String,
    val validUntilMs: Long = Long.MAX_VALUE,
) {
    override fun toString(): String = "GarminToken(redacted, validUntilMs=$validUntilMs)"

    override fun equals(other: Any?): Boolean =
        other is GarminToken && other.value == value && other.validUntilMs == validUntilMs

    override fun hashCode(): Int = value.hashCode() * 31 + validUntilMs.hashCode()
}

/** One activity of the Garmin Connect activity list, with only the fields gebites reads. */
@Serializable
data class GarminActivity(
    val activityId: Long,
    val activityType: GarminActivityType? = null,
    /** UTC, like "2026-12-06 18:14:44". */
    @SerialName("startTimeGMT") val startTimeGmt: String? = null,
    @SerialName("endTimeGMT") val endTimeGmt: String? = null,
    /** Start in epoch ms. */
    val beginTimestamp: Long? = null,
    /** Seconds. */
    val elapsedDuration: Double? = null,
    val duration: Double? = null,
    /** Metres. */
    val distance: Double? = null,
    /** Only looked at for null: no position, no track (treadmill, pool). */
    val startLatitude: Double? = null,
    val isManualActivity: Boolean? = null,
) {
    val typeKey: String? get() = activityType?.typeKey

    /** The start in epoch ms, null when the list gives none. */
    val startMs: Long? get() = beginTimestamp ?: startTimeGmt?.let(::parseGmt)

    /** The end in epoch ms: the end time, else the start plus the elapsed time; null when unknown. */
    val endMs: Long?
        get() {
            endTimeGmt?.let(::parseGmt)?.let { return it }
            val start = startMs ?: return null
            val seconds = elapsedDuration ?: duration ?: return null
            if (!seconds.isFinite() || seconds < 0) return null
            return start + (seconds * 1000).toLong()
        }

    override fun toString(): String = "GarminActivity(id=$activityId, type=$typeKey)"

    companion object {
        private val GMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** "2026-12-06 18:14:44" (UTC) in epoch ms, or null. */
        fun parseGmt(text: String): Long? =
            try {
                java.time.LocalDateTime
                    .parse(text.trim(), GMT)
                    .toInstant(java.time.ZoneOffset.UTC)
                    .toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
    }
}

@Serializable
data class GarminActivityType(
    val typeKey: String? = null,
)

/**
 * Why a Garmin call failed. Messages name the call and the HTTP status only: never the key, the token, a header or a
 * response body.
 */
sealed class GarminError(
    message: String,
) : Exception(message) {
    /** The token exchange refused the key (401 or 403): expired, deleted or mistyped. */
    class KeyRejected(
        val status: Int,
    ) : GarminError("Garmin key refused: HTTP $status")

    /** A data call refused the token (401 or 403): exchange it anew. */
    class Unauthorized(
        val status: Int,
    ) : GarminError("Garmin token refused: HTTP $status")

    /** 429; [retryAfterMs] from Retry-After when it was given. */
    class RateLimited(
        val retryAfterMs: Long?,
    ) : GarminError("Garmin rate limit: HTTP 429")

    /** A 5xx, or any other error status. */
    class Server(
        val status: Int,
    ) : GarminError("Garmin error: HTTP $status")

    /** No answer: offline, a timeout, TLS. */
    class Network(
        what: String,
    ) : GarminError("Garmin unreachable: $what")

    /** Something on this side failed (the phone's keystore, a bug): counted as a failure, with its backoff. */
    class Local(
        what: String,
    ) : GarminError("Garmin check failed on this phone: $what")

    /** An answer that could not be read: not the expected JSON, a broken or too large file. */
    class Malformed(
        what: String,
    ) : GarminError("Garmin answer unreadable: $what")
}

/**
 * The Garmin Connect Personal API as gebites uses it, on the phone and on the server. Blocking: call it off the main
 * thread. Errors are [GarminError]s.
 */
interface GarminApi {
    /** Exchanges [key] for a bearer token (its validity is worked out by the caller). */
    fun token(key: GarminKey): GarminToken

    /** The activities, newest first, from [start] on, at most [limit]. */
    fun activities(
        token: GarminToken,
        start: Int,
        limit: Int,
    ): List<GarminActivity>

    /** The FIT file of activity [activityId], unzipped. */
    fun fit(
        token: GarminToken,
        activityId: Long,
    ): ByteArray
}

/**
 * [GarminApi] over `HttpURLConnection`. [baseUrl] is [BASE_URL] in the app and the server (HTTPS); tests pass a local
 * server.
 * Responses are capped: the token at [MAX_TOKEN_BYTES], the list at [MAX_LIST_BYTES], a download at
 * [MAX_DOWNLOAD_BYTES] and its unzipped FIT at [MAX_FIT_BYTES] (counted while inflating).
 */
class HttpGarminApi(
    private val baseUrl: String = BASE_URL,
    private val clock: () -> Long = System::currentTimeMillis,
) : GarminApi {
    init {
        val loopback = baseUrl.startsWith("http://127.0.0.1:") || baseUrl.startsWith("http://localhost:")
        require(baseUrl.startsWith("https://") || loopback) { "Garmin is only called over HTTPS" }
    }

    override fun token(key: GarminKey): GarminToken {
        val bytes =
            request("POST", TOKEN_PATH, "ApiKey ${key.value}", MAX_TOKEN_BYTES, tokenCall = true)
        val text = bytes.decodeToString().trim()
        if (text.isEmpty() || text.any { it.isWhitespace() || it.code < 0x21 || it.code > 0x7E }) {
            throw GarminError.Malformed("token")
        }
        return GarminToken(text)
    }

    override fun activities(
        token: GarminToken,
        start: Int,
        limit: Int,
    ): List<GarminActivity> {
        val bytes = request("GET", "$LIST_PATH?start=$start&limit=$limit", "Bearer ${token.value}", MAX_LIST_BYTES)
        return try {
            GebitesJson.decodeFromString(ListSerializer(GarminActivity.serializer()), bytes.decodeToString())
        } catch (_: SerializationException) {
            throw GarminError.Malformed("activity list")
        } catch (_: IllegalArgumentException) {
            throw GarminError.Malformed("activity list")
        }
    }

    override fun fit(
        token: GarminToken,
        activityId: Long,
    ): ByteArray {
        val bytes = request("GET", "$DOWNLOAD_PATH/$activityId", "Bearer ${token.value}", MAX_DOWNLOAD_BYTES)
        return unpack(bytes)
    }

    /** One request with [authorization]; the body, at most [max] bytes. */
    private fun request(
        method: String,
        path: String,
        authorization: String,
        max: Int,
        tokenCall: Boolean = false,
    ): ByteArray {
        val name = path.substringBefore('?')
        try {
            val connection = URI("$baseUrl$path").toURL().openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.useCaches = false
                connection.instanceFollowRedirects = false
                // The token endpoint answers 406 to Accept: application/json
                connection.setRequestProperty("Accept", if (tokenCall) "*/*" else "application/json, */*")
                connection.setRequestProperty("Authorization", authorization)
                if (method == "POST") {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(0)
                    connection.outputStream.close()
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    // Drained and dropped: the body is never read into a message
                    runCatching { connection.errorStream?.close() }
                    throw errorFor(status, connection.getHeaderField("Retry-After"), tokenCall)
                }
                return connection.inputStream.use { readCapped(it, max) }
                    ?: throw GarminError.Malformed("$name too large")
            } finally {
                connection.disconnect()
            }
        } catch (e: GarminError) {
            throw e
        } catch (_: IOException) {
            throw GarminError.Network(name)
        } catch (_: RuntimeException) {
            // The platform stack can throw unchecked (SecurityException and the like): an error, never a crash
            throw GarminError.Network(name)
        }
    }

    private fun errorFor(
        status: Int,
        retryAfter: String?,
        tokenCall: Boolean,
    ): GarminError =
        when {
            (status == 401 || status == 403) && tokenCall -> GarminError.KeyRejected(status)
            status == 401 || status == 403 -> GarminError.Unauthorized(status)
            status == 429 -> GarminError.RateLimited(retryAfterMs(retryAfter, clock()))
            else -> GarminError.Server(status)
        }

    companion object {
        const val BASE_URL = "https://personal.connectapi.garmin.com"
        const val TOKEN_PATH = "/personalapitoken-service/personal-api/personal-api-key/token"
        const val LIST_PATH = "/activitylist-service/activities/search/activities"
        const val DOWNLOAD_PATH = "/download-service/files/activity"

        const val MAX_TOKEN_BYTES = 16 * 1024
        const val MAX_LIST_BYTES = 4 * 1024 * 1024
        const val MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024
        const val MAX_FIT_BYTES = 32 * 1024 * 1024

        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val BUFFER_BYTES = 64 * 1024

        /** Retry-After as seconds or an HTTP date, in ms from [nowMs]; null when absent or unreadable. */
        fun retryAfterMs(
            value: String?,
            nowMs: Long,
        ): Long? {
            val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            text.toLongOrNull()?.let { return if (it >= 0) it * 1000 else null }
            return try {
                val at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (at - nowMs).coerceAtLeast(0)
            } catch (_: DateTimeParseException) {
                null
            }
        }

        /**
         * A download as FIT bytes: a ZIP's first `.fit` entry (else its first entry), or a bare FIT file. All entries
         * read together are capped at [maxFit] bytes (counted while inflating, skipped entries included), so a zip
         * bomb stops early.
         */
        fun unpack(
            bytes: ByteArray,
            maxFit: Int = MAX_FIT_BYTES,
        ): ByteArray {
            if (Fit.hasSignature(bytes)) return bytes
            if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) {
                throw GarminError.Malformed("download not a ZIP or FIT")
            }
            try {
                var first: ByteArray? = null
                var left = maxFit
                ZipInputStream(bytes.inputStream()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val isFit = entry.name.endsWith(".fit", ignoreCase = true)
                        if (!isFit && first != null) {
                            // Skipped, but inflated all the same: it counts against the cap
                            left -= drainCapped(zip, left) ?: throw GarminError.Malformed("ZIP too large")
                            continue
                        }
                        val data = readCapped(zip, left) ?: throw GarminError.Malformed("FIT too large")
                        if (isFit) return data
                        left -= data.size
                        first = data
                    }
                }
                return first ?: throw GarminError.Malformed("empty ZIP")
            } catch (_: ZipException) {
                throw GarminError.Malformed("broken ZIP")
            } catch (_: IOException) {
                throw GarminError.Malformed("broken ZIP")
            } catch (_: IllegalArgumentException) {
                // A bad entry name encoding
                throw GarminError.Malformed("broken ZIP")
            }
        }

        /** How many bytes [input] held, or null when more than [max]. */
        private fun drainCapped(
            input: InputStream,
            max: Int,
        ): Int? {
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return total
                total += n
                if (total > max) return null
            }
        }

        /** [input] read whole, or null when it holds more than [max] bytes. */
        internal fun readCapped(
            input: InputStream,
            max: Int,
        ): ByteArray? {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > max) return null
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }
}
