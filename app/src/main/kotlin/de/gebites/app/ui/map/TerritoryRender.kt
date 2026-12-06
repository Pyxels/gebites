package de.gebites.app.ui.map

import androidx.compose.runtime.Immutable
import de.gebites.app.run.ClaimState
import de.gebites.app.run.LOCAL_PLAYER_ID
import de.gebites.app.ui.OwnerUi
import de.gebites.app.ui.Owners

/** The territory ready for the map: GeoJSON of the land and the badges, the owners whose badge images it uses. */
@Immutable
class TerritoryRender(
    val landJson: String,
    val badgesJson: String,
    val owners: List<OwnerUi>,
    val myAreaM2: Double,
    val version: Long,
) {
    companion object {
        val EMPTY = TerritoryRender(EMPTY_COLLECTION, EMPTY_COLLECTION, emptyList(), 0.0, -1)

        /** Builds the render of [state]; costly for large territories, so off the main thread. */
        fun of(state: ClaimState): TerritoryRender {
            val territory = state.territory
            return TerritoryRender(
                landJson = territoryFeatures(territory, Owners::resolve).toJson(),
                badgesJson = badgeFeatures(territory).toJson(),
                owners = territory.byOwner.keys.map(Owners::resolve),
                myAreaM2 = territory.areaM2(LOCAL_PLAYER_ID),
                version = state.version,
            )
        }
    }
}

private const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""
