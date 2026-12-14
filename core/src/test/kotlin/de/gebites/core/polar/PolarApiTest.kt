package de.gebites.core.polar

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.gebites.core.TrackPoint
import de.gebites.core.garmin.fitOf
import org.junit.After
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolarApiTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val requests = ArrayList<Seen>()

    private val url get() = "http://127.0.0.1:${server.address.port}"
    private val api by lazy { HttpPolarApi(CLIENT_ID, CLIENT_SECRET, url, "$url/v2/oauth2/token") { 0L } }
    private val token = PolarToken(TOKEN)

    /** A request the fake took. */
    private class Seen(
        val method: String,
        val path: String,
        val authorization: String?,
        val accept: String?,
        val contentType: String?,
        val body: String,
    )

    private fun respond(
        path: String,
        status: Int,
        body: ByteArray = ByteArray(0),
        extra: Map<String, String> = emptyMap(),
    ) {
        server.createContext(path) { ex: HttpExchange ->
            val h = ex.requestHeaders
            requests +=
                Seen(
                    ex.requestMethod,
                    ex.requestURI.rawPath,
                    h.getFirst("Authorization"),
                    h.getFirst("Accept"),
                    h.getFirst("Content-Type"),
                    ex.requestBody.readBytes().decodeToString(),
                )
            for ((k, v) in extra) ex.responseHeaders.add(k, v)
            // Error bodies echo the secrets: a client that read them into a message would show them
            val out = if (status >= 400) "error for $TOKEN $CLIENT_SECRET code-1".toByteArray() else body
            ex.sendResponseHeaders(status, if (out.isEmpty()) -1 else out.size.toLong())
            ex.responseBody.use { if (out.isNotEmpty()) it.write(out) }
        }
    }

    private fun respond(
        path: String,
        status: Int,
        body: String,
    ) = respond(path, status, body.toByteArray())

    @After
    fun stop() {
        server.stop(0)
    }

    /** No secret in [e]'s message or text. */
    private fun assertClean(e: Throwable) {
        for (secret in listOf(TOKEN, CLIENT_SECRET, "code-1")) {
            assertFalse(secret in e.toString(), "$secret in $e")
            assertFalse(secret in e.message.orEmpty())
        }
    }

    @Test
    fun theExchangeSignsWithTheClientAndSendsTheCodeAsAForm() {
        respond("/v2/oauth2/token", 200, """{"access_token":"$TOKEN","token_type":"bearer","x_user_id":475}""")
        server.start()
        val grant = api.exchange("code-1", "https://g.example/api/v1/polar/callback")
        assertEquals(TOKEN, grant.token.value)
        assertEquals(475L, grant.xUserId)
        val seen = requests.single()
        assertEquals("POST", seen.method)
        val basic = Base64.getEncoder().encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray())
        assertEquals("Basic $basic", seen.authorization)
        assertEquals("application/x-www-form-urlencoded", seen.contentType)
        assertEquals(
            "grant_type=authorization_code&code=code-1&redirect_uri=https%3A%2F%2Fg.example%2Fapi%2Fv1%2Fpolar%2Fcallback",
            seen.body,
        )
        assertFalse(TOKEN in grant.toString())
        assertFalse(CLIENT_SECRET in api.toString())
    }

    @Test
    fun aRefusedCodeIsRejectedWithoutItsBody() {
        respond("/v2/oauth2/token", 400)
        server.start()
        val e = assertFailsWith<PolarError.Rejected> { api.exchange("code-1", "https://x") }
        assertEquals(400, e.status)
        assertClean(e)
    }

    @Test
    fun registering() {
        respond("/v3/users", 200, """{"polar-user-id":475,"member-id":"m1","first-name":"A"}""")
        server.start()
        assertEquals(475L, api.register(token, "abc123"))
        val seen = requests.single()
        assertEquals("Bearer $TOKEN", seen.authorization)
        assertEquals("""{"member-id":"abc123"}""", seen.body)
        assertEquals("application/json", seen.contentType)
    }

    @Test
    fun registeringTwiceOrWithoutConsentsFails() {
        respond("/v3/users", 409)
        respond("/v3/users/9", 403)
        server.start()
        assertClean(assertFailsWith<PolarError.AlreadyRegistered> { api.register(token, "m") })
        assertClean(assertFailsWith<PolarError.Consents> { api.deregister(token, 9) })
    }

    @Test
    fun deregistering() {
        respond("/v3/users/475", 204)
        server.start()
        api.deregister(token, 475)
        assertEquals("DELETE", requests.single().method)
        assertEquals("/v3/users/475", requests.single().path)
    }

    @Test
    fun theListIsRead() {
        respond(
            "/v3/exercises",
            200,
            """[{"id":"aQlC83","upload_time":"2026-12-07T10:40:00.000Z","polar_user":"https://x/475",
              |"device":"Pacer","start_time":"2026-12-07T11:00:00","start_time_utc_offset":60,"duration":"PT30M",
              |"distance":5000.5,"sport":"RUNNING","has_route":true,"detailed_sport_info":"RUNNING",
              |"heart_rate":{"average":140}}]
            """.trimMargin(),
        )
        server.start()
        val ex = api.exercises(token).single()
        assertEquals("aQlC83", ex.id)
        assertEquals(5000.5, ex.distance)
        assertEquals("RUNNING", ex.detailedSportInfo)
        assertEquals(true, ex.hasRoute)
        assertTrue(ex.endMs!! > ex.startMs!!)
        assertEquals("application/json", requests.single().accept)
    }

    @Test
    fun aBrokenListIsMalformed() {
        respond("/v3/exercises", 200, """{"not":"a list"}""")
        server.start()
        assertIs<PolarError.Malformed>(assertFailsWith<PolarError> { api.exercises(token) })
    }

    @Test
    fun filesAreDownloaded() {
        val fit = fitOf(points())
        respond("/v3/exercises/a1/fit", 200, fit)
        respond("/v3/exercises/a2/fit", 404)
        respond("/v3/exercises/a3/fit", 204)
        respond("/v3/exercises/a4/fit", 200, "not a fit file")
        respond("/v3/exercises/a1/gpx", 200, "<gpx/>")
        server.start()
        assertContentEquals(fit, api.fit(token, "a1"))
        assertClean(assertFailsWith<PolarError.NotFound> { api.fit(token, "a2") })
        assertFailsWith<PolarError.NotFound> { api.fit(token, "a3") }
        assertFailsWith<PolarError.Malformed> { api.fit(token, "a4") }
        assertEquals("<gpx/>", api.gpx(token, "a1").decodeToString())
        assertEquals("application/gpx+xml", requests.last().accept)
    }

    @Test
    fun aRevokedTokenIsRejected() {
        respond("/v3/exercises", 401)
        server.start()
        val e = assertFailsWith<PolarError.Rejected> { api.exercises(token) }
        assertEquals(401, e.status)
        assertClean(e)
    }

    @Test
    fun aRateLimitSaysHowLongToWait() {
        respond(
            "/v3/exercises",
            429,
            extra =
                mapOf(
                    "RateLimit-Usage" to "520, 900",
                    "RateLimit-Limit" to "520, 5100",
                    "RateLimit-Reset" to "300, 60000",
                ),
        )
        respond("/v3/users/1", 429, extra = mapOf("Retry-After" to "120"))
        server.start()
        assertEquals(300_000L, assertFailsWith<PolarError.RateLimited> { api.exercises(token) }.retryAfterMs)
        assertEquals(120_000L, assertFailsWith<PolarError.RateLimited> { api.deregister(token, 1) }.retryAfterMs)
    }

    @Test
    fun rateLimitResets() {
        assertEquals(60_000_000L, HttpPolarApi.rateLimitResetMs("10, 5100", "520, 5100", "300, 60000"))
        // Neither used up (as far as the headers tell): the longer reset
        assertEquals(60_000_000L, HttpPolarApi.rateLimitResetMs(null, null, "300,60000"))
        assertNull(HttpPolarApi.rateLimitResetMs("1", "2", null))
        assertNull(HttpPolarApi.rateLimitResetMs("1", "2", "soon"))
    }

    @Test
    fun answersAreCapped() {
        respond("/v3/users", 200, "x".repeat(HttpPolarApi.MAX_SMALL_BYTES + 1))
        server.start()
        assertIs<PolarError.Malformed>(assertFailsWith<PolarError> { api.register(token, "m") })
    }

    @Test
    fun anUnreachableServerIsANetworkError() {
        server.start()
        val port = server.address.port
        server.stop(0)
        val gone = HttpPolarApi(CLIENT_ID, CLIENT_SECRET, "http://127.0.0.1:$port", "http://127.0.0.1:$port/t")
        assertClean(assertFailsWith<PolarError.Network> { gone.exercises(token) })
    }

    @Test
    fun onlyHttps() {
        assertFailsWith<IllegalArgumentException> { HttpPolarApi(CLIENT_ID, CLIENT_SECRET, "http://polar.example") }
    }

    @Test
    fun theWebhookIsManagedWithTheClient() {
        respond(
            "/v3/webhooks",
            201,
            """{"data":{"id":"w1","events":["EXERCISE"],"url":"https://g.example/api/v1/polar/webhook",
              |"signature_secret_key":"whsec-1"}}
            """.trimMargin(),
        )
        respond("/v3/webhooks/activate", 200)
        respond("/v3/webhooks/w1", 204)
        server.start()
        val created = api.createWebhook("https://g.example/api/v1/polar/webhook")
        assertEquals("w1", created.id)
        assertEquals("whsec-1", created.secret)
        assertFalse("whsec-1" in created.toString())
        assertEquals("""{"events":["EXERCISE"],"url":"https://g.example/api/v1/polar/webhook"}""", requests[0].body)
        assertTrue(requests[0].authorization!!.startsWith("Basic "))
        api.activateWebhook()
        assertEquals("POST", requests[1].method)
        api.deleteWebhook("w1")
        assertEquals("DELETE", requests[2].method)
    }

    @Test
    fun theWebhooksAreListed() {
        respond(
            "/v3/webhooks",
            200,
            """{"data":[{"id":"w1","events":["EXERCISE"],"url":"https://x","active":false}]}""",
        )
        server.start()
        val hook = api.webhooks().single()
        assertEquals("w1", hook.id)
        assertFalse(hook.active)
    }

    private fun points(): List<TrackPoint> =
        List(5) { i -> TrackPoint(lat = 52.5 + i * 0.0001, lon = 13.4, tMs = 1_765_000_000_000L + i * 1000L) }

    private companion object {
        const val CLIENT_ID = "client-1"
        const val CLIENT_SECRET = "client-secret-xyz"
        const val TOKEN = "access-token-abc"
    }
}
