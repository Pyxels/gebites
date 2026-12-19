package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackNoticesDto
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
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
    fun takesAReportFromTheWebApp() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val dir = tmp.root.resolve("feedback")
        val port = start(FeedbackStore(dir))
        // As the web app sends it: no pictures, its browser as the model, a run it fetched from the server
        val id = "0b8e7c52-3f4a-4c2e-9a51-6d1f0e2b7a10"
        val body =
            """
            {"id":"$id","createdAtMs":1000,"kind":"idea","text":"More colours",
            "diagnostics":{"appVersion":"0.12.0","appVersionCode":0,"sdkInt":0,"manufacturer":"",
            "model":"Firefox on Linux","screenWidthPx":1920,"screenHeightPx":1080,"densityDpi":160,"fontScale":1,
            "locale":"en-GB","zone":"Europe/Berlin","screen":"run-detail","syncStatus":"ok","pendingRuns":0,
            "runState":"idle","runPoints":0,"playerId":"p1","playerName":"Ann","client":"web",
            "userAgent":"Mozilla/5.0 (X11; Linux x86_64) Firefox/140.0"},
            "trail":[{"atMs":900,"what":"screen: map to run-detail"}],
            "run":{"source":"viewed","runId":"r1","startedAtMs":1,"endedAtMs":2,"imported":true,
            "points":[{"lat":50.0,"lon":8.0,"tMs":1}],"segmentStarts":[0]},"dropped":[]}
            """.trimIndent()
        val (status, answer) = post(port, body.encodeToByteArray(), ann.token)
        assertEquals(200, status)
        assertEquals(FeedbackResult(id), GebitesJson.decodeFromString(FeedbackResult.serializer(), answer))
        val report = dir.listFiles().orEmpty().single { it.name.endsWith(id) }
        assertEquals(listOf("report.json", "run.json"), report.list().orEmpty().sorted())
        val stored = GebitesJson.decodeFromString(StoredFeedback.serializer(), report.resolve("report.json").readText())
        assertEquals("web" to "Firefox on Linux", stored.diagnostics.client to stored.diagnostics.model)
        assertEquals(listOf("run.json"), stored.files)
    }

    @Test
    fun noStoreNoRoute() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start(null)
        assertEquals(404, post(port, json(feedback()), ann.token).first)
        assertEquals(404, get(port, ann.token).first)
    }

    private fun get(
        port: Int,
        token: String? = null,
    ): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/api/v1/feedback/notices").toURL().openConnection() as HttpURLConnection
        try {
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            return status to stream?.use { it.readBytes().decodeToString() }.orEmpty()
        } finally {
            c.disconnect()
        }
    }

    private fun notices(body: String) = GebitesJson.decodeFromString(FeedbackNoticesDto.serializer(), body)

    @Test
    fun noticesGoToFeedbackAdminsAsTheDatabaseSaysAtOnce() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val bob = service.register(RegisterRequest("Bob", 1, "code"))
        val port = start(FeedbackStore(tmp.root.resolve("feedback")))
        val r = feedback(text = "The map jumps")
        assertEquals(200, post(port, json(r), bob.token).first)
        assertEquals(401, get(port).first)
        // Not an admin: nothing, not even that there are reports
        val (status, body) = get(port, ann.token)
        assertEquals(200 to FeedbackNoticesDto(admin = false), status to notices(body).copy(atMs = null))
        assertTrue(notices(body).atMs!! > 0)
        // The host sets the flag in the database while the server runs: it applies with the next call
        DriverManager.getConnection("jdbc:sqlite:${tmp.root.resolve("g.db").path}").use { c ->
            c.createStatement().use { it.executeUpdate("UPDATE players SET feedback_admin = 1 WHERE name = 'Ann'") }
        }
        val answer = notices(get(port, ann.token).second)
        assertEquals(true, answer.admin)
        assertEquals(
            listOf(Triple(r.id, "Bob", "The map jumps")),
            answer.reports.map { Triple(it.id, it.playerName, it.preview) },
        )
        // Bob is no admin, and an admin never hears of their own reports
        assertEquals(FeedbackNoticesDto(admin = false), notices(get(port, bob.token).second).copy(atMs = null))
        assertEquals(200, post(port, json(feedback()), ann.token).first)
        assertEquals(listOf(r.id), notices(get(port, ann.token).second).reports.map { it.id })
    }
}
