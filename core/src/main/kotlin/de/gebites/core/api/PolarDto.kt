package de.gebites.core.api

import de.gebites.core.imports.FetchStatus
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/*
 * Polar on the server (concept rules 34 to 37): a player connects their Polar account (OAuth with Polar AccessLink)
 * in the app or the web app, and the server fetches their runs, walks and hikes from then on, if the host registered the server
 * with Polar. The access Polar grants stays sealed on the server and is never sent to any device.
 */

/** How the last check of a player's Polar went (lower case). */
object PolarStatus {
    const val NOT_CHECKED = FetchStatus.NOT_CHECKED
    const val OK = FetchStatus.OK
    const val RATE_LIMITED = FetchStatus.RATE_LIMITED
    const val FAILING = FetchStatus.FAILING

    /** Polar withdrew the access (the player disconnected in Polar Flow): no checks until they connect again. */
    const val REVOKED = "revoked"

    /** Polar's consents are not accepted: no checks until the player connects again. */
    const val CONSENTS = "consents"
}

/**
 * An exercise of the last 8 days the server looked at: [sport] is Polar's (detailed) sport, [outcome] one of
 * `FetchOutcomes`; [runId] once imported; [kmh] and [overlapRunId] when skipped.
 */
@Serializable
data class PolarExerciseDto(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val sport: String,
    val outcome: String,
    val runId: String? = null,
    val distanceM: Double? = null,
    val kmh: Int? = null,
    val overlapRunId: String? = null,
    /** Until when Import anyway (skipped) or Import again (deleted) can still claim: 7 days after its end. */
    val importUntilMs: Long? = null,
)

/**
 * `GET /api/v1/me/polar`: whether the host offers Polar ([offered]), whether my account is [connected] (also while its
 * [status] is `revoked` or `consents`, so Disconnect shows; Connect then works again), the last check and the
 * exercises of the last 8 days. [checking] while a check was asked for or is under way.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PolarStateDto(
    val offered: Boolean,
    @EncodeDefault val connected: Boolean = false,
    val connectedAtMs: Long? = null,
    @EncodeDefault val status: String = PolarStatus.NOT_CHECKED,
    val lastCheckedMs: Long? = null,
    val nextCheckMs: Long? = null,
    @EncodeDefault val checking: Boolean = false,
    @EncodeDefault val activities: List<PolarExerciseDto> = emptyList(),
)

/** `POST /api/v1/me/polar/connect`: [acceptedConsent] must be true (the notice of rule 35 was shown). */
@Serializable
data class PolarConnectRequest(
    val acceptedConsent: Boolean,
)

/** The answer of `POST /api/v1/me/polar/connect`: the browser goes to [authorizationUrl] (Polar's page). */
@Serializable
data class PolarConnectDto(
    val authorizationUrl: String,
)

/*
 * Routes: `GET /api/v1/me/polar` (the state), `POST /api/v1/me/polar/connect` (403 `polar_off`, 400
 * `consent_not_accepted`, 409 `polar_connected` while connected with a working status), `POST /api/v1/me/polar/check`
 * (Check now: 429 `too_soon` within a few minutes of the last check, 409 `not_connected`), `POST
 * /api/v1/me/polar/disconnect` (answers the state, also when not connected), `POST
 * /api/v1/me/polar/import/{exerciseId}[?again=true]` (Import anyway or again: the UploadResult; 404 `no_activity`,
 * 409 `too_old`, 422 `not_importable`, 502 `polar_failed`). Every route but `GET` may answer 409 `polar_busy`, try
 * again in a moment. Polar sends the player back to `GET /api/v1/polar/callback`, which redirects to the web app at
 * `/#polar=<one of PolarReturn>`; Polar's deliveries come to `POST /api/v1/polar/webhook` (401 `bad_signature`).
 */
object PolarErrors {
    const val OFF = "polar_off"
    const val CONSENT = "consent_not_accepted"
    const val CONNECTED = "polar_connected"
    const val NOT_CONNECTED = "not_connected"
    const val TOO_SOON = "too_soon"
    const val NO_ACTIVITY = "no_activity"
    const val TOO_OLD = "too_old"
    const val NOT_IMPORTABLE = "not_importable"
    const val FAILED = "polar_failed"
    const val BUSY = "polar_busy"
    const val BAD_SIGNATURE = "bad_signature"
}

/** How "Connect Polar" ended, in the web app's address after the callback: `/#polar=<value>`. */
object PolarReturn {
    const val CONNECTED = "connected"

    /** The player did not allow it on Polar's page. */
    const val DENIED = "denied"

    /** Unknown or too old a state (or used before): start again. */
    const val EXPIRED = "expired"

    /** Polar's consents are not accepted. */
    const val CONSENTS = "consents"
    const val FAILED = "failed"
}

/** "Check now" is taken at most this often (ms); the server checks every [POLL_MINUTES] besides Polar's notices. */
object PolarChecks {
    const val CHECK_NOW_MIN_GAP_MS = 5 * 60 * 1000L
    const val POLL_MINUTES = 60
}
