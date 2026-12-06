package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackResult
import de.gebites.core.api.FeedbackUpload
import de.gebites.core.api.RegisterRequest
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals

/** `POST /api/v1/feedback` over a real (CIO) server on a free port. */
class FeedbackHttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code") }
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        service.close()
    }

    private fun start(feedback: FeedbackStore?): Int {
        val s = embeddedServer(CIO, host = "127.0.0.1", port = 0) { module(service, feedback = feedback) }
        server = s.start(wait = false)
        return runBlocking {
            s.engine
                .resolvedConnectors()
                .first()
                .port
        }
    }

    private fun post(
        port: Int,
        body: ByteArray,
        token: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1/feedback").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json")
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            try {
                c.outputStream.use { it.write(body) }
            } catch (_: IOException) {
                // The server may answer (413) and close before the whole body is sent
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to stream?.use { it.readBytes().decodeToString() }.orEmpty()
        } finally {
            c.disconnect()
        }
    }

    private fun json(r: FeedbackUpload) = GebitesJson.encodeToString(FeedbackUpload.serializer(), r).encodeToByteArray()

    @Test
    fun needsATokenAndKeepsTheReport() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(FeedbackStore(tmp.root.resolve("feedback")))
        val r = feedback(screenPng = FAKE_PNG)
        assertEquals(401, post(port, json(r)).first)
        val (status, body) = post(port, json(r), ann.token)
        assertEquals(200, status)
        assertEquals(FeedbackResult(r.id), GebitesJson.decodeFromString(FeedbackResult.serializer(), body))
        val (again, againBody) = post(port, json(r), ann.token)
        assertEquals(
            200 to true,
            again to GebitesJson.decodeFromString(FeedbackResult.serializer(), againBody).duplicate,
        )
        assertEquals(
            413,
            post(port, ByteArray(ApiLimits.MAX_FEEDBACK_BYTES + 1) { ' '.code.toByte() }, ann.token).first,
        )
    }

    @Test
    fun noStoreNoRoute() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(null)
        assertEquals(404, post(port, json(feedback()), ann.token).first)
    }
}
