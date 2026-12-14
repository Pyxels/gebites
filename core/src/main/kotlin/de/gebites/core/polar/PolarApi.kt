package de.gebites.core.polar

import de.gebites.core.GebitesJson
import de.gebites.core.garmin.GarminError
import de.gebites.core.garmin.HttpGarminApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.Base64

/** An AccessLink access token of a player. Its [toString] never shows it: logs and crash reports stay free of it. */
class PolarToken(
    val value: String,
) {
    override fun toString(): String = "PolarToken(redacted)"

    override fun equals(other: Any?): Boolean = other is PolarToken && other.value == value

    override fun hashCode(): Int = value.hashCode()
}

/** What the token exchange grants: the player's [token] and their Polar user id [xUserId]. */
data class PolarGrant(
    val token: PolarToken,
    val xUserId: Long,
)

/** One exercise of the AccessLink list, with only the fields gebites reads. */
@Serializable
data class PolarExercise(
    /** Polar's hashed id of the exercise. */
    val id: String,
    /** UTC, like "2026-12-06T18:30:00.000Z". */
    @SerialName("upload_time") val uploadTime: String? = null,
    /** Local time without a zone, like "2026-12-06T18:14:44". */
    @SerialName("start_time") val startTime: String? = null,
    /** The offset of [startTime] from UTC in minutes; taken as 0 (UTC) when Polar leaves it out. */
    @SerialName("start_time_utc_offset") val startTimeUtcOffset: Int? = null,
    /** ISO-8601, like "PT2H44M45S". */
    val duration: String? = null,
    /** Metres. */
    val distance: Double? = null,
    val sport: String? = null,
    @SerialName("detailed_sport_info") val detailedSportInfo: String? = null,
    @SerialName("has_route") val hasRoute: Boolean? = null,
) {
    /**
     * The start in epoch ms, null when unreadable. A start without a zone or an offset is taken as UTC: off by at most
     * the offset, which the listing window and the 24 hours of the import (taken from the file's own times) allow for.
     */
    val startMs: Long?
        get() {
            val text = startTime?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return try {
                OffsetDateTime.parse(text).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                try {
                    val offset = startTimeUtcOffset ?: 0
                    LocalDateTime.parse(text).toInstant(ZoneOffset.ofTotalSeconds(offset * 60)).toEpochMilli()
                } catch (_: DateTimeException) {
                    // DateTimeParseException included, and an offset beyond 18 hours
                    null
                } catch (_: ArithmeticException) {
                    null
                }
            }
        }

    /** Whether the start has neither a zone nor an offset, so [startMs] took it as UTC. */
    val offsetMissing: Boolean
        get() =
            startTimeUtcOffset == null && startTime?.trim()?.let { text ->
                runCatching { OffsetDateTime.parse(text) }.isFailure
            } == true

    /** The end in epoch ms: the start plus the duration; null when either is unreadable. */
    val endMs: Long?
        get() {
            val start = startMs ?: return null
            val text = duration?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return try {
                val ms = Duration.parse(text).toMillis()
                if (ms < 0) null else Math.addExact(start, ms)
            } catch (_: DateTimeParseException) {
                null
            } catch (_: ArithmeticException) {
                null
            }
        }

    /** When it reached Polar, in epoch ms; null when unreadable. */
    val uploadMs: Long?
        get() {
            val text = uploadTime?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return try {
                OffsetDateTime.parse(text).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                try {
                    // Without a zone: UTC
                    LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()
                } catch (_: DateTimeParseException) {
                    null
                }
            }
        }

    override fun toString(): String = "PolarExercise(id=$id, sport=${detailedSportInfo ?: sport})"
}

/** A webhook of the client, as `GET /v3/webhooks` lists it. */
@Serializable
data class PolarWebhook(
    val id: String,
    val events: List<String> = emptyList(),
    val url: String = "",
    val active: Boolean = true,
)

/** A webhook just created: [secret] signs its deliveries and is handed out only now. [toString] hides it. */
class PolarWebhookCreated(
    val id: String,
    val url: String,
    val secret: String,
) {
    override fun toString(): String = "PolarWebhookCreated(id=$id, url=$url, secret=<redacted>)"
}

/**
 * Why an AccessLink call failed. Messages name the call and the HTTP status only: never a token, a code, the client
 * secret, a header or a response body.
 */
