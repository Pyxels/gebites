package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ColorUsageDto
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

/** The routes over a real (CIO) server on a free port. */
class HttpTest {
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

    private fun get(
        port: Int,
        path: String,
        token: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1$path").toURL().openConnection() as HttpURLConnection
        try {
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to stream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }

    @Test
    fun playersNeedATokenColorsDoNot() {
        val ann = service.register(RegisterRequest("Ann", 2, "code"))
        service.register(RegisterRequest("Bob", 2, "code"))
        val port = start()
        assertEquals(200 to "ok", get(port, "/health"))
        assertEquals(401, get(port, "/players").first)
        assertEquals(401, get(port, "/players", token = "wrong").first)
        val (status, body) = get(port, "/players", token = ann.token)
        assertEquals(200, status)
        assertEquals(listOf("Ann", "Bob"), GebitesJson.decodeFromString(ListPlayers, body).map { it.name })
        val (colorStatus, colors) = get(port, "/colors")
        assertEquals(200, colorStatus)
        val counts = GebitesJson.decodeFromString(ColorUsageDto.serializer(), colors).counts
        assertEquals(2, counts[2])
        assertEquals(2, counts.sum())
        assertFalse("Ann" in colors)
        assertFalse(ann.player.id in colors)
    }

    private companion object {
        val ListPlayers =
            kotlinx.serialization.builtins.ListSerializer(
                de.gebites.core.api.PlayerDto
                    .serializer(),
            )
    }
}
