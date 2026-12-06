package de.gebites.app.ui.map

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.Owners
import de.gebites.core.territory.OwnerSet

/**
 * The territory ready for the map: GeoJSON of the land and the badges, and the owner groups (solo and co-owners)
 * whose badge and stripe images it uses.
 */
@Immutable
class TerritoryRender(
    val landJson: String,
    val badgesJson: String,
    val owners: List<OwnerGroupUi>,
    val myAreaM2: Double,
    val version: Long,
) {
    companion object {
        val EMPTY = TerritoryRender(EMPTY_COLLECTION, EMPTY_COLLECTION, emptyList(), 0.0, -1)

        /** Builds the render of [state] with names and colours from [owners]; costly, so off the main thread. */
        fun of(
            state: ClaimState,
            owners: Owners,
            version: Long,
        ): TerritoryRender {
            val territory = state.territory
            val groups = territory.byOwner.keys.associateWith(owners::resolveGroup)
            val group = { set: OwnerSet -> groups[set] ?: owners.resolveGroup(set) }
            return TerritoryRender(
                landJson = territoryFeatures(territory, group).toJson(),
                badgesJson = badgeFeatures(territory, group).toJson(),
                owners = groups.values.toList(),
                myAreaM2 = owners.meId?.let(territory::areaM2) ?: 0.0,
                version = version,
            )
        }
    }
}

internal const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""
