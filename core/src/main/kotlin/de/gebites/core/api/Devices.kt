package de.gebites.core.api

import kotlinx.serialization.Serializable

/*
 * A player's devices (concept rules 22 to 25): every token is a device of its own, with an id, a name ([label]) the
 * client sends when it joins and when it was last used. A signed-in device asks for a one-time pairing code; another
 * device joins with it as the same player, without the invite code.
 */

/** Longest device label kept; longer ones are cut. Blank or missing labels become [DeviceLimits.DEFAULT_LABEL]. */
object DeviceLimits {
    const val MAX_LABEL = 40
    const val DEFAULT_LABEL = "Phone"

    /** A pairing code is valid this long after it was made, and once. */
    const val PAIRING_VALID_MS = 10 * 60 * 1000L

    /** Characters of a pairing code, from the handover alphabet (base32 without 0, 1, l, o). */
    const val PAIRING_CODE_LENGTH = 8
}

/**
 * One of my devices, for `GET /api/v1/me/devices`: [id] names it in the API (never the token), [current] is the
 * device asking. [lastSeenAtMs] is updated at most hourly; null for a device not seen since devices were introduced.
 */
@Serializable
data class DeviceDto(
    val id: String,
    val label: String,
    val createdAtMs: Long,
    val lastSeenAtMs: Long? = null,
    val current: Boolean = false,
)

/**
 * `POST /api/v1/me/pairing` (no body): a new one-time [code] for another device to join as me, valid until [untilMs].
 * Asking again makes a new code; the older ones stay valid until they expire or are used, at most 5 per player (a
 * sixth drops the oldest). Signing a device out drops the unused codes it made. Codes are lower case.
 */
@Serializable
data class PairingCodeDto(
    val code: String,
    val untilMs: Long,
)

/**
 * `POST /api/v1/pair` (public): join as the player of the pairing [code] (case and spaces ignored), as a new device
 * named [label]. The answer is a [RegisterResponse] with a token of its own. A wrong, used or expired code is 403
 * `bad_code`, limited per client like wrong invite codes but counted apart (429 `rate_limited` after too many).
 * [pairingId] is a canonical lower-case UUID chosen by the device and kept across retries: a repeat with the same id
 * and code within [DeviceLimits.PAIRING_VALID_MS] of the first answer gets the same player with another token, so a
 * lost answer does not burn the code. Once any of the player's devices is signed out, used codes take no more retries.
 */
@Serializable
data class PairRequest(
    val code: String,
    val label: String? = null,
    val pairingId: String? = null,
)

/**
 * `POST /api/v1/me/devices/{id}/revoke`: signs that device of mine out (its token stops working at once; my own
 * current one too, which is "Sign out" on this device). The answer is my remaining devices; 404 `no_device` for an id
 * that is not one of mine.
 */
object DeviceErrors {
    const val BAD_CODE = "bad_code"
    const val NO_DEVICE = "no_device"
}
