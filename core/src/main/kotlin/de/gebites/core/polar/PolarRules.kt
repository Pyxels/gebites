package de.gebites.core.polar

import de.gebites.core.imports.FetchRules
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** An exercise of the list a check takes up: a run, walk or hike with its type, start and end. */
data class PolarListed(
    val exercise: PolarExercise,
    val type: String,
    val startMs: Long,
    val endMs: Long,
    /** False for an exercise without a route (no GPS, a treadmill): listed as `no_gps`, nothing downloaded. */
    val hasRoute: Boolean,
)

/**
 * The rules of the Polar import on the server (concept rules 34 to 37): the authorization address, which exercises are
 * taken up, and how a webhook delivery is checked.
 */
object PolarRules {
    const val AUTHORIZE_URL = "https://flow.polar.com/oauth2/authorization"
    const val SCOPE = "accesslink.read_all"

    /** How long a state of "Connect Polar" waits for Polar to send the player back. */
    const val STATE_TTL_MS = 10 * 60_000L

    /** Detailed sports imported: running, walking and hiking. */
    val TYPES =
        setOf(
            "RUNNING",
            "ROAD_RUNNING",
            "TRAIL_RUNNING",
            "TRACK_AND_FIELD_RUNNING",
            "ULTRARUNNING_RUNNING",
            "ORIENTEERING",
            "WALKING",
            "NORDIC_WALKING",
            "HIKING",
            "MOUNTAINEERING",
        )

    /** Detailed sports listed as `no_gps` without a download. */
    val NO_ROUTE_TYPES = setOf("TREADMILL_RUNNING")

    /** Sports taken when an exercise has no detailed sport. */
    val SPORTS = setOf("RUNNING", "WALKING", "HIKING")

    /** The address of Polar's page that asks the player to allow [clientId] access, back to [redirectUri] with [state]. */
    fun authorizeUrl(
        clientId: String,
        redirectUri: String,
        state: String,
    ): String =
        "$AUTHORIZE_URL?response_type=code&client_id=${encode(clientId)}&redirect_uri=${encode(redirectUri)}" +
            "&scope=${encode(SCOPE)}&state=${encode(state)}"

    /** The sport [exercise] is listed under, null when it is not taken up. */
    fun typeOf(exercise: PolarExercise): String? {
        val detailed =
            exercise.detailedSportInfo
                ?.trim()
                ?.uppercase()
                ?.takeIf { it.isNotEmpty() }
        if (detailed != null) return detailed.takeIf { it in TYPES || it in NO_ROUTE_TYPES }
        return exercise.sport
            ?.trim()
            ?.uppercase()
            ?.takeIf { it in SPORTS }
    }

    /** Whether [exercise] names a detailed sport gebites does not know (for a log line). */
    fun unknownSport(exercise: PolarExercise): Boolean {
        val detailed =
            exercise.detailedSportInfo
                ?.trim()
                ?.uppercase()
                ?.takeIf { it.isNotEmpty() } ?: return false
        return detailed !in TYPES && detailed !in NO_ROUTE_TYPES
    }

    /**
     * [exercise] with its type, start and end when a check takes it up at [nowMs]: a run, walk or hike with known
     * times, ending in the last [FetchRules.LIST_WINDOW_MS]. Null when it is ignored.
     */
    fun listed(
        exercise: PolarExercise,
        nowMs: Long,
    ): PolarListed? {
        val type = typeOf(exercise) ?: return null
        val start = exercise.startMs ?: return null
        val end = exercise.endMs ?: return null
        if (end < nowMs - FetchRules.LIST_WINDOW_MS) return null
        val hasRoute = exercise.hasRoute != false && type !in NO_ROUTE_TYPES
        return PolarListed(exercise, type, start, end, hasRoute)
    }

    /**
     * Whether [header] (`Polar-Webhook-Signature`) is the HMAC-SHA256 of [body] with the webhook's [secret], in hex
     * (either case); compared in constant time.
     */
    fun signatureOk(
        secret: String,
        body: ByteArray,
        header: String?,
    ): Boolean {
        val given = header?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        if (secret.isEmpty()) return false
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val expected = mac.doFinal(body).joinToString("") { "%02x".format(it) }
        return MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), given.toByteArray(Charsets.US_ASCII))
    }

    private fun encode(text: String): String = URLEncoder.encode(text, Charsets.UTF_8)
}
