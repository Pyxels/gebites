package de.gebites.core.api

import kotlinx.serialization.Serializable

/*
 * Web Push for the web app: a device subscribes in the browser with the server's key ([PushKeyDto]) and hands the
 * subscription to the server ([PushSubscriptionDto]); the server then pushes what the phone's background sync would
 * notify ([PushMessageDto], encrypted for that browser). Standard Web Push (RFC 8030, 8291, 8292), no other service.
 */

/** `GET /api/v1/push/key`: the server's VAPID public key, the browser's `applicationServerKey`. */
@Serializable
data class PushKeyDto(
    /** Base64url without padding of the uncompressed P-256 point (65 bytes). */
    val publicKey: String,
)

/**
 * `PUT /api/v1/push/subscription`: the browser's push subscription of the calling device, as
 * `PushSubscription.toJSON()` gives it: [endpoint], and its `keys` [p256dh] (65 bytes) and [auth] (16 bytes), both
 * base64url.
 */
@Serializable
data class PushSubscriptionDto(
    val endpoint: String,
    val p256dh: String,
    val auth: String,
)

/** `DELETE /api/v1/push/subscription`: the subscription with [endpoint] goes (idempotent). */
@Serializable
data class PushUnsubscribeDto(
    val endpoint: String,
)

/**
 * The decrypted payload of a push: the notification's [title] and [body], its [tag] (a newer one with the same tag
 * replaces it), and what a tap opens ([open]).
 */
@Serializable
data class PushMessageDto(
    val title: String,
    val body: String,
    val tag: String,
    val open: PushOpenDto,
)

/**
 * What a tap on a push opens: [screen] one of [PushScreens]; [runId] for `run` (the id `GET /view/runs/{id}` takes),
 * [season] for `leaderboard` and `recap` (a key like "2026-11"), [landmarkId] and [pictureId] for `landmark`.
 */
@Serializable
data class PushOpenDto(
    val screen: String,
    val runId: String? = null,
    val season: String? = null,
    val landmarkId: String? = null,
    val pictureId: String? = null,
)

/** The screens a push opens ([PushOpenDto.screen]). */
object PushScreens {
    const val MAP = "map"
    const val RUN = "run"
    const val LANDMARKS = "landmarks"
    const val LEADERBOARD = "leaderboard"
    const val IMPORT = "import"

    /** The recap of a final season ([PushOpenDto.season]); an older web app opens the map instead. */
    const val RECAP = "recap"

    /**
     * A landmark's card with one of its photos ([PushOpenDto.pictureId]) full screen; an older web app opens the map
     * instead.
     */
    const val LANDMARK = "landmark"
}

/** The error codes of the push routes. */
object PushErrors {
    /** The server pushes nothing (no public URL): `GET /push/key` is 404. */
    const val OFF = "push_off"

    /** The subscription is refused: no https endpoint of a known push service, or keys of the wrong length. */
    const val BAD_SUBSCRIPTION = "bad_subscription"
}

/*
 * Routes: `GET /api/v1/push/key` (public; 404 `push_off`), `PUT /api/v1/push/subscription` (204; 400
 * `bad_subscription`; with push off 404 `push_off`), `DELETE /api/v1/push/subscription` (204, also when there was
 * none). A subscription belongs to the calling device: signing that device out removes it.
 */