sealed class PolarError(
    message: String,
) : Exception(message) {
    /** 401 (or a refused code at the token exchange): the token was revoked, or the client or code is wrong. */
    class Rejected(
        val call: String,
        val status: Int,
    ) : PolarError("Polar refused $call: HTTP $status")

    /** 403: the player has not accepted Polar's consents for this client. */
    class Consents(
        call: String,
    ) : PolarError("Polar consents missing for $call: HTTP 403")

    /** 404, or a file Polar has none of (204). */
    class NotFound(
        call: String,
        status: Int,
    ) : PolarError("Polar has no $call: HTTP $status")

    /** 409: the player is registered with this client already, or the client's webhook exists already. */
    class AlreadyRegistered(
        call: String,
    ) : PolarError("Polar $call exists already: HTTP 409")

    /** 429; [retryAfterMs] from the rate limit headers when they said. */
    class RateLimited(
        val retryAfterMs: Long?,
    ) : PolarError("Polar rate limit: HTTP 429")

    /** A 5xx, or any other error status. */
    class Server(
        call: String,
        val status: Int,
    ) : PolarError("Polar error at $call: HTTP $status")

    /** No answer: offline, a timeout, TLS. */
    class Network(
        call: String,
    ) : PolarError("Polar unreachable: $call")

    /** An answer that could not be read: not the expected JSON, a broken or too large file. */
    class Malformed(
        what: String,
    ) : PolarError("Polar answer unreadable: $what")

    /** Something on this side failed (a bug): counted as a failure, with its backoff. */
    class Local(
        what: String,
    ) : PolarError("Polar check failed on the server: $what")
}

/**
 * Polar AccessLink (v3) as the server uses it: the OAuth token exchange, registering a player with the client, their
 * exercises and files, and the client's webhook. Blocking. Errors are [PolarError]s.
 */
interface PolarApi {
    /** Exchanges the authorization [code] (given for [redirectUri]) for the player's token. */
    fun exchange(
        code: String,
        redirectUri: String,
    ): PolarGrant

    /** Registers the player of [token] with the client as [memberId]; their Polar user id. */
    fun register(
        token: PolarToken,
        memberId: String,
    ): Long

    /** Ends the registration of Polar user [userId] (and with it the token). */
    fun deregister(
        token: PolarToken,
        userId: Long,
    )

    /** The player's exercises of the last 30 days that reached Polar after they registered. */
    fun exercises(token: PolarToken): List<PolarExercise>

    /** The FIT file of exercise [id]. */
    fun fit(
        token: PolarToken,
        id: String,
    ): ByteArray

    /** The GPX file of exercise [id]. */
    fun gpx(
        token: PolarToken,
        id: String,
    ): ByteArray

    /** The client's webhooks. */
    fun webhooks(): List<PolarWebhook>

    /** Creates the client's webhook for exercises at [url]. */
    fun createWebhook(url: String): PolarWebhookCreated

    fun deleteWebhook(id: String)

    /** Activates the client's webhook again (Polar deactivates it after 7 days without a delivery that worked). */
    fun activateWebhook()
}

/**
 * [PolarApi] over `HttpURLConnection`. [apiBase] and [tokenUrl] are Polar's (HTTPS); tests pass a local server. Bodies
 * are capped, redirects not followed, error bodies never read. The client's [clientId] and [clientSecret] sign the
 * token exchange and the webhook calls; [toString] hides them.
 */
