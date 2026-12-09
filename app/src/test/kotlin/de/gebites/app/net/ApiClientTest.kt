package de.gebites.app.net

import com.sun.net.httpserver.HttpServer
import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorChange
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.JoinProposal
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunTrackDto
import org.junit.After
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ApiClientTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private var authorization: String? = null
    private var body: String? = null

    private val url get() = "http://127.0.0.1:${server.address.port}"

    private fun respond(
        path: String,
        status: Int,
        json: String,
    ) {
        server.createContext("/api/v1$path") { exchange ->
            authorization = exchange.requestHeaders.getFirst("Authorization")
            body = exchange.requestBody.readBytes().decodeToString()
            val bytes = json.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @After
    fun stop() {
        server.stop(0)
    }

    @Test
    fun bearerHeaderIsSent() {
        respond("/players", 200, """[{"id":"a","name":"Ann","colorIndex":1}]""")
        server.start()
        assertEquals(listOf(PlayerDto("a", "Ann", 1)), ApiClient(url, "tok").players())
        assertEquals("Bearer tok", authorization)
        ApiClient(url, null).players()
        assertEquals(null, authorization)
    }

    @Test
    fun healthAndColors() {
        server.createContext("/api/v1/health") { exchange ->
            val bytes = "ok".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        respond("/colors", 200, """{"counts":[2,0,1]}""")
        server.start()
        ApiClient(url, null).health()
        assertEquals(ColorUsageDto(listOf(2, 0, 1)), ApiClient(url, null).colors())
        assertEquals(null, authorization)
    }

    @Test
    fun anotherServersHealthIsNoAnswer() {
        respond("/health", 200, "<html>hello</html>")
        server.start()
        assertFailsWith<ApiError.Network> { ApiClient(url, null).health() }
    }

    @Test
    fun bodyRoundTrips() {
        val response = RegisterResponse(PlayerDto("a", "Ann", 1), "tok")
        respond("/register", 200, GebitesJson.encodeToString(RegisterResponse.serializer(), response))
        server.start()
        val request = RegisterRequest("Ann", 1, "code")
        assertEquals(response, ApiClient(url, null).register(request))
        assertEquals(request, GebitesJson.decodeFromString(RegisterRequest.serializer(), body!!))
    }

    @Test
    fun setColorPostsToMe() {
        respond("/me/color", 200, """{"id":"a","name":"Ann","colorIndex":3}""")
        server.start()
        assertEquals(PlayerDto("a", "Ann", 3), ApiClient(url, "tok").setColor(3))
        assertEquals("Bearer tok", authorization)
        assertEquals(ColorChange(3), GebitesJson.decodeFromString(ColorChange.serializer(), body!!))
    }

    @Test
    fun joinRequestsPostWithAndWithoutABody() {
        val request =
            """{"id":"j1","fromPlayerId":"a","fromClaimSeq":1,"toPlayerId":"b","toClaimSeq":2,""" +
                """"createdAtMs":5,"expiresAtMs":9,"status":"open"}"""
        respond("/join-requests", 200, request)
        respond(
            "/join-requests/j1/accept",
            200,
            """{"seq":3,"kind":"join","claimSeq":2,"withSeq":1,"playerId":"b","atMs":7}""",
        )
        server.start()
        val client = ApiClient(url, "tok")
        assertEquals("j1", client.proposeJoin(1, 2).id)
        assertEquals(JoinProposal(1, 2), GebitesJson.decodeFromString(JoinProposal.serializer(), body!!))
        assertEquals(LinkEventDto(3, "join", 2, 1, "b", 7), client.acceptJoin("j1"))
        assertEquals("", body)
        assertEquals("Bearer tok", authorization)
    }

    @Test
    fun runTrackGetsAnyRun() {
        val track = RunTrackDto("r1", "p2", 1, 9, listOf(TrackPoint(50.1, 8.6, 1)), closingLine = emptyList())
        respond("/runs/r1/track", 200, GebitesJson.encodeToString(RunTrackDto.serializer(), track))
        server.start()
        assertEquals(track, ApiClient(url, "tok").runTrack("r1"))
        assertEquals("Bearer tok", authorization)
    }

    @Test
    fun closeRunPostsAnEmptyBody() {
        val claim = ClaimDto(4, "a", "r1", 9, emptyList(), closing = true)
        val result = CloseRunResult("r1", claim, 1, 91.0, 40_000.0, 30_000.0, mapOf("b" to 10_000.0), 9)
        respond("/runs/r1/close", 200, GebitesJson.encodeToString(CloseRunResult.serializer(), result))
        server.start()
        assertEquals(result, ApiClient(url, "tok").closeRun("r1"))
        assertEquals("", body)
        assertEquals("Bearer tok", authorization)
    }

    @Test
    fun errorBodyBecomesHttpError() {
        respond("/register", 409, """{"code":"name_taken","message":"That name is taken"}""")
        respond("/players", 502, "<html>bad gateway</html>")
        server.start()
        val e = assertFailsWith<ApiError.Http> { ApiClient(url, null).register(RegisterRequest("Ann", 1, "c")) }
        assertEquals(409 to "name_taken", e.status to e.code)
        val gateway = assertFailsWith<ApiError.Http> { ApiClient(url, null).players() }
        assertEquals(502 to "http_502", gateway.status to gateway.code)
    }

    @Test
    fun closedPortIsNetworkError() {
        val port = ServerSocket(0).use { it.localPort }
        assertFailsWith<ApiError.Network> { ApiClient("http://127.0.0.1:$port", null).players() }
    }
}
