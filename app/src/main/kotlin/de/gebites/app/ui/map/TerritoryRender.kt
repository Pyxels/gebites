package de.gebites.app.ui.map

import androidx.compose.runtime.Immutable
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.Owners
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import de.gebites.core.territory.WorldHistory

/**
 * The territory ready for the map: GeoJSON of the land and the badges, and the owner groups (solo and co-owners)
 * whose badge and stripe images it uses; [territory] is the land it was made from (live or at a time in history), its
 * land aged as of [agedAtMs] (rule 30: the pieces and their lighter fills). [fromClaims]: made from a claim log that
 * held claims (an empty log's render says nothing yet about my land when claims are on their way). [history] is the
 * past of the live land ([WorldHistory.EMPTY] in history and before the log is loaded): motion reads the land as the map
 * last showed it from it (Look > Motion).
 */
@Immutable
class TerritoryRender(
    val landJson: String,
    val badgesJson: String,
    val owners: List<OwnerGroupUi>,
    val myAreaM2: Double,
    val version: Long,
    val territory: Territory = NO_LAND,
    val agedAtMs: Long = 0,
    val fromClaims: Boolean = false,
    val history: WorldHistory = WorldHistory.EMPTY,
) {
    companion object {
        val EMPTY = TerritoryRender(EMPTY_COLLECTION, EMPTY_COLLECTION, emptyList(), 0.0, -1)

        /**
         * Builds the render of [territory] with names and colours from [owners], its land aged as of [agedAtMs]
         * (kept in [memo] for the next render of the same land); costly, so off the main thread.
         */
        fun of(
            territory: Territory,
            owners: Owners,
            version: Long,
            agedAtMs: Long,
            memo: MapLandsMemo = MapLandsMemo(),
            fromClaims: Boolean = false,
            history: WorldHistory = WorldHistory.EMPTY,
        ): TerritoryRender {
            val groups = territory.byOwner.keys.associateWith(owners::resolveGroup)
            val group = { set: OwnerSet -> groups[set] ?: owners.resolveGroup(set) }
            return TerritoryRender(
                landJson = territoryFeatures(memo.of(territory, agedAtMs), group).toJson(),
                badgesJson = badgeFeatures(territory, group, owners.meId).toJson(),
                owners = groups.values.toList(),
                myAreaM2 = owners.meId?.let(territory::areaM2) ?: 0.0,
                version = version,
                territory = territory,
                agedAtMs = agedAtMs,
                fromClaims = fromClaims,
                history = history,
            )
        }
    }
}

internal const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

/** No land: the territory before any claim (a public way to an empty [Territory]). */
private val NO_LAND: Territory = WorldHistory.EMPTY.territoryAt(0)