class HttpPolarApi(
    private val clientId: String,
    private val clientSecret: String,
    private val apiBase: String = API_BASE,
    private val tokenUrl: String = TOKEN_URL,
    private val clock: () -> Long = System::currentTimeMillis,
) : PolarApi {
    init {
        for (url in listOf(apiBase, tokenUrl)) {
            val loopback = url.startsWith("http://127.0.0.1:") || url.startsWith("http://localhost:")
            require(url.startsWith("https://") || loopback) { "Polar is only called over HTTPS" }
        }
    }

    private val basic: String
        get() =
            "Basic " + Base64.getEncoder().encodeToString("$clientId:$clientSecret".toByteArray(Charsets.UTF_8))

    override fun exchange(
        code: String,
        redirectUri: String,
    ): PolarGrant {
        val form =
            "grant_type=authorization_code&code=${encode(code)}&redirect_uri=${encode(redirectUri)}"
        val response =
            call(
                Call("token", "POST", tokenUrl, basic, JSON, MAX_SMALL_BYTES, form.toByteArray(), FORM),
            )
        if (response.status == 400 || response.status == 401 || response.status == 403) {
            throw PolarError.Rejected("token", response.status)
        }
        val body = ok(response, "token")
        val grant = decode(TokenAnswer.serializer(), body, "token")
        val token = grant.accessToken.trim()
        if (token.isEmpty() || token.any { it.code !in 0x21..0x7E }) throw PolarError.Malformed("token")
        return PolarGrant(PolarToken(token), grant.xUserId)
    }

    override fun register(
        token: PolarToken,
        memberId: String,
    ): Long {
        val body = GebitesJson.encodeToString(RegisterBody.serializer(), RegisterBody(memberId)).toByteArray()
        val response =
            call(Call("register", "POST", "$apiBase/v3/users", bearer(token), JSON, MAX_SMALL_BYTES, body, JSON))
        if (response.status == 409) throw PolarError.AlreadyRegistered("registration")
        return decode(UserAnswer.serializer(), ok(response, "register"), "user").polarUserId
    }

    override fun deregister(
        token: PolarToken,
        userId: Long,
    ) {
        val response =
            call(
                Call("deregister", "DELETE", "$apiBase/v3/users/$userId", bearer(token), JSON, MAX_SMALL_BYTES),
                timeoutMs = SHORT_TIMEOUT_MS,
            )
        ok(response, "deregister")
    }

    override fun exercises(token: PolarToken): List<PolarExercise> {
        val response = call(Call("exercises", "GET", "$apiBase/v3/exercises", bearer(token), JSON, MAX_LIST_BYTES))
        return decode(ListSerializer(PolarExercise.serializer()), ok(response, "exercises"), "exercise list")
    }

    override fun fit(
        token: PolarToken,
        id: String,
    ): ByteArray {
        val bytes = file(token, id, "fit", "*/*")
        return try {
            HttpGarminApi.unpack(bytes)
        } catch (_: GarminError.Malformed) {
            throw PolarError.Malformed("FIT")
        }
    }

    override fun gpx(
        token: PolarToken,
        id: String,
    ): ByteArray = file(token, id, "gpx", "application/gpx+xml")

    private fun file(
        token: PolarToken,
        id: String,
        kind: String,
        accept: String,
    ): ByteArray {
        val path = "$apiBase/v3/exercises/${encode(id)}/$kind"
        val response = call(Call(kind, "GET", path, bearer(token), accept, HttpGarminApi.MAX_DOWNLOAD_BYTES))
        if (response.status == 204) throw PolarError.NotFound(kind, 204)
        return ok(response, kind)
    }

    override fun webhooks(): List<PolarWebhook> {
        val response = call(Call("webhooks", "GET", "$apiBase/v3/webhooks", basic, JSON, MAX_SMALL_BYTES))
        val body = ok(response, "webhooks")
        if (body.isEmpty()) return emptyList()
        return decode(WebhookList.serializer(), body, "webhook list").data
    }

    override fun createWebhook(url: String): PolarWebhookCreated {
        val body =
            GebitesJson.encodeToString(NewWebhook.serializer(), NewWebhook(listOf(EXERCISE), url)).toByteArray()
        val response =
            call(Call("webhook", "POST", "$apiBase/v3/webhooks", basic, JSON, MAX_SMALL_BYTES, body, JSON))
        if (response.status == 409) throw PolarError.AlreadyRegistered("webhook")
        val created = decode(CreatedWebhook.serializer(), ok(response, "webhook"), "webhook").data
        val secret = created.signatureSecretKey?.takeIf { it.isNotBlank() } ?: throw PolarError.Malformed("webhook")
        return PolarWebhookCreated(created.id, created.url, secret)
    }

    override fun deleteWebhook(id: String) {
        val response =
            call(Call("webhook", "DELETE", "$apiBase/v3/webhooks/${encode(id)}", basic, JSON, MAX_SMALL_BYTES))
        ok(response, "webhook")
    }

    override fun activateWebhook() {
        val response =
            call(
                Call("webhook", "POST", "$apiBase/v3/webhooks/activate", basic, JSON, MAX_SMALL_BYTES, ByteArray(0)),
            )
        ok(response, "webhook")
    }

    override fun toString(): String = "HttpPolarApi(clientId=<set>, clientSecret=<redacted>, apiBase=$apiBase)"

    /** One request: [name] names it in errors, [authorization] is sent, [body] (when given) as [contentType]. */
    private class Call(
        val name: String,
        val method: String,
        val url: String,
        val authorization: String,
        val accept: String,
        val max: Int,
        val body: ByteArray? = null,
        val contentType: String? = null,
    )

    /** A status of 2xx with its body, or an error status the caller looks at first (without a body). */
    private class Response(
        val status: Int,
        val body: ByteArray,
    )

    /** [response]'s body when it succeeded; else the [PolarError] of its status. */
    private fun ok(
        response: Response,
        name: String,
    ): ByteArray {
        val status = response.status
        if (status in 200..299) return response.body
        throw when (status) {
            401 -> PolarError.Rejected(name, status)
            403 -> PolarError.Consents(name)
            404 -> PolarError.NotFound(name, status)
            409 -> PolarError.AlreadyRegistered(name)
            else -> PolarError.Server(name, status)
        }
    }

    /**
     * Makes [c]: a 2xx answers its body (at most [Call.max] bytes), a 429 throws [PolarError.RateLimited], any other
     * status answers it without a body (never read).
     */
    private fun call(
        c: Call,
        timeoutMs: Int = READ_TIMEOUT_MS,
    ): Response {
        try {
            val connection = URI(c.url).toURL().openConnection() as HttpURLConnection
            try {
                connection.requestMethod = c.method
                connection.connectTimeout = minOf(CONNECT_TIMEOUT_MS, timeoutMs)
                connection.readTimeout = timeoutMs
                connection.useCaches = false
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", c.accept)
                connection.setRequestProperty("Authorization", c.authorization)
                val body = c.body
                if (body != null) {
                    c.contentType?.let { connection.setRequestProperty("Content-Type", it) }
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    // Drained and dropped: the body is never read into a message
                    runCatching { connection.errorStream?.close() }
                    if (status == 429) throw PolarError.RateLimited(retryAfterMs(connection))
                    return Response(status, ByteArray(0))
                }
                if (status == 204) return Response(status, ByteArray(0))
                val bytes =
                    connection.inputStream.use { HttpGarminApi.readCapped(it, c.max) }
                        ?: throw PolarError.Malformed("${c.name} too large")
                return Response(status, bytes)
            } finally {
                connection.disconnect()
            }
        } catch (e: PolarError) {
            throw e
        } catch (_: IOException) {
            throw PolarError.Network(c.name)
        } catch (_: RuntimeException) {
            // The platform stack can throw unchecked (SecurityException and the like): an error, never a crash
            throw PolarError.Network(c.name)
        }
    }

    private fun retryAfterMs(connection: HttpURLConnection): Long? =
        rateLimitResetMs(
            connection.getHeaderField("RateLimit-Usage"),
            connection.getHeaderField("RateLimit-Limit"),
            connection.getHeaderField("RateLimit-Reset"),
        ) ?: HttpGarminApi.retryAfterMs(connection.getHeaderField("Retry-After"), clock())

    private fun <T> decode(
        serializer: kotlinx.serialization.KSerializer<T>,
        body: ByteArray,
        what: String,
    ): T =
        try {
            GebitesJson.decodeFromString(serializer, body.decodeToString())
        } catch (_: SerializationException) {
            throw PolarError.Malformed(what)
        } catch (_: IllegalArgumentException) {
            throw PolarError.Malformed(what)
        }

    @Serializable
    private class TokenAnswer(
        @SerialName("access_token") val accessToken: String,
        @SerialName("x_user_id") val xUserId: Long,
    )

    @Serializable
    private class RegisterBody(
        @SerialName("member-id") val memberId: String,
    )

    @Serializable
    private class UserAnswer(
        @SerialName("polar-user-id") val polarUserId: Long,
    )

    @Serializable
    private class WebhookList(
        val data: List<PolarWebhook> = emptyList(),
    )

    @Serializable
    private class NewWebhook(
        val events: List<String>,
        val url: String,
    )

    @Serializable
    private class CreatedWebhook(
        val data: CreatedWebhookData,
    )

    @Serializable
    private class CreatedWebhookData(
        val id: String,
        val url: String = "",
        @SerialName("signature_secret_key") val signatureSecretKey: String? = null,
    )

    companion object {
        const val API_BASE = "https://www.polaraccesslink.com"
        const val TOKEN_URL = "https://polarremote.com/v2/oauth2/token"
        const val EXERCISE = "EXERCISE"

        const val MAX_SMALL_BYTES = 64 * 1024
        const val MAX_LIST_BYTES = 4 * 1024 * 1024

        private const val JSON = "application/json"
        private const val FORM = "application/x-www-form-urlencoded"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        /** Deregistering on a disconnect waits no longer than this: the player waits for it. */
        private const val SHORT_TIMEOUT_MS = 5_000

        private fun bearer(token: PolarToken) = "Bearer ${token.value}"

        private fun encode(text: String): String = URLEncoder.encode(text, Charsets.UTF_8)

        /**
         * How long to wait after a 429 from AccessLink's headers (each "short,long": `RateLimit-Usage`,
         * `RateLimit-Limit`, `RateLimit-Reset` in seconds): the longest reset of the limits used up, else the longest
         * reset given; null without a readable reset.
         */
        fun rateLimitResetMs(
            usage: String?,
            limit: String?,
            reset: String?,
        ): Long? {
            fun numbers(text: String?) = text?.split(',')?.map { it.trim().toLongOrNull() }.orEmpty()
            val resets = numbers(reset)
            if (resets.none { it != null && it >= 0 }) return null
            val used = numbers(usage)
            val limits = numbers(limit)
            val exceeded =
                resets.indices.mapNotNull { i ->
                    val u = used.getOrNull(i)
                    val l = limits.getOrNull(i)
                    resets[i]?.takeIf { u != null && l != null && u >= l }
                }
            val seconds = (exceeded.ifEmpty { resets.filterNotNull() }).filter { it >= 0 }.maxOrNull() ?: return null
            return seconds.coerceAtMost(Long.MAX_VALUE / 1000) * 1000
        }
    }
}
