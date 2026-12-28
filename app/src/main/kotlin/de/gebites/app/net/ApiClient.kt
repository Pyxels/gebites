package de.gebites.app.net

import de.gebites.core.GebitesJson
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
import de.gebites.core.api.FollowsDto
import de.gebites.core.api.GarminIntervalRequest
import de.gebites.core.api.GarminPhoneRequest
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.JoinProposal
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LANDMARKS_WITH_REJECTED
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkVote
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.MyViewDto
import de.gebites.core.api.PairRequest
import de.gebites.core.api.PairingCodeDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.PolarConnectDto
import de.gebites.core.api.PolarConnectRequest
import de.gebites.core.api.PolarStateDto
import de.gebites.core.api.RecapDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunTrackDto
import de.gebites.core.api.RunUpload
import de.gebites.core.api.UploadResult
import de.gebites.core.api.VersionDto
import de.gebites.core.api.VoidLinkRequest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException

/** The server API as the app uses it. Blocking: call it off the main thread. Errors are [ApiError]s. */
interface GebitesApi {
    /** Answers when the address is a gebites server ("ok"); no token needed. */
    fun health()

    /** How many players use each colour (public, for First start). */
    fun colors(): ColorUsageDto

    /** Every player; needs the token. */
    fun players(): List<PlayerDto>

    fun register(r: RegisterRequest): RegisterResponse

    fun uploadRun(u: RunUpload): UploadResult

    /** Sets this player's colour; the answer is the player as the server now has it. */
    fun setColor(colorIndex: Int): PlayerDto

    /** The players I follow (rule 45); an older server answers 404 (the default, so fakes need not have it). */
    fun follows(): FollowsDto = throw ApiError.Http(404, "not_found")

    /** Follows player [playerId] ([follow]) or no longer; the answer is everyone I follow then. */
    fun setFollow(
        playerId: String,
        follow: Boolean,
    ): FollowsDto = throw ApiError.Http(404, "not_found")

    fun claims(
        after: Long,
        limit: Int = ApiLimits.CLAIMS_PAGE,
    ): List<ClaimDto>

    /** The link events (disputes of joint runs) after [after]; an older server answers 404. */
    fun links(
        after: Long,
        limit: Int = ApiLimits.LINKS_PAGE,
    ): List<LinkEventDto>

    /** "We didn't run together": voids the link of the joint claim [claimSeq]; the answer is the event. */
    fun voidLink(claimSeq: Long): LinkEventDto

    /** This player's join requests, incoming and outgoing; an older server answers 404. */
    fun joinRequests(): List<JoinRequestDto>

    /** "We ran together": proposes to join my claim [fromClaimSeq] with another player's [toClaimSeq]. */
    fun proposeJoin(
        fromClaimSeq: Long,
        toClaimSeq: Long,
    ): JoinRequestDto

    /** Accepts join request [id]; the answer is the `join` link event. */
    fun acceptJoin(id: String): LinkEventDto

    /** Declines join request [id]. */
    fun declineJoin(id: String): JoinRequestDto

    /** Deletes my run [runId] for good; its claim, if any, is retracted (pull the link events to see it). */
    fun deleteRun(runId: String): DeleteRunResult

    /**
     * Closes the loop of my run [runId] by hand (rule 21): the answer holds the closing claim; the same claim when
     * asked again. An older server answers 404 (the default, so fakes need not have it).
     */
    fun closeRun(runId: String): CloseRunResult = throw ApiError.Http(404, "not_found")

    /**
     * The track of any player's run [runId], with the line back of a run closed by hand. 404 `no_run` for an unknown
     * or deleted run; an older server answers 404 (the default, so fakes need not have it).
     */
    fun runTrack(runId: String): RunTrackDto = throw ApiError.Http(404, "not_found")

    /**
     * The server's version and the oldest app it serves (public); an older server answers 404 (the default, so fakes
     * need not have it).
     */
    fun version(): VersionDto = throw ApiError.Http(404, "not_found")

    /** Sends a feedback report; a server without feedback answers 404 (the default, so fakes need not have it). */
    fun sendFeedback(report: FeedbackUpload): FeedbackResult = throw ApiError.Http(404, "not_found")

    /**
     * Whether this player is a feedback admin, and for one the recent reports of others; an older server answers 404
     * (the default, so fakes need not have it).
     */
    fun feedbackNotices(): FeedbackNoticesDto = throw ApiError.Http(404, "not_found")

