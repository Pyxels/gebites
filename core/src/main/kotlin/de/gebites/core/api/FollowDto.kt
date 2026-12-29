package de.gebites.core.api

import kotlinx.serialization.Serializable

/**
 * `GET /api/v1/me/follows` and the answer of `POST`: the players the calling player follows ([players]).
 * They are told when one of them claims land (rule 45), on all their devices. An older server has no such route (404).
 *
 * With [newPlayers] whoever joins is followed from then on. Null from an older server, which has neither that nor the
 * routes to follow everyone at once ([FollowSwitch]).
 */
@Serializable
data class FollowsDto(
    val players: List<FollowedDto>,
    val newPlayers: Boolean? = null,
) {
    /** Since when, by player id. */
    fun since(): Map<String, Long> = players.associate { it.playerId to it.sinceMs }
}

/** Player [playerId], followed since [sinceMs] (server time): what they claimed before is not told. */
@Serializable
data class FollowedDto(
    val playerId: String,
    val sinceMs: Long,
)

/** `POST /api/v1/me/follows`: from now on [follow] player [playerId], or no longer; idempotent. */
@Serializable
data class FollowChange(
    val playerId: String,
    val follow: Boolean,
)

/**
 * `POST /api/v1/me/follows/everyone`: from now on [follow] all other players there are (those followed already stay so
 * since when they were), or none of them. `POST /api/v1/me/follows/new`: from now on [follow] whoever joins, or no
 * longer. Neither changes the other; both are idempotent and answer [FollowsDto].
 */
@Serializable
data class FollowSwitch(
    val follow: Boolean,
)

/** The error codes of the follow routes. */
object FollowErrors {
    /** 404: no such player. */
    const val NO_PLAYER = "no_player"

    /** 400: nobody follows themselves. */
    const val OWN_PLAYER = "own_player"
}
