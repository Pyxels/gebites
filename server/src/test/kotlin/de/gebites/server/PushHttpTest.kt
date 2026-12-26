package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.FollowsDto
import de.gebites.core.api.PushKeyDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.push.WebPush
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URI
import java.security.interfaces.ECPublicKey
import kotlin.test.Test
import kotlin.test.assertEquals

/** The push routes over a real (CIO) server. */
class PushHttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code") }
    private var push: PushService? = null
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        push?.close()
        service.close()
    }

    private fun start(publicUrl: String?): Int {
        val p = PushService(service, publicUrl, { 201 })
        push = p
        val s =
            embeddedServer(CIO, host = "127.0.0.1", port = 0) { module(service, push = p) }.start(wait = false)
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
        method: String = "GET",
        token: String? = null,
        body: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1$path").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            body?.let { json ->
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to (stream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    private fun code(answer: Pair<Int, String>) =
        answer.first to GebitesJson.decodeFromString(ErrorDto.serializer(), answer.second).code

    private val point = WebPush.encode(WebPush.publicBytes(WebPush.newKeyPair().public as ECPublicKey))
    private val auth = WebPush.encode(ByteArray(16) { 1 })

    private fun subscription(endpoint: String = "https://fcm.googleapis.com/fcm/send/abc") =
        """{"endpoint":"$endpoint","p256dh":"$point","auth":"$auth"}"""

    @Test
    fun theKeyIsPublicAndSubscribingNeedsADevice() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start("https://gebites.example")
        val (status, body) = call(port, "/push/key")
        assertEquals(200, status)
        val key = GebitesJson.decodeFromString(PushKeyDto.serializer(), body)
        assertEquals(65, WebPush.decode(key.publicKey)?.size)
        assertEquals(401, call(port, "/push/subscription", "PUT", body = subscription()).first)
        assertEquals(204, call(port, "/push/subscription", "PUT", ann.token, subscription()).first)
        assertEquals(1, service.withStore { it.loadPushSubscriptions() }.size)
        assertEquals(
            400 to "bad_subscription",
            code(call(port, "/push/subscription", "PUT", ann.token, subscription("https://evil.example/x"))),
        )
        assertEquals(400 to "bad_json", code(call(port, "/push/subscription", "PUT", ann.token, "{}")))
        val unsubscribe = """{"endpoint":"https://fcm.googleapis.com/fcm/send/abc"}"""
        assertEquals(401, call(port, "/push/subscription", "DELETE", body = unsubscribe).first)
        assertEquals(204, call(port, "/push/subscription", "DELETE", ann.token, unsubscribe).first)
        assertEquals(204, call(port, "/push/subscription", "DELETE", ann.token, unsubscribe).first)
        assertEquals(emptyList(), service.withStore { it.loadPushSubscriptions() })
    }

    @Test
    fun followingIsKeptPerPlayer() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val port = start(null)

        fun follow(
            id: String,
            on: Boolean,
        ) = call(port, "/me/follows", "POST", ann.token, "{\"playerId\":\"$id\",\"follow\":$on}")

        fun ids(answer: Pair<Int, String>): List<String> {
            assertEquals(200, answer.first)
            return GebitesJson.decodeFromString(FollowsDto.serializer(), answer.second).players.map { it.playerId }
        }
        assertEquals(401, call(port, "/me/follows").first)
        assertEquals(emptyList(), ids(call(port, "/me/follows", token = ann.token)))
        assertEquals(listOf(bob.player.id), ids(follow(bob.player.id, true)))
        assertEquals(listOf(bob.player.id), ids(follow(bob.player.id, true)))
        assertEquals(listOf(bob.player.id), ids(call(port, "/me/follows", token = ann.token)))
        assertEquals(emptyList(), ids(call(port, "/me/follows", token = bob.token)))
        assertEquals(400 to "own_player", code(follow(ann.player.id, true)))
        assertEquals(404 to "no_player", code(follow("nobody", true)))
        assertEquals(emptyList(), ids(follow(bob.player.id, false)))
    }

    @Test
    fun withoutAPublicUrlThereIsNoPush() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(null)
        assertEquals(404 to "push_off", code(call(port, "/push/key")))
        assertEquals(404 to "push_off", code(call(port, "/push/subscription", "PUT", ann.token, subscription())))
        assertEquals(401, call(port, "/push/subscription", "PUT", body = subscription()).first)
        val unsubscribe = """{"endpoint":"https://fcm.googleapis.com/fcm/send/abc"}"""
        assertEquals(204, call(port, "/push/subscription", "DELETE", ann.token, unsubscribe).first)
    }
}
