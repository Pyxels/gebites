package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PairingCodeDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals

/** The device routes over a real (CIO) server on a free port. */
class DevicesHttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code") }
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        service.close()
    }

    private fun start(): Int {
        val s = embeddedServer(CIO, host = "127.0.0.1", port = 0) { module(service) }.start(wait = false)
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
        token: String? = null,
        method: String = "GET",
        body: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1$path").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (method == "POST") {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.orEmpty().toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to stream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }

    private fun code(body: String) = GebitesJson.decodeFromString(ErrorDto.serializer(), body).code

    private fun pair(req: PairRequest) = GebitesJson.encodeToString(PairRequest.serializer(), req)

    @Test
    fun myRoutesNeedAToken() {
        val port = start()
        for ((method, path) in listOf(
            "POST" to "/me/pairing",
            "GET" to "/me/devices",
            "POST" to "/me/devices/abc/revoke",
        )) {
            assertEquals(401, call(port, path, method = method).first, path)
            assertEquals(401, call(port, path, "wrong", method).first, path)
        }
    }

    @Test
    fun aDeviceAddsListsAndSignsOutAnother() {
        val ann = service.register(RegisterRequest("Ann", 0, "code", deviceLabel = "Pixel 8"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val port = start()
        val (status, body) = call(port, "/me/pairing", ann.token, "POST")
        assertEquals(200, status, body)
        val pairing = GebitesJson.decodeFromString(PairingCodeDto.serializer(), body)
        // Public, with a wrong code
        val (badStatus, bad) = call(port, "/pair", method = "POST", body = pair(PairRequest("zzzzzzzz")))
        assertEquals(403 to "bad_code", badStatus to code(bad))
        val (badJson, _) = call(port, "/pair", method = "POST", body = "{}")
        assertEquals(400, badJson)
        val (pairStatus, paired) =
            call(port, "/pair", method = "POST", body = pair(PairRequest(pairing.code.uppercase(), "Firefox")))
        assertEquals(200, pairStatus, paired)
        val web = GebitesJson.decodeFromString(RegisterResponse.serializer(), paired)
        assertEquals(ann.player, web.player)
        val (listStatus, listed) = call(port, "/me/devices", web.token)
        assertEquals(200, listStatus)
        val devices = GebitesJson.decodeFromString(ListSerializer(DeviceDto.serializer()), listed)
        assertEquals(listOf("Firefox" to true, "Pixel 8" to false), devices.map { it.label to it.current })
        // Another player's device is no device of mine
        val (otherStatus, other) = call(port, "/me/devices/${devices[0].id}/revoke", bob.token, "POST")
        assertEquals(404 to "no_device", otherStatus to code(other))
        // The phone signs the web app out
        val (revokeStatus, revoked) = call(port, "/me/devices/${devices[0].id}/revoke", ann.token, "POST")
        assertEquals(200, revokeStatus)
        val left = GebitesJson.decodeFromString(ListSerializer(DeviceDto.serializer()), revoked)
        assertEquals(listOf("Pixel 8" to true), left.map { it.label to it.current })
        assertEquals(401, call(port, "/me/devices", web.token).first)
        // And itself
        val (selfStatus, self) = call(port, "/me/devices/${devices[1].id}/revoke", ann.token, "POST")
        assertEquals(200 to "[]", selfStatus to self)
        assertEquals(401, call(port, "/players", ann.token).first)
    }

    @Test
    fun wrongPairingCodesAreRateLimited() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start()
        val (_, made) = call(port, "/me/pairing", ann.token, "POST")
        val pairing = GebitesJson.decodeFromString(PairingCodeDto.serializer(), made)
        repeat(10) {
            val (status, body) = call(port, "/pair", method = "POST", body = pair(PairRequest("guess$it")))
            assertEquals(403 to "bad_code", status to code(body))
        }
        val (status, body) = call(port, "/pair", method = "POST", body = pair(PairRequest(pairing.code)))
        assertEquals(429 to "rate_limited", status to code(body))
        // They are counted apart from wrong invite codes: joining with the invite code still works
        val register = """{"name":"Bob","colorIndex":1,"inviteCode":"code"}"""
        assertEquals(200, call(port, "/register", method = "POST", body = register).first)
    }
}
