package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.PolarConnectDto
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.RegisterRequest
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Polar routes over a real (CIO) server, with a fake Polar. */
class PolarHttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val fake = FakePolar()
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code") }
    private var polar: PolarService? = null
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        polar?.close()
        service.close()
        fake.close()
    }

    private fun start(on: Boolean): Int {
        val config = PolarConfig(FakePolar.CLIENT_ID, FakePolar.CLIENT_SECRET, SECRET, PUBLIC).takeIf { on }
        val p = PolarService(service, config, fake.api()).also { polar = it }
        val s = embeddedServer(CIO, host = "127.0.0.1", port = 0) { module(service, polar = p) }.start(wait = false)
        server = s
        return runBlocking {
            s.engine
                .resolvedConnectors()
                .first()
                .port
        }
    }

    /** One call: status, body and the Location header. */
    private fun call(
        port: Int,
        path: String,
        token: String? = null,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Triple<Int, String, Map<String, String?>> {
        val c = URI("http://127.0.0.1:$port/api/v1$path").toURL().openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = if (body == null) "GET" else "POST"
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            body?.let { json ->
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val text = stream?.use { it.readBytes().decodeToString() }.orEmpty()
            val answer =
                listOf("Location", "Cache-Control", "Referrer-Policy").associateWith { c.getHeaderField(it) }
            return Triple(status, text, answer)
        } finally {
            c.disconnect()
        }
    }

    private fun code(body: String) = GebitesJson.decodeFromString(ErrorDto.serializer(), body).code

    private fun state(body: String) = GebitesJson.decodeFromString(PolarStateDto.serializer(), body)

    @Test
    fun theRoutes() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(on = true)
        assertEquals(401, call(port, "/me/polar").first)
        val (status, body) = call(port, "/me/polar", ann.token)
        assertEquals(200, status)
        assertEquals(PolarStateDto(offered = true), state(body))
        assertTrue("\"connected\":false" in body, body)
        val refused = call(port, "/me/polar/connect", ann.token, """{"acceptedConsent":false}""")
        assertEquals(400 to PolarErrors.CONSENT, refused.first to code(refused.second))
        val connect = call(port, "/me/polar/connect", ann.token, """{"acceptedConsent":true}""")
        assertEquals(200, connect.first)
        val url = GebitesJson.decodeFromString(PolarConnectDto.serializer(), connect.second).authorizationUrl
        val stateParam = URLDecoder.decode(url.substringAfter("&state="), Charsets.UTF_8)
        // Polar sends the browser back
        fake.codes["the-code"] = 475
        val back =
            call(port, "/polar/callback?code=the-code&state=${URLEncoder.encode(stateParam, Charsets.UTF_8)}")
        assertEquals(302, back.first)
        assertEquals("$PUBLIC/#polar=connected", back.third["Location"])
        assertEquals("no-store", back.third["Cache-Control"])
        assertEquals("no-referrer", back.third["Referrer-Policy"])
        val connected = state(call(port, "/me/polar", ann.token).second)
        assertTrue(connected.connected)
        assertTrue(connected.checking)
        // Again with the same state: gone
        assertEquals("$PUBLIC/#polar=expired", call(port, "/polar/callback?code=x&state=y").third["Location"])
        assertEquals("$PUBLIC/#polar=expired", call(port, "/polar/callback").third["Location"])
        val noActivity = call(port, "/me/polar/import/a.b", ann.token, "")
        assertEquals(404 to PolarErrors.NO_ACTIVITY, noActivity.first to code(noActivity.second))
        assertEquals(404, call(port, "/me/polar/import/abc", ann.token, "").first)
        assertEquals(400, call(port, "/me/polar/import/abc?again=yes", ann.token, "").first)
        assertTrue(polar!!.runDue())
        val soon = call(port, "/me/polar/check", ann.token, "")
        assertEquals(429 to PolarErrors.TOO_SOON, soon.first to code(soon.second))
        val off = call(port, "/me/polar/disconnect", ann.token, "")
        assertEquals(PolarStateDto(offered = true), state(off.second))
    }

    @Test
    fun polarsNotices() {
        val port = start(on = true)
        val ping = """{"timestamp":"2026-12-07T10:00:00Z","event":"PING"}"""
        assertEquals(
            200,
            call(port, "/polar/webhook", body = ping, headers = mapOf("Polar-Webhook-Event" to "PING")).first,
        )
        polar!!.setUpWebhook()
        val notice = """{"event":"EXERCISE","user_id":475,"entity_id":"x"}"""
        val bad = mapOf("Polar-Webhook-Event" to "EXERCISE", "Polar-Webhook-Signature" to "00")
        assertEquals(401, call(port, "/polar/webhook", body = notice, headers = bad).first)
        assertEquals(413, call(port, "/polar/webhook", body = "x".repeat(17 * 1024)).first)
    }

    @Test
    fun withoutPolarOnlyTheStateSaysSo() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(on = false)
        val (_, body) = call(port, "/me/polar", ann.token)
        assertEquals(PolarStateDto(offered = false), state(body))
        assertFalse("authorization" in body)
        val (status, error) = call(port, "/me/polar/connect", ann.token, """{"acceptedConsent":true}""")
        assertEquals(403 to PolarErrors.OFF, status to code(error))
        assertEquals(404, call(port, "/polar/callback?code=x&state=y").first)
        assertEquals(404, call(port, "/polar/webhook", body = "{}").first)
    }

    private companion object {
        const val SECRET = "a polar secret of at least 32 characters"
        const val PUBLIC = "https://gebites.example"
    }
}
