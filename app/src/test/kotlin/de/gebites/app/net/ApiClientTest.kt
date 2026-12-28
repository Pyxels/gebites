package de.gebites.app.net

import com.sun.net.httpserver.HttpServer
import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorChange
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.GarminIntervalRequest
import de.gebites.core.api.JoinProposal
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.MyRunDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PairingCodeDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.PolarConnectRequest
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.RecapDto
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
    fun polarConnectsChecksAndImports() {
        respond("/me/polar", 200, """{"offered":true,"connected":true,"status":"ok"}""")
        respond("/me/polar/connect", 200, """{"authorizationUrl":"https://polar.example/x"}""")
        respond("/me/polar/import/e1", 200, """{"runId":"r1","loops":1}""")
        server.start()
        val client = ApiClient(url, "tok")
        assertEquals(PolarStateDto(offered = true, connected = true, status = "ok"), client.polarState())
        assertEquals("Bearer tok", authorization)
        assertEquals("https://polar.example/x", client.polarConnect().authorizationUrl)
        assertEquals(PolarConnectRequest(true), GebitesJson.decodeFromString(PolarConnectRequest.serializer(), body!!))
        assertEquals("r1", client.polarImport("e1", again = true).runId)
        assertEquals("", body)
    }

    @Test
    fun garminOnTheServerIsCheckedChangedAndRemoved() {
        respond("/me/garmin/check", 200, """{"offered":true,"place":"server","checking":true}""")
        respond("/me/garmin/interval", 200, """{"offered":true,"place":"server","intervalMinutes":30}""")
        respond("/me/garmin/remove", 200, """{"offered":true}""")
        respond("/me/garmin/import/7", 200, """{"runId":"r1","loops":1}""")
        server.start()
        val client = ApiClient(url, "tok")
        assertEquals(true, client.garminCheck().checking)
        assertEquals(30, client.garminInterval(30).intervalMinutes)
        assertEquals(
            GarminIntervalRequest(30),
            GebitesJson.decodeFromString(GarminIntervalRequest.serializer(), body!!),
        )
        assertEquals("none", client.garminRemove().place)
        assertEquals("r1", client.garminImport("7", again = false).runId)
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
    fun pairPostsTheCodeWithoutAToken() {
        val response = RegisterResponse(PlayerDto("a", "Ann", 1), "tok2")
        respond("/pair", 200, GebitesJson.encodeToString(RegisterResponse.serializer(), response))
        server.start()
        val request = PairRequest("abcd2345", "Pixel 8", "6f1c1d9e-0000-4000-8000-000000000000")
        assertEquals(response, ApiClient(url, null).pair(request))
        assertEquals(request, GebitesJson.decodeFromString(PairRequest.serializer(), body!!))
        assertEquals(null, authorization)
    }

    @Test
    fun devicesListRevokeAndPairing() {
        val devices = """[{"id":"d1","label":"Pixel 8","createdAtMs":5,"lastSeenAtMs":9,"current":true}]"""
        respond("/me/devices", 200, devices)
        respond("/me/devices/d2/revoke", 200, devices)
        respond("/me/pairing", 200, """{"code":"abcd2345","untilMs":600000}""")
        server.start()
        val client = ApiClient(url, "tok")
        val mine = listOf(DeviceDto("d1", "Pixel 8", 5, 9, current = true))
        assertEquals(mine, client.devices())
        assertEquals(mine, client.revokeDevice("d2"))
        assertEquals("", body)
        assertEquals(PairingCodeDto("abcd2345", 600_000), client.pairingCode())
        assertEquals("", body)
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

    @Test
    fun myViewIsAConditionalGet() {
        val asked = ArrayList<String?>()
        server.createContext("/api/v1/view/me") { exchange ->
            val known = exchange.requestHeaders.getFirst("If-None-Match")
            asked += known
            exchange.responseHeaders.add("ETag", "\"v1\"")
            if (known == "\"v1\"") {
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
                return@createContext
            }
            val run =
                listOf(
                    """"runId":"r1","seq":3,"startedAtMs":1,"endedAtMs":2,"acceptedAtMs":4,"imported":true""",
                    """"claimM2":9.5,"gainedM2":9.5,"takenFrom":{},"sharedWith":["b"],"sharedM2":1.0""",
                    """"source":"polar"""",
                ).joinToString(",")
            val bytes = """{"runs":[{$run}]}""".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val first = ApiClient(url, "tok").myView(null)
        assertEquals("\"v1\"", first?.etag)
        assertEquals(
            listOf(MyRunDto("r1", 3, 1, 2, 4, true, 9.5, 9.5, emptyMap(), listOf("b"), 1.0, source = "polar")),
            first?.body?.runs,
        )
        assertEquals(null, ApiClient(url, "tok").myView("\"v1\""))
        assertEquals(listOf(null, "\"v1\""), asked)
    }

    @Test
    fun aRecapIsAskedForByItsSeasonWithTheTagOfTheLast() {
        val asked = ArrayList<Pair<String?, String?>>()
        server.createContext("/api/v1/view/recap") { exchange ->
            val known = exchange.requestHeaders.getFirst("If-None-Match")
            asked += exchange.requestURI.query to known
            exchange.responseHeaders.add("ETag", "\"v1\"")
            if (known == "\"v1\"") {
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
                return@createContext
            }
            val bytes = """{"season":"2026-11","podium":[],"runsClaimed":3,"existed":true,"scorers":2}""".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val first = ApiClient(url, "tok").recap("2026-11", null)
        assertEquals("\"v1\"", first?.etag)
        assertEquals(RecapDto("2026-11", emptyList(), runsClaimed = 3, scorers = 2), first?.body)
        assertEquals(null, ApiClient(url, "tok").recap("2026-11", "\"v1\""))
        assertEquals(listOf<Pair<String?, String?>>("season=2026-11" to null, "season=2026-11" to "\"v1\""), asked)
    }

    @Test
    fun myViewOfAnOlderServerIsA404() {
        respond("/view/me", 404, """{"code":"not_found"}""")
        server.start()
        val e = assertFailsWith<ApiError.Http> { ApiClient(url, "tok").myView(null) }
        assertEquals(404, e.status)
    }
}
