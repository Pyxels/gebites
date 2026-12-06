package de.gebites.app.ui.map

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.Owners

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
            return TerritoryRender(
                landJson = territoryFeatures(territory, owners::resolveGroup).toJson(),
                badgesJson = badgeFeatures(territory).toJson(),
                owners = territory.byOwner.keys.map(owners::resolveGroup),
                myAreaM2 = owners.meId?.let(territory::areaM2) ?: 0.0,
                version = version,
            )
        }
    }
}

internal const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""
