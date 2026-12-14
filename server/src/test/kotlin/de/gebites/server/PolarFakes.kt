package de.gebites.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.gebites.core.TrackPoint
import de.gebites.core.polar.HttpPolarApi
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Polar AccessLink on a local port, as far as gebites calls it. The token exchange takes the codes in [codes] (each
 * once) and grants a token of the code's user; [users] maps tokens to Polar user ids; the list serves [exercises] by
 * user, files from [fits] and [gpxs]. The `*Status` fields answer an error instead (a 429 with [rateHeaders]). Error
 * bodies hold the last token and code seen, so a client that read them into a message would show them.
 */
class FakePolar : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    /** Code to the Polar user it grants a token for. */
    val codes = ConcurrentHashMap<String, Long>()

    /** Token to its Polar user. */
    val users = ConcurrentHashMap<String, Long>()

    /** Users registered with the client. */
    val registered: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    val exercises = ConcurrentHashMap<Long, CopyOnWriteArrayList<FakeExercise>>()
    val fits = ConcurrentHashMap<String, ByteArray>()
    val gpxs = ConcurrentHashMap<String, String>()
    val hooks = CopyOnWriteArrayList<FakeHook>()

    @Volatile var registerStatus: Int? = null

    @Volatile var listStatus: Int? = null

    @Volatile var deregisterStatus: Int? = null

    @Volatile var webhookStatus: Int? = null
    val fitStatus = ConcurrentHashMap<String, Int>()
    var rateHeaders: Map<String, String> = emptyMap()

    /** Every call as "METHOD /path". */
    val calls = CopyOnWriteArrayList<String>()
    val deregistered = CopyOnWriteArrayList<Long>()
    private var issued = 0
    private var hookIds = 0

    @Volatile private var lastSecret = ""

    val url: String get() = "http://127.0.0.1:${server.address.port}"

    fun api() = HttpPolarApi(CLIENT_ID, CLIENT_SECRET, url, "$url/v2/oauth2/token")

    init {
        server.createContext("/") { ex -> handle(ex) }
        server.start()
    }

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.rawPath
        val method = ex.requestMethod
        calls += "$method $path"
        val body = ex.requestBody.readBytes().decodeToString()
        val bearer =
            ex.requestHeaders
                .getFirst("Authorization")
                .orEmpty()
                .removePrefix("Bearer ")
        when {
            path == "/v2/oauth2/token" -> {
                val code =
                    body
                        .split('&')
                        .firstOrNull { it.startsWith("code=") }
                        ?.removePrefix("code=")
                        .orEmpty()
                lastSecret = code
                val user = codes.remove(code) ?: return error(ex, 400)
                val token = "polar-token-${++issued}"
                users[token] = user
                send(ex, 200, """{"access_token":"$token","token_type":"bearer","x_user_id":$user}""")
            }

            path == "/v3/users" && method == "POST" -> {
                lastSecret = bearer
                val user = users[bearer] ?: return error(ex, 401)
                registerStatus?.let { return error(ex, it) }
                if (!registered.add(user)) return error(ex, 409)
                send(ex, 200, """{"polar-user-id":$user,"member-id":"x"}""")
            }

            path.startsWith("/v3/users/") && method == "DELETE" -> {
                lastSecret = bearer
                val user = path.substringAfterLast('/').toLong()
                deregistered += user
                deregisterStatus?.let { return error(ex, it) }
                if (users[bearer] != user) return error(ex, 401)
                registered -= user
                users.remove(bearer)
                send(ex, 204, "")
            }

            path == "/v3/exercises" -> {
                lastSecret = bearer
                val user = users[bearer]?.takeIf { it in registered } ?: return error(ex, 401)
                listStatus?.let { return error(ex, it) }
                val list = exercises[user].orEmpty()
                send(ex, 200, list.joinToString(",", "[", "]") { it.json() })
            }

            path.startsWith("/v3/exercises/") -> {
                lastSecret = bearer
                if (users[bearer] == null) return error(ex, 401)
                val id = path.removePrefix("/v3/exercises/").substringBefore('/')
                val kind = path.substringAfterLast('/')
                fitStatus[id]?.takeIf { kind == "fit" }?.let { return error(ex, it) }
                when (kind) {
                    "fit" -> fits[id]?.let { send(ex, 200, it) } ?: error(ex, 404)
                    "gpx" -> gpxs[id]?.let { send(ex, 200, it) } ?: error(ex, 404)
                    else -> error(ex, 404)
                }
            }

            path.startsWith("/v3/webhooks") -> {
                webhookStatus?.let { return error(ex, it) }
                webhooks(ex, method, path, body)
            }

            else -> {
                error(ex, 404)
            }
        }
    }

    private fun webhooks(
        ex: HttpExchange,
        method: String,
        path: String,
        body: String,
    ) {
        when {
            path == "/v3/webhooks" && method == "GET" -> {
                val data =
                    hooks.joinToString(",", "[", "]") {
                        """{"id":"${it.id}","events":["EXERCISE"],"url":"${it.url}","active":${it.active}}"""
                    }
                send(ex, 200, """{"data":$data}""")
            }

            path == "/v3/webhooks" && method == "POST" -> {
                if (hooks.isNotEmpty()) return error(ex, 409)
                val url = Regex("\"url\":\"([^\"]*)\"").find(body)!!.groupValues[1]
                val hook = FakeHook("hook-${++hookIds}", url, "whsec-$hookIds", true)
                hooks += hook
                send(
                    ex,
                    201,
                    """{"data":{"id":"${hook.id}","events":["EXERCISE"],"url":"$url",""" +
                        """"signature_secret_key":"${hook.secret}"}}""",
                )
            }

            path == "/v3/webhooks/activate" -> {
                hooks.replaceAll { it.copy(active = true) }
                send(ex, 204, "")
            }

            method == "DELETE" -> {
                val id = path.substringAfterLast('/')
                if (!hooks.removeIf { it.id == id }) return error(ex, 404)
                send(ex, 204, "")
            }

            else -> {
                error(ex, 404)
            }
        }
    }

    private fun error(
        ex: HttpExchange,
        status: Int,
    ) {
        if (status == 429) rateHeaders.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        send(ex, status, "error for $lastSecret $CLIENT_SECRET")
    }

    private fun send(
        ex: HttpExchange,
        status: Int,
        body: String,
    ) = send(ex, status, body.toByteArray())

    private fun send(
        ex: HttpExchange,
        status: Int,
        body: ByteArray,
    ) {
        ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        ex.responseBody.use { if (body.isNotEmpty()) it.write(body) }
    }

    /** Lists exercise [id] of [points] for Polar user [user] (with its FIT file unless [noRoute] or [noFit]). */
    fun add(
        user: Long,
        id: String,
        points: List<TrackPoint>,
        sport: String = "RUNNING",
        noRoute: Boolean = false,
        noFit: Boolean = false,
        uploadMs: Long = points.last().tMs + 60_000,
    ) {
        val start = points.first().tMs
        val end = points.last().tMs
        exercises
            .getOrPut(user) { CopyOnWriteArrayList() }
            .add(FakeExercise(id, start, end - start, sport, !noRoute, uploadMs))
        if (!noRoute && !noFit) fits[id] = fitOf(points)
    }

    override fun close() {
        server.stop(0)
    }

    companion object {
        const val CLIENT_ID = "polar-client-1"
        const val CLIENT_SECRET = "polar-client-secret-xyz"
    }
}

