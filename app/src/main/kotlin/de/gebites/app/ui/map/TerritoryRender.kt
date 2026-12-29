package de.gebites.app.ui.map

import androidx.compose.runtime.Immutable
import de.gebites.app.ui.OwnerGroupUi
import de.gebites.app.ui.Owners
import de.gebites.app.world.LandMap
import de.gebites.core.territory.OwnerSet

/**
 * The territory ready for the map: GeoJSON of the land, its glow ([glowFeatures]) and the badges, and the owner groups
 * (solo and co-owners) whose badge and stripe images it uses; [lands] is the land it was made from (live or at a time in history), aged as
 * of [LandMap.atMs] (rule 30: the pieces and their lighter fills). [fromClaims]: the server told of claims (a render
 * from before the first sync says nothing yet about my land). [motion] tells what changed since the map last showed
 * the live land (Look > Motion); nothing in history.
 */
@Immutable
class TerritoryRender(
    val landJson: String,
    val badgesJson: String,
    val owners: List<OwnerGroupUi>,
    val myAreaM2: Double,
    val version: Long,
    val lands: LandMap = LandMap.EMPTY,
    val fromClaims: Boolean = false,
    val motion: MotionSource = MotionSource.NONE,
    val glowJson: String = EMPTY_COLLECTION,
) {
    companion object {
        val EMPTY = TerritoryRender(EMPTY_COLLECTION, EMPTY_COLLECTION, emptyList(), 0.0, -1)

        /** Builds the render of [lands] with names and colours from [owners]; costly, so off the main thread. */
        fun of(
            lands: LandMap,
            owners: Owners,
            version: Long,
            fromClaims: Boolean = false,
            motion: MotionSource = MotionSource.NONE,
        ): TerritoryRender {
            val groups = lands.owners.associateWith(owners::resolveGroup)
            val group = { set: OwnerSet -> groups[set] ?: owners.resolveGroup(set) }
            val land = territoryFeatures(lands.lands, group)
            return TerritoryRender(
                landJson = land.toJson(),
                badgesJson = badgeFeatures(lands.badges, group, owners.meId).toJson(),
                owners = groups.values.toList(),
                myAreaM2 = owners.meId?.let(lands::areaM2) ?: 0.0,
                version = version,
                lands = lands,
                fromClaims = fromClaims,
                motion = motion,
                glowJson = glowFeatures(land).toJson(),
            )
        }
    }
}

internal const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""
