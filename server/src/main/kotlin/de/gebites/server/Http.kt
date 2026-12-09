package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorChange
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.FeedbackResult
import de.gebites.core.api.FeedbackUpload
import de.gebites.core.api.JoinProposal
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkVote
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.RunUpload
import de.gebites.core.api.StandingsDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.api.VoidLinkRequest
import de.gebites.core.score.Season
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("de.gebites.server.Http")

/**
 * The HTTP API on top of [service]: JSON under `/api/v1`, plus `/health`. Wrong invite codes are counted per client,
 * taken from X-Forwarded-For when the request comes from one of the [trustedProxies] (see [clientAddress]).
 * `POST /api/v1/feedback` exists only with a [feedback] store. `GET /api/v1/version` (public) answers [version].
 */
fun Application.module(
    service: GameService,
    trustedProxies: Set<String> = ServerConfig.DEFAULT_TRUSTED_PROXIES,
    feedback: FeedbackStore? = null,
    version: VersionDto = VersionDto(SERVER_VERSION, ServerConfig.OLDEST_SUPPORTED_APP),
) {
    routing {
        get("/health") { call.respondText("ok") }
        route("/api/v1") {
            get("/health") { call.respondText("ok") }
            // Public: the app compares its own version with these before it syncs
            get("/version") { call.api(VersionDto.serializer()) { version } }
            get("/players") {
                call.api(ListSerializer(PlayerDto.serializer())) {
                    call.requirePlayer(service)
                    blocking { service.players() }
                }
            }
            // Public, for First start: counts per colour only, no names or ids
            get("/colors") {
                call.api(ColorUsageDto.serializer()) { blocking { service.colorUsage() } }
            }
            post("/register") {
                call.api(RegisterResponse.serializer()) {
                    val req = call.decode(RegisterRequest.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    val remote =
                        clientAddress(
                            call.request.local.remoteAddress,
                            call.request.headers.getAll("X-Forwarded-For"),
                            trustedProxies,
                        )
                    blocking { service.register(req, remote) }
                }
            }
            post("/me/color") {
                call.api(PlayerDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(ColorChange.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.changeColor(player, req.colorIndex) }
                }
            }
            post("/runs") {
                call.api(UploadResult.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(RunUpload.serializer(), ApiLimits.MAX_RUN_BYTES)
                    blocking { service.upload(player, req) }
                }
            }
            post("/runs/{id}/delete") {
                call.api(DeleteRunResult.serializer()) {
                    val player = call.requirePlayer(service)
                    val id = call.parameters["id"].orEmpty()
                    blocking { service.deleteRun(player, id) }
                }
            }
            post("/runs/{id}/close") {
                call.api(CloseRunResult.serializer()) {
                    val player = call.requirePlayer(service)
                    val id = call.parameters["id"].orEmpty()
                    blocking { service.closeRun(player, id) }
                }
            }
            // Any player's run: everybody sees everything
            get("/runs/{id}/track") {
                call.api(RunTrackDto.serializer()) {
                    call.requirePlayer(service)
                    val id = call.parameters["id"].orEmpty()
                    blocking { service.runTrack(id) }
                }
            }
            get("/claims") {
                call.api(ListSerializer(ClaimDto.serializer())) {
                    call.requirePlayer(service)
                    val params = call.request.queryParameters
                    val after = params["after"]?.let { it.toLongOrNull() ?: badQuery("after") } ?: 0L
                    val limit =
                        params["limit"]?.let { it.toIntOrNull() ?: badQuery("limit") } ?: ApiLimits.CLAIMS_PAGE
                    blocking { service.claimsAfter(after, limit) }
                }
            }
            get("/links") {
                call.api(ListSerializer(LinkEventDto.serializer())) {
                    call.requirePlayer(service)
                    val params = call.request.queryParameters
                    val after = params["after"]?.let { it.toLongOrNull() ?: badQuery("after") } ?: 0L
                    val limit =
                        params["limit"]?.let { it.toIntOrNull() ?: badQuery("limit") } ?: ApiLimits.LINKS_PAGE
                    blocking { service.linksAfter(after, limit) }
                }
            }
            post("/links/void") {
                call.api(LinkEventDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(VoidLinkRequest.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.voidLink(player, req.claimSeq) }
                }
            }
            route("/join-requests") {
                post {
                    call.api(JoinRequestDto.serializer()) {
                        val player = call.requirePlayer(service)
                        val req = call.decode(JoinProposal.serializer(), ApiLimits.MAX_SMALL_BYTES)
                        blocking { service.proposeJoin(player, req.fromClaimSeq, req.toClaimSeq) }
                    }
                }
                get {
                    call.api(ListSerializer(JoinRequestDto.serializer())) {
                        val player = call.requirePlayer(service)
                        blocking { service.joinRequests(player) }
                    }
                }
                post("/{id}/accept") {
                    call.api(LinkEventDto.serializer()) {
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        blocking { service.acceptJoin(player, id) }
                    }
                }
                post("/{id}/decline") {
                    call.api(JoinRequestDto.serializer()) {
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        blocking { service.declineJoin(player, id) }
                    }
                }
            }
            route("/landmarks") {
                // The approved landmarks and pending proposals, with their votes, and the player's own proposals that
                // expired lately: pulled with every sync
                get {
                    call.api(ListSerializer(LandmarkDto.serializer())) {
                        val player = call.requirePlayer(service)
                        blocking { service.landmarks(player.id) }
                    }
                }
                post {
                    call.api(LandmarkDto.serializer()) {
                        val player = call.requirePlayer(service)
                        val req = call.decode(LandmarkProposal.serializer(), ApiLimits.MAX_SMALL_BYTES)
                        blocking { service.proposeLandmark(player, req) }
                    }
                }
                post("/{id}/vote") {
                    call.api(LandmarkDto.serializer()) {
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        val req = call.decode(LandmarkVote.serializer(), ApiLimits.MAX_SMALL_BYTES)
                        blocking { service.voteLandmark(player, id, req.yes) }
                    }
                }
            }
            if (feedback != null) {
                post("/feedback") {
                    call.api(FeedbackResult.serializer()) {
                        val player = call.requirePlayer(service)
                        val req = call.decode(FeedbackUpload.serializer(), ApiLimits.MAX_FEEDBACK_BYTES)
                        blocking { feedback.save(player, req) }
                    }
                }
            }
            get("/standings") {
                call.api(StandingsDto.serializer()) {
                    call.requirePlayer(service)
                    val season = call.request.queryParameters["season"]?.let { Season.parse(it) ?: badQuery("season") }
                    blocking { service.standings(season) }
                }
            }
        }
    }
}

private fun badQuery(name: String): Nothing = throw ApiException(400, "bad_query", "Bad query parameter $name")

/** Runs [block] and answers with its result as JSON; an [ApiException] becomes its error, anything else a 500. */
private suspend fun <T> ApplicationCall.api(
    serializer: KSerializer<T>,
    block: suspend () -> T,
) {
    val (status, body) =
        try {
            HttpStatusCode.OK to GebitesJson.encodeToString(serializer, block())
        } catch (e: ApiException) {
            if (e.status == HttpStatusCode.Unauthorized.value) response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            HttpStatusCode.fromValue(e.status) to error(e.code, e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Request {} {} failed", request.local.method.value, request.local.uri, e)
            HttpStatusCode.InternalServerError to error("internal", "Internal error")
        }
    respondText(body, ContentType.Application.Json, status)
}

private fun error(
    code: String,
    message: String,
) = GebitesJson.encodeToString(ErrorDto.serializer(), ErrorDto(code, message))

private suspend fun <T> blocking(block: () -> T): T = withContext(Dispatchers.IO) { block() }

/** The player of the `Authorization: Bearer` header; 401 when missing or unknown. */
private suspend fun ApplicationCall.requirePlayer(service: GameService): PlayerRow {
    val header = request.headers[HttpHeaders.Authorization].orEmpty()
    val token = header.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
    if (token.isNullOrEmpty()) throw ApiException(401, "unauthorized", "Bearer token required")
    return blocking { service.authenticate(token) } ?: throw ApiException(401, "unauthorized", "Unknown token")
}

/** The body as [serializer]'s type, read up to [max] bytes: 413 above, 400 `bad_json` when it does not decode. */
private suspend fun <T> ApplicationCall.decode(
    serializer: KSerializer<T>,
    max: Int,
): T {
    val bytes = readLimited(max)
    return try {
        GebitesJson.decodeFromString(serializer, bytes.decodeToString())
    } catch (e: SerializationException) {
        throw ApiException(400, "bad_json", "Body does not decode: ${e.message}")
    } catch (e: IllegalArgumentException) {
        throw ApiException(400, "bad_json", "Body does not decode: ${e.message}")
    }
}

private suspend fun ApplicationCall.readLimited(max: Int): ByteArray {
    val tooLarge = ApiException(413, "too_large", "Body above $max bytes")
    val length = request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (length != null && length > max) throw tooLarge
    val bytes = receiveChannel().readRemaining(max + 1L).readByteArray()
    if (bytes.size > max) throw tooLarge
    return bytes
}
