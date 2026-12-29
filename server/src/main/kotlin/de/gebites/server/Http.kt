package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.AgedDto
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.CloseRunResult
import de.gebites.core.api.ColorChange
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.DeviceDto
import de.gebites.core.api.ErrorDto
import de.gebites.core.api.FeedbackNoticesDto
import de.gebites.core.api.FeedbackResult
import de.gebites.core.api.FeedbackUpload
import de.gebites.core.api.FollowChange
import de.gebites.core.api.FollowSwitch
import de.gebites.core.api.FollowsDto
import de.gebites.core.api.FreshDto
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminIntervalRequest
import de.gebites.core.api.GarminKeyRequest
import de.gebites.core.api.GarminPhoneRequest
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.GpxPreviewDto
import de.gebites.core.api.HistoryDto
import de.gebites.core.api.JoinProposal
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LANDMARKS_WITH_REJECTED
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkPhotoLimits
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkVote
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.MonthStartDto
import de.gebites.core.api.MyViewDto
import de.gebites.core.api.NewsDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PairingCodeDto
import de.gebites.core.api.PhotoReactionChange
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.api.PolarConnectDto
import de.gebites.core.api.PolarConnectRequest
import de.gebites.core.api.PolarErrors
import de.gebites.core.api.PolarReturn
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.PushErrors
import de.gebites.core.api.PushKeyDto
import de.gebites.core.api.PushSubscriptionDto
import de.gebites.core.api.PushUnsubscribeDto
import de.gebites.core.api.RecapDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunDetailDto
import de.gebites.core.api.RunPlaybackDto
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.RunUpload
import de.gebites.core.api.StandingsDto
import de.gebites.core.api.StandingsGraphDto
import de.gebites.core.api.SyncDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.api.TakenDto
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.api.VoidLinkRequest
import de.gebites.core.score.Season
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.http.content.staticFiles
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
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
import org.locationtech.jts.geom.Envelope
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

private val log = LoggerFactory.getLogger("de.gebites.server.Http")

/**
 * The HTTP API on top of [service]: JSON under `/api/v1`, plus `/health`. Wrong invite codes are counted per client,
 * taken from X-Forwarded-For when the request comes from one of the [trustedProxies] (see [clientAddress]).
 * `POST /api/v1/feedback` and `GET /api/v1/feedback/notices` exist only with a [feedback] store. `GET /api/v1/version`
 * (public) answers [version]. With a [webDir], the web app's files are served at `/` too (see [webApp]).
 * `/api/v1/me/garmin` exists only with [garmin] (which says itself whether the host offers it), `/api/v1/me/polar`
 * only with [polar] (the same), and its public callback and webhook only when the host offers Polar. `/api/v1/push`
 * answers `push_off` without [push] or when it is off.
 */