    /**
     * The approved landmarks and pending proposals with their votes, and my own proposals that expired or were
     * rejected lately (asked for with [de.gebites.core.api.LANDMARKS_WITH_REJECTED]); an older server answers 404 (the
     * default, so fakes need not have it).
     */
    fun landmarks(): List<LandmarkDto> = throw ApiError.Http(404, "not_found")

    /**
     * Proposes a landmark; the answer is the proposal as stored. The same [LandmarkProposal.id] again returns the
     * stored one, so a retry is safe. An older server answers 404 (the default, so fakes need not have it).
     */
    fun proposeLandmark(p: LandmarkProposal): LandmarkDto = throw ApiError.Http(404, "not_found")

    /**
     * Votes [yes] or no on the pending proposal [id]; a later vote replaces the earlier one. The answer is the landmark
     * with the vote, approved when it was the deciding yes. An older server answers 404 (the default, so fakes need not
     * have it).
     */
    fun voteLandmark(
        id: String,
        yes: Boolean,
    ): LandmarkDto = throw ApiError.Http(404, "not_found")

    /**
     * Sets, uses again or removes the photo of my holding of landmark [id] (rules 38 to 41); the answer is the landmark
     * with its photos. The same [LandmarkPhotoChange.id] again returns it as stored. 403 `not_holder` once I no longer
     * hold it; an older server answers 404 (the default, so fakes need not have it).
     */
    fun setLandmarkPhoto(
        id: String,
        change: LandmarkPhotoChange,
    ): LandmarkDto = throw ApiError.Http(404, "not_found")

    /** The JPEG of landmark picture [pictureId]; 404 `no_photo` once deleted. */
    fun landmarkPicture(pictureId: String): ByteArray = throw ApiError.Http(404, "not_found")

    /**
     * Joins as the player of a pairing code another device of theirs showed (public; 403 `bad_code`). An older server
     * answers 404 (the default, so fakes need not have it).
     */
    fun pair(r: PairRequest): RegisterResponse = throw ApiError.Http(404, "not_found")

    /** My devices, this one marked current; an older server answers 404 (the default, so fakes need not have it). */
    fun devices(): List<DeviceDto> = throw ApiError.Http(404, "not_found")

    /**
     * Signs my device [id] out; the answer is my remaining devices. 404 `no_device` for an id not mine; an older server
     * answers 404 (the default, so fakes need not have it).
     */
    fun revokeDevice(id: String): List<DeviceDto> = throw ApiError.Http(404, "not_found")

    /**
     * A new one-time code for another device to join as me; an older server answers 404 (the default, so fakes need
     * not have it).
     */
    fun pairingCode(): PairingCodeDto = throw ApiError.Http(404, "not_found")

    /**
     * Garmin on the server (rules 26 to 29): where my key is. A server without it answers 404 (the default, so fakes
     * need not have it).
     */
    fun garminState(): GarminStateDto = throw ApiError.Http(404, "not_found")

    /**
     * Tells the server whether this phone [holds] a Garmin key (rule 27): 409 `garmin_on_server` for `true` while the
     * server holds my key, 409 `garmin_busy` while my Garmin is busy (try again). A server without Garmin answers 404
     * (the default, so fakes need not have it).
     */
    fun garminPhone(holds: Boolean): GarminStateDto = throw ApiError.Http(404, "not_found")

    /** Check now with my key on the server; 429 `too_soon` within a few minutes of the last check. */
    fun garminCheck(): GarminStateDto = throw ApiError.Http(404, "not_found")

    /** How often the server checks, one of [de.gebites.core.api.GarminIntervals.ALLOWED]. */
    fun garminInterval(minutes: Int): GarminStateDto = throw ApiError.Http(404, "not_found")

    /** Removes my key from the server. */
    fun garminRemove(): GarminStateDto = throw ApiError.Http(404, "not_found")

    /** Import anyway on an activity the server skipped, or with [again] Import again on one whose run I deleted. */
    fun garminImport(
        activityId: String,
        again: Boolean,
    ): UploadResult = throw ApiError.Http(404, "not_found")

    /**
     * Polar on the server (rules 34 to 37): whether the host offers it, and my account there. A server without it
     * answers 404 (the default, so fakes need not have it).
     */
    fun polarState(): PolarStateDto = throw ApiError.Http(404, "not_found")

    /** "Connect Polar", its notice shown and accepted: the address of Polar's page, for the browser. */
    fun polarConnect(): PolarConnectDto = throw ApiError.Http(404, "not_found")

