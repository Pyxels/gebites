package de.gebites.app.imports.garmin

import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ColorUsageDto
import de.gebites.core.api.DeleteRunResult
import de.gebites.core.api.GarminErrors
import de.gebites.core.api.GarminPlace
import de.gebites.core.api.GarminStateDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.RegisterRequest
import de.gebites.core.api.RegisterResponse
import de.gebites.core.api.RunUpload
import de.gebites.core.api.UploadResult
import de.gebites.core.garmin.GarminActivity
import de.gebites.core.garmin.GarminApi
import de.gebites.core.garmin.GarminError
import de.gebites.core.garmin.GarminKey
import de.gebites.core.garmin.GarminToken
import java.security.ProviderException
import java.util.Base64

/** A [StringStore] in memory. */
class MapStore : StringStore {
    val values = HashMap<String, String>()

    override fun get(name: String): String? = values[name]

    override fun put(values: Map<String, String?>) {
        for ((k, v) in values) if (v == null) this.values.remove(k) else this.values[k] = v
    }
}

/**
 * A [SecretBox] that reverses and base64-encodes; [destroy] makes everything sealed before unreadable for good.
 * [failing] makes [open] and [seal] fail for now, as a busy keystore service does.
 */
class FakeBox : SecretBox {
    var generation = 0
    var destroyed = 0
    var failing = false

    override fun seal(plain: ByteArray): String {
        if (failing) throw IllegalStateException("keystore busy")
        return "$generation:" + Base64.getEncoder().encodeToString(plain.reversedArray())
    }

    override fun open(sealed: String): ByteArray {
        if (failing) throw ProviderException("keystore busy")
        val (gen, data) = sealed.split(":", limit = 2)
        if (gen.toInt() != generation) throw SecretGoneException("key gone")
        return Base64.getDecoder().decode(data).reversedArray()
    }

    override fun destroy() {
        destroyed++
        generation++
    }
}

/** A [GarminApi] with canned answers; counts calls and records the tokens used. */
class FakeGarminApi : GarminApi {
    var tokens = ArrayDeque<() -> String>()
    var tokenCalls = 0
    var listCalls = 0
    val fitCalls = ArrayList<Long>()
    val usedTokens = ArrayList<String>()
    var keysSeen = ArrayList<String>()

    /** The list, or an error to throw. */
    var list: () -> List<GarminActivity> = { emptyList() }
    val fits = HashMap<Long, () -> ByteArray>()

    /** Thrown by the next data call (once), then cleared. */
    var nextDataError: GarminError? = null

    override fun token(key: GarminKey): GarminToken {
        tokenCalls++
        keysSeen += key.value
        val next = tokens.removeFirstOrNull() ?: { "token-$tokenCalls" }
        return GarminToken(next())
    }

    override fun activities(
        token: GarminToken,
        start: Int,
        limit: Int,
    ): List<GarminActivity> {
        listCalls++
        usedTokens += token.value
        nextDataError?.let {
            nextDataError = null
            throw it
        }
        return list().drop(start).take(limit)
    }

    override fun fit(
        token: GarminToken,
        activityId: Long,
    ): ByteArray {
        fitCalls += activityId
        usedTokens += token.value
        nextDataError?.let {
            nextDataError = null
            throw it
        }
        return fits[activityId]?.invoke() ?: throw GarminError.Server(404)
    }
}

/**
 * A [GebitesApi] that knows only Garmin on the server: where my key is ([place]) and what the phone said ([reports]).
 * [answers] are thrown (an error) or taken (null) by the next reports, one each, before the place answers.
 */
class FakeGarminServer : GebitesApi {
    var place = GarminPlace.NONE
    val reports = ArrayList<Boolean>()
    val answers = ArrayDeque<ApiError?>()
    var stateCalls = 0
    var stateError: ApiError? = null

    override fun garminPhone(holds: Boolean): GarminStateDto {
        reports += holds
        answers.removeFirstOrNull()?.let { throw it }
        if (holds && place == GarminPlace.SERVER) throw ApiError.Http(409, GarminErrors.ON_SERVER)
        place =
            if (holds) {
                GarminPlace.PHONE
            } else if (place == GarminPlace.PHONE) {
                GarminPlace.NONE
            } else {
                place
            }
        return GarminStateDto(offered = true, place = place)
    }

    override fun garminState(): GarminStateDto {
        stateCalls++
        stateError?.let { throw it }
        return GarminStateDto(offered = true, place = place)
    }

    override fun health() = unused()

    override fun colors(): ColorUsageDto = unused()

    override fun players(): List<PlayerDto> = unused()

    override fun register(r: RegisterRequest): RegisterResponse = unused()

    override fun uploadRun(u: RunUpload): UploadResult = unused()

    override fun setColor(colorIndex: Int): PlayerDto = unused()

    override fun claims(
        after: Long,
        limit: Int,
    ): List<ClaimDto> = unused()

    override fun links(
        after: Long,
        limit: Int,
    ): List<LinkEventDto> = unused()

    override fun voidLink(claimSeq: Long): LinkEventDto = unused()

    override fun joinRequests(): List<JoinRequestDto> = unused()

    override fun proposeJoin(
        fromClaimSeq: Long,
        toClaimSeq: Long,
    ): JoinRequestDto = unused()

    override fun acceptJoin(id: String): LinkEventDto = unused()

    override fun declineJoin(id: String): JoinRequestDto = unused()

    override fun deleteRun(runId: String): DeleteRunResult = unused()

    private fun unused(): Nothing = throw UnsupportedOperationException("not a Garmin call")
}