fun Application.module(
    service: GameService,
    trustedProxies: Set<String> = ServerConfig.DEFAULT_TRUSTED_PROXIES,
    feedback: FeedbackStore? = null,
    version: VersionDto = VersionDto(SERVER_VERSION, ServerConfig.OLDEST_SUPPORTED_APP),
    webDir: File? = null,
    garmin: GarminService? = null,
    polar: PolarService? = null,
    push: PushService? = null,
) {
    routing {
        webDir?.let { webApp(it) }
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
                    val remote = call.remote(trustedProxies)
                    blocking { service.register(req, remote) }
                }
            }
            // Public: another device joins as the player of a pairing code (wrong codes count as wrong invite codes)
            post("/pair") {
                call.api(RegisterResponse.serializer()) {
                    val req = call.decode(PairRequest.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    val remote = call.remote(trustedProxies)
                    blocking { service.pair(req, remote) }
                }
            }
            post("/me/pairing") {
                call.api(PairingCodeDto.serializer()) {
                    val caller = call.requireCaller(service)
                    blocking { service.createPairing(caller) }
                }
            }
            get("/me/devices") {
                call.api(ListSerializer(DeviceDto.serializer())) {
                    val caller = call.requireCaller(service)
                    blocking { service.devices(caller) }
                }
            }
            post("/me/devices/{id}/revoke") {
                call.api(ListSerializer(DeviceDto.serializer())) {
                    val caller = call.requireCaller(service)
                    val id = call.parameters["id"].orEmpty()
                    blocking { service.revokeDevice(caller, id) }
                }
            }
            post("/me/color") {
                call.api(PlayerDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(ColorChange.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.changeColor(player, req.colorIndex) }
                }
            }
            // The players I am told about when they claim land (rule 45)
            get("/me/follows") {
                call.api(FollowsDto.serializer()) {
                    val player = call.requirePlayer(service)
                    blocking { service.follows(player) }
                }
            }
            post("/me/follows") {
                call.api(FollowsDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(FollowChange.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.setFollow(player, req) }
                }
            }
            post("/me/follows/everyone") {
                call.api(FollowsDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(FollowSwitch.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.followEveryone(player, req.follow) }
                }
            }
            post("/me/follows/new") {
                call.api(FollowsDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(FollowSwitch.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.followNewPlayers(player, req.follow) }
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
            get("/claims/{seq}") {
                call.api(ClaimDto.serializer()) {
                    call.requirePlayer(service)
                    val seq = call.parameters["seq"]?.toLongOrNull() ?: badQuery("seq")
                    blocking { service.claim(seq) }
                }
            }
            // All the phone polls, see GameService.sync
            post("/sync") {
                call.api(SyncDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val req = call.decode(SyncRequest.serializer(), ApiLimits.MAX_SYNC_BYTES)
                    blocking { service.sync(player, req) }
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
                // expired lately, and rejected ones for an app that asks for them: pulled with every sync
                get {
                    call.api(ListSerializer(LandmarkDto.serializer())) {
                        val player = call.requirePlayer(service)
                        val withRejected = call.request.queryParameters[LANDMARKS_WITH_REJECTED] == "1"
                        blocking { service.landmarks(player.id, withRejected) }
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
                // A holder sets, uses again or removes the photo of their holding (rules 38 to 41)
                post("/{id}/photo") {
                    call.api(LandmarkDto.serializer()) {
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        val req = call.decode(LandmarkPhotoChange.serializer(), LandmarkPhotoLimits.MAX_REQUEST_BYTES)
                        blocking { service.setLandmarkPhoto(player, id, req) }
                    }
                }
            }
            // The reactions to all landmark photos (rule 47), polled by the web app beside the map: small, and unchanged
            // most of the time
            get("/landmark-photos/reactions") {
                call.view(ListSerializer(PhotoReactionsDto.serializer())) { known ->
                    val player = call.requirePlayer(service)
                    blocking { service.reactions(player, known) }
                }
            }
            post("/landmark-photos/{id}/reaction") {
                call.api(PhotoReactionsDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val id = call.parameters["id"].orEmpty()
                    val req = call.decode(PhotoReactionChange.serializer(), ApiLimits.MAX_SMALL_BYTES)
                    blocking { service.react(player, id, req.emoji) }
                }
            }
            // A landmark picture as JPEG: never changes under its id, so the device keeps it
            get("/landmark-photos/{id}") {
                val jpeg =
                    try {
                        call.requirePlayer(service)
                        blocking { service.landmarkPicture(call.parameters["id"].orEmpty()) }
                    } catch (e: ApiException) {
                        call.answer { throw e }
                        return@get
                    }
                call.response.header(HttpHeaders.CacheControl, "private, max-age=31536000, immutable")
                call.respondBytes(jpeg, ContentType.Image.JPEG)
            }
            if (feedback != null) {
                post("/feedback") {
                    call.api(FeedbackResult.serializer()) {
                        val player = call.requirePlayer(service)
                        val req = call.decode(FeedbackUpload.serializer(), ApiLimits.MAX_FEEDBACK_BYTES)
                        // A new report: the feedback admins' web apps are told with the next push pass
                        blocking { feedback.save(player, req) }.also { if (!it.duplicate) push?.changed() }
                    }
                }
                // For the feedback admins' phones: the reports of others lately, empty for everyone else
                get("/feedback/notices") {
                    call.api(FeedbackNoticesDto.serializer()) {
                        val player = call.requirePlayer(service)
                        blocking {
                            feedback.answer(player.id, player.feedbackAdmin) {
                                service.players().associate { it.id to it.name }
                            }
                        }
                    }
                }
            }
            // For the apps, which do not replay the log; see GameService.mapView
            route("/view") {
                get("/map") {
                    call.tagged(MapViewDto.serializer()) { known ->
                        val caller = call.requireCaller(service)
                        // The web app polls the map only while it is on screen: no pushes to this device of what it
                        // shows then
                        blocking {
                            push?.mapViewed(caller)
                            service.mapView(caller.player, known)
                        }
                    }
                }
                get("/me") {
                    call.tagged(MyViewDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        blocking { service.myView(player, known) }
                    }
                }
                // The stories the phone tells from its replay; see GameService.landStoryView and the ones after it
                get("/land-story") {
                    call.view(LandStoryDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val params = call.request.queryParameters
                        val lon = params["lon"]?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: badQuery("lon")
                        val lat = params["lat"]?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: badQuery("lat")
                        val seq = params["seq"]?.let { it.toLongOrNull() ?: badQuery("seq") }
                        blocking { service.landStoryView(player, lon, lat, seq, known) }
                    }
                }
                get("/player/{id}") {
                    call.view(PlayerViewDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        val selected =
                            call.request.queryParameters["selected"]?.let { it.toLongOrNull() ?: badQuery("selected") }
                        blocking { service.playerView(player, id, selected, known) }
                    }
                }
                get("/runs/{id}") {
                    call.view(RunDetailDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        blocking { service.runView(player, id, known) }
                    }
                }
                get("/history") {
                    call.view(HistoryDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        blocking { service.historyView(player, known) }
                    }
                }
                get("/history/at") {
                    call.rawView { known ->
                        val player = call.requirePlayer(service)
                        val params = call.request.queryParameters
                        val seq = params["seq"]?.toLongOrNull()?.takeIf { it >= 0 } ?: badQuery("seq")
                        val at = params["at"]?.let { it.toLongOrNull() ?: badQuery("at") }
                        val withLand = params["land"] != "0"
                        blocking { service.historyFrame(player, seq, at, known, withLand) }
                    }
                }
                get("/recap") {
                    call.view(RecapDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val season =
                            call.request.queryParameters["season"]?.let {
                                Season.parse(it)
                                    ?: badQuery("season")
                            }
                        blocking { service.recapView(player, season, known) }
                    }
                }
                get("/taken") {
                    call.view(TakenDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val since =
                            call.request.queryParameters["since"]
                                ?.toLongOrNull()
                                ?.takeIf { it >= 0 }
                                ?: badQuery("since")
                        blocking { service.takenView(player, since, known) }
                    }
                }
                get("/news") {
                    call.view(NewsDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val params = call.request.queryParameters
                        val at = params["at"]?.let { it.toLongOrNull()?.takeIf { ms -> ms >= 0 } ?: badQuery("at") }
                        val claim =
                            params["claim"]?.let { it.toLongOrNull()?.takeIf { seq -> seq >= 0 } ?: badQuery("claim") }
                        blocking { service.newsView(player, at, claim, known) }
                    }
                }
                get("/fresh") {
                    call.view(FreshDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val since =
                            call.request.queryParameters["since"]
                                ?.toLongOrNull()
                                ?.takeIf { it >= 0 }
                                ?: badQuery("since")
                        blocking { service.freshView(player, since, known) }
                    }
                }
                get("/aged") {
                    call.view(AgedDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val since =
                            call.request.queryParameters["since"]
                                ?.toLongOrNull()
                                ?.takeIf { it >= 0 }
                                ?: badQuery("since")
                        // The time the map's view was aged as of (its atMs); now without it
                        val at =
                            call.request.queryParameters["at"]?.let {
                                it.toLongOrNull()?.takeIf { at -> at >= 0 } ?: badQuery("at")
                            }
                        // The part of the map in view: west,south,east,north in degrees; all land without it
                        val bbox = call.request.queryParameters["bbox"]?.let { bboxOf(it) ?: badQuery("bbox") }
                        blocking { service.agedView(player, since, known, at, bbox) }
                    }
                }
                get("/runs/{id}/playback") {
                    call.view(RunPlaybackDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val id = call.parameters["id"].orEmpty()
                        blocking { service.playbackView(player, id, known) }
                    }
                }
                get("/month-start") {
                    call.view(MonthStartDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        blocking { service.monthStartView(player, known) }
                    }
                }
                get("/standings/graph") {
                    call.view(StandingsGraphDto.serializer()) { known ->
                        val player = call.requirePlayer(service)
                        val season =
                            call.request.queryParameters["season"]?.let {
                                Season.parse(it)
                                    ?: badQuery("season")
                            }
                        blocking { service.standingsGraph(player, season, known) }
                    }
                }
            }
            push(service, push)
            if (garmin != null) garmin(service, garmin)
            if (polar != null) polar(service, polar)
            // The GPX file as the body, of any content type; `?again=true` imports a deleted file again
            post("/import/gpx") {
                call.api(GpxPreviewDto.serializer()) {
                    val player = call.requirePlayer(service)
                    val again =
                        call.request.queryParameters["again"]?.let { it.toBooleanStrictOrNull() ?: badQuery("again") }
                    val bytes = call.readLimited(ApiLimits.MAX_GPX_BYTES)
                    blocking { service.gpxPreview(player, bytes, again == true) }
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

/** Garmin on the server (concept rules 26 to 29), see [GarminService] and `GarminDto`. */
private fun Route.garmin(
    service: GameService,
    garmin: GarminService,
) {
    route("/me/garmin") {
        get {
            call.api(GarminStateDto.serializer()) {
                val player = call.requirePlayer(service)
                blocking { garmin.state(player) }
            }
        }
        post("/key") {
            call.api(GarminStateDto.serializer()) {
                val player = call.requirePlayer(service)
                // Never echoed: a body that does not decode says no more than that
                val req = call.decodeQuietly(GarminKeyRequest.serializer(), MAX_GARMIN_KEY_BYTES)
                blocking { garmin.addKey(player, req) }
            }
        }
        post("/interval") {
            call.api(GarminStateDto.serializer()) {
                val player = call.requirePlayer(service)
                val req = call.decode(GarminIntervalRequest.serializer(), ApiLimits.MAX_SMALL_BYTES)
                blocking { garmin.setInterval(player, req) }
            }
        }
        post("/check") {
            call.api(GarminStateDto.serializer()) {
                val player = call.requirePlayer(service)
                blocking { garmin.checkNow(player) }
            }
        }
        post("/remove") {
            call.api(GarminStateDto.serializer()) {
                val player = call.requirePlayer(service)
                blocking { garmin.remove(player) }
            }
        }
        post("/phone") {
            call.api(GarminStateDto.serializer()) {
                val caller = call.requireCaller(service)
                val req = call.decode(GarminPhoneRequest.serializer(), ApiLimits.MAX_SMALL_BYTES)
                blocking { garmin.phone(caller, req) }
            }
        }
        post("/import/{activityId}") {
            call.api(UploadResult.serializer()) {
                val player = call.requirePlayer(service)
                val id =
                    call.parameters["activityId"]?.toLongOrNull()
                        ?: throw ApiException(404, GarminErrors.NO_ACTIVITY, "No such activity to import")
                val again =
                    call.request.queryParameters["again"]?.let { it.toBooleanStrictOrNull() ?: badQuery("again") }
                blocking { garmin.importActivity(player, id, again == true) }
            }
        }
    }
}

/** Polar on the server (concept rules 34 to 37), see [PolarService] and `PolarDto`. */
private fun Route.polar(
    service: GameService,
    polar: PolarService,
) {
    route("/me/polar") {
        get {
            call.api(PolarStateDto.serializer()) {
                val player = call.requirePlayer(service)
                blocking { polar.state(player) }
            }
        }
        post("/connect") {
            call.api(PolarConnectDto.serializer()) {
                val player = call.requirePlayer(service)
                val req = call.decode(PolarConnectRequest.serializer(), ApiLimits.MAX_SMALL_BYTES)
                blocking { polar.connect(player, req) }
            }
        }
        post("/check") {
            call.api(PolarStateDto.serializer()) {
                val player = call.requirePlayer(service)
                blocking { polar.checkNow(player) }
            }
        }
        post("/disconnect") {
            call.api(PolarStateDto.serializer()) {
                val player = call.requirePlayer(service)
                blocking { polar.disconnect(player) }
            }
        }
        post("/import/{exerciseId}") {
            call.api(UploadResult.serializer()) {
                val player = call.requirePlayer(service)
                val id =
                    call.parameters["exerciseId"]?.takeIf { PolarService.EXERCISE_ID.matches(it) }
                        ?: throw ApiException(404, PolarErrors.NO_ACTIVITY, "No such exercise to import")
                val again =
                    call.request.queryParameters["again"]?.let { it.toBooleanStrictOrNull() ?: badQuery("again") }
                blocking { polar.importExercise(player, id, again == true) }
            }
        }
    }
    if (!polar.offered) return
    // Public: Polar sends the player's browser back here. Not through answer(), whose 500 logs the URI with the code
    get("/polar/callback") {
        val params = call.request.queryParameters
        val result =
            try {
                blocking { polar.callback(params["code"], params["state"], params["error"]) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("The Polar callback failed: {}", e.javaClass.name)
                PolarReturn.FAILED
            }
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header(HttpHeaders.Location, "${polar.publicUrl}/#polar=$result")
        call.respond(HttpStatusCode.Found)
    }
    // Public: Polar's notices, signed with the webhook's secret
    post("/polar/webhook") {
        val status =
            try {
                val body = call.readLimited(MAX_POLAR_NOTICE_BYTES)
                val headers = call.request.headers
                blocking { polar.webhook(headers["Polar-Webhook-Event"], headers["Polar-Webhook-Signature"], body) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                e.status
            } catch (e: Exception) {
                log.error("A Polar notice failed: {}", e.javaClass.name)
                HttpStatusCode.InternalServerError.value
            }
        call.respond(HttpStatusCode.fromValue(status))
    }
}

/** Web Push for the web app, see [PushService] and `PushDto`; [push] null answers as when it is off. */
private fun Route.push(
    service: GameService,
    push: PushService?,
) {
    route("/push") {
        // Public: the browser needs it before it subscribes
        get("/key") {
            call.api(PushKeyDto.serializer()) { push?.publicKey() ?: throw pushOff() }
        }
        put("/subscription") {
            call.answer {
                val caller = call.requireCaller(service)
                if (push == null || !push.enabled) throw pushOff()
                val req = call.decode(PushSubscriptionDto.serializer(), ApiLimits.MAX_SMALL_BYTES)
                blocking { push.subscribe(caller, req) }
                HttpStatusCode.NoContent to null
            }
        }
        delete("/subscription") {
            call.answer {
                val caller = call.requireCaller(service)
                val req = call.decode(PushUnsubscribeDto.serializer(), ApiLimits.MAX_SMALL_BYTES)
                if (push != null) blocking { push.unsubscribe(caller, req) }
                HttpStatusCode.NoContent to null
            }
        }
    }
}

private fun pushOff(): Nothing = throw ApiException(404, PushErrors.OFF, "This server does not push")

/** The largest Polar notice taken. */
private const val MAX_POLAR_NOTICE_BYTES = 16 * 1024

/** The largest body of `POST /me/garmin/key`: a key of up to 4096 characters, escaped, and the rest. */
private const val MAX_GARMIN_KEY_BYTES = 32 * 1024

/**
 * The box of a `bbox` query parameter, `west,south,east,north` in decimal degrees; null when it is not four finite
 * numbers with west at most east and south at most north.
 */
private fun bboxOf(param: String): Envelope? {
    val parts = param.split(',')
    if (parts.size != 4) return null
    val (west, south, east, north) = parts.map { it.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null }
    if (west > east || south > north) return null
    return Envelope(west, east, south, north)
}

private fun badQuery(name: String): Nothing = throw ApiException(400, "bad_query", "Bad query parameter $name")

/**
 * The web app (a Vite build) in [dir] at `/`: `index.html` for `/` and for any other path that is no file, except under
 * `/api` (whose routes win anyway, being more specific, and whose unknown paths stay 404). `index.html`, `sw.js` and
 * `manifest.webmanifest` are checked with every load (`no-cache`), so an update shows at once; `/assets` holds files
 * named by their hash, kept a year.
 */
private fun Route.webApp(dir: File) {
    val assets = dir.resolve("assets").absoluteFile.normalize()
    val index = dir.resolve("index.html")
    staticFiles("/", dir) {
        // Not a file: `/` or one of the app's own addresses (it routes in the browser), unless under /api
        fallback { _, call ->
            val path = call.request.path()
            if (index.isFile && path != "/api" && !path.startsWith("/api/")) {
                call.response.header(HttpHeaders.CacheControl, CacheControl.NoCache(null).toString())
                call.respondFile(index)
            }
        }
        cacheControl { file ->
            when {
                file.name in NO_CACHE_FILES -> listOf(CacheControl.NoCache(null))
                file.absoluteFile.normalize().startsWith(assets) -> listOf(ASSET_CACHE)
                else -> emptyList()
            }
        }
    }
}

/** The web app's files a browser must check with every load. */
private val NO_CACHE_FILES = setOf("index.html", "sw.js", "manifest.webmanifest")

/** Hashed assets never change under their name. */
private val ASSET_CACHE =
    CacheControl.MaxAge(maxAgeSeconds = 365 * 24 * 60 * 60, visibility = CacheControl.Visibility.Public)

/** Runs [block] and answers with its result as JSON; an [ApiException] becomes its error, anything else a 500. */
private suspend fun <T> ApplicationCall.api(
    serializer: KSerializer<T>,
    block: suspend () -> T,
) = answer { HttpStatusCode.OK to GebitesJson.encodeToString(serializer, block()) }

/**
 * As [api], for an answer with an ETag: [block] gets the tags of the request's `If-None-Match` and returns the
 * answer's tag with the answer, or with null when the tag is one of them (`304`, no body). Browsers are told to check
 * every time (`no-cache`).
 */
private suspend fun <T : Any> ApplicationCall.tagged(
    serializer: KSerializer<T>,
    block: suspend (Set<String>) -> Pair<String, T?>,
) {
    answer {
        val (tag, value) = block(knownTags())
        response.header(HttpHeaders.ETag, tag)
        response.header(HttpHeaders.CacheControl, "no-cache")
        if (value == null) {
            HttpStatusCode.NotModified to null
        } else {
            HttpStatusCode.OK to GebitesJson.encodeToString(serializer, value)
        }
    }
}

/**
 * As [tagged], for a [TaggedView]: `304` when not modified, `204` without a body, else the body as JSON. The request's
 * `If-None-Match` tags go to [block].
 */
private suspend fun <T : Any> ApplicationCall.view(
    serializer: KSerializer<T>,
    block: suspend (Set<String>) -> TaggedView<T>,
) = respondView { known ->
    val view = block(known)
    TaggedView(view.tag, view.body?.let { GebitesJson.encodeToString(serializer, it) }, view.notModified)
}

/** As [view], for a body that is JSON already. */
private suspend fun ApplicationCall.rawView(block: suspend (Set<String>) -> TaggedView<String>) = respondView(block)

private suspend fun ApplicationCall.respondView(block: suspend (Set<String>) -> TaggedView<String>) =
    answer {
        val view = block(knownTags())
        response.header(HttpHeaders.ETag, view.tag)
        response.header(HttpHeaders.CacheControl, "no-cache")
        when {
            view.notModified -> HttpStatusCode.NotModified to null
            view.body == null -> HttpStatusCode.NoContent to null
            else -> HttpStatusCode.OK to view.body
        }
    }

/** The tags of the request's `If-None-Match`. */
private fun ApplicationCall.knownTags(): Set<String> =
    request.headers
        .getAll(HttpHeaders.IfNoneMatch)
        .orEmpty()
        .flatMap { it.split(',') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

/**
 * Runs [block] and answers with the status and JSON body it returns (no body when null); an [ApiException] becomes its
 * error, anything else a 500.
 */
private suspend fun ApplicationCall.answer(block: suspend () -> Pair<HttpStatusCode, String?>) {
    val (status, body) =
        try {
            block()
        } catch (e: ApiException) {
            if (e.status == HttpStatusCode.Unauthorized.value) response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            HttpStatusCode.fromValue(e.status) to error(e.code, e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("Request {} {} failed", request.local.method.value, request.local.uri, e)
            HttpStatusCode.InternalServerError to error("internal", "Internal error")
        }
    if (body == null) respond(status) else respondJson(body, status)
}

/** Answers with the JSON [body], gzipped when it is long and the client takes that (coordinates shrink to a third). */
private suspend fun ApplicationCall.respondJson(
    body: String,
    status: HttpStatusCode,
) {
    if (body.length < GZIP_FROM_CHARS) return respondText(body, ContentType.Application.Json, status)
    response.header(HttpHeaders.Vary, HttpHeaders.AcceptEncoding)
    if (!takesGzip(request.headers.getAll(HttpHeaders.AcceptEncoding).orEmpty())) {
        return respondText(body, ContentType.Application.Json, status)
    }
    val bytes =
        withContext(Dispatchers.Default) {
            ByteArrayOutputStream()
                .also { out ->
                    GZIPOutputStream(out).use { it.write(body.toByteArray()) }
                }.toByteArray()
        }
    response.header(HttpHeaders.ContentEncoding, "gzip")
    respondBytes(bytes, ContentType.Application.Json, status)
}

/** Whether a client that sent the [accepted] `Accept-Encoding` headers takes gzip: named, and not with `q=0`. */
internal fun takesGzip(accepted: List<String>): Boolean =
    accepted
        .flatMap { it.split(',') }
        .map {
            it
                .trim()
                .lowercase()
                .split(';')
                .map(String::trim)
        }.any { parts ->
            val quality =
                parts
                    .drop(1)
                    .firstOrNull { it.startsWith("q=") }
                    ?.removePrefix("q=")
                    ?.toDoubleOrNull()
            parts.first() == "gzip" && quality != 0.0
        }

/** Shorter answers are sent as they are. */
private const val GZIP_FROM_CHARS = 1_400

private fun error(
    code: String,
    message: String,
) = GebitesJson.encodeToString(ErrorDto.serializer(), ErrorDto(code, message))

private suspend fun <T> blocking(block: () -> T): T = withContext(Dispatchers.IO) { block() }

/** The player of the `Authorization: Bearer` header; 401 when missing or unknown. */
private suspend fun ApplicationCall.requirePlayer(service: GameService): PlayerRow = requireCaller(service).player

/** The player and device of the `Authorization: Bearer` header; 401 when missing or unknown. */
private suspend fun ApplicationCall.requireCaller(service: GameService): Caller {
    val header = request.headers[HttpHeaders.Authorization].orEmpty()
    val token = header.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
    if (token.isNullOrEmpty()) throw ApiException(401, "unauthorized", "Bearer token required")
    return blocking { service.authenticateDevice(token) } ?: throw ApiException(401, "unauthorized", "Unknown token")
}

/** The client's address for the limits on wrong codes: X-Forwarded-For from a trusted proxy (see [clientAddress]). */
private fun ApplicationCall.remote(trustedProxies: Set<String>): String =
    clientAddress(request.local.remoteAddress, request.headers.getAll("X-Forwarded-For"), trustedProxies)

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

/** As [decode], but a body that does not decode is answered without the decoder's message (which quotes the body). */
private suspend fun <T> ApplicationCall.decodeQuietly(
    serializer: KSerializer<T>,
    max: Int,
): T {
    val bytes = readLimited(max)
    return try {
        GebitesJson.decodeFromString(serializer, bytes.decodeToString())
    } catch (_: SerializationException) {
        throw ApiException(400, "bad_json", "Body does not decode")
    } catch (_: IllegalArgumentException) {
        throw ApiException(400, "bad_json", "Body does not decode")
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
