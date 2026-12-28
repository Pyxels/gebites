package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.GpxPreviewDto
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.MyViewDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RunPlaybackDto
import de.gebites.core.api.VersionDto
import de.gebites.core.geo.LocalProjection
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The web app's routes and its files, over a real (CIO) server on a free port. */
class WebHttpTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private val now = 1_796_558_400_000L
    private val service by lazy { GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }) }
    private var server: EmbeddedServer<*, *>? = null

    @After
    fun stop() {
        server?.stop(0, 0)
        service.close()
    }

    private fun start(webDir: File? = null): Int {
        val s =
            embeddedServer(
                CIO,
                host = "127.0.0.1",
                port = 0,
            ) { module(service, webDir = webDir) }.start(wait = false)
        server = s
        return runBlocking {
            s.engine
                .resolvedConnectors()
                .first()
                .port
        }
    }

    private class Answer(
        val status: Int,
        val body: String,
        val headers: Map<String, List<String>>,
    ) {
        fun header(name: String): String? =
            headers.entries
                .firstOrNull { it.key.equals(name, true) }
                ?.value
                ?.first()
    }

    private fun call(
        port: Int,
        path: String,
        token: String? = null,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Answer {
        val c = URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            body?.let { text ->
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/gpx+xml")
                c.outputStream.use { it.write(text.toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val text = stream?.use { it.readBytes().decodeToString() }.orEmpty()
            return Answer(status, text, c.headerFields.filterKeys { it != null })
        } finally {
            c.disconnect()
        }
    }

    @Test
    fun theViewsNeedATokenAndAnswer304WhenUnchanged() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val player = assertNotNull(service.authenticate(ann.token))
        service.upload(player, upload(square()))
        val port = start()
        for (path in listOf("/api/v1/view/map", "/api/v1/view/me")) {
            assertEquals(401, call(port, path).status)
            assertEquals(401, call(port, path, token = "wrong").status)
            val first = call(port, path, ann.token)
            assertEquals(200, first.status)
            val tag = assertNotNull(first.header("ETag"))
            assertEquals("no-cache", first.header("Cache-Control"))
            val again = call(port, path, ann.token, headers = mapOf("If-None-Match" to tag))
            assertEquals(304, again.status)
            assertEquals("", again.body)
            assertEquals(tag, again.header("ETag"))
            assertEquals(200, call(port, path, ann.token, headers = mapOf("If-None-Match" to "\"old\"")).status)
        }
        val map = GebitesJson.decodeFromString(MapViewDto.serializer(), call(port, "/api/v1/view/map", ann.token).body)
        assertEquals(listOf(player.id), map.lands.single().owners)
        val me = GebitesJson.decodeFromString(MyViewDto.serializer(), call(port, "/api/v1/view/me", ann.token).body)
        assertEquals(1L, me.runs.single().seq)
    }

    @Test
    fun theStoriesNeedATokenAnswer304AndSayWhatIsMissing() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val player = assertNotNull(service.authenticate(ann.token))
        val run = upload(square())
        service.upload(player, run)
        val port = start()
        val p = LocalProjection(52.5, 13.4)
        val inside = "lon=${p.lon(100.0)}&lat=${p.lat(100.0)}"
        val paths =
            listOf(
                "/api/v1/view/land-story?$inside",
                "/api/v1/view/player/${player.id}",
                "/api/v1/view/runs/${run.id}",
                "/api/v1/view/history",
                "/api/v1/view/history/at?seq=1",
                "/api/v1/view/standings/graph",
                "/api/v1/view/recap?season=2026-11",
                "/api/v1/view/taken?since=0",
                "/api/v1/view/news",
                "/api/v1/view/news?at=0&claim=0",
                "/api/v1/view/fresh?since=0",
                "/api/v1/view/aged?since=0",
                "/api/v1/view/aged?since=0&bbox=13.39,52.49,13.41,52.51",
            )
        for (path in paths) {
            assertEquals(401, call(port, path).status, path)
            val first = call(port, path, ann.token)
            assertEquals(200, first.status, path)
            val tag = assertNotNull(first.header("ETag"))
            assertEquals("no-cache", first.header("Cache-Control"))
            val again = call(port, path, ann.token, headers = mapOf("If-None-Match" to tag))
            assertEquals(304, again.status, path)
            assertEquals("", again.body)
        }
        val story =
            GebitesJson.decodeFromString(LandStoryDto.serializer(), call(port, paths[0], ann.token).body)
        assertEquals(run.id, story.runId)
        val frame = GebitesJson.decodeFromString(HistoryFrameDto.serializer(), call(port, paths[4], ann.token).body)
        assertEquals(listOf(player.id), frame.lands.single().owners)
        // Nobody's land: no story; unknown players, runs and claims; bad parameters
        val nowhere = call(port, "/api/v1/view/land-story?lon=13.0&lat=52.0", ann.token)
        assertEquals(204, nowhere.status)
        assertNotNull(nowhere.header("ETag"))
        assertEquals(404, call(port, "/api/v1/view/player/nobody", ann.token).status)
        assertEquals(404, call(port, "/api/v1/view/runs/nothing", ann.token).status)
        assertEquals(404, call(port, "/api/v1/view/history/at?seq=7", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/land-story?lon=200&lat=52", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/land-story?lat=52", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/history/at", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/taken", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/taken?since=-1", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/news?at=x&claim=0", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/news?at=0&claim=-1", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/fresh", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/fresh?since=-1", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/aged", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/aged?since=-1", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/aged?since=0&at=x", ann.token).status)
        for (bbox in listOf("1,2,3", "1,2,3,x", "13.41,52.49,13.39,52.51", "1,2,3,4,5", "NaN,1,2,3")) {
            assertEquals(400, call(port, "/api/v1/view/aged?since=0&bbox=$bbox", ann.token).status, bbox)
        }
        assertEquals(401, call(port, "/api/v1/view/runs/${run.id}/playback").status)
        val playback = call(port, "/api/v1/view/runs/${run.id}/playback", ann.token)
        assertEquals(200, playback.status)
        assertNotNull(playback.header("ETag"))
        assertEquals(1, GebitesJson.decodeFromString(RunPlaybackDto.serializer(), playback.body).loops.size)
        val noRun = call(port, "/api/v1/view/runs/nothing/playback", ann.token)
        assertEquals(404, noRun.status)
        assertEquals("no_run", GebitesJson.decodeFromString(ErrorDto.serializer(), noRun.body).code)
        assertEquals(400, call(port, "/api/v1/view/standings/graph?season=soon", ann.token).status)
        // No recap of a month not final, no new month's card once last month is
        assertEquals(404, call(port, "/api/v1/view/recap?season=2026-12", ann.token).status)
        assertEquals(400, call(port, "/api/v1/view/recap?season=soon", ann.token).status)
        assertEquals(404, call(port, "/api/v1/view/month-start", ann.token).status)
    }

    @Test
    fun aGpxFileIsPreviewed() {
        val ann = service.register(RegisterRequest("Ann", 0, "code"))
        val port = start()
        val text = gpx(timed(square(), now - 60 * 60 * 1000L))
        assertEquals(401, call(port, "/api/v1/import/gpx", method = "POST", body = text).status)
        val answer = call(port, "/api/v1/import/gpx", ann.token, "POST", text)
        assertEquals(200, answer.status)
        val preview = GebitesJson.decodeFromString(GpxPreviewDto.serializer(), answer.body)
        assertNotNull(preview.run)
        assertEquals(400, call(port, "/api/v1/import/gpx?again=maybe", ann.token, "POST", text).status)
        val again = call(port, "/api/v1/import/gpx?again=true", ann.token, "POST", text)
        assertEquals(preview, GebitesJson.decodeFromString(GpxPreviewDto.serializer(), again.body))
        val refused = call(port, "/api/v1/import/gpx", ann.token, "POST", "<gpx")
        assertEquals(200, refused.status)
        assertEquals("unreadable", GebitesJson.decodeFromString(GpxPreviewDto.serializer(), refused.body).refusal)
    }

    @Test
    fun theWebAppIsServedBesideTheApi() {
        val web =
            tmp.newFolder("web").apply {
                resolve("index.html").writeText("<html>app</html>")
                resolve("sw.js").writeText("// worker")
                resolve("assets").mkdir()
                resolve("assets/index-abc123.js").writeText("console.log(1)")
            }
        val port = start(web)
        val index = call(port, "/")
        assertEquals(200 to "<html>app</html>", index.status to index.body)
        assertEquals("no-cache", index.header("Cache-Control"))
        // An address of the app's own: the app
        val deep = call(port, "/runs/123")
        assertEquals(200 to "<html>app</html>", deep.status to deep.body)
        assertEquals("no-cache", deep.header("Cache-Control"))
        assertEquals("no-cache", call(port, "/sw.js").header("Cache-Control"))
        val asset = call(port, "/assets/index-abc123.js")
        assertEquals(200 to "console.log(1)", asset.status to asset.body)
        assertTrue("max-age=31536000" in assertNotNull(asset.header("Cache-Control")))
        // The API keeps its routes, and its unknown paths are no app
        val version = call(port, "/api/v1/version")
        assertEquals(200, version.status)
        GebitesJson.decodeFromString(VersionDto.serializer(), version.body)
        assertEquals(200 to "ok", call(port, "/health").let { it.status to it.body })
        val unknown = call(port, "/api/v1/nothing")
        assertEquals(404, unknown.status)
        assertTrue("app" !in unknown.body)
        assertEquals(404, call(port, "/api").status)
        val error = call(port, "/api/v1/view/map")
        assertEquals("unauthorized", GebitesJson.decodeFromString(ErrorDto.serializer(), error.body).code)
    }

    @Test
    fun withoutAWebDirNothingIsServedAtTheRoot() {
        val port = start()
        assertEquals(404, call(port, "/").status)
        assertEquals(404, call(port, "/index.html").status)
        assertNull(call(port, "/").header("ETag"))
    }
}
