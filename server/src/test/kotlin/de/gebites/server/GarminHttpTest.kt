package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminPlace
import de.gebites.core.api.GarminStateDto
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Garmin routes over a real (CIO) server, with a fake Garmin. */
class GarminHttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val fake = FakeGarmin()
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code") }
    private var garmin: GarminService? = null
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        garmin?.close()
        service.close()
        fake.close()
    }

    private fun start(secret: String?): Int {
        val g = GarminService(service, secret, fake.api(System::currentTimeMillis)).also { garmin = it }
        val s = embeddedServer(CIO, host = "127.0.0.1", port = 0) { module(service, garmin = g) }.start(wait = false)
        server = s
        return runBlocking {
            s.engine
                .resolvedConnectors()
                .first()
                .port
        }
    }

    private fun call(
        port: Int,
        path: String,
        token: String?,
        body: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1$path").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = if (body == null) "GET" else "POST"
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            body?.let { json ->
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to stream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }

    private fun code(body: String) = GebitesJson.decodeFromString(ErrorDto.serializer(), body).code

    private fun state(body: String) = GebitesJson.decodeFromString(GarminStateDto.serializer(), body)

    @Test
    fun theRoutes() {
        fake.keys += KEY
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(SECRET)
        assertEquals(401, call(port, "/me/garmin", null).first)
        val (status, body) = call(port, "/me/garmin", ann.token)
        assertEquals(200, status)
        assertEquals(GarminStateDto(offered = true), state(body))
        val added = call(port, "/me/garmin/key", ann.token, """{"key":"$KEY","acceptedTerms":true}""")
        assertEquals(200, added.first)
        assertFalse(KEY in added.second)
        assertEquals(GarminPlace.SERVER, state(added.second).place)
        // The first check is left to the background: the answer says it is coming
        assertTrue(state(added.second).checking)
        assertEquals(0, fake.listCalls)
        val interval = call(port, "/me/garmin/interval", ann.token, """{"intervalMinutes":45}""")
        assertEquals(400 to GarminErrors.BAD_INTERVAL, interval.first to code(interval.second))
        val check = call(port, "/me/garmin/check", ann.token, "")
        assertEquals(200, check.first)
        assertTrue(state(check.second).checking)
        // Asked for already: the same answer, no second check
        assertTrue(state(call(port, "/me/garmin/check", ann.token, "").second).checking)
        assertTrue(garmin!!.runDue())
        assertFalse(garmin!!.runDue())
        val soon = call(port, "/me/garmin/check", ann.token, "")
        assertEquals(429 to GarminErrors.TOO_SOON, soon.first to code(soon.second))
        val phone = call(port, "/me/garmin/phone", ann.token, """{"holds":true}""")
        assertEquals(409 to GarminErrors.ON_SERVER, phone.first to code(phone.second))
        val noActivity = call(port, "/me/garmin/import/abc", ann.token, "")
        assertEquals(404 to GarminErrors.NO_ACTIVITY, noActivity.first to code(noActivity.second))
        assertEquals(400, call(port, "/me/garmin/import/1?again=yes", ann.token, "").first)
        val removed = call(port, "/me/garmin/remove", ann.token, "")
        assertEquals(GarminPlace.NONE, state(removed.second).place)
    }

    @Test
    fun aBodyThatDoesNotDecodeIsNotEchoed() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(SECRET)
        val (status, body) = call(port, "/me/garmin/key", ann.token, """{"key":"$KEY","acceptedTerms":"maybe"}""")
        assertEquals(400 to "bad_json", status to code(body))
        assertFalse(KEY in body, body)
    }

    @Test
    fun withoutASecretTheRoutesSaySo() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(null)
        assertEquals(GarminStateDto(offered = false), state(call(port, "/me/garmin", ann.token).second))
        val (status, body) = call(port, "/me/garmin/key", ann.token, """{"key":"$KEY","acceptedTerms":true}""")
        assertEquals(403 to GarminErrors.OFF, status to code(body))
        assertEquals(0, fake.tokenCalls)
    }

    private companion object {
        const val KEY = "personal-api-key-0123456789"
        const val SECRET = "a host secret of at least 32 characters"
    }
}
