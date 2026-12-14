package de.gebites.core.garmin

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.gebites.core.TrackPoint
import org.junit.After
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarminApiTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val headers = HashMap<String, String?>()
    private var method: String? = null
    private var query: String? = null
    private val now = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()

    private val url get() = "http://127.0.0.1:${server.address.port}"
    private val api by lazy { HttpGarminApi(url) { now } }

    private val key = GarminKey("secret-key-123")
    private val token = GarminToken("eyJhbGciOiJIUzI1NiJ9.e30.sig-token-456")

    private fun respond(
        path: String,
        status: Int,
        body: ByteArray,
        extra: Map<String, String> = emptyMap(),
    ) {
        server.createContext(path) { exchange: HttpExchange ->
            method = exchange.requestMethod
            query = exchange.requestURI.rawQuery
            headers["Authorization"] = exchange.requestHeaders.getFirst("Authorization")
            headers["Accept"] = exchange.requestHeaders.getFirst("Accept")
            exchange.requestBody.readBytes()
            for ((k, v) in extra) exchange.responseHeaders.add(k, v)
            exchange.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
            exchange.responseBody.use { if (body.isNotEmpty()) it.write(body) }
        }
    }

    @After
    fun stop() {
        server.stop(0)
    }

    @Test
    fun tokenRequestSendsTheKeyAndAcceptsAnything() {
        respond(HttpGarminApi.TOKEN_PATH, 200, "${token.value}\n".toByteArray())
        server.start()
        assertEquals(token.value, api.token(key).value)
        assertEquals("POST", method)
        assertEquals("ApiKey secret-key-123", headers["Authorization"])
        assertEquals("*/*", headers["Accept"])
    }

    @Test
    fun aTokenThatIsNoTokenIsMalformed() {
        respond(HttpGarminApi.TOKEN_PATH, 200, "<html>hello there</html>".toByteArray())
        server.start()
        assertIs<GarminError.Malformed>(assertFailsWith<GarminError> { api.token(key) })
    }

    @Test
    fun activityListWithBearerAndUnknownFields() {
        val json =
            """
            [{"activityId":21000000001,"activityName":"Run","activityType":{"typeId":1,"typeKey":"running"},
              "sportTypeId":1,"startTimeGMT":"2026-12-07 08:00:00","startTimeLocal":"2026-12-07 09:00:00",
              "endTimeGMT":"2026-12-07 08:30:00","beginTimestamp":1796630400000,"duration":1790.5,
              "elapsedDuration":1800.0,"distance":5012.3,"startLatitude":50.1,"startLongitude":8.6,
              "isManualActivity":false,"privacy":{"typeKey":"private"},"hasPolyline":null,"extra":[1,2]},
             {"activityId":21000000002,"activityType":{"typeKey":"treadmill_running"},"startLatitude":null}]
            """.trimIndent()
        respond(HttpGarminApi.LIST_PATH, 200, json.toByteArray())
        server.start()
        val list = api.activities(token, 0, 20)
        assertEquals("Bearer ${token.value}", headers["Authorization"])
        assertEquals("start=0&limit=20", query)
        assertEquals(2, list.size)
        val a = list[0]
        assertEquals(21000000001L, a.activityId)
        assertEquals("running", a.typeKey)
        assertEquals(1796630400000L, a.startMs)
        assertEquals(Instant.parse("2026-12-07T08:30:00Z").toEpochMilli(), a.endMs)
        assertEquals(5012.3, a.distance)
        assertFalse(a.isManualActivity!!)
        assertNull(list[1].startLatitude)
        assertNull(list[1].endMs)
    }

    @Test
    fun endFromStartAndElapsedTime() {
        val a = GarminActivity(1, startTimeGmt = "2026-12-07 08:00:00", elapsedDuration = 600.0)
        assertEquals(Instant.parse("2026-12-07T08:10:00Z").toEpochMilli(), a.endMs)
        assertNull(GarminActivity(1, startTimeGmt = "yesterday", elapsedDuration = 600.0).endMs)
    }

    @Test
    fun aBrokenListIsMalformed() {
        respond(HttpGarminApi.LIST_PATH, 200, """{"error":"nope"}""".toByteArray())
        server.start()
        assertIs<GarminError.Malformed>(assertFailsWith<GarminError> { api.activities(token, 0, 20) })
    }

    @Test
    fun zippedAndBareFit() {
        val fit = fitOf(squareLoop().take(5))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/1", 200, zipOf("1_ACTIVITY.fit" to fit))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/2", 200, fit)
        respond("${HttpGarminApi.DOWNLOAD_PATH}/3", 200, zipOf("readme.txt" to "hi".toByteArray(), "3.fit" to fit))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/4", 200, zipOf("only.bin" to fit))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/5", 200, "not a file".toByteArray())
        server.start()
        assertContentEquals(fit, api.fit(token, 1))
        assertEquals("Bearer ${token.value}", headers["Authorization"])
        assertContentEquals(fit, api.fit(token, 2))
        assertContentEquals(fit, api.fit(token, 3))
        assertContentEquals(fit, api.fit(token, 4))
        assertIs<GarminError.Malformed>(assertFailsWith<GarminError> { api.fit(token, 5) })
    }

    @Test
    fun inflateCapHolds() {
        // 1 MiB of zeros compresses to about 1 KiB: the cap counts what comes out
        val bomb = zipOf("big.fit" to ByteArray(1024 * 1024))
        assertTrue(bomb.size < 10_000)
        assertIs<GarminError.Malformed>(assertFailsWith<GarminError> { HttpGarminApi.unpack(bomb, maxFit = 64 * 1024) })
        assertEquals(1024 * 1024, HttpGarminApi.unpack(bomb, maxFit = 2 * 1024 * 1024).size)
        // Skipped entries count too: many of them cannot inflate past the cap
        val first = fitOf(squareLoop().take(3))
        val padded = zipOf("a.bin" to first, "b.bin" to ByteArray(512 * 1024), "c.bin" to ByteArray(512 * 1024))
        assertIs<GarminError.Malformed>(
            assertFailsWith<GarminError> { HttpGarminApi.unpack(padded, maxFit = 768 * 1024) },
        )
        assertContentEquals(first, HttpGarminApi.unpack(padded, maxFit = 2 * 1024 * 1024))
        assertIs<GarminError.Malformed>(
            assertFailsWith<GarminError> {
                HttpGarminApi.unpack(
                    byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 9, 9),
                )
            },
        )
    }

    @Test
    fun downloadCapHolds() {
        respond("${HttpGarminApi.DOWNLOAD_PATH}/1", 200, ByteArray(HttpGarminApi.MAX_DOWNLOAD_BYTES + 1))
        server.start()
        assertIs<GarminError.Malformed>(assertFailsWith<GarminError> { api.fit(token, 1) })
    }

    @Test
    fun errorStatuses() {
        respond(HttpGarminApi.TOKEN_PATH, 401, ByteArray(0))
        respond("/k403${HttpGarminApi.TOKEN_PATH}", 403, ByteArray(0))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/401", 401, "{}".toByteArray())
        respond("${HttpGarminApi.DOWNLOAD_PATH}/403", 403, ByteArray(0))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/429", 429, ByteArray(0))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/4290", 429, ByteArray(0), mapOf("Retry-After" to "120"))
        val date =
            DateTimeFormatter.RFC_1123_DATE_TIME.format(
                Instant.ofEpochMilli(now + 600_000).atOffset(ZoneOffset.UTC),
            )
        respond("${HttpGarminApi.DOWNLOAD_PATH}/4291", 429, ByteArray(0), mapOf("Retry-After" to date))
        respond("${HttpGarminApi.DOWNLOAD_PATH}/500", 500, "secret-key-123 boom".toByteArray())
        respond("${HttpGarminApi.DOWNLOAD_PATH}/404", 404, ByteArray(0))
        server.start()
        assertEquals(401, assertIs<GarminError.KeyRejected>(assertFailsWith<GarminError> { api.token(key) }).status)
        val k403 = HttpGarminApi("$url/k403") { now }
        assertEquals(403, assertIs<GarminError.KeyRejected>(assertFailsWith<GarminError> { k403.token(key) }).status)
        assertEquals(
            401,
            assertIs<GarminError.Unauthorized>(assertFailsWith<GarminError> { api.fit(token, 401) }).status,
        )
        assertEquals(
            403,
            assertIs<GarminError.Unauthorized>(assertFailsWith<GarminError> { api.fit(token, 403) }).status,
        )
        assertNull(assertIs<GarminError.RateLimited>(assertFailsWith<GarminError> { api.fit(token, 429) }).retryAfterMs)
        assertEquals(
            120_000L,
            assertIs<GarminError.RateLimited>(assertFailsWith<GarminError> { api.fit(token, 4290) }).retryAfterMs,
        )
        assertEquals(
            600_000L,
            assertIs<GarminError.RateLimited>(assertFailsWith<GarminError> { api.fit(token, 4291) }).retryAfterMs,
        )
        assertEquals(500, assertIs<GarminError.Server>(assertFailsWith<GarminError> { api.fit(token, 500) }).status)
        assertEquals(404, assertIs<GarminError.Server>(assertFailsWith<GarminError> { api.fit(token, 404) }).status)
    }

    @Test
    fun noConnectionIsNetwork() {
        val port = ServerSocket(0).use { it.localPort }
        val offline = HttpGarminApi("http://127.0.0.1:$port") { now }
        assertIs<GarminError.Network>(assertFailsWith<GarminError> { offline.token(key) })
        assertIs<GarminError.Network>(assertFailsWith<GarminError> { offline.activities(token, 0, 20) })
    }

    @Test
    fun onlyHttps() {
        assertFailsWith<IllegalArgumentException> { HttpGarminApi("http://example.org") }
        HttpGarminApi()
    }

    @Test
    fun theKeyAndTokenNeverShow() {
        assertEquals("GarminKey(redacted)", key.toString())
        assertFalse(token.toString().contains(token.value))
        assertFalse("$token".contains("sig-token"))
        respond(HttpGarminApi.TOKEN_PATH, 401, "secret-key-123".toByteArray())
        respond("${HttpGarminApi.DOWNLOAD_PATH}/1", 500, "eyJ secret-key-123".toByteArray())
        respond(HttpGarminApi.LIST_PATH, 401, ByteArray(0))
        server.start()
        val errors =
            listOf(
                assertFailsWith<GarminError> { api.token(key) },
                assertFailsWith<GarminError> { api.fit(token, 1) },
                assertFailsWith<GarminError> { api.activities(token, 0, 20) },
                assertFailsWith<GarminError> { HttpGarminApi("http://127.0.0.1:1") { now }.token(key) },
            )
        for (e in errors) {
            val text = e.stackTraceToString() + e.toString()
            assertFalse(text.contains(key.value), text)
            assertFalse(text.contains("sig-token"), text)
            assertFalse(text.contains("eyJ"), text)
        }
        assertEquals("Garmin key refused: HTTP 401", errors[0].message)
        assertEquals("Garmin error: HTTP 500", errors[1].message)
        assertEquals("Garmin token refused: HTTP 401", errors[2].message)
        assertEquals("Garmin unreachable: ${HttpGarminApi.TOKEN_PATH}", errors[3].message)
    }

    /** A few points of a walk, one second apart. */
    private fun squareLoop(): List<TrackPoint> =
        (0 until 10).map { TrackPoint(50.1 + it * 1e-5, 8.6, 1_000L * (it + 1)) }

    @Test
    fun retryAfter() {
        assertEquals(5_000L, HttpGarminApi.retryAfterMs(" 5 ", now))
        assertNull(HttpGarminApi.retryAfterMs("-5", now))
        assertNull(HttpGarminApi.retryAfterMs("soon", now))
        assertNull(HttpGarminApi.retryAfterMs(null, now))
        assertEquals(0L, HttpGarminApi.retryAfterMs("Mon, 07 Dec 2026 11:00:00 GMT", now))
    }
}