/** An exercise of the fake list; its start given in local time at UTC+1. */
data class FakeExercise(
    val id: String,
    val startMs: Long,
    val durationMs: Long,
    val sport: String,
    val hasRoute: Boolean,
    val uploadMs: Long,
) {
    fun json(): String {
        val local =
            Instant
                .ofEpochMilli(startMs)
                .atOffset(ZoneOffset.ofHours(1))
                .toLocalDateTime()
        val upload = Instant.ofEpochMilli(uploadMs).toString()
        return """{"id":"$id","upload_time":"$upload","start_time":"$local","start_time_utc_offset":60,""" +
            """"duration":"PT${durationMs / 1000.0}S","distance":1000.0,"sport":"RUNNING",""" +
            """"detailed_sport_info":"$sport","has_route":$hasRoute}"""
    }
}

/** A webhook of the fake. */
data class FakeHook(
    val id: String,
    val url: String,
    val secret: String,
    val active: Boolean,
)

/** [points] as a GPX file. */
fun gpxOf(points: List<TrackPoint>): String =
    points.joinToString(
        "",
        """<?xml version="1.0"?><gpx version="1.1" creator="t" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>""",
        "</trkseg></trk></gpx>",
    ) { """<trkpt lat="${it.lat}" lon="${it.lon}"><time>${Instant.ofEpochMilli(it.tMs)}</time></trkpt>""" }