    /** Check now; 429 `too_soon` within a few minutes of the last check. */
    fun polarCheck(): PolarStateDto = throw ApiError.Http(404, "not_found")

    fun polarDisconnect(): PolarStateDto = throw ApiError.Http(404, "not_found")

    /** Import anyway on a skipped exercise, or with [again] Import again on one whose run I deleted. */
    fun polarImport(
        exerciseId: String,
        again: Boolean,
    ): UploadResult = throw ApiError.Http(404, "not_found")

    /**
     * My runs that claimed land, as the server has them (from every device and the server's own imports), asked with
     * the [etag] of the last answer: null when the server answers that it still holds (`304`). An older server
     * answers 404 (the default, so fakes need not have it).
     */
    fun myView(etag: String?): Tagged<MyViewDto>? = throw ApiError.Http(404, "not_found")

    /**
     * The recap of the final season [seasonKey] ("2026-11", `GET /view/recap`), as [myView] with the [etag] of the
     * last answer; 404 `not_final` for one that is not final.
     */
    fun recap(
        seasonKey: String,
        etag: String?,
    ): Tagged<RecapDto>? = throw ApiError.Http(404, "not_found")
}

/** An answer [body] with the `ETag` the server sent along (null without one). */
data class Tagged<T>(
    val etag: String?,
    val body: T,
)

/** Why a call failed: no answer ([Network]), or an error answer with its HTTP [Http.status] and API [Http.code]. */
sealed class ApiError(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class Network(
        cause: IOException,
    ) : ApiError("Network: ${cause.message}", cause)

    class Http(
        val status: Int,
        val code: String,
    ) : ApiError("HTTP $status $code")
}

private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 30_000
private const val JSON = "application/json; charset=utf-8"

