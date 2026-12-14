package de.gebites.core.api

import de.gebites.core.imports.FetchOutcomes
import de.gebites.core.imports.FetchStatus
import kotlinx.serialization.Serializable

/*
 * Garmin on the server (concept rules 26 to 29): for players without the Android app, the server fetches their
 * Garmin runs with their own Personal API key, if the host switched it on. A player's key is in one place only: on
 * their phone (the app says so with `POST /me/garmin/phone`) or on the server.
 */

/** Where a player's Garmin key is. */
object GarminPlace {
    const val NONE = "none"
    const val PHONE = "phone"
    const val SERVER = "server"
}

/** How often the server checks Garmin for a player, in minutes. */
object GarminIntervals {
    val ALLOWED = listOf(30, 60, 180)
    const val DEFAULT = 60

    /** "Check now" is taken at most this often (ms); more often is 429 `too_soon`. */
    const val CHECK_NOW_MIN_GAP_MS = 5 * 60 * 1000L
}

/** How the last server check went, as the app's GarminStatus names it (lower case). */
object GarminCheckStatus {
    const val NOT_CHECKED = FetchStatus.NOT_CHECKED
    const val OK = FetchStatus.OK

    /** Garmin refused the key: no checks until a new key is added. */
    const val KEY_REJECTED = "key_rejected"
    const val RATE_LIMITED = FetchStatus.RATE_LIMITED

    /** Garmin could not be reached or answered with an error. */
    const val FAILING = FetchStatus.FAILING
}

/** What became of an activity, as the app's GarminOutcome names it (lower case); see [FetchOutcomes]. */
object GarminOutcomes {
    const val IMPORTED = FetchOutcomes.IMPORTED

    /** Faster than running: listed with Import anyway. */
    const val SKIPPED_FAST = FetchOutcomes.SKIPPED_FAST

    /** One of the player's runs covers at least half of it: listed with Import anyway. */
    const val SKIPPED_DUPLICATE = FetchOutcomes.SKIPPED_DUPLICATE
    const val NO_GPS = FetchOutcomes.NO_GPS
    const val STALE = FetchOutcomes.STALE
    const val UNREADABLE = FetchOutcomes.UNREADABLE
    const val NOT_IMPORTABLE = FetchOutcomes.NOT_IMPORTABLE

    /** The player deleted its run: only imported again by hand (Import again). */
    const val DELETED = FetchOutcomes.DELETED
}

/** An activity of the last two days the server looked at: [runId] once imported; [kmh] and [overlapRunId] when skipped. */
@Serializable
data class GarminActivityDto(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val typeKey: String,
    val outcome: String,
    val runId: String? = null,
    val distanceM: Double? = null,
    val kmh: Int? = null,
    val overlapRunId: String? = null,
    /** Until when Import anyway (skipped) or Import again (deleted) can still claim: 24 hours after its end. */
    val importUntilMs: Long? = null,
)

/**
 * `GET /api/v1/me/garmin`: whether the host offers the server ([offered]), where my key is ([place], one of
 * [GarminPlace]), and with the key on the server its interval, the last check and the activities of the last two days.
 * The key itself is never sent back.
 */
@Serializable
data class GarminStateDto(
    val offered: Boolean,
    val place: String = GarminPlace.NONE,
    val intervalMinutes: Int = GarminIntervals.DEFAULT,
    val status: String = GarminCheckStatus.NOT_CHECKED,
    val lastCheckedMs: Long? = null,
    val nextCheckMs: Long? = null,
    val activities: List<GarminActivityDto> = emptyList(),
    /**
     * A check was asked for (a new key, Check now) or is under way: the server checks in the background and the
     * requests answer at once; ask again shortly for its outcome.
     */
    val checking: Boolean = false,
)

/**
 * `POST /api/v1/me/garmin/key`: puts my key on the server. [acceptedTerms] must be true (the notices of rule 27 were
 * shown and accepted). The key is checked with one token exchange (at most one per player every
 * [GarminIntervals.CHECK_NOW_MIN_GAP_MS], and none while Garmin asked to wait: else it is kept unchecked); the first
 * check of the activities runs in the background, so the answer is the new state with [GarminStateDto.checking].
 * Errors: 403 `garmin_off` (the host does not offer
 * it), 409 `garmin_on_phone` (a phone of mine holds a key), 400 `terms_not_accepted`, 400 `bad_key` (empty, too long,
 * not printable ASCII), 422 `key_rejected` (Garmin refused it; nothing is kept).
 */
@Serializable
data class GarminKeyRequest(
    val key: String,
    val acceptedTerms: Boolean,
    val intervalMinutes: Int = GarminIntervals.DEFAULT,
) {
    // Logs and crash reports stay free of the key
    override fun toString(): String =
        "GarminKeyRequest(key=<redacted>, acceptedTerms=$acceptedTerms, intervalMinutes=$intervalMinutes)"
}

/** `POST /api/v1/me/garmin/interval`: one of [GarminIntervals.ALLOWED] (else 400 `bad_interval`). Answers the state. */
@Serializable
data class GarminIntervalRequest(
    val intervalMinutes: Int,
)

/**
 * `POST /api/v1/me/garmin/phone`: the app says whether a phone of mine [holds] a Garmin key (on saving and on removing
 * it, and once after an update). `holds = true` while the server holds my key is 409 `garmin_on_server`. Answers the
 * state. Several phones: the server counts the devices that say they hold one.
 */
@Serializable
data class GarminPhoneRequest(
    val holds: Boolean,
)

/*
 * Further routes, all answering GarminStateDto: `POST /api/v1/me/garmin/check` (Check now; 429 `too_soon` within
 * [GarminIntervals.CHECK_NOW_MIN_GAP_MS] of the last check, 409 `no_key`), `POST /api/v1/me/garmin/remove` (the key
 * and the state go). `POST /api/v1/me/garmin/import/{activityId}[?again=true]` imports a listed activity anyway (a
 * skipped one, or a deleted one with again) and answers the UploadResult; 404 `no_activity`, 409 `too_old`, 422
 * `not_importable` (the download gives no run; the activity's outcome says why), 502 `garmin_failed` (Garmin
 * unreachable, busy or refusing the key; the state says which). Check now asks the background for a check and answers
 * at once ([GarminStateDto.checking]). Every route but `GET` may answer 409 `garmin_busy` when the player's Garmin is
 * busy (a check or another request under way; Check now then answers the state instead): try again in a moment. 503
 * `unavailable` while the server stops. The routes other than `GET` and `/phone` and `/remove`
 * answer 403 `garmin_off` when the host does not offer it.
 */
object GarminErrors {
    const val OFF = "garmin_off"
    const val ON_PHONE = "garmin_on_phone"
    const val ON_SERVER = "garmin_on_server"
    const val TERMS = "terms_not_accepted"
    const val BAD_KEY = "bad_key"
    const val KEY_REJECTED = "key_rejected"
    const val BAD_INTERVAL = "bad_interval"
    const val TOO_SOON = "too_soon"
    const val NO_KEY = "no_key"
    const val NO_ACTIVITY = "no_activity"
    const val TOO_OLD = "too_old"
    const val NOT_IMPORTABLE = "not_importable"
    const val FAILED = "garmin_failed"
    const val BUSY = "garmin_busy"
}
