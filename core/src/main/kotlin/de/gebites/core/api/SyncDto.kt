package de.gebites.core.api

import kotlinx.serialization.Serializable

/**
 * `POST /api/v1/sync`: what the phone shows and keeps, all of it as of one moment, in parts. [have] is the tag of each
 * part it holds, by name (empty: it holds nothing), so only those that changed come. [lost] asks for my land lost
 * too, which only the map on screen needs.
 */
@Serializable
data class SyncRequest(
    val have: Map<String, String> = emptyMap(),
    val lost: Boolean = false,
)

/**
 * The answer to a [SyncRequest]: every part there is now, by name. A part whose tag the phone sent comes with its tag
 * alone, and one that is not named is gone (but the land lost when it was not asked for). Names say nothing: the phone
 * puts together whatever the parts hold (`SyncParts` in core), so the server may cut everything that is a list into
 * other parts any time (all but the numbers of [ScoresDto] and one [AgingStepDto]).
 */
@Serializable
data class SyncDto(
    val parts: Map<String, SyncPartDto> = emptyMap(),
)

/**
 * One part of the world. [tag] is of what it holds, so it mostly stays the same over a restart of the server
 * (but for the time the land is drawn as of, [MapViewDto.atMs]). The rest is
 * what it holds: [map] (its lands apart in [lands], no tracks), some of the claims or what they mean to me ([facts]),
 * the standings ([scores], those of [past] seasons and the next [aging] and those [agingSoon] of my land apart), my land
 * [lost], and the [reactions] to landmark photos (rule 47), which an app older than them leaves alone.
 */
@Serializable
data class SyncPartDto(
    val tag: String = "",
    val map: MapViewDto? = null,
    val lands: List<LandDto>? = null,
    val facts: ClaimFactsDto? = null,
    val scores: ScoresDto? = null,
    val past: List<StandingsDto>? = null,
    val aging: AgingStepDto? = null,
    val agingSoon: List<AgingStepDto>? = null,
    val lost: LostDto? = null,
    val reactions: List<PhotoReactionsDto>? = null,
)
