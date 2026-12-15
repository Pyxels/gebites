package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.LastGood
import de.gebites.app.run.ClaimState
import de.gebites.core.notify.isAfterSeen
import de.gebites.core.notify.wrapUpSeason
import de.gebites.core.score.Season
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** The biggest single claim of a season: [owner] ran it, [m2] of land. */
@Immutable
data class BiggestClaimUi(
    val owner: OwnerUi,
    val m2: Double,
)

/**
 * The final standings of [season], once: the [top] three, [mine] (my row, also when in the top three) with my land
 * at season end, and the [biggest] single claim of the season.
 */
@Immutable
data class SeasonWrapUpUi(
    val season: Season,
    val top: List<StandingUi>,
    val mine: StandingUi,
    val biggest: BiggestClaimUi?,
)

/** How many rows the wrap-up lists. */
private const val WRAP_UP_TOP = 3

/**
 * The wrap-up to show at [score]'s time: last month once final, unless [dismissedKey] covers it, and only for a
 * player who scored in it (a new player sees none for a month they were not in).
 */
fun seasonWrapUp(
    score: ScoreUi,
    claims: ClaimState,
    owners: Owners,
    dismissedKey: String?,
): SeasonWrapUpUi? {
    val season = wrapUpSeason(score.nowMs)?.takeIf { isAfterSeen(it, dismissedKey) } ?: return null
    val standings = score.history.firstOrNull { it.season == season && it.final } ?: return null
    val mine = standings.rows.firstOrNull { it.owner.isMe }?.takeIf { it.pointsTenths > 0 } ?: return null
    return SeasonWrapUpUi(season, standings.rows.take(WRAP_UP_TOP), mine, biggestClaim(claims, season, owners))
}

/** The biggest claim accepted within [season] (deleted runs left out); null without one. */
fun biggestClaim(
    claims: ClaimState,
    season: Season,
    owners: Owners,
): BiggestClaimUi? {
    val best =
        claims.effects.values
            .filter { e ->
                val at = claims.claimsBySeq[e.seq]?.acceptedAtMs ?: return@filter false
                at >= season.startMs && at < season.endMs && e.seq !in claims.retracted
            }.maxByOrNull { it.claimM2 } ?: return null
    return BiggestClaimUi(owners.resolve(best.playerId), best.claimM2)
}

/**
 * The season wrap-up card on the map ([ui]): last month's final standings, once. Closing it, or opening the
 * standings from it or from its notification, remembers the season ([dismiss]), so it does not come back. Shown on
 * the map ([shown]), the season counts as notified ([markNotified]), so no notification repeats it.
 */
class WrapUpController(
    scope: CoroutineScope,
    score: StateFlow<ScoreUi>,
    claims: StateFlow<ClaimState>,
    owners: StateFlow<Owners>,
    dismissed: StateFlow<String?>,
    private val dismiss: (String) -> Unit,
    private val openStandings: (String) -> Unit,
    private val markNotified: (String) -> Unit = {},
) {
    private val last = LastGood<Wrapped>()

    /** The wrap-up to show, null when none. */
    val ui: StateFlow<SeasonWrapUpUi?> =
        combine(score, claims, owners, dismissed) { s, c, o, d ->
            last.of("Season wrap-up", { Wrapped(null) }) { Wrapped(seasonWrapUp(s, c, o, d)) }.value
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The card of [season] is on the map, the app on screen: no notification for it follows. */
    fun shown(season: Season) = markNotified(season.key)

    /** Close: the card of [season] does not come back. */
    fun close(season: Season) = dismiss(season.key)

    /** The card or the notification of [seasonKey]: the standings of that season, and the card is done. */
    fun open(seasonKey: String) {
        if (Season.parse(seasonKey) == null) return
        dismiss(seasonKey)
        openStandings(seasonKey)
    }

    /** A wrap-up or none, so [LastGood] can keep "none" too. */
    private class Wrapped(
        val value: SeasonWrapUpUi?,
    )
}
