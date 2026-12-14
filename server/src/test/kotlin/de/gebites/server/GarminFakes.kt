package de.gebites.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.gebites.core.TrackPoint
import de.gebites.core.fit.Fit
import de.gebites.core.garmin.HttpGarminApi
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToLong

/**
 * Garmin Connect's Personal API on a local port, as far as gebites calls it: the token exchange takes the keys in
 * [keys], the list serves [activities] (newest first), downloads serve [fits] as bare FIT files. [tokenStatus],
 * [listStatus] and [fitStatus] answer an error instead (with [retryAfter] on a 429); error bodies hold the last key
 * seen, so a client that read them into a message would show it.
 */
class FakeGarmin : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    val keys = HashSet<String>()
    val activities = CopyOnWriteArrayList<FakeActivity>()
    val fits = HashMap<Long, ByteArray>()
    var tokenStatus: Int? = null
    var listStatus: Int? = null
    val fitStatus = HashMap<Long, Int>()
    var retryAfter: String? = null

    /** The list waits for this gate when set ([listWaiting] counts the waiting calls). */
    @Volatile
    var listGate: java.util.concurrent.CountDownLatch? = null

    @Volatile
    var listWaiting = 0

    var tokenCalls = 0
    var listCalls = 0
    val fitCalls = CopyOnWriteArrayList<Long>()
    private var lastKey = ""
    private var issued = 0

    val url: String get() = "http://127.0.0.1:${server.address.port}"

    fun api(clock: () -> Long) = HttpGarminApi(url, clock)

    init {
        server.createContext(HttpGarminApi.TOKEN_PATH) { ex ->
            tokenCalls++
            val key =
                ex.requestHeaders
                    .getFirst("Authorization")
                    .orEmpty()
                    .removePrefix("ApiKey ")
            lastKey = key
            when {
                tokenStatus != null -> error(ex, tokenStatus!!)
                key !in keys -> error(ex, 401)
                else -> send(ex, 200, "token-${++issued}".toByteArray())
            }
        }
        server.createContext(HttpGarminApi.LIST_PATH) { ex ->
            listCalls++
            listGate?.let { gate ->
                listWaiting++
                gate.await()
            }
            if (!authorized(ex)) return@createContext error(ex, 401)
            listStatus?.let { return@createContext error(ex, it) }
            val query =
                ex.requestURI.rawQuery
                    .split('&')
                    .associate { it.substringBefore('=') to it.substringAfter('=') }
            val start = query["start"]?.toInt() ?: 0
            val limit = query["limit"]?.toInt() ?: 20
            val page = activities.drop(start).take(limit)
            send(ex, 200, page.joinToString(",", "[", "]") { it.json() }.toByteArray())
        }
        server.createContext(HttpGarminApi.DOWNLOAD_PATH) { ex ->
            val id =
                ex.requestURI.path
                    .substringAfterLast('/')
                    .toLong()
            fitCalls += id
            if (!authorized(ex)) return@createContext error(ex, 401)
            fitStatus[id]?.let { return@createContext error(ex, it) }
            val fit = fits[id] ?: return@createContext error(ex, 404)
            send(ex, 200, fit)
        }
        server.start()
    }

    private fun authorized(ex: HttpExchange): Boolean =
        ex.requestHeaders
            .getFirst("Authorization")
            .orEmpty()
            .startsWith("Bearer token-")

    private fun error(
        ex: HttpExchange,
        status: Int,
    ) {
        retryAfter?.takeIf { status == 429 }?.let { ex.responseHeaders.add("Retry-After", it) }
        send(ex, status, "error for $lastKey".toByteArray())
    }

    private fun send(
        ex: HttpExchange,
        status: Int,
        body: ByteArray,
    ) {
        ex.requestBody.readBytes()
        ex.sendResponseHeaders(status, body.size.toLong())
        ex.responseBody.use { it.write(body) }
    }

    /** Lists an activity of [points] (with its FIT file unless [noGps]) of [type], newest first. */
    fun add(
        id: Long,
        points: List<TrackPoint>,
        type: String = "running",
        noGps: Boolean = false,
    ) {
        val start = points.first().tMs
        val end = points.last().tMs
        activities.add(0, FakeActivity(id, type, start, (end - start) / 1000.0, if (noGps) null else points[0].lat))
        if (!noGps) fits[id] = fitOf(points)
    }

    override fun close() {
        server.stop(0)
    }
}

/** An activity of the fake list. */
data class FakeActivity(
    val id: Long,
    val type: String,
    val startMs: Long,
    val elapsedS: Double,
    val startLatitude: Double?,
) {
    fun json(): String =
        """{"activityId":$id,"activityType":{"typeKey":"$type"},"beginTimestamp":$startMs,""" +
            """"elapsedDuration":$elapsedS,"distance":1000.0,"startLatitude":$startLatitude}"""
}

/** [points] moved to end at [endMs], keeping their spacing. */
fun endingAt(
    points: List<TrackPoint>,
    endMs: Long,
): List<TrackPoint> {
    val shift = endMs - points.last().tMs
    return points.map { it.copy(tMs = it.tMs + shift) }
}

/** A minimal FIT activity file of [points] (file_id, then one record per point, little-endian, 12-byte header). */
fun fitOf(points: List<TrackPoint>): ByteArray {
    val data = ByteArrayOutputStream()

    fun int(
        v: Long,
        size: Int,
    ) {
        for (i in 0 until size) data.write(((v shr (8 * i)) and 0xFF).toInt())
    }
    // file_id: local 0, field 0 (type, enum) = 4 (activity)
    data.write(0x40)
    int(0, 2)
    int(0, 2)
    data.write(1)
    data.write(0)
    data.write(1)
    data.write(0)
    data.write(0x00)
    data.write(4)
    // record: local 1, timestamp, position_lat, position_long
    data.write(0x41)
    int(0, 2)
    int(20, 2)
    data.write(3)
    for ((num, type) in listOf(253 to 0x86, 0 to 0x85, 1 to 0x85)) {
        data.write(num)
        data.write(4)
        data.write(type)
    }
    for (p in points) {
        data.write(0x01)
        int(p.tMs / 1000 - Fit.EPOCH_OFFSET_S, 4)
        int((p.lat * 2147483648.0 / 180.0).roundToLong(), 4)
        int((p.lon * 2147483648.0 / 180.0).roundToLong(), 4)
    }
    val body = data.toByteArray()
    val out = ByteArrayOutputStream()
    val header = ByteArray(12)
    header[0] = 12
    header[1] = 0x20
    ".FIT".forEachIndexed { i, c -> header[8 + i] = c.code.toByte() }
    for (i in 0 until 4) header[4 + i] = ((body.size shr (8 * i)) and 0xFF).toByte()
    out.write(header)
    out.write(body)
    val all = out.toByteArray()
    val crc = Fit.crc(all, 0, all.size)
    out.write(crc and 0xFF)
    out.write(crc shr 8)
    return out.toByteArray()
}