/** [GebitesApi] over `HttpURLConnection` against [baseUrl] (no trailing slash), with the bearer [token] when set. */
class ApiClient(
    private val baseUrl: String,
    private val token: String?,
) : GebitesApi {
    override fun health() {
        val text = request("GET", "/health", null) { bytes, _ -> bytes.decodeToString() }
        if (text.trim() != "ok") throw ApiError.Network(IOException("Not a gebites server"))
    }

    override fun colors(): ColorUsageDto = call("GET", "/colors", null, ColorUsageDto.serializer())

    override fun version(): VersionDto = call("GET", "/version", null, VersionDto.serializer())

    override fun players(): List<PlayerDto> = call("GET", "/players", null, ListSerializer(PlayerDto.serializer()))

    override fun landmarks(): List<LandmarkDto> =
        call("GET", "/landmarks?$LANDMARKS_WITH_REJECTED=1", null, ListSerializer(LandmarkDto.serializer()))

    override fun proposeLandmark(p: LandmarkProposal): LandmarkDto =
        call("POST", "/landmarks", encode(LandmarkProposal.serializer(), p), LandmarkDto.serializer())

    override fun voteLandmark(
        id: String,
        yes: Boolean,
    ): LandmarkDto =
        call(
            "POST",
            "/landmarks/${pathSegment(id)}/vote",
            encode(LandmarkVote.serializer(), LandmarkVote(yes)),
            LandmarkDto.serializer(),
        )

    override fun register(r: RegisterRequest): RegisterResponse =
        call("POST", "/register", encode(RegisterRequest.serializer(), r), RegisterResponse.serializer())

    override fun pair(r: PairRequest): RegisterResponse =
        call("POST", "/pair", encode(PairRequest.serializer(), r), RegisterResponse.serializer())

    override fun devices(): List<DeviceDto> = call("GET", "/me/devices", null, ListSerializer(DeviceDto.serializer()))

    override fun revokeDevice(id: String): List<DeviceDto> =
        call(
            "POST",
            "/me/devices/${pathSegment(id)}/revoke",
            ByteArray(0),
            ListSerializer(DeviceDto.serializer()),
        )

    override fun pairingCode(): PairingCodeDto = call("POST", "/me/pairing", ByteArray(0), PairingCodeDto.serializer())

    override fun garminState(): GarminStateDto = call("GET", "/me/garmin", null, GarminStateDto.serializer())

    override fun garminPhone(holds: Boolean): GarminStateDto =
        call(
            "POST",
            "/me/garmin/phone",
            encode(GarminPhoneRequest.serializer(), GarminPhoneRequest(holds)),
            GarminStateDto.serializer(),
        )

    override fun garminCheck(): GarminStateDto =
        call("POST", "/me/garmin/check", ByteArray(0), GarminStateDto.serializer())

    override fun garminInterval(minutes: Int): GarminStateDto =
        call(
            "POST",
            "/me/garmin/interval",
            encode(GarminIntervalRequest.serializer(), GarminIntervalRequest(minutes)),
            GarminStateDto.serializer(),
        )

    override fun garminRemove(): GarminStateDto =
        call("POST", "/me/garmin/remove", ByteArray(0), GarminStateDto.serializer())

    override fun garminImport(
        activityId: String,
        again: Boolean,
    ): UploadResult =
        call(
            "POST",
            "/me/garmin/import/${pathSegment(activityId)}${if (again) "?again=true" else ""}",
            ByteArray(0),
            UploadResult.serializer(),
        )

    override fun polarState(): PolarStateDto = call("GET", "/me/polar", null, PolarStateDto.serializer())

    override fun polarConnect(): PolarConnectDto =
        call(
            "POST",
            "/me/polar/connect",
            encode(PolarConnectRequest.serializer(), PolarConnectRequest(acceptedConsent = true)),
            PolarConnectDto.serializer(),
        )

    override fun polarCheck(): PolarStateDto = call("POST", "/me/polar/check", ByteArray(0), PolarStateDto.serializer())

    override fun polarDisconnect(): PolarStateDto =
        call("POST", "/me/polar/disconnect", ByteArray(0), PolarStateDto.serializer())

    override fun polarImport(
        exerciseId: String,
        again: Boolean,
    ): UploadResult =
        call(
            "POST",
            "/me/polar/import/${pathSegment(exerciseId)}${if (again) "?again=true" else ""}",
            ByteArray(0),
            UploadResult.serializer(),
        )

    override fun uploadRun(u: RunUpload): UploadResult =
        call("POST", "/runs", encode(RunUpload.serializer(), u), UploadResult.serializer())

    override fun setColor(colorIndex: Int): PlayerDto =
        call("POST", "/me/color", encode(ColorChange.serializer(), ColorChange(colorIndex)), PlayerDto.serializer())

    override fun follows(): FollowsDto = call("GET", "/me/follows", null, FollowsDto.serializer())

    override fun setFollow(
        playerId: String,
        follow: Boolean,
    ): FollowsDto =
        call(
            "POST",
            "/me/follows",
            encode(FollowChange.serializer(), FollowChange(playerId, follow)),
            FollowsDto.serializer(),
        )

    override fun claims(
        after: Long,
        limit: Int,
    ): List<ClaimDto> = call("GET", "/claims?after=$after&limit=$limit", null, ListSerializer(ClaimDto.serializer()))

    override fun links(
        after: Long,
        limit: Int,
    ): List<LinkEventDto> =
        call("GET", "/links?after=$after&limit=$limit", null, ListSerializer(LinkEventDto.serializer()))

    override fun joinRequests(): List<JoinRequestDto> =
        call("GET", "/join-requests", null, ListSerializer(JoinRequestDto.serializer()))

    override fun proposeJoin(
        fromClaimSeq: Long,
        toClaimSeq: Long,
    ): JoinRequestDto =
        call(
            "POST",
            "/join-requests",
            encode(JoinProposal.serializer(), JoinProposal(fromClaimSeq, toClaimSeq)),
            JoinRequestDto.serializer(),
        )

    override fun acceptJoin(id: String): LinkEventDto =
        call("POST", "/join-requests/${pathSegment(id)}/accept", ByteArray(0), LinkEventDto.serializer())

    override fun declineJoin(id: String): JoinRequestDto =
        call("POST", "/join-requests/${pathSegment(id)}/decline", ByteArray(0), JoinRequestDto.serializer())

    override fun deleteRun(runId: String): DeleteRunResult =
        call("POST", "/runs/${pathSegment(runId)}/delete", ByteArray(0), DeleteRunResult.serializer())

    override fun closeRun(runId: String): CloseRunResult =
        call("POST", "/runs/${pathSegment(runId)}/close", ByteArray(0), CloseRunResult.serializer())

    override fun runTrack(runId: String): RunTrackDto =
        call("GET", "/runs/${pathSegment(runId)}/track", null, RunTrackDto.serializer())

    override fun myView(etag: String?): Tagged<MyViewDto>? =
        request("GET", "/view/me", null, ifNoneMatch = etag, notModified = { null }) { bytes, tag ->
            val text = bytes.decodeToString()
            Tagged(tag, GebitesJson.decodeFromString(MyViewDto.serializer(), text))
        }

    override fun recap(
        seasonKey: String,
        etag: String?,
    ): Tagged<RecapDto>? =
        request(
            "GET",
            "/view/recap?season=${pathSegment(seasonKey)}",
            null,
            ifNoneMatch = etag,
            notModified = { null },
        ) { bytes, tag ->
            Tagged(tag, GebitesJson.decodeFromString(RecapDto.serializer(), bytes.decodeToString()))
        }

    override fun setLandmarkPhoto(
        id: String,
        change: LandmarkPhotoChange,
    ): LandmarkDto =
        call(
            "POST",
            "/landmarks/${pathSegment(id)}/photo",
            encode(LandmarkPhotoChange.serializer(), change),
            LandmarkDto.serializer(),
        )

    override fun landmarkPicture(pictureId: String): ByteArray =
        request("GET", "/landmark-photos/${pathSegment(pictureId)}", null, accept = "image/jpeg") { bytes, _ -> bytes }

    override fun sendFeedback(report: FeedbackUpload): FeedbackResult =
        call("POST", "/feedback", encode(FeedbackUpload.serializer(), report), FeedbackResult.serializer())

    override fun feedbackNotices(): FeedbackNoticesDto =
        call("GET", "/feedback/notices", null, FeedbackNoticesDto.serializer())

    /** A request id as one URL path segment (ids are UUIDs; anything else is escaped). */
    private fun pathSegment(id: String): String =
        java.net.URLEncoder
            .encode(id, "UTF-8")
            .replace("+", "%20")

    override fun voidLink(claimSeq: Long): LinkEventDto =
        call(
            "POST",
            "/links/void",
            encode(VoidLinkRequest.serializer(), VoidLinkRequest(claimSeq)),
            LinkEventDto.serializer(),
        )

    private fun <T> encode(
        serializer: KSerializer<T>,
        value: T,
    ): ByteArray = GebitesJson.encodeToString(serializer, value).toByteArray()

    private fun <T> call(
        method: String,
        path: String,
        body: ByteArray?,
        serializer: KSerializer<T>,
    ): T = request(method, path, body) { bytes, _ -> GebitesJson.decodeFromString(serializer, bytes.decodeToString()) }

    /**
     * One request; [decode] turns the response bytes and its `ETag` into the result. With [ifNoneMatch] it is a
     * conditional GET: a `304` answers [notModified]. [accept] is what the answer should be.
     */
    private fun <T> request(
        method: String,
        path: String,
        body: ByteArray?,
        ifNoneMatch: String? = null,
        notModified: (() -> T)? = null,
        accept: String = "application/json",
        decode: (bytes: ByteArray, etag: String?) -> T,
    ): T {
        try {
            val connection = URI("$baseUrl/api/v1$path").toURL().openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.useCaches = false
                connection.setRequestProperty("Accept", accept)
                token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
                ifNoneMatch?.let { connection.setRequestProperty("If-None-Match", it) }
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", JSON)
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                val status = connection.responseCode
                if (status >=
                    HttpURLConnection.HTTP_BAD_REQUEST
                ) {
                    throw ApiError.Http(status, errorCode(connection, status))
                }
                if (status == HttpURLConnection.HTTP_NOT_MODIFIED) notModified?.let { return it() }
                val bytes = connection.inputStream.use { it.readBytes() }
                return decode(bytes, connection.getHeaderField("ETag"))
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            throw ApiError.Network(e)
        } catch (e: URISyntaxException) {
            throw ApiError.Network(IOException("Bad server address", e))
        } catch (e: SerializationException) {
            // Not our server, or a proxy page: as good as no answer
            throw ApiError.Network(IOException("Unexpected response", e))
        } catch (e: IllegalArgumentException) {
            throw ApiError.Network(IOException("Unexpected response", e))
        } catch (e: RuntimeException) {
            // The platform network stack can throw unchecked (a SecurityException, NetworkOnMainThreadException):
            // an error for the caller, never a crash
            throw ApiError.Network(IOException("Network stack failed", e))
        }
    }

    private fun errorCode(
        connection: HttpURLConnection,
        status: Int,
    ): String =
        try {
            val text = connection.errorStream?.use { it.readBytes().decodeToString() }
            text?.let { GebitesJson.decodeFromString(ErrorDto.serializer(), it).code } ?: "http_$status"
        } catch (_: IOException) {
            "http_$status"
        } catch (_: IllegalArgumentException) {
            // SerializationException included
            "http_$status"
        }
}
